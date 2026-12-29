---
covers:
  - app/src/main/java/com/rrajath/grove/widget/
  - app/proguard-rules.pro
reviewed-at: 2f0230e9
---

# Home-screen widgets

How Bloom's Glance widgets get their data, redraw, write to the vault, and stay inside the platform's view and binder limits.

- [Overview](#overview)
- [Capture widget](#capture-widget)
- [Agenda widget](#agenda-widget)
  - [Live data inside the composition](#live-data-inside-the-composition)
  - [Mark done](#mark-done)
  - [Quick add](#quick-add)
  - [Per-widget views](#per-widget-views)
  - [Paging](#paging)
- [Calendar widgets](#calendar-widgets)
  - [Day marker and cell structure](#day-marker-and-cell-structure)
  - [Per-widget state](#per-widget-state)
  - [Actions and snap-back](#actions-and-snap-back)
  - [Day list and check-off](#day-list-and-check-off)
  - [Taps into the app](#taps-into-the-app)
- [Shared refresh and data](#shared-refresh-and-data)
- [Limits](#limits)
  - [View budget and the 500 view-id cap](#view-budget-and-the-500-view-id-cap)
  - [Byte budget](#byte-budget)
- [Invariants](#invariants)
- [Pitfalls](#pitfalls)
- [Related](#related)

## Overview

Every widget is a Glance (`androidx.glance.appwidget`) widget: RemoteViews under the hood, drawn by the launcher outside the app's own process and lifecycle. The widgets are the Capture widget, the Agenda widget (`LedgerWidget`), the Clock widget (`ClockWidget`, see the [Clocking](clocking.md)) and four calendar layouts.

Glance is held at 1.2.0 or newer on purpose (`gradle/libs.versions.toml`): 1.1.1 could cross-wire the generated layouts of an app with more than one widget under update churn, so one widget rendered in another's slot (the Capture widget drawing as the Agenda widget, or the reverse).

## Capture widget

`CaptureWidget` (receiver `CaptureWidgetReceiver`) is one tap: it opens the capture picker through the `bloom://capture` deep link and has no state of its own. Its asterisk mark is an `Image` of `R.drawable.ic_brand_asterisk`, a vector of the same five-spoke geometry as `BrandMark.drawAsterisk`, never the `"✱"` text glyph (see [Pitfalls](#pitfalls)).

## Agenda widget

`LedgerWidget` (receiver `LedgerWidgetReceiver`) lists planned headings grouped by day (`LedgerBuckets`, pure and JVM-tested like `AgendaBuckets`): an always-first, unbounded Overdue section, then one section per day out to a two-week window, with empty days left out. Rows are built by the Agenda screen's own `AgendaViewModel.row`, so chips, tags and priority match the app exactly. The header's icon tile is the theme-synced app icon (`AppIconManager.mipmapRes`). The design system's "Ledger widget" entry holds the visual spec and the Glance limits it works around (no border modifier, no backdrop blur, no text-layout metrics).

### Live data inside the composition

`provideGlance` collects the settings and index flows **inside** `provideContent`'s composition (`collectAsState`, seeded with a `first()` read so the first frame after a cold session start is already right). The placement is load-bearing: while a Glance session is alive, `updateAll()` only recomposes the existing content and never re-runs `provideGlance`. An earlier version read the index into local variables before `provideContent`, so recomposition replayed the same snapshot and the widget redrew identical rows until a brand-new session started. Mark done looked like a no-op even though the file write and the reindex had both succeeded.

Because the flows are collected in the composition, any vault write that reaches Room updates a live widget on its own. The explicit refresh calls (from mark done, quick add, and `SyncManager`'s `onSyncCompleted` hook) remain as a nudge for the case where no session is running, the one case where an update starts a session and runs `provideGlance`.

Tapping a row's body opens Read mode through the same `bloom://note/{id}?mode=read` deep link the rest of the app uses (`NoteRef` plus `Routes.encode`).

### Mark done

The row checkbox runs `MarkDoneAction`, an `ActionCallback` with the same semantics as `AgendaViewModel.toggleDone`: a repeating heading advances its repeater instead of taking a done keyword (and is therefore never auto-archived), and a non-repeating one is auto-archived when Settings enables it. There is no undo from a widget. The write (`widget/LedgerMarkDone.kt`) takes the vault write lock, re-reads the file and re-finds the heading with `relocateHeadline` (see [Indexing](indexing.md#acting-on-an-index-row-relocateheadline)).

`MarkDoneAction` logs a warning under the `"GroveWidget"` tag at each early return (vault not loaded, file missing, heading not found, no done keyword configured). Each bail is legitimate, but silent ones made a broken action impossible to tell apart from a tap that never fired.

### Quick add

The "+" button opens `WidgetQuickAddActivity`, not the full capture picker: a small transient overlay on the same one-shot pattern as `ui/reminders/RescheduleActivity` (empty `taskAffinity`, transparent window, excluded from recents). The text field focuses and shows the keyboard at once. A translucent activity's `adjustResize` doesn't reliably resize the window, so the activity draws edge to edge (`WindowCompat.setDecorFitsSystemWindows(window, false)`) and the sheet follows the IME inset with `Modifier.imePadding()`.

The target is fixed, not picked per capture: `QuickAddTarget.from(settings)` reads Settings › Widget's quick add target (a file plus a `/`-separated heading path, chosen with the same `RefileSheet` drill-down as the archive location). When no target is set it falls back to Settings › Sharing's shared content target, resolved the way `ShareIntake.consumeShare` does, so an update never moves anyone's tasks. Sending takes the vault write lock and inserts with `CaptureInserter.insertUnderPath` (last child of the heading, or the bottom of the file for an empty path) plus `OrgMutations.setPriority` and `OrgMutations.setPlanningAndActiveTimestamps`, the same formatting path every capture surface uses. A heading path that no longer resolves falls back to the bottom of the file with a toast saying so, rather than creating headings or dropping the task.

The date chip defaults to Today. **Custom date…** opens `PlanningDatesScreen`, and the whole `PlanningDates` it returns (SCHEDULED, DEADLINE and events) is saved. The screen is prefilled only with a date the user picked, not with the default Today, so an event-only or deadline-only task isn't also scheduled today. Confirming it empty means no date.

### Per-widget views

The widget's title opens `WidgetViewPickerActivity` (the same overlay pattern), which lists the Agenda, the saved searches (`WidgetViews`) and the four Quick Starts (keyed by their reserved `QuickStartOverrides` ids; `ui/search/QuickStarts` is the one source for what each searches).

- The pick is stored in that widget instance's own Glance state (`PreferencesGlanceStateDefinition`, `WIDGET_VIEW_KEY`), not in settings. Two widgets can show different views, and the choice isn't part of settings import or export.
- The composition resolves the stored id against the live saved searches on every recomposition, so a rename shows at once and a deleted search falls back to the Agenda.
- The picker intent carries the widget id in its data URI as well as its extra, because PendingIntents ignore extras when matching.

A saved-search view runs `WidgetSearch`, the Search screen's own pipeline (`loadSearchCandidates` plus `QueryMatcher.filter`). An `ad.N` query keeps `SearchAgenda`'s day sections (`WidgetSearch.Results.Days`), which `WidgetViews.searchSections` maps onto the same sections the Agenda view draws; any other query is flattened into the Search screen's display order (`WidgetSearch.Results.Flat`). The view re-runs on every `notes` write through the row-free `IndexDao.notesChanged` signal.

### Paging

Each list (the agenda, an `ad.N` day section, or a search view's results) shows a page of rows, and "+N more" runs `LoadMoreAction`, which stores per-list page counts in the widget's Glance state (`EXPANSION_VIEW_KEY`, `EXPANSION_PAGES_KEY`, tied to the view they were made in). `WidgetPaging.plan` caps the rows rendered across the whole widget to stay inside the binder limit.

## Calendar widgets

`WidgetCalendar.kt` and the `CalendarWidget*.kt` files implement four layouts of one engine, `CalendarWidget(layout)` with a `CalendarWidgetLayout`: Month grid, Month and day agenda, Week strip and agenda, and 2-week grid. Each layout has its own receiver (`CalendarMonthWidgetReceiver`, `CalendarMonthAgendaWidgetReceiver`, `CalendarWeekAgendaWidgetReceiver`, `CalendarTwoWeeksWidgetReceiver`) and provider XML, and they share the header, state, actions and chrome. Only the body differs: `CalendarWidgetGrids.kt` draws the pill grids, the compact month and the week strip, and `CalendarWidgetList.kt` the day list.

Like the Agenda widget, the composition collects the planned notes, settings and system night mode itself, so a vault edit redraws a live session with no explicit call. Days are placed by the Calendar tab's own `CalendarProjection.entries` over the visible days only, so a widget shows exactly what the Calendar tab shows for those dates. The widgets follow Start of week, the theme, the Agenda widget's transparency and font size, and the Calendar's "Show done" toggle. There are no per-widget settings.

### Day marker and cell structure

Every layout marks a day with an accent date (`dateStyle`, one pure function): a day with at least one open entry draws its date bold in the accent color; a day with no entries, or only done ones, stays plain; today keeps its accent circle. It is a text color and weight, so it costs no views.

Cells are built to spend as few views as possible (see [Limits](#limits)): a Month and day agenda day is the date `Text` itself, clickable, with the grid gap as its own padding, and only the selected day keeps a gap wrapper under its rounded fill. A Week strip day is one clickable `Column` in a gap wrapper. A 2-week grid pill is one `Text` (bidi-isolated start time, then the title, up to two lines) in a gap wrapper, at most four to a cell. Month grid keeps its railed one-line pills but draws each week row as a `LazyColumn` item.

### Per-widget state

Each placed widget keeps three Glance preference keys (`CalendarWidgetKeys`): the page anchor, the selected day (agenda layouts only) and the time of the last tap. The pure `CalendarWidgetState.resolve` turns them into a `CalendarWidgetPage` on every draw, falling back to today's page with today selected when nothing is stored, when the last tap is old enough (or in the future after a clock change), or when it was on an earlier date.

Resolving on every draw, instead of trusting a timer to clear the state, means a widget drawn late (process death, a launcher rebind, a missed job) never shows a stale page. `CalendarWidgetPage` also decides the visible days (month layouts show only the weeks holding a day of the month, unlike the Calendar tab's fixed six rows) and whether the Today button shows.

### Actions and snap-back

`CalendarPageAction`, `CalendarTodayAction` and `CalendarSelectDayAction` are `ActionCallback`s. Each writes the state, redraws that one widget through `Widgets.updateCalendar`, and calls `CalendarWidgetSnapBack.schedule`: a one-time `CalendarWidgetSnapBackWorker`, unique per widget and enqueued with `REPLACE`, so a later tap restarts the wait. The worker clears the widget's state and redraws it.

The first draw in a process also enqueues a midnight job (`KEEP`). That run redraws every calendar widget and queues the next one with `APPEND_OR_REPLACE` (`KEEP` would drop it behind the running job, `REPLACE` would cancel the running job), and queues it even when the redraw fails. The delay is fixed when queued, so `CalendarWidgetTimeChangeReceiver` (registered in the manifest for `TIME_SET` and `TIMEZONE_CHANGED`, both exempt from the implicit-broadcast limits) replaces it with an immediate run when a calendar widget is placed. `CalendarWidgetStore.systemClock` reads the device zone on every call, because `Clock.systemDefaultZone()` keeps the zone it was created in. The provider's periodic update stays: it is what picks up a light or dark switch made while the process is dead.

### Day list and check-off

The Month and day agenda and Week strip lists render `AgendaViewModel.calendarDayRows`, the Day Detail sheet's own rows (built from the entries the page already placed, not a second projection), in a Glance `LazyColumn` keyed by `rowItemId` and capped at `WidgetPaging.MAX_TOTAL_ROWS`, with "view all" into the day's sheet past that. A row's checkbox runs the Agenda widget's `MarkDoneAction` with the same parameters as an Agenda widget row, so check-off has one write path and no new `WritePathRegistry` entry. A row title opens Read mode through `noteUri`.

### Taps into the app

A Month grid or 2-week grid cell, its "+N more", and every widget's icon and title open `DeepLinks.calendar` (see [Navigation](navigation.md#deep-links)). Each intent carries its own data URI, so the PendingIntents of different cells don't collapse into one.

## Shared refresh and data

- **`Widgets.refreshAll`** redraws the Agenda widget and every calendar widget. `GroveApplication` (configuration changes and the debounced index-change refresh), `MarkDoneAction` and `WidgetQuickAddActivity` call it instead of naming widgets one by one.
- **`Widgets.refreshCalendars`** updates each receiver's ids through that receiver's own widget, because `updateAll` on one `CalendarWidget` instance would find every calendar widget id and draw them all with its own layout.
- **`GroveApplication.widgetNotes`** (`widget/WidgetNotes.kt`) gives every widget session its planned notes: one Room query and one `NoteMeta` mapping per index change, shared by every placed widget and every size Glance composes (`SizeMode.Exact` composes each launcher size).
- Calendar widgets mark their running session in `WidgetSessions`, and the debounced index-change refresh (`Widgets.refreshAfterIndexChange`) skips those, since a live session already redrew from the shared flow. Every other refresh still redraws all of them. The Agenda widget is always redrawn after an index change, because its saved-search views don't follow the index on their own.

## Limits

### View budget and the 500 view-id cap

A widget's tap and redraw cost grows with the number of views the launcher inflates, and Glance turns many modifiers into wrapper views: a `Box` is a FrameLayout, an image background adds a FrameLayout and an ImageView, and `clickable` adds two for the ripple. A plain color background, padding and corner radius add none, but Glance paints a background under a view's own padding, so a gap between filled areas costs a wrapper.

Glance 1.2 caps a layout at 500 view ids (`TranslationContext.nextViewId`) and throws "There are too many views" past that; the launcher then shows its error placeholder. Each lazy list item restarts the count (`forLazyViewItem`), so its views don't count toward the layout holding the list. The calendar widgets are bounded by their layout, not by counting views at runtime: Month and day agenda and Week strip draw a few views a day whatever the content, the 2-week grid caps a cell at four pills, and Month grid, whose railed pills can't be bounded that way, draws each week row as a `LazyColumn` item with its own 500. List items can't weight-fill the list, so each row gets `CalendarWidgetMetrics.barsRowHeight`, rounded down to whole pixels so the rows never outgrow the list and make it scroll (`CalendarMonthGridRowsTest`). On Android 6 to 11 Glance fills list items through a `RemoteViewsService`, so a page turn can draw the header a moment before the rows.

Two checks in `WidgetViewBudgetTest` guard this:

- **The cap test** renders the busiest page (`CalendarWidgetFixtures.worstCaseRows`) through Glance's own translator and fails on its error, so a Glance upgrade that adds wrappers fails the test rather than the widget.
- **The budget** is a growth guard, not the cap. It renders every widget with fixed content (`CalendarWidgetFixtures.budgetRows`, `HomeWidgetFixtures`), applies the RemoteViews to a host under Robolectric with list rows bound, counts every view (layout plus list items), and fails when a widget passes its entry in `app/src/test/resources/widget-view-budget.txt`. A normal run never writes that file; regenerate it with `UPDATE_WIDGET_VIEW_BUDGET=1` after an intended change or a Glance upgrade.

### Byte budget

A widget update is one binder call. Past the 1 MB binder limit it fails with `TransactionTooLargeException` and the widget silently stops changing. `WidgetByteBudgetTest` measures each widget's `RemoteViews` parcel (calendar widgets at a portrait and a landscape size, since Glance ships both), fails when a widget passes its baseline in `app/src/test/resources/widget-byte-budget.txt` (regenerate with `UPDATE_WIDGET_BYTE_BUDGET=1`), and fails when any calendar widget on the busiest month passes half the binder limit.

## Invariants

- **Widgets read through flows collected inside the composition,** never through values read before `provideContent`.
- **Widget writes share the app's write paths:** mark done and quick add take the vault write lock, re-read the file and use the same mutations as the app.
- **Per-widget state lives in Glance state,** not in settings, and is resolved on every draw.
- **Every widget stays under the 500 view-id cap by construction,** and inside its view and byte budgets.

## Pitfalls

- **R8 strips `ActionCallback` constructors in release builds.** Glance runs a tap by resolving the callback's class name and calling its no-arg constructor by reflection. Glance's consumer rule keeps the class but not its members, so R8 removes the constructor, the reflection throws, and the tap silently does nothing, while a debug build of the same commit works. `app/proguard-rules.pro` keeps `<init>()` on every `ActionCallback`, and the same file keeps the `ListenableWorker` constructors `WorkManager` needs. A new callback or worker is covered, but verify widget actions on a release build (the release smoke gate), not only a debug one. Diagnose with `dexdump` on the release APK, not with a debug build.
- **Don't hoist flow reads out of the composition** (see [Live data inside the composition](#live-data-inside-the-composition)): the widget would show one snapshot forever.
- **Don't draw the brand asterisk as the `"✱"` glyph.** U+2731 is missing from many device fonts and renders blank. Use `R.drawable.ic_brand_asterisk` with a tint. `BrandMark` and other Canvas composables can't run in Glance.
- **Tint is `SRC_ATOP` over a white shape.** A translucent tint color lets the white show through, so shaped fills flatten the color over the surface beneath them first (the `shape` modifier in `WidgetCalendar.kt`).
- **Backgrounds paint under a view's own padding.** Use spacers, not padding, for gaps between filled areas.
- **Glance `FontWeight.Medium` with an explicit font family draws regular.** Use the `sans-serif-medium` family at normal weight.
- **Provider sizes affect every launcher profile.** Launcher3 computes spans for landscape too, so a `maxResizeWidth` or a tall `minHeight` can hide a widget or cap its width (`CalendarWidgetProviderSizeTest` guards this).
- **Glance `LazyColumn`s get no adapter under Robolectric.** Tests that render list rows bind them by reflection (`CalendarWidgetFixtures`).
- **Widgets keep the old theme while the app process is frozen,** because their colors are resolved in code. The periodic provider update picks up the change later.

## Related

- [Indexing](indexing.md): the planned-notes projections widgets read, and `relocateHeadline`.
- [Write lock](../concepts/write-lock.md): the lock widget writes take.
- [Tasks and events](../concepts/tasks-and-events.md): which rows get a checkbox and what it does.

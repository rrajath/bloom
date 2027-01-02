---
covers:
  - app/src/main/java/com/rrajath/grove/ui/agenda/
reviewed-at: 2f0230e9
---

# Agenda and calendar

How the Agenda's Today and Upcoming lists place headings on days, how the Calendar tab projects the same headings onto a paper-calendar grid, and how both act on the files.

- [The day model](#the-day-model)
  - [One day per heading](#one-day-per-heading)
  - [Overdue and carried over](#overdue-and-carried-over)
  - [Events: the exception](#events-the-exception)
  - [Emacs agenda rules on top](#emacs-agenda-rules-on-top)
- [Levers and state](#levers-and-state)
- [Acting from the Agenda](#acting-from-the-agenda)
- [The Calendar tab](#the-calendar-tab)
  - [The calendar engine](#the-calendar-engine)
  - [Calendar state](#calendar-state)
  - [Day Detail sheet](#day-detail-sheet)
- [Invariants](#invariants)
- [Pitfalls](#pitfalls)
- [Related](#related)

## The day model

`AgendaBuckets` owns the day model, deliberately as a pure object (no Android, no ViewModel), so the rules are JVM-testable. `AgendaViewModel` only wires settings and the index flow into it and maps the resulting buckets to rows.

### One day per heading

**A heading belongs to exactly one day: its SCHEDULED date if it has one, otherwise its DEADLINE.** That is what makes the "Group by · Date" sections disjoint. A heading with both dates appears once, on its scheduled day, with a deadline chip announcing the deadline. Search's `ad.N` view, the Agenda widget and the daily digest apply the same split.

### Overdue and carried over

- **Overdue** is narrower: only a missed DEADLINE makes a heading overdue (`AgendaBuckets.overdue`), whatever its SCHEDULED date, because DEADLINE is when work is due while SCHEDULED is only when it was meant to start.
- **Carried over**: a past SCHEDULED date with no missed deadline rolls forward onto today (`AgendaBuckets.carriedOver`), listed after today's own rows with an "Nd ago" chip, the way Emacs shows `Sched. Nx:`.

The overdue card has no bulk reschedule: it holds only missed deadlines, and moving a promise to someone else is a per-task decision.

### Events: the exception

Bare active timestamps are the deliberate exception to one-day-per-heading. A heading with several event stamps produces one entry per date (a range expands to every day it spans, and a repeating stamp shows on every later occurrence, through `OrgTimestamp.occurrenceCovering`), Emacs-style, and an event never shows as overdue once its day has passed. Events weave into the Date grouping only. A stamp in the heading title counts as an event stamp too; rows show the title without it (`AgendaRow.displayTitle`, `CalendarEntry.plainTitle`) while `title` stays the raw text actions relocate by. See [Tasks and events](../concepts/tasks-and-events.md) for which headings are events.

### Emacs agenda rules on top

Three Emacs rules sit on the model without breaking one row per heading per day:

- **Repeat previews** (`AgendaBuckets.repeatsOn`): each future repeat of a repeating SCHEDULED or DEADLINE shows on Upcoming's Date grouping and in the widget (both stamps project independently; SCHEDULED wins a shared day). The stored date stays the one the heading is acted on, so a preview row (`AgendaRow.previewKind`) runs the same mark done on the heading.
- **Due soon** (`AgendaBuckets.dueSoon`): open headings whose DEADLINE falls inside its warning window (the stamp's `-Nd` cookie, else Settings › Agenda's deadline warning days) appear as a "Due soon" group on Today, minus headings already on today or overdue.
- **Delays** (`AgendaBuckets.delayed`): a heading whose SCHEDULED delay cookie hasn't elapsed is dropped from the planned rows (its events and warnings stay).

The cookie arithmetic lives on `OrgTimestamp` (`cookieDays`, `cookieFirstOnly`, `firstOccurrenceOnOrAfter`). Search's `ad.N` view doesn't apply previews or delays.

## Levers and state

- **Show** is Open, one chip per configured todo-type keyword, or Everything (`AgendaStateFilter.All`). The keyword chips come from `GroveApplication.keywords`, so the filter follows the configured keywords instead of assuming `NEXT` or `WAITING`. Open is state-agnostic: anything not done-type, headings without a keyword included. A stored keyword filter whose keyword was removed from the configuration falls back to Open rather than silently matching nothing.
- The levers (grouping, state filter, tags and source file on rows) persist in `SettingsRepository`, so they survive a cold start.
- The Today, Upcoming and Calendar tab is navigational: it lives in the ViewModel's `SavedStateHandle` (with the calendar's anchor date), so it survives process death, but a fresh visit or a cold start opens Today.

## Acting from the Agenda

The Agenda is a mutation surface, not only a view. A row's checkbox toggles done for a task (`OrgMutations.markDone`, `OrgMutations.reopen`, through `AutoArchive`) or advances the date of a keyword-less repeating event (`OrgMutations.advanceRepeatingPlanning`, `OrgMutations.advanceActiveTimestamp`, via `AgendaViewModel.advanceRepeater`); swipe gestures write planning dates. Every write takes the vault write lock and re-finds its heading with `relocateHeadline` (see [Indexing](indexing.md#acting-on-an-index-row-relocateheadline)). The undo snapshot is a list of files, since a refile can touch two (see [Guarded undo](storage.md#guarded-undo)).

## The Calendar tab

The Calendar tab deliberately does **not** reuse `AgendaBuckets`. The list Agenda's rules (carry-over, overdue, delay cookies, previews only after today) answer "what should I work on"; the calendar answers "what is written on this date", like a paper calendar.

### The calendar engine

`ui/agenda/calendar/` is a pure engine with no Compose or Android imports. The home-screen calendar widgets read the same engine (see [Calendar widgets](widgets.md#calendar-widgets)).

- `CalendarRange`: the visible days for Month (always six rows, so cell height never jumps while paging), 2 Weeks, or Week, and `shift` by one page. The first day comes from Settings › Agenda › Start of week, resolved with the same `systemFirstDayOfWeek()` the Settings screen uses.
- `CalendarProjection.entries`: places each heading on its stored SCHEDULED, DEADLINE and active-timestamp dates (delay cookies ignored, no carry-over), plus forward repeat occurrences from today on (none between the stored date and today; done headings never repeat). Multi-day ranges become all-day entries labelled with their start or end time. An active-timestamp entry is dropped when the same heading already has a SCHEDULED or DEADLINE entry that day. Notes are pre-filtered once per range with `OrgTimestamp.occursBetween`, then grouped by day; `OrgTimestamp.hourStartsOn` expands hour repeaters (`+4h`).
- `CalendarEntry.ORDER`: the one comparator (timed entries by start, then untimed DEADLINE before SCHEDULED before active, then title, then line) used by the grids, the all-day tray and the sheet.
- `WeekLayout.lay`: interval clustering and greedy lane assignment for the Week time grid, with a bounded number of lanes and a "+N" overflow block. RTL mirroring happens at draw time.

### Calendar state

`AgendaViewModel.calendarState` is a separate flow from the list Agenda's state, combining the notes, keywords, the calendar's own settings, the anchor date and today on the default dispatcher, and collected only while the Calendar tab shows. The calendar settings are a `distinctUntilChanged` projection of only the settings that matter (view, start of week, show done, week columns), so changing a Today or Upcoming lever never re-projects the calendar, and paging never rebuilds Today or Upcoming. While the Calendar tab shows, the list state skips its overdue, upcoming and grouping work.

`CalendarStateBuilder` keeps a small LRU of projected ranges keyed by view, range, today, show-done and a notes version. The version is an emission counter rather than list equality, which would cost a full comparison per emission. The builder also projects the neighbouring pages, so a swipe lands on ready data. `today` is moved by `DateTicker` (date, time and timezone broadcasts, plus a check on resume), so repeats roll forward at midnight.

### Day Detail sheet

The UI holds only the sheet's day (`sheetDay`); rows are derived again from `calendarState` on every emission, with `RowPlacement.CalendarDay` (the entry's own time, a deadline marker only on the deadline day, no carried or late chips). A toggle goes through the same vault write path as the list Agenda, so an external edit or a toggle updates the open sheet without reopening it.

## Invariants

- **A planned heading is on exactly one list day;** only bare active timestamps repeat across days.
- **Only a missed DEADLINE is overdue.**
- **The calendar shows what is written,** with no carry-over, overdue or delay rules, and shares its engine with the calendar widgets.
- **Day rules are pure** (`AgendaBuckets`, `ui/agenda/calendar/`), so they are tested on the JVM, not through the UI.

## Pitfalls

- **Don't make the Calendar reuse `AgendaBuckets`** (or the reverse). The two answer different questions, and mixing them brings carry-over into the calendar or drops repeats from it.
- **A sheet or dialog must hold a key, not the row.** The Day Detail sheet keeps only its day and re-derives rows each emission; holding a row object shows stale data after a write.
- **`shareIn` after `flowOn` buffers up to 64 values.** `shareIn` fuses with the `flowOn` channel's default buffer, so while a subscriber is slow the shared flow holds dozens of full snapshots at once; during a large sync this once ran the Agenda out of memory. Put `.conflate()` after `flowOn`, and `distinctUntilChanged()` on the raw rows before mapping, as `plannedSnapshots` and `widgetNotesFlow` do.
- **Keep the calendar flow separate from the list state,** or every lever change and page swipe rebuilds both.

## Related

- [Tasks and events](../concepts/tasks-and-events.md): the full matrix of which headings get a checkbox and what it does.
- [Search](search.md#the-agenda-view): the `ad.N` view, which reuses the placement rule.
- [Home-screen widgets](widgets.md): the Agenda and calendar widgets built on these rules.

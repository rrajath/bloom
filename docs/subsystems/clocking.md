---
covers:
  - app/src/main/java/com/rrajath/grove/clock/
  - app/src/main/java/com/rrajath/grove/ui/clock/
  - app/src/main/java/com/rrajath/grove/ui/components/clock/
  - app/src/main/java/com/rrajath/grove/org/OrgClock.kt
reviewed-at: 2f0230e9
---

# Clocking

Org's clocking, written byte-compatibly with Org 9.8: how clocks are read and written, the one service every clock action goes through, the surfaces that show a running clock, and the notification and widget.

- [The clock lives in the file](#the-clock-lives-in-the-file)
- [Reading clocks](#reading-clocks)
- [Writing clocks](#writing-clocks)
  - [Org compatibility tests](#org-compatibility-tests)
- [ClockService](#clockservice)
  - [Clock identity](#clock-identity)
  - [Unsaved buffers](#unsaved-buffers)
- [Surfaces](#surfaces)
  - [Exact start second](#exact-start-second)
- [Notification and widget](#notification-and-widget)
- [Clock in from a reminder](#clock-in-from-a-reminder)
- [Settings](#settings)
- [Invariants](#invariants)
- [Pitfalls](#pitfalls)
- [Related](#related)

## The clock lives in the file

The running clock is never stored on the side: it is whichever `CLOCK: [start]` line is open in the files. A clock started in Emacs and synced in is the same as one started in Bloom, and nothing has to keep running on the phone for a clock to count. The index carries each heading's open clock start, so surfaces find running clocks with a query (`IndexDao.runningClocks`) instead of scanning files.

## Reading clocks

`OrgClock` is pure. A `CLOCK:` line is a clock exactly when `org-element` says so: a running `CLOCK: [ts]`, a closed `CLOCK: [ts]--[ts] => H:MM`, or a naked `CLOCK: => H:MM`; a range without its `=>` cookie isn't a clock. A heading's clocks are the ones anywhere in its own section (inside `:LOGBOOK:` or loose), skipping the interiors of terminated `#+BEGIN_…` blocks. Block markers come from `org/BlockScan.kt`, shared with `BlockParser` and `OrgMutations.blockRange`, and found in one backward pass, so the scan stays linear even with unterminated blocks.

`OrgClock.summarize` (cached per parse as `OrgDocument.clockSummary`) gives every heading its own minutes, subtree minutes, running clocks and mode-line total in one post-order walk, so Read mode and the notification never sum a subtree per heading. Totals follow `org-clock-sum`: minutes are recomputed from the two stamps in the local zone (a DST change counts as wall-clock time), floored, clipped to a range and positive only, and the stated `=>` is ignored; naked durations count in full; subtree totals roll up. `clockTotalStart` is `org-clock-get-sum-start` (`CLOCK_MODELINE_TOTAL`, else all time or since `LAST_REPEAT`).

## Writing clocks

`OrgMutations.clockIn`, `OrgMutations.clockOut` and `OrgMutations.cancelClock` write clocks:

- **Clock in** puts `CLOCK: [now]` at the top of `:LOGBOOK:` through `appendLogbookEntry`, which creates the drawer after the planning line and `:PROPERTIES:`, the slot `org-clock-find-position` picks. A heading whose clock already runs is resumed, not doubled (`org-clock-in-resume`). `clockIn` returns a `ClockInResult` whose `stateOnlyChanged` says the clock was already running and only the state switched.
- **Clock out** rewrites the open line in place, keeping its start stamp as written, with `org-clock-out`'s `%2d:%02d` cookie; an end before the start is clamped to `0:00`.
- A `0:00` clock is deleted when "Discard 0:00 clocks" is on (`org-clock-out-remove-zero-time-clocks`), and **cancel** deletes the line. Either removes the `:LOGBOOK:` drawer when only blank lines are left (`org-remove-empty-drawer-at`), found with the same `headingDrawerRange` helper the drawer editors use.
- Clocks always go into `:LOGBOOK:`; `CLOCK_INTO_DRAWER` isn't honored on write.
- `OrgMutations.markDone` closes a running clock first when `ClockOutPolicy.whenDone` is set (`org-clock-out-when-done`), on the repeater path too, so every done surface (Agenda, widget, reminder Complete, Search, Outline, Read mode, the editor buffer) clocks out.

### Org compatibility tests

`scripts/clock-goldens.el` runs the `app/src/test/resources/golden/clock/` cases through Org itself, and `OrgClockGoldenTest` asserts Bloom's output is byte-identical. Two cases document deliberate deviations instead: clocking in on a heading whose clock is open resumes it, where Org with `org-clock-in-resume nil` writes a second open line (`resume-open-clock`); and a cancel at the end of a file without a final newline gives the file back unchanged, where Org leaves a newline (`cancel-eof-no-newline`).

## ClockService

`ClockService` (one per app, `GroveApplication.clockService`) is the single entry point for clock actions, and keeps one running clock per vault: clocking in closes the newest open clock at the same minute, as Emacs closes its current clock. It asks first:

- `ClockResult.NeedsResolution` (shown by `ClockResolveDialog`: clock out now or at a time, cancel, or leave open) when several clocks are open, or the one to close has run longer than `ClockService.STALE_AFTER`. This is an `org-resolve-clocks` analogue for dangling clocks.
- Otherwise `ClockResult.NeedsSwitch` ("Switch active clock?", `ClockSwitchDialog`) for the one other running clock, unless the caller passes `switchConfirmed`.

Every action runs under `Vault.withWriteLock`, re-reads its files rather than trusting a cached document, and re-finds each clock by its identity, so a clock survives lines moving above it, and one closed elsewhere comes back `NotFound` instead of being overwritten. Writes go through `Vault.save` and `GroveApplication.reindexNow`, so the index follows at once, even before the sync engine attaches, and they return before and after text for the caller's undo. The clock-in and clock-out state switches (Settings › Clocking, `org-clock-in-switch-to-state` and `org-clock-out-switch-to-state`) run inside the service; the clock-out switch goes through `AutoArchive.apply` with clock-out-on-done off, as Emacs binds it there.

### Clock identity

A clock is identified by `ClockId(fileName, start, occurrence)`, where `occurrence` is the nth open clock with that start stamp in the file, in file order, so two headings with hand-written same-minute clocks stay apart. `RunningClock` holds one plus display fields; resolve answers are keyed by it, and the notification's actions send only it (plus a line hint).

### Unsaved buffers

`clockInBuffer`, `clockOutBuffer` and `cancelBuffer` clock an unsaved buffer (an editor's subtree or whole file, a capture draft) without saving it: the result's `ClockResult.Done.buffer` is the new buffer text. An open clock the buffer holds is closed in the buffer, while clocks running anywhere else, including elsewhere in the buffer's own file, are closed on disk.

Every saved file set is emitted on `ClockService.writes` with its revisions before and after. A subtree editor whose file got a clock write outside its lines moves onto the new revision (`rebaseSpanAfterWrite` shifts its span) instead of asking to reload on the next save; a write that touched its own lines still asks.

## Surfaces

`ui/clock/ClockActions.kt` holds the switch and resolve dialog state each surface shares (`DocumentViewModel`, `AgendaViewModel`, `EditorViewModel` and `CaptureViewModel` each own one, rendered by `ClockDialogsHost`), the mapping from `ClockResult` to user text, and the undo file list. A surface runs its clock-in, hands the result to the actions, and the dialog's answer reruns the surface's own retry, which re-finds its heading.

Where a clock action writes:

- Read mode and the Outline write to disk, unless the editor's unsaved buffer holds the heading; then the change goes into that buffer only (no save, and no Undo snackbar that would drop the buffer).
- Edit mode and Capture always change their buffer only, written with the next save or auto-save. A buffer clock-in that is then discarded leaves the other file's clock closed.

The shared pieces live in `ui/components/clock/`:

- `RunningClockMark`: the timer icon, static on every running surface. There is no infinite animation, so a running clock lets the screen idle between ticks.
- `ClockFigure` (`0:25:13 · 1:40`: session, then mode-line total) and `rememberClockTicker`, a once-a-second ticker that runs only while the lifecycle is started and feeds just the figure's `Text`. `ClockTickers.active` is a debug counter that lets tests catch leaked tickers.
- `ReadClockChip` in Read mode (running time, logged time, or "Clock in"; a tap clocks in or out, a long press on a running chip asks before cancelling), `ClockStrip` in the metadata sheet, and `LiveClockPill` on Outline and Agenda rows and on the notebook row (and each collapsed folder above it) that holds the running clock.

Idle Agenda rows show their logged total from the index's `clockedMinutes` column, computed from `OrgClock.summarize` at reindex time, so nothing extra runs while drawing. The nav drawer's clock card and the Notebooks banner (gated by Settings › Clocking › Show running clock) show `AppViewModel.liveClock`: the newest running clock plus its heading's closed mode-line total, read from its file once per running-clock change. Their Clock out and Cancel go through `ClockService`, with an app-level Undo that writes the before text back only while each file still holds the clock action's text. All clock surfaces use the `green` and `greenSoft` design tokens.

### Exact start second

The file keeps minute stamps, as Org does, but a live timer counting from the minute would start partway through it. `ClockStartSeconds` (device-only DataStore, not exported) keeps the exact instant of each clock-in Bloom made, keyed by `ClockId`; `displayStart` uses it when it falls inside the stamp's minute and the minute stamp otherwise (clocks from Emacs or another device). Every live surface (figure, chip, pill, notification, widget chronometer) counts from it; logged durations stay minute arithmetic. Entries for clocks no longer running are pruned a day after they were recorded, so an undo or an unsaved Edit-mode clock-in keeps its second.

## Notification and widget

`ClockNotification` is an ongoing, silent notification, Android's stand-in for Emacs's mode line. Its channel is default importance with no sound or vibration, so the clock sits with the alerting notifications rather than in the collapsed Silent section, and on Android 16+ it asks to be a promoted ongoing notification (a Live Update chip in the status bar). It is not a foreground service: nothing has to run for a clock to count. Its chronometer counts the session from the clock's start, and its text shows the already-closed time as "logged", since text can't tick.

- **Driven by the index.** `ClockActionReceiver` handles Clock out and Cancel headlessly and never touches the notification itself. `ClockSurfaces` (`clock/ClockSurfaces.kt`, started from `GroveApplication.onCreate`, so every app start re-posts it) turns the index's running-clock rows and the setting into post and cancel. It takes its renderer as an interface, so it is tested without the Application.
- **Survives swipes and reboots.** Android 14+ lets ongoing notifications be swiped away, so the notification's delete intent and every app foreground run `ClockSurfaces.refresh`, which re-posts it while a clock runs and the setting is on. `ClockBootReceiver` draws it once after a reboot, inside its own `goAsync()` window.
- **Permission.** `ui/clock/ClockPermissionPrompt.kt` asks for notification permission once, the first time a clock runs without it (a device-only flag, not exported), behind What's New and the exact-alarm prompt.
- **Widget.** `ClockWidget` collects the same rows in its composition (the Agenda widget's pattern, see [Home-screen widgets](widgets.md#live-data-inside-the-composition)), sends Clock out and Cancel through `ClockActionReceiver`, picks a one- or two-row layout from its size, and shows the elapsed time as a RemoteViews `Chronometer` (`res/layout/widget_clock_chronometer.xml`; Glance has none), which the launcher advances itself. Its marks are vector drawables, since launcher fonts may lack text glyphs.

## Clock in from a reminder

Task reminders get a Clock in action, decided at post time by `reminderClockIn`, because a notification broadcast can't open an activity (Android 12's trampoline rule):

- `DIRECT` (no clock runs) broadcasts to `ReminderActionReceiver`, which clocks in through `ClockService` and re-posts the reminder quietly without the button.
- `OPEN` (another clock runs) is an activity deep link with `clockIn=true`, carried by `ReminderResolveScreen` to the note route, where Read mode calls `DocumentViewModel.clockIn` once so the switch dialog asks.
- `HIDDEN` for events, and for the heading that already holds the running clock (matched by file and title, since reminder rows keep no line).

The alarm receiver reads running clocks from the index, not `ClockService.running`, which is still empty on the cold start an alarm causes. A `DIRECT` tap that finds a clock started since gets `NeedsSwitch`; it re-posts the reminder with the `OPEN` action and a toast asks to tap again. `ReminderClockInRefresh` re-posts reminders still on screen, quietly, when a clock starting or stopping changes which action they should show (see [Reminders](reminders.md#tasks-and-events)).

## Settings

Settings › Clocking (`SettingsClockingScreen`) holds the clock-in and clock-out state pickers (null means unchanged), clock out when done, discard 0:00 clocks, the notification toggle and where the running-clock card shows. All are in the settings export and have a `SettingSpec` (see [Settings](settings.md)). An older export's single "show clock on Notebooks" toggle imports as the matching placement, and the same mapping migrates the old DataStore key. The Agenda's "Clock" swipe choice stays in Settings › Agenda.

## Invariants

- **The open `CLOCK:` line is the running clock.** Nothing else records that a clock runs, apart from the index derived from the files.
- **Clock writes match Org byte for byte,** except the two documented deviations, and `OrgClockGoldenTest` holds that.
- **Every clock action goes through `ClockService`,** under the vault write lock, and re-finds its clock by `ClockId`.
- **Live surfaces tick only while visible,** and a running clock never animates.

## Pitfalls

- **Don't take the vault lock around a `ClockService` call.** The service takes it itself and the lock isn't reentrant; the document screen passes `lockVault = false` for clock edits.
- **Don't drop the buffer on a clock action in an editor.** When the editor holds the heading, the clock change goes into the buffer and is saved with it.
- **A notification broadcast can't start an activity.** Anything that needs a dialog must be an activity deep link (`OPEN`), not a broadcast.
- **Don't read `ClockService.running` on a cold start from a receiver;** read the index.
- **A channel's importance is fixed once created.** Changing the clock notification's importance means a new channel id (the original low-importance channel is deleted on first post).

## Related

- [Org parser and mutations](parser.md): `OrgClock` and the splice-based writes.
- [Reminders](reminders.md): the Clock in action on task reminders.
- [Home-screen widgets](widgets.md): the widget patterns `ClockWidget` follows.
- [Write lock](../concepts/write-lock.md): the lock every clock action takes.

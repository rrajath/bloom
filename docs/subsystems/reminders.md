---
covers:
  - app/src/main/java/com/rrajath/grove/reminders/
  - app/src/main/java/com/rrajath/grove/ui/reminders/
reviewed-at: 2f0230e9
---

# Reminders

How Bloom turns planning and active timestamps into alarms and notifications, keeps them in step with the vault, and acts on a notification without opening the app.

- [What fires](#what-fires)
  - [Tasks and events](#tasks-and-events)
  - [Repeats and cookies](#repeats-and-cookies)
  - [Active timestamps](#active-timestamps)
  - [The daily digest](#the-daily-digest)
- [Structure: a pure core and an Android shell](#structure-a-pure-core-and-an-android-shell)
- [Identity without writing to the file](#identity-without-writing-to-the-file)
- [Reconciliation](#reconciliation)
- [Receivers](#receivers)
- [Acting from a notification](#acting-from-a-notification)
  - [Complete](#complete)
  - [Reschedule](#reschedule)
- [Permissions and exact alarms](#permissions-and-exact-alarms)
- [Invariants](#invariants)
- [Pitfalls](#pitfalls)
- [Related](#related)

## What fires

A system notification fires when a heading's SCHEDULED, DEADLINE or bare active timestamp arrives. Tapping its body deep-links into the app (`bloom://reminder/...`, resolved by `ReminderResolveScreen`, which opens the note in Read mode).

### Tasks and events

Whether a reminder is worded as a task ("due now") or an event ("starting now"), and which actions it carries, depends only on `ReminderEntity.isTask`: true when the heading has a live TODO keyword, whichever timestamp triggered the reminder (see [Tasks and events](../concepts/tasks-and-events.md)).

- A **task** reminder always carries **Complete** and **Reschedule**, plus **Clock in** (see the [Clocking](clocking.md); `ReminderClockInRefresh` re-posts showing reminders when the open clocks change, so the action never goes stale).
- An **event** reminder carries only **Reschedule**, unless its own timestamp repeats, in which case it also gets **Complete**, which advances just that timestamp without touching any keyword.

### Repeats and cookies

A repeating stamp is armed for its next occurrence, not its stored date: `ReminderPlanning.nextTriggerMillis` projects occurrences the way the agenda does and picks the first whose trigger is after now, and the row keeps the stamp in `ReminderEntity.repeatStamp`. After the alarm fires (or a catch-up or boot re-arm), `ReminderReconciler.rollForward` arms the next occurrence from that column alone, with no vault read. `ReminderDigest` counts a repeating row by its stored date (planning) or by whether an occurrence covers today (events), so the digest keeps matching the Agenda after the trigger rolls on.

Cookies move a planning stamp's trigger by kind:

- A SCHEDULED delay (`-2d`, `-2h`; `--` applies only to the stored occurrence of a repeat) pushes its own row later.
- A DEADLINE with its own non-zero warning cookie gets a second row, `PlanningType.DEADLINE_WARNING`, armed that much earlier and carrying the cookie in `ReminderEntity.warning` for its "Deadline in N days" text. Complete and Reschedule act on the warning row's DEADLINE (`PlanningType.planningKind`), and the digest skips warning rows.

A date-only row stores the default reminder time it was armed with (`ReminderEntity.defaultTime`), so `rollForward` doesn't stack an hour cookie onto a trigger it already moved.

### Active timestamps

Bare active timestamps arm reminders too (`PlanningType.ACTIVE`). A heading isn't unique per stamp, so `ReminderKeys.reminderKey` takes a discriminator (the stamp's date), and a range reminds on its start date only. `ReminderDigest.count` counts each such row on its own day and never as overdue.

### The daily digest

A stamp with no time of day triggers at the "Default reminder time" setting, and by default shows no notification of its own: the alarm receiver and `ReminderReconciler.notify` both check `ReminderEntity.firesOwnNotification` first. Instead, `ReminderDigestScheduler` arms one self-rescheduling alarm at the default reminder time, and `ReminderDigestReceiver` shows one "You have X tasks due today" notification (none when X is 0) that deep-links to the Agenda. The count is overdue plus scheduled today plus deadline today, across every reminder, whether or not it also notifies on its own.

Settings › Reminders › "Notify for tasks without a time" sets `firesOwnNotification` on date-only rows, so each also fires its own notification at the default time; the digest keeps firing. Reminders with an explicit time always fire individually.

## Structure: a pure core and an Android shell

The decisions are plain Kotlin and unit-tested like the rest of the core:

- `ReminderKeys`: reminder keys and notification ids.
- `ReminderPlanning`: which reminders a parsed `OrgDocument` implies, their trigger times, and `firesOwnNotification`.
- `ReminderDiff`: schedule, cancel or keep, against the stored rows. A row whose `firesOwnNotification`, `isTask` or repeat flag changed is rescheduled even when its trigger time didn't move, because those are read straight off the row when the notification is built.
- `ReminderDigest`: the digest count.

The Android-facing layer is thin:

- `AlarmScheduler`: exact alarms through `setExactAndAllowWhileIdle`, falling back to inexact when exact-alarm access isn't granted or is revoked.
- `ReminderNotification`: the channel, actions, deep-link URI and the digest notification.
- `ReminderReconciler`: ties the diff to the `reminders` table and `AlarmManager`.

## Identity without writing to the file

A reminder tracks its heading by a best-effort composite key (file name, ancestor-title path, own title and level) rather than an injected `:CUSTOM_ID:`. Renaming or moving a heading can drop tracking for that one reminder. That is an accepted trade-off for never writing a property the user didn't ask for. Statistics cookies are left out of the path, so a recount is not a rename; rows stored by older versions, cookies included, are matched by `ReminderKeys.currentKey` and keep their alarm.

## Reconciliation

Reminders are reconciled from indexing, not from a separate vault scan. `RoomNoteIndex` calls back per file right after that file's rows are written (see [Indexing](indexing.md#after-a-file-is-indexed)), so reminders for a parsed file go live without waiting for the rest of the vault.

`SyncManager`'s `onSyncCompleted` carries the pass's `SyncResult`. After a successful pass, `ReminderReconciler.pruneRemovedFiles` cancels the alarms and drops the rows of any reminder whose file left the index (deleted or renamed away); the same sweep runs at app start. A null result (a failed pass, or a single-file reindex) skips the prune, so a transient failure that leaves the index empty can't cancel live reminders.

Reconciliation always computes and stores what should be scheduled, whatever the permission state, and arms the actual alarms once access is granted.

## Receivers

Each receiver holds `goAsync()` for the duration of its work, because a `BroadcastReceiver`'s process can be killed as soon as `onReceive` returns.

- `ReminderAlarmReceiver`: shows the notification when an alarm fires, unless the row is date-only and not opted in. It first checks that the file still exists, and deletes the row and shows nothing if it was removed after the alarm was armed.
- `ReminderDigestReceiver`: the daily digest.
- `ReminderActionReceiver`: the headless Complete and Clock in actions.
- `ReminderBootReceiver`: re-arms stored alarms and the digest after a reboot, and fires overdue reminders that never fired, skipping ones that already did, so a reboot doesn't re-notify for something the user dismissed. It also receives the exact-alarm grant broadcast and hands it to `ExactAlarmAccessWatcher`.

## Acting from a notification

### Complete

`ReminderActionReceiver` runs Complete through `completeReminderInFile` (`reminders/ReminderComplete.kt`): under the vault write lock it re-reads the file, re-finds the heading by its stored key, and applies the mutation the reminder calls for. A task flips to the first done-type keyword, or advances its repeater when the tracked stamp repeats; a repeating event advances only its own stamp (`OrgMutations.advanceActiveTimestamp` for an active stamp, `OrgMutations.markDone`'s repeater path for SCHEDULED or DEADLINE). The notification, alarm and row are cleared only after a confirmed save, never after a best-effort attempt. Then a sync is requested.

### Reschedule

Reschedule is an errand, not a destination. It starts `ui/reminders/RescheduleActivity`, a second activity with an empty `taskAffinity` (its own task, excluded from recents, transparent window), not a route inside `MainActivity`. The user reached the shade from another app, so confirming a date finishes this activity and drops them straight back there; Bloom's own task is neither launched nor disturbed. The activity shows the planning-dates editor focused on the date the reminder was for.

The write is headless in the same way as Complete: under the write lock, re-read the file, re-find the heading by its composite key, apply `OrgMutations.setPlanningAndActiveTimestamps`, save, and request a sync. It runs on `GroveApplication.appScope`, so finishing the window the moment the user taps Apply can't cancel a write in flight. The reminder row and alarm are left for `ReminderReconciler` to derive again from the re-indexed file.

## Permissions and exact alarms

- **Contextual requests.** Notification permission and exact-alarm access are asked for only when a reminder first needs them: a dismissible `ReminderPermissionBanner` on Notebooks, and Settings › Reminders' `ReminderAccessRows` (at most one row, shown only while access is off and reminders are on: notifications first, then exact timing, since with notifications off nothing is armed). The rows re-read access on every resume rather than inferring it from pending rows.
- **Access changes re-arm alarms.** `AlarmScheduler` chooses exact or inexact only at arm time, so `ExactAlarmAccessWatcher` compares `canScheduleExactAlarms()` with a stored last-known value (device-local, not exported) at app start, on every return to the foreground, and on the grant broadcast. On a change it calls `ReminderReconciler.rearmFuture` (only armed, still-future rows, so it never notifies) and re-arms the digest. That upgrades alarms after a grant, and restores them after a revoke, when Android stops the app and cancels its exact alarms. A missing last-known value (first run after an install or update) counts as a change.
- **One-time prompt.** `ExactAlarmPromptDialog` asks for exact-alarm access once, checked on every resume through `AppViewModel.checkExactAlarmPrompt`. The decision is the pure `ExactAlarmPrompt.shouldShow`, which requires notifications to be on. Either answer sets a device-local flag (not exported), after which Settings › Reminders is the only way back. It never stacks with the What's New dialog: the check reruns when that dialog closes.

## Invariants

- **Reminders are derived from the files.** The `reminders` table and its alarms can always be rebuilt from the index; a notification action writes the file and lets reconciliation catch up.
- **Writes from a notification take the vault write lock,** re-read the file and re-find the heading, like every other vault writer.
- **Bloom never writes an ID just to track a reminder.**
- **A failed or partial sync never cancels reminders.**

## Pitfalls

- **Don't return from a receiver before its work is done.** Hold `goAsync()` until the write or the alarm call finishes.
- **Don't clear a notification before the save is confirmed.** A failed Complete must leave the reminder in place.
- **Exact-alarm access can change at any time,** and a revoke cancels exact alarms. Never assume an alarm armed earlier is still armed; let `ExactAlarmAccessWatcher` re-arm.
- **Flags read at notification time must trigger a reschedule when they change** (`ReminderDiff`), or a stale row keeps firing the old way.

## Related

- [Tasks and events](../concepts/tasks-and-events.md): which headings are tasks and what completing one does.
- [Indexing](indexing.md): the per-file callback reconciliation hangs off.
- [Write lock](../concepts/write-lock.md): the lock notification actions take.

---
covers:
  - app/src/main/java/com/rrajath/grove/dailies/
  - app/src/main/java/com/rrajath/grove/ui/dailies/
reviewed-at: 2f0230e9
---

# Dailies

Daily notes: how a date maps to a file, how the Dailies screen opens a day without waiting for a folder listing, how it switches days instantly, and how a new day's note is seeded.

- [A date maps to a file](#a-date-maps-to-a-file)
- [Opening a day: the fast path](#opening-a-day-the-fast-path)
- [Switching days](#switching-days)
- [A new day](#a-new-day)
- [Editing on the Dailies screen](#editing-on-the-dailies-screen)
- [Invariants](#invariants)
- [Pitfalls](#pitfalls)
- [Related](#related)

## A date maps to a file

`DailiesConfig` (`dailies/DailiesConfig.kt`) says what a day file is called and how a new one starts. Its folder is Settings > Linked Notes > Dailies location, resolved inside the linked notes folder (`LinkedNotesScope.resolve`), or null while that location isn't set. The drawer's Dailies entry only shows once the location is set (`LinkedNotesFeatures.dailies`), so a null location is reached only when a folder change clears it while the screen is open; then the screen shows a prompt to pick one (`DailiesViewModel.locationNotSet`) and no day file is read or written; its file-name pattern (`format-time-string` style, as in org-roam-dailies) and header come from the **first template in the Dailies section** of Settings > Capture Templates: the template's pattern plus `.org`, and the head of its new-file template (file drawer and `#+KEY:` lines, `RoamHead.split`). With no Dailies template the built-in Journal template's `%<%Y-%m-%d>` and `#+title: %date` are used. `DailiesConfig.flow` (on `GroveApplication.dailiesConfig`) combines settings, templates and the linked notes scope, so reordering the Dailies section or changing the folder changes what the screen looks for on the next refresh, and a Dailies capture with that first template writes the same file the screen opens (see [Dailies templates](capture.md#dailies-templates)).

`DailiesRepository` resolves dates against a `DailiesConfig`. It is pure apart from the `FileStore` it is handed, with no ViewModel or Compose dependencies. It answers where a day's note lives (`resolveFileName`), whether it exists, and the sorted list of days that have a note (`existingDates`, from one listing of the dailies folder only, see [Storage](storage.md#filestore)).

When the configured pattern can't be reverse-parsed from a file name, `previousExistingDate` falls back to walking back day by day, bounded to a fixed number of years rather than a setting.

## Opening a day: the fast path

`DailyNoteScreen` never waits for the day index. `DailyNoteLookup` (process-wide, on `GroveApplication`) resolves one day's file name from `DailiesConfig` and opens it with a single `Vault.open`, which answers existence and the parsed document together, without listing the folder. `GroveApp` warms it for today (`DailyNoteLookup.warm`) whenever the drawer starts opening, so by the time the user taps Dailies the note is usually in `DailyNoteLookup.cached`.

Until the index exists, `DailiesViewModel.select` returns a provisional `DailiesNavState` from the lookup (plain one-day neighbours, no date-picker dots) and the parsed note, synchronously. The index then builds in the background and replaces the provisional state with real previous and next skipping (to the nearest day that has a note) and the picker's dots. On large folders, especially on slow SAF providers, this is the difference between a first frame and a spinner (see [SafFileStore](storage.md#saffilestore)).

## Switching days

The Dailies screen switches days in place: one screen instance and one ViewModel, not a navigation per date. Nothing on the switching path touches the disk. The sorted list of existing days is built once per `refresh` (called on every resume), and every `select` derives the new `DailiesNavState` from it synchronously. The documents for the selected day and both neighbours are parsed ahead of time into a small LRU cache, so the next or previous day renders from memory the moment it is selected.

Previous is the nearest earlier day with a note, or the day before when there is none. Next comes from `dailiesForwardTarget` (`ui/dailies/DailiesViewModel.kt`): from today it is always tomorrow, so the user can step past today's note into new days; from a past day it is the nearest later note but never past today, so walking forward through old notes returns to today instead of stepping through empty days; from a future day it is the nearest later note or the next day. `DailiesNavState.nextIsToday` makes the forward pill read "Today" instead of a date. The provisional and unparseable-pattern states have no index, so their Next is a plain one-day step.

Horizontal swipes change the day only when they are deliberate: `isDeliberateSwipe` requires both a minimum share of the screen width and a minimum release velocity, so dragging a text-selection handle across the screen or a short flick never turns the page. A rightward drag reveals the previous day. `DailyDatePickerSheet` jumps to any date, with dots on the days that have a note. Its months sit in a `HorizontalPager` like the Planning dates calendar: a swipe follows the finger, the ‹ / › arrows animate the same slide, and the month label follows the page under the finger.

## A new day

A day without a note shows an empty-day affordance. Starting to type seeds the editor with the `DailiesConfig` header expanded for the **chosen** day, not today (`DailiesViewModel.expandedHeaderFor`, through `DailiesRepository.newDayText`), with a blank line under it and the cursor on the line after that, unless the header has a `%?`. Once the seeded buffer reaches the field, the editor takes focus (`focusSeededDay` in `DailyNoteScreen`) so the keyboard comes up without a second tap. The header uses the capture placeholders (see [Org IDs in templates](capture.md#org-ids-in-templates)), and `newDayText` gives the file exactly one file-level `:ID:` drawer with `RoamFileId.withFileId`, as a Dailies capture does: a header without a drawer gets one, and a header whose drawer already has `:ID: %(id)` keeps that drawer (and its other properties) with the one ID. The ID is allocated vault-unique off the main thread, and a second tap meanwhile doesn't seed the buffer twice. Nothing is written until the first save; a new note that was never saved is deleted on discard rather than left behind empty.

## Editing on the Dailies screen

The screen hosts the regular whole-file `EditorViewModel`, so saving, auto-save, stale-write checks and the attachment `:DIR:` notice behave as on any note (see [Editor and Read mode](editor.md)). Switching days and leaving go through the same guard: with unsaved edits the user is asked first, and otherwise a save still runs, since an auto-save may have written a `:DIR:` edit whose attachments need moving (see [Editing :DIR: moves files](attachments.md#editing-dir-moves-files)). Back from Edit returns to Read, as on a regular note; Back from Read leaves Dailies.

## Invariants

- **Opening a day never waits for a folder listing.** One `Vault.open` answers it; the index only improves navigation afterwards.
- **Switching days never touches the disk.** It is derived from the in-memory index and pre-parsed neighbours.
- **No daily note file appears until the user saves one.**
- **The screen and Dailies capture agree on a day's file:** both resolve it from the first Dailies template's pattern and the Settings folder.
- **A new day file has exactly one file `:ID:`.**

## Pitfalls

- **Don't add a listing to the open path.** On SAF providers a folder listing is the slow part; resolve the one file by name instead.
- **Keep the swipe thresholds two-sided** (distance and velocity), or text selection starts turning pages.
- **Seed a new day's buffer once.** Header expansion is asynchronous (ID allocation), so guard against a second tap and against the user having moved to another day in the meantime.

## Related

- [Storage](storage.md): `Vault.open` and directory listing.
- [Capture](capture.md): the placeholder expander the header template uses, and Dailies capture templates.
- [Editor and Read mode](editor.md): the editor the screen hosts.

---
covers:
  - app/src/main/java/com/rrajath/grove/ui/nav/
reviewed-at: 2f0230e9
---

# Navigation

How screens are addressed and reached: the route table, deep links, how a note is named in a route, how deep links are consumed exactly once, how org links are followed, and why the app survives configuration changes without recreating its activity.

- [Routes](#routes)
  - [Addressing a note: NoteRef](#addressing-a-note-noteref)
  - [Preamble and region editors](#preamble-and-region-editors)
- [Deep links](#deep-links)
  - [Consumed exactly once](#consumed-exactly-once)
- [No taps during a screen transition](#no-taps-during-a-screen-transition)
- [Following org links](#following-org-links)
  - [Building links](#building-links)
- [Configuration changes](#configuration-changes)
- [Invariants](#invariants)
- [Pitfalls](#pitfalls)
- [Related](#related)

## Routes

There is one `NavHost`, built in `ui/GroveApp.kt` inside a `ModalNavigationDrawer`. `ui/nav/Routes.kt` is the route table and the source of truth; [Reference: routes](../reference/routes.md) lists every route, generated from it. Route arguments are percent-encoded with `Routes.encode`, which also encodes `/`, so vault-relative paths travel as single arguments.

### Addressing a note: NoteRef

A note is addressed by a `NoteRef`, encoded as `path/to/file.org@lineIndex`, optionally followed by `#customId`. The file part is the vault-relative path, and `NoteRef.decode` splits on the last `@`, so a ref names any heading in any file. When it carries an id, the heading is found by id first and by line only as a fallback (`OrgDocument.headlineFor`), which keeps favorites and links working after the line moves.

### Preamble and region editors

A file's preamble (everything before its first heading) has no heading to key off, so its regions are addressed separately (see [the preamble](parser.md#the-preamble-properties-preface-and-intro)):

- The **intro**'s Read view rides the normal note route with the sentinel line `INTRO_LINE_INDEX` (`NoteRef.isIntro`, `NoteRef.intro`); its editor replaces that route's edit mode rather than getting a route of its own.
- The **preface** editor has its own route (`Routes.preface`).
- A single metadata **drawer** (the file-level `:PROPERTIES:`, or a heading's `:PROPERTIES:` or `:LOGBOOK:`) is editable on its own through `Routes.drawer`, and a single `#+BEGIN_x … #+END_x` **block** in a note body through `Routes.block`, keyed by the block's line. Both render the same scoped region editor.

## Deep links

`ui/nav/DeepLinks.kt` builds the app's `bloom://` links: notes (`DeepLinks.note`, with an optional Read mode flag), capture and its templates, the Agenda and its calendar view (`DeepLinks.calendar`, with a view, a date and an optional day sheet), a search, and the reminder resolver. Every destination also accepts the pre-rename `grove://` scheme (`DeepLinks.LEGACY_SCHEME`) as a permanent alias, so old pinned shortcuts and automations keep working.

### Consumed exactly once

A `bloom://` link (from a shortcut, a widget or a notification) arrives as `MainActivity`'s launch intent on a cold start, or through `onNewIntent` on a warm one. `MainActivity` passes it to `GroveApp` as Compose state, and the navigation layer hands it to `NavController.handleDeepLink` once, then calls back to clear it: the state is nulled and the activity's intent replaced. The launch intent is only read when there is no saved instance state.

Together this stops a recreation (process death, or a configuration change the manifest doesn't cover) from re-dispatching a link the user already dismissed, such as reopening a cancelled capture sheet. The callback carries the exact intent and is ignored unless that intent is still current, so a new intent racing an in-flight one isn't lost.

Two details follow from the same rule:

- The capture destination is a `ModalBottomSheet` whose dismiss callback pops the back stack. A fast double Back could fire it twice and, on a widget's shallow deep-link back stack, pop past the start destination and leave the `NavHost` blank. The callback is guarded with `NavBackStackEntry.isResumed()`: a popped entry drops below resumed, so the second call does nothing.
- A calendar link is also applied once inside the Agenda destination: `AgendaViewModel.takeCalendarLink` parses the arguments (`CalendarLink.parse`), records that it applied them in its `SavedStateHandle`, and opens the calendar tab, date, view and day sheet. The flag stops a recreation from reopening a sheet the user closed.

## No taps during a screen transition

Every route is declared with `screen()` (`ui/nav/TransitionInputGate.kt`), not `composable()`. It wraps the route in `TransitionInputGate`, which swallows touches while the route's back-stack entry is below resumed, which is while it animates in or out.

Without it, a leaving screen stays touchable for its whole exit, and the Back animation shrinks it toward the center, so its Back arrow and breadcrumb drift under a finger that just tapped there. A quick double tap on Back ran the leaving screen's `popBackStack()` a second time, popped past the start destination, and left the `NavHost` blank.

## Following org links

Tapping a link in Read mode goes through `DocumentViewModel.openOrgLink`. `OrgLinkParser` (`org/OrgLinkTarget.kt`, pure and JVM-tested) classifies the target between `[[` and `]]`:

| Target | Resolves to |
|---|---|
| `id:` | a heading anywhere in the vault, or a file whose leading property drawer has that `:ID:` (its outline) |
| `#custom-id` | a heading anywhere in the vault |
| `file:` or a bare path, with an optional `::*heading` or `::#id` | that file (relative to the linking file's folder), or that heading in it |
| `denote:` | the notebook whose file name carries that Denote identifier, then like `file:` |
| `*Heading`, or a plain `[[Heading]]` | a heading title in the current file only |
| another scheme | handed to the OS |

The ViewModel resolves against the open `OrgDocument` first, then the index (`notes.orgId` and `notes.customId` for headings, `notebooks.orgId` for file-level IDs, all indexed, so cross-file links resolve without opening every file), then `Vault.open` for a cross-file heading. A matched heading opens Read mode; a whole-file target opens the file's outline; a `file:` target whose heading is missing falls back to the file's outline; anything unresolved shows a toast. Denote matching (`denoteIdentifier`, `matchDenoteNotebook` in `vault/Vault.kt`) takes the leading identifier of `ID==SIG--TITLE__KW.org` (or the `@@`-marked one when components are reordered) and prefers the linking file's folder on a duplicate.

### Building links

The editor toolbar's link button builds links (`ui/editor/LinkEditing.kt`, pure and round-tripped through `OrgLinkParser` in tests). With text selected and a URL on the clipboard, a tap inserts `[[url][selection]]`, like Emacs's `org-insert-link` picking a URL out of the kill ring; otherwise it inserts a link scaffold. The clipboard is read only when text is selected (`applyToolbarLink`), because every clipboard read shows Android's paste toast. A long press opens a file and heading picker; when the picked file or heading has an `:ID:` or `:CUSTOM_ID:`, a dialog offers the id link instead of a path or title link, since it survives renames and moves.

## Configuration changes

`MainActivity` declares a full `android:configChanges` set (orientation, screen size, `uiMode`, density, font scale, locale and more), so a rotation, a dark-mode switch or a font-scale change never recreates the activity. Compose re-reads `LocalConfiguration` and `LocalDensity` and lays out again in place, which keeps every screen's in-progress state (an unsaved editor buffer, a half-filled capture, a date edit, scroll positions) alive.

This is safe only because the app is Compose-only with a DataStore-driven theme: nothing reads a `Configuration` field outside Compose or relies on recreation to apply a change. It does not cover process death, which each screen handles on its own (saved state, auto-save, or the share sheet's `SavedStateHandle`).

## Invariants

- **`Routes.kt` is the route table.** Code names routes through it, never as string literals.
- **A deep link is handled once,** however the activity is recreated afterwards.
- **Every route goes through `screen()`,** so no screen takes taps while it animates.
- **The activity is never recreated by a configuration change** the manifest lists.

## Pitfalls

- **Declare new routes with `screen()`, not `composable()`,** or the double-tap-Back blank screen comes back.
- **A sheet destination's dismiss callback must check `isResumed()`** before popping.
- **Don't read `Configuration` outside Compose,** or rely on activity recreation to apply a theme, locale or font change: the activity isn't recreated.
- **Don't read the clipboard on an ordinary tap.** Android 13+ shows a paste toast on every read.
- **Encode paths with `Routes.encode`.** A raw `/` in a vault path splits the route argument.

## Related

- [Reference: routes](../reference/routes.md): every route, generated from `Routes.kt`.
- [Org parser and mutations](parser.md): the preamble regions routes address.
- [Editor and Read mode](editor.md): the screens most routes lead to.

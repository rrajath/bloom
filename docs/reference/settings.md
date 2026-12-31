<!-- GENERATED. Do not edit. Regenerate with /update-tech-docs, or: UPDATE_DOCS_REFERENCE=1 ./gradlew testDebugUnitTest --tests "*DocsReferenceGenerator" --rerun -->

# Settings

Every searchable setting (`SettingSpecs.all`), grouped by settings page, sorted by id.

## Look and Feel

| Id | Label | Kind | Description |
|---|---|---|---|
| `appearance.dateLanguage` | Date language | choice | Language for dates shown in the app, such as Agenda headers, calendars, and read mode. |
| `appearance.syncIcon` | Sync App Icon with Theme | toggle |  |
| `appearance.textSize` | Text size | choice, inline | Applies across the whole app. Read and edit mode scale on top of this. |
| `appearance.theme` | Theme | choice |  |

## Notebooks

| Id | Label | Kind | Description |
|---|---|---|---|
| `notebooks.displayName` | Notebook display name | choice, inline |  |
| `notebooks.dockLeft` | Left button | choice | Choose the buttons on either side of Capture at the bottom of Notebooks |
| `notebooks.dockRight` | Right button | choice | Choose the buttons on either side of Capture at the bottom of Notebooks |
| `notebooks.fileIcons` | Show file icons in notebooks | toggle, inline | Display the icon tile on each row of the notebooks list |
| `notebooks.flatten` | Flatten folders | toggle, inline | Hide folders and list every note as one flat list, each showing its folder path |
| `notebooks.ignoreList` | Ignore list | other | Matching files and folders are left out of Notebooks, search and Agenda. One pattern per line, as in .gitignore. |
| `notebooks.order` | Order | choice, inline |  |
| `notebooks.sort` | Notebooks sort order | choice, inline | Pinned notebooks and folders are excluded from sorting; they keep their pinned order |

## Capture Templates

| Id | Label | Kind | Description |
|---|---|---|---|
| `templates.notification` | Capture from notification | toggle |  |

## Sync

| Id | Label | Kind | Description |
|---|---|---|---|
| `sync.auto` | Auto-sync | choice |  |
| `sync.disconnect` | Disconnect | other | Remove the notes and the login from this device |
| `sync.folder` | Folder | other |  |
| `sync.interval` | Interval | choice |  |
| `sync.log` | View sync log | other |  |
| `sync.status` | Sync status | other |  |
| `sync.webdav` | WebDAV | other | Nextcloud, Seafile, rclone and other WebDAV servers |

## Notes

| Id | Label | Kind | Description |
|---|---|---|---|
| `notes.addCreated` | Add CREATED timestamp | toggle, inline | Adds a CREATED property with the current timestamp when creating new notes |
| `notes.addId` | Add ID to new notes | toggle, inline | Adds an ID property while creating new notes |
| `notes.archiveLocation` | Archive location | other | Fallback when a task has no ARCHIVE property/keyword of its own |
| `notes.autoArchive` | Auto-archive done items? | toggle, inline | Refiles a task the moment it's marked done, to its ARCHIVE property/keyword if it has one, otherwise the location below. Subtasks counted by a parent's [/] or [%] cookie stay put |
| `notes.autoSave` | Auto-save notes | toggle, inline | Saves an open editor 5 seconds after you stop typing. Off means a note is written only when you tap the save icon, so read mode shows your unsaved edits until then |
| `notes.capitalize` | Auto-capitalize headings | toggle, inline | Capitalizes the first letter typed into a heading. Off leaves capitalization to your keyboard |
| `notes.dateLanguage` | Timestamp date language | choice | Language for day and month names written into .org files, such as SCHEDULED, DEADLINE, and active timestamps. |
| `notes.defaultMode` | Default note mode | choice, inline |  |
| `notes.defaultPriority` | Default priority | choice, inline | Search's p. counts headings with no priority as this one |
| `notes.fontSize` | Font size | choice | Read and edit mode scale independently. The rest of the app is unaffected. |
| `notes.highlightLine` | Highlight current line | toggle, inline | Shades the whole line you're typing on, including where it wraps, so you can tell a long wrapped line from separate lines |
| `notes.lineNumbers` | Show line numbers | toggle, inline | Shows each line's number in the file beside the editor. Tap a number to select its line, or drag across numbers to select several |
| `notes.newNoteCursor` | New note cursor | choice, inline | Where the cursor lands in a note you just created |
| `notes.showDrawers` | Show property drawers | toggle, inline | Display :PROPERTIES: drawers in org files |
| `notes.showPreface` | Show preface | toggle, inline | Display file-level #+ keywords in org files |
| `notes.todoKeywords` | TODO keywords | other | Keywords after \| are done-type |

## Agenda

| Id | Label | Kind | Description |
|---|---|---|---|
| `agenda.calendarShowDone` | Show done tasks on their planned dates | toggle | Done tasks appear on the Calendar where they were scheduled or due, struck through. |
| `agenda.calendarWeekColumns` | Week view columns | choice | How many days the Calendar's Week view fits on screen. Wide screens always show all 7. |
| `agenda.deadlineWarning` | Deadline warning | other | Days before a deadline that it shows under Due soon on Today. A warning on the deadline itself, like -3d, wins. 0 turns this off. |
| `agenda.swipeLeft` | Swipe left | choice |  |
| `agenda.swipeRight` | Swipe right | choice |  |
| `agenda.weekStart` | Start of week | choice | The first column of every calendar. System default follows your device's region. |

## Clocking

| Id | Label | Kind | Description |
|---|---|---|---|
| `clocking.cardPlacement` | Show running clock | choice, inline | A card with the running clock, on Notebooks, in the sidebar, or both |
| `clocking.discardZero` | Discard 0:00 clocks | toggle, inline | A clock stopped in the same minute it started is deleted instead of logged |
| `clocking.inState` | State while clocked in | choice | A heading switches to this state when you clock in on it |
| `clocking.liveUpdates` | Live Updates | other, API 36+ | Shows the running clock as a timer in the status bar |
| `clocking.notification` | Clock notification | toggle, inline | Shows the running clock, with Clock out and Cancel, in the notification shade |
| `clocking.outState` | State after clocking out | choice | A heading switches to this state when you clock out of it |
| `clocking.outWhenDone` | Clock out when marked done | toggle, inline | Marking a heading done stops a clock running on it |

## Widget

| Id | Label | Kind | Description |
|---|---|---|---|
| `widget.daysAhead` | Days ahead | other | How far into the future the widget shows |
| `widget.fontSize` | Font size | choice, inline |  |
| `widget.quickAddTarget` | Quick add target | other | Where the widget's + saves tasks. Follows the share target until you pick one |
| `widget.showFileName` | Filename | toggle, inline | Nested folders are contracted to initials, e.g. W/P/notes.org |
| `widget.showPriority` | Priority | toggle, inline | The A/B/C priority badge on each item |
| `widget.showTags` | Tags | toggle, inline | Own and inherited tags on each item |
| `widget.transparency` | Transparency | other | Home-screen Agenda widget background |

## Reminders

| Id | Label | Kind | Description |
|---|---|---|---|
| `reminders.enable` | Enable reminders | toggle | Notify at SCHEDULED and DEADLINE times, and at any active timestamp like <2026-10-30 Thu 09:00> |
| `reminders.leadTime` | Notify me | choice | When a task with a specific time is due |
| `reminders.morningBrief` | Morning Brief | toggle | Organize your day |
| `reminders.sendAt` | Send reminder at | other | Time of day for the Morning Brief and any timeless SCHEDULED, DEADLINE, or active stamp |
| `reminders.untimed` | Notify for tasks without a time | toggle | A separate notification for each SCHEDULED, DEADLINE, or active timestamp on a day with no time of day |

## Linked Notes

| Id | Label | Kind | Description |
|---|---|---|---|
| `linkedNotes.backlinks` | Show backlinks | toggle, inline | Show the Backlinks bar on roam files (file-level ID) in the Outline and the whole-file Read and Edit views. |
| `linkedNotes.dailiesLocation` | Dailies location | other | The folder inside the linked notes folder where daily notes are created. |
| `linkedNotes.folder` | Linked notes folder | other | Only notes in this folder get backlinks and suggestions. Matches org-roam-directory in Emacs. |
| `linkedNotes.suggestions` | Show suggestions while typing | toggle, inline | Suggest matching files or headings to link to as you type in Edit mode. |
| `linkedNotes.wholeFile` | Open roam files directly in read mode | toggle, inline | Open org-roam files (file-level :ID:) of up to 1000 lines as one note instead of an outline. |

## Attachments

| Id | Label | Kind | Description |
|---|---|---|---|
| `attachments.folder` | Attachment folder | other | Matches org-attach-id-dir in Emacs. |
| `attachments.imageWidth` | Default image width | choice, inline | #+ATTR_ORG: :width overrides this per image. |
| `attachments.photoSize` | Photo size | choice, inline | Camera and Photos only. Files are copied as-is. |
| `attachments.tag` | Attachment tag | other | No tag is added to headings you attach files to. Matches org-attach-auto-tag in Emacs. |

## Sharing

| Id | Label | Kind | Description |
|---|---|---|---|
| `sharing.fetchTitles` | Fetch link titles | toggle, inline | Looks up a shared link's page title online. Off makes no network request; the link uses any title the sharing app sent, or the URL |
| `sharing.placement` | Add shared items at | choice, inline |  |
| `sharing.target` | Shared content target | other | The file or heading that receives links and text shared into Bloom Debug |

## Backup

| Id | Label | Kind | Description |
|---|---|---|---|
| `backup.auto` | Back up automatically | toggle | Keeps a JSON copy up to date whenever settings, templates, favorites or saved searches change. |
| `backup.file` | Export or import settings | other | Import or export your preferences, capture templates, favorites and saved searches as a JSON file. The sync folder isn't included; it stays on this device. |
| `backup.folder` | Backup folder | other |  |
| `backup.restore` | Restore from automatic backup | other |  |

## Report a bug

| Id | Label | Kind | Description |
|---|---|---|---|
| `page.bugReport` | Report a bug | page | Send an email or create an issue on GitHub |

## Tips & Tricks

| Id | Label | Kind | Description |
|---|---|---|---|
| `page.tips` | Tips & Tricks | page | Shortcuts and gestures hiding in the app |

## What's New

| Id | Label | Kind | Description |
|---|---|---|---|
| `page.whatsNew` | What's New | page | Changes in this and earlier releases |

## About

| Id | Label | Kind | Description |
|---|---|---|---|
| `about.privacyPolicy` | Privacy policy | other |  |

## Developer tools

| Id | Label | Kind | Description |
|---|---|---|---|
| `page.developer` | Developer tools | page | Reset New badges and other debug actions |

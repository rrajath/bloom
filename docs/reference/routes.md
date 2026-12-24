<!-- GENERATED. Do not edit. Regenerate with /update-tech-docs, or: UPDATE_DOCS_REFERENCE=1 ./gradlew testDebugUnitTest --tests "*DocsReferenceGenerator" --rerun -->

# Routes

Every route pattern in `ui/nav/Routes.kt`, by name. Build routes with the `Routes` helpers, not by hand.

| Name | Pattern |
|---|---|
| `AGENDA` | `agenda` |
| `AGENDA_CALENDAR` | `agenda/calendar?view={view}&date={date}&sheet={sheet}` |
| `ATTACHMENT_VIEWER` | `attachment/view?path={path}&title={title}` |
| `BLOCK` | `block/{fileName}?line={line}` |
| `CAPTURE` | `capture` |
| `CAPTURE_TEMPLATE` | `capture/{templateId}` |
| `CONFLICT` | `conflict/{notebookId}` |
| `DAILIES` | `dailies?date={date}` |
| `DRAWER` | `drawer/{fileName}?kind={kind}&noteId={noteId}` |
| `FILE` | `file/{fileName}?mode={mode}` |
| `NEW_TEMPLATE_ID` | `new` |
| `NOTE` | `note/{noteId}?mode={mode}&isNew={isNew}&clockIn={clockIn}&revealLine={revealLine}` |
| `NOTEBOOKS` | `notebooks` |
| `ONBOARDING` | `onboarding` |
| `OUTLINE` | `outline/{notebookId}?narrowTo={narrowTo}&auto={auto}&reveal={reveal}` |
| `PREFACE` | `preface/{fileName}` |
| `REMINDER` | `reminder/{fileName}?headingPath={headingPath}&level={level}&clockIn={clockIn}` |
| `SEARCH` | `search?q={q}&notebook={notebook}` |
| `SERVER_SIGN_IN` | `server/sign-in` |
| `SERVER_SKIPPED_FILES` | `server/skipped-files` |
| `SETTINGS` | `settings` |
| `SETTINGS_AGENDA` | `settings/agenda` |
| `SETTINGS_APPEARANCE` | `settings/appearance` |
| `SETTINGS_ATTACHMENTS` | `settings/attachments` |
| `SETTINGS_BACKUP` | `settings/backup` |
| `SETTINGS_BUG_REPORT` | `settings/bug` |
| `SETTINGS_CAPTURE_TEMPLATES` | `settings/templates` |
| `SETTINGS_CLOCKING` | `settings/clocking` |
| `SETTINGS_DEVELOPER` | `settings/developer` |
| `SETTINGS_LINKED_NOTES` | `settings/linked-notes` |
| `SETTINGS_MOVE_OFF` | `settings/move-off` |
| `SETTINGS_NOTEBOOKS` | `settings/notebooks` |
| `SETTINGS_NOTES` | `settings/notes` |
| `SETTINGS_REMINDERS` | `settings/reminders` |
| `SETTINGS_SHARING` | `settings/sharing` |
| `SETTINGS_SYNC` | `settings/sync` |
| `SETTINGS_TIPS` | `settings/tips` |
| `SETTINGS_WEBDAV` | `settings/webdav` |
| `SETTINGS_WHATS_NEW` | `settings/whatsnew` |
| `SETTINGS_WIDGET` | `settings/widget` |
| `SYNC_LOG` | `settings/synclog` |
| `TEMPLATE_EDIT` | `template/{templateId}?kind={kind}` |

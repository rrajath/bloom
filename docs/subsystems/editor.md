---
covers:
  - app/src/main/java/com/rrajath/grove/ui/editor/
  - app/src/main/java/com/rrajath/grove/ui/screens/ReadNoteScreen.kt
  - app/src/main/java/com/rrajath/grove/ui/components/OrgInlineText.kt
  - app/src/main/java/com/rrajath/grove/ui/components/OrgTableView.kt
  - app/src/main/java/com/rrajath/grove/org/OrgTable.kt
reviewed-at: 2f0230e9
---

# Editor and Read mode

How a note is shown and edited: the Edit mode text field with org syntax highlighting, and the Read mode renderer that draws the org structure as Compose UI.

- [Edit mode](#edit-mode)
- [Read mode](#read-mode)
- [Org tables](#org-tables)
- [Related](#related)

## Edit mode

Edit mode is a `BasicTextField` styled by `OrgSyntaxHighlight`, an `OutputTransformation` that tokenizes org lines and applies a `SpanStyle` per syntax token. It only adds spans and never changes the text, so every offset in the buffer maps one-to-one onto the presented text and cursor math needs no translation.

## Read mode

Read mode doesn't use a `WebView`. A custom renderer maps the org structure to `AnnotatedString`s and ordinary composables (`Text`, `Column` and so on): `ui/screens/ReadNoteScreen.kt` splits a note body into blocks with `BlockParser`, and `ui/components/OrgInlineText.kt` styles inline markup tokenized by `InlineTokenizer`.

## Org tables

In Read mode an org table renders as a grid: `OrgTableView` draws the model that `parseOrgTable` builds from the table's lines.

- The header row (every row above the first `|---|` rule) is bold and pinned.
- The whole grid shares one horizontal scroll, so the header tracks its columns when a wide table pans sideways.
- The body has a capped height and scrolls vertically beneath the pinned header.
- Cells are plain text: cell-level inline markup and column alignment aren't implemented, and every column is start-aligned.

Edit mode still shows the raw `| a | b |` text.

## Related

- The "Editor" and "Read mode" entries under [UI in the architecture overview](../architecture.md#ui-ui) cover region editors, the whole-file view, auto-save and the pending buffer.

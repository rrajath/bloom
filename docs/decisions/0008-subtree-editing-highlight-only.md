# 8. Subtree editing with highlight-only styling

- [Status](#status)
- [Context](#context)
- [Decision](#decision)
- [Consequences](#consequences)

## Status

Accepted.

## Context

Editing a whole file in one text field makes a bad edit expensive and makes highlighting cost grow with the file. A styling layer that changes the presented text needs an offset mapping, which is a common source of cursor bugs. Syncthing can also rewrite a file while it is open, so a save can't assume the file is unchanged.

## Decision

The note editor edits one note's subtree in a `BasicTextField`. Syntax highlighting only adds spans and never changes the text (today `OrgSyntaxHighlight`, an `OutputTransformation`), so buffer offsets and presented offsets are identical. Saving splices the subtree back into the file, guarded by a revision check: when the file changed on disk, a banner offers Overwrite or Reload.

Read mode is a native renderer built on `AnnotatedString` and composables, not a `WebView`, so theming and typography stay native.

## Consequences

- The blast radius of an edit is one subtree, and the styling layer can't corrupt content.
- Edits from another device aren't silently overwritten.
- Later changes: the same editor also edits one region (preface or drawer) or, under a line-count limit, a whole file; and Read mode renders org tables as a grid instead of plain monospace text (see [Editor](../subsystems/editor.md)).

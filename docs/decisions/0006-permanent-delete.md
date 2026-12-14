# 6. Permanent delete, no trash rename

- [Status](#status)
- [Context](#context)
- [Decision](#decision)
- [Consequences](#consequences)

## Status

Accepted. Supersedes the earlier `.org.trash` rename scheme.

## Context

Deleting a notebook used to rename `name.org` to `name.org.trash`, to keep the bytes in the synced folder. Those files piled up, and Bloom itself didn't recognize them. They also kept the folder on disk: after deleting folder `foo`, another folder couldn't be renamed to `foo` because `foo/x.org.trash` was still there. SAF has no OS-level trash to move files into.

## Decision

Deleting a notebook or folder removes the files outright and then prunes any directory left empty (`FileStore.pruneEmptyDirs`). A confirmation dialog guards both the notebook and the folder delete.

## Consequences

- Pruning emptied directories fixes the folder-rename bug.
- Recovery is left to the sync setup: for example, Syncthing's file versioning keeps prior copies on the other device.
- An in-app or in-vault trash was judged not worth its complexity.

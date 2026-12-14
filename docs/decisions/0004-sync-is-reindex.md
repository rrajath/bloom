# 4. Sync is a re-index; Syncthing moves the bytes

- [Status](#status)
- [Context](#context)
- [Decision](#decision)
- [Consequences](#consequences)

## Status

Accepted.

## Context

Moving files between devices is a large problem on its own (accounts, quotas, transport, merge). Syncthing with a local folder is peer to peer, needs no account or quota, and many org users already run it.

## Decision

Bloom does not implement file transport. The only implemented backend is the local directory (SAF), which pairs with Syncthing or any other tool that replicates the folder. "Sync" in the app means detecting changed files by revision (`"mtime:size"` from the directory listing) and re-indexing them. `SyncEngine` talks only to the `FileStore` and `NoteIndex` interfaces, so a transport backend would be additive.

## Consequences

- The revision check is free with the listing. Its failure mode, an external edit that keeps both the modification time and the size, is very rare for text files.
- There is no `FileObserver`: outside changes are found only by listing the vault in a sync pass (see [Sync](../subsystems/sync.md)).
- WebDAV and Dropbox backends remain unbuilt ideas.
- Later change: the engine's state machine was simplified. The Merging and Pushing states that were reserved for remote backends no longer exist.

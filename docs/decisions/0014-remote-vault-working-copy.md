# 14. Remote vaults sync into a working copy; the server holds the source of truth

- [Status](#status)
- [Context](#context)
- [Decision](#decision)
- [Consequences](#consequences)

## Status

Accepted. Being built, and switched off in release builds (`BuildConfig.REMOTE_VAULTS`). Changes a consequence of [ADR 0004](0004-sync-is-reindex.md) and extends [ADR 0001](0001-files-first-database-never.md).

## Context

Some users keep their notes on a server (Nextcloud, Seafile, rclone and others that speak WebDAV) and can't or won't run Syncthing. Everything in Bloom that reads or writes notes (editor, agenda, widgets, capture, reminders) works on a local `FileStore`, often with no network and no screen.

Two alternatives were considered:

- **A `FileStore` that talks to the server.** Every read would need the network, every widget redraw could fail, and offline editing would need a cache with the same reconciling problem inside it.
- **Leave it to other apps**, such as a provider's own app exposing the folder through Android's file picker. Their document providers list stale folders, lack delete, rename or move, and create phantom files.

## Decision

A remote vault is synced into a working copy: a real folder in app-private storage, opened with the same `JvmFileStore` as any other folder. A reconciler brings the working copy and the server folder in step around the normal re-index, so the sync engine and every other part of the app stay unchanged.

- For a remote vault, the server's files are the source of truth. The working copy is the device's replica of them, plus edits not uploaded yet. The Room index is still only a rebuildable cache.
- A provider is only a `RemoteBackend` that lists and moves bytes. Every rule about conflicts, deletes and safety lives once, in the reconciler.
- The app may talk plain HTTP to a private network only. The client enforces this, because Android's network security config can't name servers the user types in.
- A local-folder vault is unaffected: its folder stays the source of truth, and Syncthing or another tool moves the bytes.

## Consequences

- Reading and editing work offline. The cost is a second copy of the vault on the device.
- Edits not uploaded yet exist only in the working copy. It is app-private, so uninstalling the app or clearing its data loses them, and leaving a remote vault must account for them first.
- The working copy, the sync state and the login are left out of Android backups and device transfers. A new phone signs in again and downloads the vault.
- What sync remembers about a folder is only true for that server folder. Connecting to another address or user clears the working copy too, after asking, and downloads what is there. Nothing from the old server is uploaded to the new one.
- Switching between a local folder and a server never moves notes. Each is a vault of its own, and the user can export what hasn't been uploaded. Merging the two was built first and dropped: people who pick another source expect to see what it holds.
- Turning remote vaults off in a build pauses sync. The working copy still opens and can be edited, and a banner offers to switch to a local folder.
- Bloom now has a network client that carries a password. How it is protected is described in [Sync](../subsystems/sync.md#the-webdav-client).

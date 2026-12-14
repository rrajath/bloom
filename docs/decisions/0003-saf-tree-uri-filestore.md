# 3. SAF tree URI behind a FileStore interface

- [Status](#status)
- [Context](#context)
- [Decision](#decision)
- [Consequences](#consequences)

## Status

Accepted. The flat-vault corollary was later dropped: nested folders are supported.

## Context

Scoped storage makes raw file paths a dead end on modern Android. The user also needs to pick a folder that any document provider can expose, not only local storage.

## Decision

The vault is accessed through the Storage Access Framework (an `ACTION_OPEN_DOCUMENT_TREE` grant with a persisted permission), behind the `FileStore` interface. `SafFileStore` implements it on device; `JvmFileStore` implements it over `java.io` for tests.

The first version also treated the vault as flat (no subfolders), to keep listing to a single query and avoid cross-folder identity questions.

## Consequences

- SAF's quirks stay inside `SafFileStore`: providers that mangle names on create, an open mode that doesn't truncate everywhere, and rename or delete calls that throw instead of returning null. The rest of the app sees an ordinary file system.
- The core stays testable on the JVM, and `FileStore` is the seam where a remote backend would plug in.
- Later change: the vault now supports nested folders, with walks per folder and path-to-document-id caches (see [Storage](../subsystems/storage.md)).

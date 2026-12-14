# 12. Pure-Kotlin core, Android at the edges

- [Status](#status)
- [Context](#context)
- [Decision](#decision)
- [Consequences](#consequences)

## Status

Accepted.

## Context

Fast JVM tests need logic that doesn't depend on the Android framework. Org parsing, capture insertion, query matching, the sync pass and text editing are all logic over strings and interfaces.

## Decision

The core logic has no Android imports: the parser (`org/`), the capture logic (`PlaceholderExpander`, `CaptureInserter`), query parsing and matching (`QueryParser`, `QueryMatcher`), `SyncEngine` and the editing helpers (`LineEditing`). Android-specific behavior (SAF, WorkManager, notifications, Compose) lives at the edges.

## Consequences

- The JVM suite tests the core directly. For example, list continuation and heading demotion are tested as plain text-and-cursor functions, free of Compose types.
- The packages aren't pure as a whole: `capture/` and `search/` also hold Android-facing classes (the share activity, DataStore repositories). The rule applies to the logic, not to the package.
- The rule doesn't cover platform differences: Android's ICU regex engine is stricter than the JVM's, so a regex can pass every JVM test and still crash on device. Escape `}` and `]` in regex literals (see `PlaceholderExpander`).

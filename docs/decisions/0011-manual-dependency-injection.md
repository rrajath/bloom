# 11. Manual dependency injection in GroveApplication

- [Status](#status)
- [Context](#context)
- [Decision](#decision)
- [Consequences](#consequences)

## Status

Accepted.

## Context

The app's object graph is a small set of app-scoped singletons with simple lifetimes. A DI framework (Hilt, Koin) would add build complexity and indirection without paying for itself at that size.

## Decision

There is no DI framework. `GroveApplication` is the composition root: it lazily builds the singletons and wires them together with flows. For example, a vault folder change produces a new `FileStore`, which re-attaches the sync engine, and a todo keyword change wipes and rebuilds the index.

## Consequences

- "A setting change takes effect live" is ordinary, readable code.
- ViewModels take their collaborators as constructor parameters, built by a `Factory` from `GroveApplication`, so tests construct them directly with fakes (see [App shell](../subsystems/app-shell.md)).

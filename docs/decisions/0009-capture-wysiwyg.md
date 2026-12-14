# 9. Capture shows what will land in the file

- [Status](#status)
- [Context](#context)
- [Decision](#decision)
- [Consequences](#consequences)

## Status

Accepted. The date-only stamp rule changed later (see Consequences).

## Context

Plain org-capture semantics made the capture editor show something different from what landed in the file: a template could stamp a time into a date-only date tree, and the entry was typed without the heading stars it would get on insert. Separately, a template that files under a heading must find that heading again after the user renames it.

## Decision

- The capture editor prefixes the entry with the heading stars it will get on insert: deeper inside a date tree, one star at the top or bottom of a file. Under-heading targets get no prefill, because the depth depends on a heading not known until insert. `CaptureInserter` re-levels the first line on save anyway, so the shown stars can never produce a wrong file.
- Under-heading targets are found by ID first (`:ID:`, then `:CUSTOM_ID:`), and IDs are the recommended target, because titles get renamed and IDs survive.
- Date-granularity date trees stamped `%U` and `%u` date-only, so the target, not the template text, decided whether a time appeared.

## Consequences

- The capture editor is honest about the result without being able to break it.
- Later change: the date-only rule moved into the template text. A template saved with the old date-only date tree is migrated to the unified date tree with its `%T` and `%U` rewritten to `%t` and `%u` (`PlaceholderExpander.dateOnlyStamps`), so old templates produce identical captures (see [Capture](../subsystems/capture.md)).

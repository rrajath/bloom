# 10. A note is a top-level headline

- [Status](#status)
- [Context](#context)
- [Decision](#decision)
- [Consequences](#consequences)

## Status

Accepted. Extended later to include a file's intro.

## Context

Counting every headline as a note made a journal with three entries and deep date trees claim hundreds of notes. Org users think of subheadings as structure inside a note, not as more notes.

## Decision

A note is a top-level headline together with its subtree. Notebook note counts count level-1 headlines only. The change needed a database version bump so cached counts rebuilt.

## Consequences

- Counts and lists match how users think about their files.
- Later change: a file's intro (content before the first heading) is also a note, so a notebook's count is its level-1 headlines plus one when it has an intro (see [Terminology](../concepts/terminology.md)).

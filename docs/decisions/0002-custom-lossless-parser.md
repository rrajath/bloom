# 2. A custom lossless org parser

- [Status](#status)
- [Context](#context)
- [Decision](#decision)
- [Consequences](#consequences)

## Status

Accepted.

## Context

The original plan was to evaluate existing org-mode parsers first. Round-trip fidelity is essential for a file-first app: users diff these files, and Syncthing and git show every byte that changes. Most parser libraries normalize on write (whitespace, drawer formatting, tag alignment), which would show up as noise in every diff.

## Decision

Bloom uses its own hand-written parser in `org/`, and no external org-mode library. It is built around a slice model: `OrgDocument` keeps the verbatim text plus a flat list of headline views indexing into it, and `serialize()` returns the original text. Edits are line splices into that text (`OrgMutations`).

## Consequences

- Losslessness is structural rather than audited: untouched lines can't change, because they are never re-rendered.
- The flat headline list, with the tree computed from it, can't fall out of sync with the text.
- The parser covers the subset of org that Bloom needs (headlines, planning, drawers, timestamps, inline markup, lists, tables). Constructs it doesn't recognize pass through untouched, which the lossless model makes safe.
- Parser changes need golden cases and a mutation-testing run (see [Parser](../subsystems/parser.md)).

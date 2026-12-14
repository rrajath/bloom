# 5. Conflict picker, no automatic merge

- [Status](#status)
- [Context](#context)
- [Decision](#decision)
- [Consequences](#consequences)

## Status

Accepted. The "keep both" mechanics changed later (see Consequences).

## Context

When two devices edit the same file, Syncthing keeps one version in place and writes the other as a `.sync-conflict-*` copy. A wrong automatic merge would silently lose or duplicate the user's words, which is worse than asking them to choose.

## Decision

Bloom marks the notebook as conflicted and offers a picker: keep the current file, keep the conflict copy, or keep both. It does no structural merge.

## Consequences

- "Keep both" is the safety valve: nothing is destroyed.
- A conflict copy whose notebook was deleted is reported separately, with restore or discard.
- Later change: "keep both" first demoted the copy under a `* CONFLICT` heading. It now line-diffs the two texts and, wherever they diverge, keeps the current lines followed by the copy's lines, in place (`ConflictResolver.keepBoth`; see [Sync](../subsystems/sync.md#conflicts)). It is still not a merge: no line is dropped.

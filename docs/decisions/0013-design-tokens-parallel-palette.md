# 13. Design tokens as a parallel palette

- [Status](#status)
- [Context](#context)
- [Decision](#decision)
- [Consequences](#consequences)

## Status

Accepted.

## Context

The design language (earth tones, org syntax colors, soft chip backgrounds, the heading-star color cycle) needs many more named color roles than Material 3's color scheme defines. Putting them into Material's slots would scramble what each slot means.

## Decision

The full palette lives in an immutable `GroveColors` per theme, exposed to composables as `MaterialTheme.grove`, alongside Material's color scheme rather than inside it.

## Consequences

- Every usage site names its role (for example `synTag` or `amberSoft`), so a usage reads as what it is for.
- Adding a role means adding it to every theme's `GroveColors`.

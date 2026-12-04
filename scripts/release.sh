#!/usr/bin/env bash
# Cuts a release locally so the tagged commit is exactly what CI builds.
#
#   scripts/release.sh 1.8.2
#   scripts/release.sh 1.8.2 --skip-device-smoke
#
# Runs the unit tests, requires a baseline profile regenerated since the
# previous tag, and runs the release smoke gate (scripts/release-smoke.sh: the
# Maestro `smoke` flows on a minified build, on an emulator). It exits without
# changing anything if any check fails. --skip-device-smoke skips only the
# smoke gate, with a warning; use it when no emulator is available. Then
# bumps `versionName` and `versionCode` in gradle.properties, archives `## [Unreleased]` in
# CHANGELOG.md as `## [1.8.2] - <UTC date>`, commits both as "Release v1.8.2",
# tags that commit v1.8.2, and moves `main` to it. Nothing is pushed: the
# script prints the push commands at the end.
#
# Why this is local and not in CI: CHANGELOG.md is bundled into the APK (What's
# New), so any edit CI made on the runner before building would be missing from
# the tagged source. F-Droid rebuilds from the tag and compares against the
# published APK, and that mismatch fails its reproducible-build check.
set -euo pipefail

die() { echo "error: $*" >&2; exit 1; }

USAGE="usage: scripts/release.sh <MAJOR.MINOR.PATCH> [--skip-device-smoke]"
VERSION=""
SKIP_SMOKE=false
for arg in "$@"; do
  case "$arg" in
    --skip-device-smoke) SKIP_SMOKE=true ;;
    -*) die "unknown option '$arg'; $USAGE" ;;
    *) [ -z "$VERSION" ] || die "$USAGE"; VERSION="$arg" ;;
  esac
done
[ -n "$VERSION" ] || die "$USAGE"
TAG="v$VERSION"

cd "$(git rev-parse --show-toplevel)"

# Same rules app/build.gradle.kts enforces when deriving versionCode.
[[ "$VERSION" =~ ^([0-9]+)\.([0-9]+)\.([0-9]+)$ ]] || die "'$VERSION' is not MAJOR.MINOR.PATCH"
MAJOR=$((10#${BASH_REMATCH[1]})); MINOR=$((10#${BASH_REMATCH[2]})); PATCH=$((10#${BASH_REMATCH[3]}))
[ "$MINOR" -le 99 ] && [ "$PATCH" -le 99 ] || die "minor and patch must each be 0-99"
NEW_CODE=$((MAJOR * 10000 + MINOR * 100 + PATCH))

CURRENT="$(sed -n 's/^versionName=//p' gradle.properties)"
CURRENT_CODE="$(sed -n 's/^versionCode=//p' gradle.properties)"
[[ "$CURRENT_CODE" =~ ^[0-9]+$ ]] || die "can't parse current versionCode '$CURRENT_CODE' in gradle.properties"
[ "$NEW_CODE" -gt "$CURRENT_CODE" ] || die "$VERSION ($NEW_CODE) is not newer than current $CURRENT ($CURRENT_CODE)"

git rev-parse -q --verify "refs/tags/$TAG" >/dev/null && die "tag $TAG already exists"
grep -qxF "## [Unreleased]" CHANGELOG.md || die "CHANGELOG.md has no '## [Unreleased]' heading"

NOTES="$(awk '
  /^## \[Unreleased\]$/ { found=1; next }
  found && /^## \[/ { exit }
  found { print }
' CHANGELOG.md | awk 'NF{p=1} p')"
[ -n "$NOTES" ] || die "nothing under '## [Unreleased]' in CHANGELOG.md"

USE_JJ=false
if [ -d .jj ] && command -v jj >/dev/null; then USE_JJ=true; fi

if $USE_JJ; then
  [ -z "$(jj diff --summary)" ] || die "working copy has changes; commit them or start a fresh change (jj new) first"
else
  [ -z "$(git status --porcelain --untracked-files=no)" ] || die "working tree has uncommitted changes"
fi

# Unit tests (JVM + Robolectric) must pass before anything is versioned or tagged.
# Gradle needs a JDK; fall back to Android Studio's bundled JBR when none is set.
if [ -z "${JAVA_HOME:-}" ] && [ -d "/Applications/Android Studio.app/Contents/jbr/Contents/Home" ]; then
  export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
fi
echo "Running unit tests, slow ones included (./gradlew test -Pgrove.slowTests=true)..."
./gradlew test -Pgrove.slowTests=true || die "unit tests failed; fix them before releasing"

# The baseline profile is a checked-in source file (so F-Droid's rebuild matches);
# it only stays useful if it's regenerated as the code changes, so every release
# must include a freshly generated one.
PROFILE_DIR=app/src/release/generated/baselineProfiles
REGEN_HINT="run ./gradlew :app:generateBaselineProfile and commit the result"
[ -n "$(ls "$PROFILE_DIR"/*.txt 2>/dev/null)" ] || die "no baseline profile in $PROFILE_DIR; $REGEN_HINT"
PREV_TAG="$(git describe --tags --abbrev=0 2>/dev/null || true)"
if [ -n "$PREV_TAG" ] && [ -z "$(git log --oneline "$PREV_TAG"..HEAD -- "$PROFILE_DIR")" ]; then
  die "baseline profile unchanged since $PREV_TAG; $REGEN_HINT"
fi

# Release smoke gate: Maestro flows on the minified build catch what the unit
# tests can't (R8 stripping, device-only behavior).
if $SKIP_SMOKE; then
  cat >&2 <<'WARN'

################################################################################
#  WARNING: --skip-device-smoke: the release smoke gate DID NOT RUN.           #
#  Nothing has exercised the minified build. R8/ProGuard breakage will ship.   #
#  Run scripts/release-smoke.sh against an emulator before pushing the tag.    #
################################################################################

WARN
else
  scripts/release-smoke.sh || die "release smoke gate failed; fix it, or rerun with --skip-device-smoke to bypass (not recommended)"
fi

sed -i.bak -e "s/^versionName=.*/versionName=$VERSION/" -e "s/^versionCode=.*/versionCode=$NEW_CODE/" gradle.properties
rm gradle.properties.bak

DATE="$(date -u +%Y-%m-%d)"
awk -v ver="$VERSION" -v date="$DATE" '
  /^## \[Unreleased\]$/ && !done {
    print
    print ""
    print "## [" ver "] - " date
    done=1
    next
  }
  { print }
' CHANGELOG.md > CHANGELOG.md.tmp
mv CHANGELOG.md.tmp CHANGELOG.md

if $USE_JJ; then
  jj commit -m "Release $TAG" gradle.properties CHANGELOG.md
  jj tag set "$TAG" -r @-
  jj bookmark set main -r @-
  PUSH_MAIN="jj git push -b main"
else
  git add gradle.properties CHANGELOG.md
  git commit -m "Release $TAG"
  git tag "$TAG"
  PUSH_MAIN="git push origin HEAD:main"
fi

cat <<EOF

Release $TAG committed and tagged locally (versionCode $NEW_CODE).

Release notes:
$NOTES

Review with 'git show $TAG', then push the branch and the tag:
  $PUSH_MAIN
  git push origin $TAG

Pushing the tag triggers the GitHub Release build.
EOF

#!/usr/bin/env bash
# Regenerates app/src/test/resources/ignore-fixtures.tsv: golden answers for the
# vault ignore matcher (vault/IgnorePatterns.kt), taken from `git check-ignore`.
#
# Each case is built as a throwaway git repository: the rules become .gitignore,
# every path is created on disk (as a folder or a file), and git decides. The JVM
# test (IgnorePatternsGitParityTest) reads the TSV, so tests never need git.
#
# Columns: case, rules, path, isDir, expected. In `rules` and `path`, `\n`, `\r`,
# `\t`, `\\` and `\uXXXX` are escapes; everything else is literal.
#
# Usage: scripts/gen-ignore-fixtures.sh   (needs git and python3)
set -euo pipefail

repo_root="$(cd "$(dirname "$0")/.." && pwd)"
out="$repo_root/app/src/test/resources/ignore-fixtures.tsv"

# Keep the user's global/system git config (global excludes, ignoreCase) out of it.
export GIT_CONFIG_GLOBAL=/dev/null
export GIT_CONFIG_NOSYSTEM=1

python3 -I - "$out" <<'PY'
import os, subprocess, sys, tempfile

out_path = sys.argv[1]
F, D = False, True

# (case name, rules text, [(path, isDir), ...])
CASES = [
    # Line syntax
    ("comment_and_blank", "# phone only\n\n*.bak", [("a.bak", F), ("x/b.bak", F), ("a.org", F)]),
    ("hash_is_comment", "#notes.org", [("#notes.org", F)]),
    ("escaped_hash", "\\#notes.org", [("#notes.org", F), ("notes.org", F)]),
    ("escaped_bang", "\\!important.org", [("!important.org", F), ("important.org", F)]),
    ("trailing_spaces_dropped", "inbox.org   ", [("inbox.org", F), ("x/inbox.org", F)]),
    ("escaped_trailing_space", "inbox.org\\ ", [("inbox.org ", F), ("inbox.org", F)]),
    ("bare_bang_skipped", "*.bak\n!", [("a.bak", F), ("a.org", F)]),
    ("only_bare_bang", "!", [("a.org", F)]),
    ("crlf", "inbox.org\r\narchive\r\n", [("inbox.org", F), ("archive", D), ("archive/x.org", F), ("notes.org", F)]),
    ("bom", "\ufeffinbox.org\narchive", [("inbox.org", F), ("archive", D), ("notes.org", F)]),
    ("case_sensitive", "Inbox.org", [("inbox.org", F)]),

    # Anchoring
    ("bare_name_anywhere", "scratch.org", [("scratch.org", F), ("projects/scratch.org", F), ("projects/a/scratch.org", F)]),
    ("leading_slash_anchors", "/scratch.org", [("scratch.org", F), ("projects/scratch.org", F)]),
    ("middle_slash_anchors", "projects/archive",
        [("projects/archive", D), ("projects/archive/x.org", F), ("work/projects/archive", D), ("work/projects/archive/x.org", F)]),
    ("leading_slash_star", "/*.org", [("a.org", F), ("x/a.org", F), ("x", D)]),
    ("bare_folder_name_anywhere", "archive", [("archive", D), ("archive/x.org", F), ("projects/archive", D), ("projects/archive/y.org", F)]),

    # Folder-only patterns
    ("trailing_slash_folders_only", "notes/",
        [("notes", D), ("notes/a.org", F), ("old/notes", F), ("sub/notes", D), ("sub/notes/b.org", F)]),
    ("negated_folder", "logs/\n!logs/", [("logs", D), ("logs/a.org", F)]),

    # Wildcards
    ("star_one_folder", "projects/*.org", [("projects/plan.org", F), ("projects/old/plan.org", F), ("plan.org", F)]),
    ("star_extension", "*.bak", [("a.bak", F), ("x/y/a.bak", F), ("a.org", F)]),
    ("star_contents_hides_subfolders", "foo/*", [("foo", D), ("foo/a.org", F), ("foo/bar", D), ("foo/bar/baz.org", F)]),
    ("question_mark", "?.org", [("a.org", F), ("ab.org", F), ("x/a.org", F)]),
    ("bracket_set", "[ab].org", [("a.org", F), ("b.org", F), ("c.org", F)]),
    ("bracket_negated", "[!a].org", [("a.org", F), ("b.org", F)]),
    ("bracket_caret_negated", "[^a].org", [("a.org", F), ("b.org", F)]),
    ("bracket_range", "[0-9]*.org", [("2026-12-19.org", F), ("daily.org", F)]),
    ("escaped_star", "\\*.org", [("*.org", F), ("a.org", F)]),

    # Double star
    ("doublestar_leading", "**/foo", [("foo", F), ("a/foo", F), ("a/b/foo", F), ("foo2", F)]),
    ("doublestar_leading_path", "**/foo/bar", [("foo/bar", F), ("a/foo/bar", F), ("a/foo/baz", F)]),
    ("doublestar_trailing", "abc/**", [("abc", D), ("abc/x.org", F), ("abc/d", D), ("abc/d/x.org", F), ("x/abc/y.org", F)]),
    ("doublestar_middle", "a/**/b", [("a/b", F), ("a/x/b", F), ("a/x/y/b", F), ("x/a/b", F)]),
    ("doublestar_org_files", "projects/**/*.org",
        [("projects/plan.org", F), ("projects/old/plan.org", F), ("projects/old/notes.txt", F), ("plan.org", F)]),

    # Negation and last match
    ("negation_simple", "*.org\n!keep.org", [("a.org", F), ("keep.org", F), ("x/keep.org", F)]),
    ("last_match_negation_wins", "inbox.org\n!inbox.org", [("inbox.org", F)]),
    ("last_match_ignore_wins", "!inbox.org\ninbox.org", [("inbox.org", F)]),
    ("bloom_line_reincludes", "inbox.org\n!inbox.org\n*.bak", [("inbox.org", F), ("a.bak", F)]),
    ("two_sources_hide_more", "*.bak\ndrafts", [("a.bak", F), ("drafts", D), ("drafts/x.org", F), ("notes.org", F)]),

    # Excluded-folder limit
    ("excluded_folder_stays_hidden", "archive\n!projects.org",
        [("archive", D), ("archive/projects.org", F), ("archive/resources.org", F), ("projects.org", F)]),
    ("excluded_folder_path_negation", "archive/\n!archive/projects.org", [("archive/projects.org", F)]),
    ("excluding_contents_instead", "archive/*\n!projects.org",
        [("archive", D), ("archive/projects.org", F), ("archive/resources.org", F)]),

    # Whitelist recipes
    ("whitelist_reaching_folders", "*\n!*/\n!todos.org",
        [("todos.org", F), ("projects", D), ("projects/todos.org", F), ("notes.org", F), ("projects/notes.org", F)]),
    ("whitelist_plain_star", "*\n!todos.org",
        [("todos.org", F), ("projects", D), ("projects/todos.org", F), ("notes.org", F)]),
    ("whitelist_wildcards", "*\n!todos.org\n!*journal*",
        [("todos.org", F), ("my-journal.org", F), ("notes.org", F)]),

    # Orgzly Revived RepoIgnoreNodeTest fixture
    ("orgzly_repo_ignore_node",
        "IgnoredAnywhere.org\n/OnlyIgnoredInRoot.org\nCompletelyExcludedFolder/\nPartiallyExcludedFolder/**\n!PartiallyExcludedFolder/included-*.org",
        [("IgnoredAnywhere.org", F), ("SomeFolder/IgnoredAnywhere.org", F),
         ("OnlyIgnoredInRoot.org", F), ("SomeFolder/OnlyIgnoredInRoot.org", F),
         ("CompletelyExcludedFolder/file.org", F),
         ("PartiallyExcludedFolder/whatever.org", F), ("PartiallyExcludedFolder/included-file.org", F)]),
]


def esc(s):
    out = []
    for i, ch in enumerate(s):
        if ch == "\\": out.append("\\\\")
        elif ch == "\n": out.append("\\n")
        elif ch == "\r": out.append("\\r")
        elif ch == "\t": out.append("\\t")
        elif ord(ch) > 0x7e or (ch == " " and i == len(s) - 1): out.append("\\u%04x" % ord(ch))
        else: out.append(ch)
    return "".join(out)


def git(cwd, *args, check=True):
    return subprocess.run(["git", *args], cwd=cwd, check=check, capture_output=True)


rows = []
for name, rules, paths in CASES:
    with tempfile.TemporaryDirectory() as repo:
        git(repo, "init", "-q")
        git(repo, "config", "core.ignoreCase", "false")
        with open(os.path.join(repo, ".gitignore"), "wb") as f:
            f.write(rules.encode("utf-8"))
        for path, is_dir in paths:
            full = os.path.join(repo, path)
            if is_dir:
                os.makedirs(full, exist_ok=True)
            else:
                os.makedirs(os.path.dirname(full) or repo, exist_ok=True)
                open(full, "a").close()
        for path, is_dir in paths:
            r = git(repo, "check-ignore", "--no-index", "-q", "--", path, check=False)
            if r.returncode not in (0, 1):
                sys.exit("git check-ignore failed for %s %r: %s" % (name, path, r.stderr.decode()))
            rows.append((name, esc(rules), esc(path), str(is_dir).lower(), str(r.returncode == 0).lower()))

with open(out_path, "w", encoding="utf-8", newline="\n") as f:
    f.write("# Generated by scripts/gen-ignore-fixtures.sh from `git check-ignore`. Do not edit by hand.\n")
    f.write("case\trules\tpath\tisDir\texpected\n")
    for row in rows:
        f.write("\t".join(row) + "\n")
print("wrote %d rows from %d cases to %s" % (len(rows), len(CASES), out_path))
PY

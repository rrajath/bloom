package com.rrajath.grove.vault

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IgnorePatternsTest {

    @Test
    fun `bare name matches a folder at the root`() {
        val patterns = IgnorePatterns("archive")
        assertTrue(patterns.isIgnored("archive", isDir = true))
    }

    @Test
    fun `bare name matches the same folder nested`() {
        val patterns = IgnorePatterns("archive")
        assertTrue(patterns.isIgnored("projects/archive", isDir = true))
    }

    @Test
    fun `bare name does not match a different name`() {
        val patterns = IgnorePatterns("archive")
        assertFalse(patterns.isIgnored("projects/notes", isDir = true))
    }

    @Test
    fun `path-containing pattern matches only that exact path`() {
        val patterns = IgnorePatterns("projects/archive")
        assertTrue(patterns.isIgnored("projects/archive", isDir = true))
        assertFalse(patterns.isIgnored("other/archive", isDir = true))
    }

    @Test
    fun `glob wildcard bare file`() {
        val patterns = IgnorePatterns("*.bak")
        assertTrue(patterns.isIgnored("a/b/notes.bak", isDir = false))
        assertFalse(patterns.isIgnored("a/b/notes.org", isDir = false))
    }

    @Test
    fun `glob wildcard does not cross slash`() {
        val patterns = IgnorePatterns("drafts/*.org")
        assertFalse(patterns.isIgnored("drafts/sub/x.org", isDir = false))
    }

    @Test
    fun `comments and blank lines are ignored`() {
        val withComments = IgnorePatterns("# comment\n\narchive")
        val plain = IgnorePatterns("archive")
        assertTrue(withComments.isIgnored("archive", isDir = true))
        assertTrue(plain.isIgnored("archive", isDir = true))
    }

    @Test
    fun `negated line alone ignores nothing`() {
        val patterns = IgnorePatterns("!archive")
        assertFalse(patterns.isIgnored("archive", isDir = true))
        assertFalse(patterns.isIgnored("notes.org", isDir = false))
    }

    @Test
    fun `negation re-includes a file excluded by an earlier line`() {
        val patterns = IgnorePatterns("*.org\n!todos.org")
        assertTrue(patterns.isIgnored("notes.org", isDir = false))
        assertFalse(patterns.isIgnored("todos.org", isDir = false))
    }

    @Test
    fun `last matching line wins`() {
        val patterns = IgnorePatterns("*.org\n!todos.org\ntodos.org")
        assertTrue(patterns.isIgnored("todos.org", isDir = false))
    }

    @Test
    fun `orgzly style whitelist keeps only the listed files`() {
        val patterns = IgnorePatterns(
            """
            *
            !events.org
            !20250118T164508--riffs-dharmonica__harmonica.org
            !*gentry*.org
            !*sang*
            """.trimIndent(),
        )
        assertFalse(patterns.isIgnored("events.org", isDir = false))
        assertFalse(
            patterns.isIgnored("20250118T164508--riffs-dharmonica__harmonica.org", isDir = false),
        )
        assertFalse(patterns.isIgnored("plants-gentry-1988.org", isDir = false))
        assertFalse(patterns.isIgnored("prise-de-sang.org", isDir = false))
        assertTrue(patterns.isIgnored("other.org", isDir = false))
        assertTrue(patterns.isIgnored("sub/other.org", isDir = false))
    }

    @Test
    fun `a later negation cannot re-include files inside an excluded folder`() {
        val patterns = IgnorePatterns("archive\n!projects.org")
        assertTrue(patterns.isIgnored("archive", isDir = true))
        assertTrue(patterns.isIgnored("archive/projects.org", isDir = false))
        assertTrue(patterns.isIgnored("archive/resources.org", isDir = false))
    }

    @Test
    fun `excluding a folder's contents lets a negation keep one file`() {
        val patterns = IgnorePatterns("archive/*\n!projects.org")
        assertFalse(patterns.isIgnored("archive", isDir = true))
        assertFalse(patterns.isIgnored("archive/projects.org", isDir = false))
        assertTrue(patterns.isIgnored("archive/resources.org", isDir = false))
    }

    @Test
    fun `star whitelist reaches nested files only with a folder negation`() {
        val reaching = IgnorePatterns("*\n!*/\n!todos.org")
        assertFalse(reaching.isIgnored("projects", isDir = true))
        assertFalse(reaching.isIgnored("todos.org", isDir = false))
        assertFalse(reaching.isIgnored("projects/todos.org", isDir = false))
        assertTrue(reaching.isIgnored("projects/notes.org", isDir = false))

        val plain = IgnorePatterns("*\n!todos.org")
        assertTrue(plain.isIgnored("projects", isDir = true))
        assertFalse(plain.isIgnored("todos.org", isDir = false))
        assertTrue(plain.isIgnored("projects/todos.org", isDir = false))
    }

    @Test
    fun `excluded directory is skipped when no negation follows`() {
        val patterns = IgnorePatterns("!todos.org\narchive")
        assertTrue(patterns.isIgnored("archive", isDir = true))
    }

    @Test
    fun `bare exclamation mark is ignored`() {
        val patterns = IgnorePatterns("!\n*.bak")
        assertTrue(patterns.isIgnored("a.bak", isDir = false))
        assertFalse(patterns.isIgnored("a.org", isDir = false))
    }

    @Test
    fun `empty rules text matches nothing`() {
        val patterns = IgnorePatterns("")
        assertFalse(patterns.isIgnored("archive", isDir = true))
        assertFalse(patterns.isIgnored("notes.org", isDir = false))
    }
}

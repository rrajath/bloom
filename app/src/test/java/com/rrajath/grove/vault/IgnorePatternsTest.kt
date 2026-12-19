package com.rrajath.grove.vault

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IgnorePatternsTest {

    @Test
    fun `bare name matches a folder at the root`() {
        val patterns = IgnorePatterns("archive")
        assertTrue(patterns.isDirIgnored("archive", "archive"))
    }

    @Test
    fun `bare name matches the same folder nested`() {
        val patterns = IgnorePatterns("archive")
        assertTrue(patterns.isDirIgnored("archive", "projects/archive"))
    }

    @Test
    fun `bare name does not match a different name`() {
        val patterns = IgnorePatterns("archive")
        assertFalse(patterns.isDirIgnored("notes", "projects/notes"))
    }

    @Test
    fun `path-containing pattern matches only that exact path`() {
        val patterns = IgnorePatterns("projects/archive")
        assertTrue(patterns.isDirIgnored("archive", "projects/archive"))
        assertFalse(patterns.isDirIgnored("archive", "other/archive"))
    }

    @Test
    fun `glob wildcard bare file`() {
        val patterns = IgnorePatterns("*.bak")
        assertTrue(patterns.isFileIgnored("notes.bak", "a/b/notes.bak"))
        assertFalse(patterns.isFileIgnored("notes.org", "a/b/notes.org"))
    }

    @Test
    fun `glob wildcard does not cross slash`() {
        val patterns = IgnorePatterns("drafts/*.org")
        assertFalse(patterns.isFileIgnored("x.org", "drafts/sub/x.org"))
    }

    @Test
    fun `comments and blank lines are ignored`() {
        val withComments = IgnorePatterns("# comment\n\narchive")
        val plain = IgnorePatterns("archive")
        assertTrue(withComments.isDirIgnored("archive", "archive"))
        assertTrue(plain.isDirIgnored("archive", "archive"))
    }

    @Test
    fun `negated line alone ignores nothing`() {
        val patterns = IgnorePatterns("!archive")
        assertFalse(patterns.isDirIgnored("archive", "archive"))
        assertFalse(patterns.isFileIgnored("notes.org", "notes.org"))
    }

    @Test
    fun `negation re-includes a file excluded by an earlier line`() {
        val patterns = IgnorePatterns("*.org\n!todos.org")
        assertTrue(patterns.isFileIgnored("notes.org", "notes.org"))
        assertFalse(patterns.isFileIgnored("todos.org", "todos.org"))
    }

    @Test
    fun `last matching line wins`() {
        val patterns = IgnorePatterns("*.org\n!todos.org\ntodos.org")
        assertTrue(patterns.isFileIgnored("todos.org", "todos.org"))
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
        assertFalse(patterns.isFileIgnored("events.org", "events.org"))
        assertFalse(
            patterns.isFileIgnored(
                "20250118T164508--riffs-dharmonica__harmonica.org",
                "20250118T164508--riffs-dharmonica__harmonica.org",
            ),
        )
        assertFalse(patterns.isFileIgnored("plants-gentry-1988.org", "plants-gentry-1988.org"))
        assertFalse(patterns.isFileIgnored("prise-de-sang.org", "prise-de-sang.org"))
        assertTrue(patterns.isFileIgnored("other.org", "other.org"))
        assertTrue(patterns.isFileIgnored("other.org", "sub/other.org"))
    }

    @Test
    fun `a later negation cannot re-include files inside an excluded folder`() {
        val patterns = IgnorePatterns("archive\n!projects.org")
        assertTrue(patterns.isDirIgnored("archive", "archive"))
        assertTrue(patterns.isFileIgnored("projects.org", "archive/projects.org"))
        assertTrue(patterns.isFileIgnored("resources.org", "archive/resources.org"))
    }

    @Test
    fun `excluding a folder's contents lets a negation keep one file`() {
        val patterns = IgnorePatterns("archive/*\n!projects.org")
        assertFalse(patterns.isDirIgnored("archive", "archive"))
        assertFalse(patterns.isFileIgnored("projects.org", "archive/projects.org"))
        assertTrue(patterns.isFileIgnored("resources.org", "archive/resources.org"))
    }

    @Test
    fun `star whitelist reaches nested files only with a folder negation`() {
        val reaching = IgnorePatterns("*\n!*/\n!todos.org")
        assertFalse(reaching.isDirIgnored("projects", "projects"))
        assertFalse(reaching.isFileIgnored("todos.org", "todos.org"))
        assertFalse(reaching.isFileIgnored("todos.org", "projects/todos.org"))
        assertTrue(reaching.isFileIgnored("notes.org", "projects/notes.org"))

        val plain = IgnorePatterns("*\n!todos.org")
        assertTrue(plain.isDirIgnored("projects", "projects"))
        assertFalse(plain.isFileIgnored("todos.org", "todos.org"))
        assertTrue(plain.isFileIgnored("todos.org", "projects/todos.org"))
    }

    @Test
    fun `excluded directory is skipped when no negation follows`() {
        val patterns = IgnorePatterns("!todos.org\narchive")
        assertTrue(patterns.isDirIgnored("archive", "archive"))
    }

    @Test
    fun `bare exclamation mark is ignored`() {
        val patterns = IgnorePatterns("!\n*.bak")
        assertTrue(patterns.isFileIgnored("a.bak", "a.bak"))
        assertFalse(patterns.isFileIgnored("a.org", "a.org"))
    }

    @Test
    fun `empty rules text matches nothing`() {
        val patterns = IgnorePatterns("")
        assertFalse(patterns.isDirIgnored("archive", "archive"))
        assertFalse(patterns.isFileIgnored("notes.org", "notes.org"))
    }
}

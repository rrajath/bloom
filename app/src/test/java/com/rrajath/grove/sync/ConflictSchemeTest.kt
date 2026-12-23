package com.rrajath.grove.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ConflictSchemeTest {

    /** Stands in for a second tool: `name~yyyyMMdd.org`, stamped at midnight. */
    private object TildeScheme : ConflictScheme {
        override val source = ConflictSource.SYNCTHING
        private val pattern = Regex("""^(.+)~(\d{4})(\d{2})(\d{2})(\.org)$""")
        override fun parse(name: String): ConflictCopy? {
            val g = pattern.matchEntire(name)?.groupValues ?: return null
            return ConflictCopy(source, g[1] + g[5], "${g[2]}-${g[3]}-${g[4]} 00:00:00")
        }
    }

    @Test
    fun `a syncthing copy names its base, time and source`() {
        assertEquals(
            ConflictCopy(ConflictSource.SYNCTHING, "work/acme.org", "2025-06-11 14:32:07"),
            SyncthingScheme.parse("work/acme.sync-conflict-20250611-143207-ABCDEF7.org"),
        )
        assertEquals("Syncthing", SyncConflicts.source("a.sync-conflict-20250611-143207-ABCDEF7.org")?.label)
    }

    @Test
    fun `an extension never reaches into a folder below the copy's name`() {
        assertNull(SyncthingScheme.parse("a.sync-conflict-20250611-143207-ABCDEF7.old/notes"))
    }

    @Test
    fun `a local vault treats every other tool's copies as ordinary notebooks`() {
        listOf(
            "inbox (conflicted copy 2026-12-20 101500).org",
            "inbox (SFConflict alex@example.com 2026-12-20-10-15-00).org",
            "inbox.bloom-conflict-20261220-101500.org",
            "inbox.org",
        ).forEach {
            assertNull(it, SyncConflicts.parse(it))
            assertNull(it, SyncConflicts.source(it))
        }
    }

    @Test
    fun `the newest copy wins across schemes, whatever the names sort like`() {
        val schemes = ConflictSchemes(listOf(SyncthingScheme, TildeScheme))
        val syncthing = "a.sync-conflict-20261220-090000-AAA.org"

        assertEquals(mapOf("a.org" to syncthing), schemes.detect(listOf("a~20261219.org", syncthing, "a.org")))
        assertEquals(mapOf("a.org" to "a~20261221.org"), schemes.detect(listOf(syncthing, "a~20261221.org")))
    }

    @Test
    fun `conflicts are reported in name order, not by age`() {
        val names = listOf(
            "b.sync-conflict-20200101-000000-AAA.org",
            "a.sync-conflict-20260101-000000-AAA.org",
        )
        assertEquals(listOf("a.org", "b.org"), SyncConflicts.detect(names).keys.toList())
    }
}

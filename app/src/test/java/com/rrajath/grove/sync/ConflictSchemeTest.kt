package com.rrajath.grove.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime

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

    // --- Remote vaults ---

    @Test
    fun `nextcloud copies, with and without a user, and the older form`() {
        fun nextcloud(base: String) = ConflictCopy(ConflictSource.NEXTCLOUD, base, "2026-12-20 10:15:00")
        assertEquals(nextcloud("inbox.org"), RemoteConflicts.parse("inbox (conflicted copy 2026-12-20 101500).org"))
        assertEquals(
            nextcloud("work/my plan v1.2.org"),
            RemoteConflicts.parse("work/my plan v1.2 (conflicted copy Alex Smith 2026-12-20 101500).org"),
        )
        assertEquals(nextcloud("README"), RemoteConflicts.parse("README (conflicted copy 2026-12-20 101500)"))
        assertEquals(nextcloud("work/inbox.org"), RemoteConflicts.parse("work/inbox_conflict-20261220-101500.org"))
    }

    @Test
    fun `seafile copies, with and without a user`() {
        fun seafile(base: String) = ConflictCopy(ConflictSource.SEAFILE, base, "2026-12-20 10:15:00")
        assertEquals(
            seafile("projects/acme.org"),
            RemoteConflicts.parse("projects/acme (SFConflict alex@example.com 2026-12-20-10-15-00).org"),
        )
        assertEquals(seafile("acme.org"), RemoteConflicts.parse("acme (SFConflict 2026-12-20-10-15-00).org"))
        assertEquals(seafile("README"), RemoteConflicts.parse("README (SFConflict a@b 2026-12-20-10-15-00)"))
    }

    @Test
    fun `a copy this app names is read back as the same file and time`() {
        val time = LocalDateTime.of(2026, 1, 2, 3, 4, 5)
        for (base in listOf("inbox.org", "work/v1.2 plan.org", "v1.2/README", ".orgzlyignore", "a/b (draft).org", "photo.jpg", "a.org_archive", "odd.", "...",
            "inbox (conflicted copy 2026-12-20 101500).org", "README (conflicted copy 2026-12-20 101500)", "a_conflict-20261220-101500")) {
            assertEquals(
                ConflictCopy(ConflictSource.SERVER_SYNC, base, "2026-01-02 03:04:05"),
                RemoteConflicts.parse(ServerSyncScheme.copyName(base, time)),
            )
        }
        assertEquals("work/a.bloom-conflict-20260102-030405.org", ServerSyncScheme.copyName("work/a.org", time))
    }

    @Test
    fun `a remote vault knows every scheme, and takes no ordinary name for a copy`() {
        assertEquals(
            ConflictSource.SYNCTHING,
            RemoteConflicts.source("a.sync-conflict-20261220-101500-ABCDEFG.org"),
        )
        listOf(
            "inbox.org", "notes (draft).org", "SFConflict.org", "inbox (SFConflict alex).org",
            "inbox (conflicted copy).org", "my_conflict-notes.org", "bloom-conflict-notes.org",
            "a (conflicted copy 2026-12-20 101500).d/notes.org",
            "a (SFConflict x@y 2026-12-20-10-15-00)/notes.org",
        ).forEach { assertNull(it, RemoteConflicts.parse(it)) }
    }
}

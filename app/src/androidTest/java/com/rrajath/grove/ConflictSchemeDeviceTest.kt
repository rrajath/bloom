package com.rrajath.grove

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.rrajath.grove.sync.ConflictSource
import com.rrajath.grove.sync.RemoteConflicts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/** The conflict copy patterns under Android's own regex engine, which is stricter than the JVM's. */
@RunWith(AndroidJUnit4::class)
class ConflictSchemeDeviceTest {

    @Test
    fun everySchemeReadsItsNamesOnADevice() {
        val copies = mapOf(
            "work/a.sync-conflict-20261220-101500-ABCDEFG.org" to ConflictSource.SYNCTHING,
            "work/a (conflicted copy 2026-12-20 101500).org" to ConflictSource.NEXTCLOUD,
            "work/a (conflicted copy Alex Smith 2026-12-20 101500).org" to ConflictSource.NEXTCLOUD,
            "work/a_conflict-20261220-101500.org" to ConflictSource.NEXTCLOUD,
            "work/a (SFConflict alex@example.com 2026-12-20-10-15-00).org" to ConflictSource.SEAFILE,
            "work/a (SFConflict 2026-12-20-10-15-00).org" to ConflictSource.SEAFILE,
            "work/a.bloom-conflict-20261220-101500.org" to ConflictSource.SERVER_SYNC,
        )
        for ((name, source) in copies) {
            val copy = RemoteConflicts.parse(name)
            assertEquals(name, source, copy?.source)
            assertEquals(name, "work/a.org", copy?.baseName)
            assertEquals(name, "2026-12-20 10:15:00", copy?.stamp)
        }
        assertNull(RemoteConflicts.parse("work/a (draft).org"))
    }
}

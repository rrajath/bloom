package com.rrajath.grove.data

import android.app.Application
import android.content.Context
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * An index left by an older release opens on this one. Room only falls back to a
 * destructive migration across a version change: an index at the *same* version
 * with a different schema throws on open instead. So a schema change that forgets
 * to bump [GroveDatabase]'s version past the last shipped one fails here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class GroveDatabaseUpgradeTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val path get() = context.getDatabasePath(DB_NAME)
    private var db: GroveDatabase? = null

    @Before
    fun setUp() {
        context.deleteDatabase(DB_NAME)
        path.parentFile?.mkdirs()
    }

    @After
    fun tearDown() {
        db?.close()
        context.deleteDatabase(DB_NAME)
    }

    @Test
    fun `an index from the last shipped release is rebuilt, not rejected`() = runBlocking {
        // Stand-in for 1.17.0's v22 index: Room's identity table with that
        // release's (different) schema hash, and an old notes table.
        BundledSQLiteDriver().open(path.absolutePath).apply {
            execSQL("CREATE TABLE room_master_table (id INTEGER PRIMARY KEY, identity_hash TEXT)")
            execSQL("INSERT INTO room_master_table VALUES (42, 'schema-hash-of-1.17.0')")
            execSQL("CREATE TABLE notes (id INTEGER PRIMARY KEY, title TEXT)")
            execSQL("INSERT INTO notes VALUES (1, 'stale')")
            execSQL("PRAGMA user_version = $LAST_SHIPPED_VERSION")
            close()
        }

        val opened = GroveDatabase.build(context).also { db = it }

        // The first query opens the file: it migrates destructively and the stale rows are gone.
        assertEquals(emptyList<Any>(), opened.indexDao().runningClocks().first())
        assertTrue(opened.indexDao().notebooks().isEmpty())
    }

    private companion object {
        const val DB_NAME = "grove-index.db"

        /** GroveDatabase's version in the most recent release (1.17.0). */
        const val LAST_SHIPPED_VERSION = 22
    }
}

package com.rrajath.grove.testing.lifecycle

import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.sync.SyncManager
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.vault.TestVaultHook
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Cold start with `.orgzlyignore` text cached by an earlier run: the first store the app
 * builds already applies those rules, so the first listing and the first sync never show
 * the files they hide (no flash of the whole vault while the file is re-read).
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestGroveApplication::class, sdk = [34])
class OrgzlyIgnoreColdStartTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val app get() = ApplicationProvider.getApplicationContext<TestGroveApplication>()
    private val idleScope = CoroutineScope(StandardTestDispatcher())

    @After
    fun tearDown() {
        idleScope.cancel()
        TestVaultHook.reset()
    }

    @Test
    fun `the first store and the first sync already apply the cached rules`() = runBlocking {
        File(tmp.root, "todos.org").writeText("* TODO Buy milk\n")
        File(tmp.root, "archive").mkdirs()
        File(tmp.root, "archive/old.org").writeText("* Old\n")
        File(tmp.root, ".orgzlyignore").writeText("archive\n")
        // State an earlier run left behind: the file's text cached, Bloom's list empty.
        app.settingsRepository.setIgnoreList("")
        app.settingsRepository.setOrgzlyIgnoreCache("archive\n", readAt = 1L)
        withTimeout(10_000) { app.settingsRepository.settings.first { it.orgzlyIgnoreText == "archive\n" && it.ignoreList.isEmpty() } }

        TestVaultHook.useDirectory(tmp.root)
        // The very first store, not one that later converges.
        val first = withTimeout(10_000) { app.fileStore.first { it != null } }!!

        assertEquals(listOf("todos.org"), first.list().map { it.name }.filter { it.endsWith(".org") })

        val manager = SyncManager(app, idleScope, app.database, beforeSyncPass = app::reloadIgnoreRules)
        manager.attach(first)
        manager.syncNow("cold start")

        assertEquals(setOf("todos.org"), app.database.indexDao().notebooks().map { it.fileName }.toSet())
        // The file matched the cache, so the first pass indexed instead of rebuilding the store.
        assertSame(first, app.fileStore.value)
    }
}

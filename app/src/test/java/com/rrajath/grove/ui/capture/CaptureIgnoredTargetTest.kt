package com.rrajath.grove.ui.capture

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.R
import com.rrajath.grove.capture.CaptureContext
import com.rrajath.grove.capture.CaptureTemplate
import com.rrajath.grove.capture.TargetLocation
import com.rrajath.grove.capture.TemplatesRepository
import com.rrajath.grove.data.GroveDatabase
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.testing.FakeSettingsRepository
import com.rrajath.grove.testing.FakeSyncTrigger
import com.rrajath.grove.testing.InMemoryGroveDatabase
import com.rrajath.grove.testing.localVaults
import com.rrajath.grove.testing.support.MainDispatcherRule
import com.rrajath.grove.ui.CaptureSavedSnack
import com.rrajath.grove.ui.captureSavedMessage
import com.rrajath.grove.ui.util.resolve
import com.rrajath.grove.vault.IgnorePatterns
import com.rrajath.grove.vault.JvmFileStore
import com.rrajath.grove.vault.Vault
import java.io.File
import java.time.LocalDateTime
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A plain capture closes without a message, so a save into a file the ignore rules hide
 * would vanish without a word. It gets the app-level "Saved" snackbar with the ignored
 * sentence instead; a save into a listed file stays silent, as before.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class CaptureIgnoredTargetTest {

    @get:Rule
    val main = MainDispatcherRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val db: GroveDatabase = InMemoryGroveDatabase.create(queryCoroutineContext = main.dispatcher)

    private val template = CaptureTemplate(
        id = "t-quick",
        name = "Quick note",
        targetFile = "inbox.org",
        location = TargetLocation.BottomOfFile,
        template = "* %cursor",
    )

    @After
    fun tearDown() = db.close()

    private fun capture(rules: String) = CaptureViewModel(
        templatesRepository = TemplatesRepository(context),
        database = db,
        sync = FakeSyncTrigger(),
        vaultFlow = MutableStateFlow<Vault?>(
            Vault(JvmFileStore(tmp.root, IgnorePatterns(rules)), parseDispatcher = main.dispatcher),
        ),
        settings = FakeSettingsRepository(GroveSettings(vaults = localVaults("content://vault/tree"))),
        dispatchers = main.appDispatchers,
    )

    /** What CaptureEditorScreen hands to onSaved for a plain (not Roam) template. */
    private fun savedEvent(state: SaveState) =
        (state as SaveState.Saved).let { CaptureSaved(it.filePath, roam = false, ignored = it.ignored) }

    @Test
    fun `a capture into an ignored file is written and gets the ignored snackbar`() = runTest(main.dispatcher) {
        File(tmp.root, "inbox.org").writeText("* Existing\n")
        val vm = capture("inbox.org")

        vm.save(template, "* Call the dentist", CaptureContext(now = LocalDateTime.of(2026, 12, 19, 9, 0)))
        advanceUntilIdle()

        assertTrue(File(tmp.root, "inbox.org").readText().contains("* Call the dentist"))
        val saved = savedEvent(vm.saveState.value)
        assertEquals("inbox.org", saved.snackFilePath)
        val app = context.getString(R.string.app_name)
        assertEquals(
            "Saved \"inbox.org\". It's in your ignore list, so it won't show in $app.",
            captureSavedMessage(CaptureSavedSnack(saved.snackFilePath!!, id = 1, ignored = saved.ignored)).resolve(context),
        )
    }

    @Test
    fun `a capture into a listed file still closes without a snackbar`() = runTest(main.dispatcher) {
        File(tmp.root, "inbox.org").writeText("* Existing\n")
        val vm = capture("archive/")

        vm.save(template, "* Call the dentist", CaptureContext(now = LocalDateTime.of(2026, 12, 19, 9, 0)))
        advanceUntilIdle()

        assertEquals(SaveState.Saved("inbox.org", ignored = false), vm.saveState.value)
        assertNull(savedEvent(vm.saveState.value).snackFilePath)
    }

    @Test
    fun `a Roam capture keeps its plain Saved snackbar when the file is listed`() {
        val saved = CaptureSaved("roam/node.org", roam = true, ignored = false)
        assertEquals("roam/node.org", saved.snackFilePath)
        assertEquals(
            "Saved \"node.org\"",
            captureSavedMessage(CaptureSavedSnack("roam/node.org", id = 1)).resolve(context),
        )
    }
}

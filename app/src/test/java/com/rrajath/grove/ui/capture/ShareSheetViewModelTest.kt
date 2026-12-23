package com.rrajath.grove.ui.capture

import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.capture.CaptureTemplate
import com.rrajath.grove.capture.ShareIntake
import com.rrajath.grove.capture.SharedPayload
import com.rrajath.grove.capture.TargetLocation
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.testing.FakeFileStore
import com.rrajath.grove.testing.FakeSettingsRepository
import com.rrajath.grove.testing.FakeSyncTrigger
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.testing.localVaults
import com.rrajath.grove.vault.Vault
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDateTime

/**
 * [ShareSheetViewModel] resolves a share exactly once. Leaving goes through the
 * real [ShareIntake.consumeShare] over a fake vault, and every assertion is on
 * the default target's stored bytes. Robolectric only for string resources.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestGroveApplication::class, sdk = [34])
class ShareSheetViewModelTest {

    private val context = ApplicationProvider.getApplicationContext<TestGroveApplication>()
    private val original = "#+TITLE: Notes\n* Inbox\n"
    private val store = FakeFileStore(mapOf("notes.org" to original))
    private val templateSaves = mutableListOf<Pair<String, SharedPayload>>()

    private val linkA = SharedPayload(text = "Link A", url = "https://a.example/")
    private val linkB = SharedPayload(text = "Link B", url = "https://b.example/")

    private val deps = ShareIntake.Deps(
        settings = FakeSettingsRepository(
            GroveSettings(
                vaults = localVaults("content://vault/tree"),
                shareTargetFile = "notes",
                addCreatedToNewNotes = false,
                addIdToNewNotes = false,
                fetchSharedLinkTitles = false,
            ),
        ),
        vault = MutableStateFlow(Vault(store)),
        sync = FakeSyncTrigger(),
        context = context,
        newOrgId = { "fixed-id" },
        fetchTitle = { null },
        notify = {},
        now = { LocalDateTime.of(2026, 12, 6, 9, 30) },
    )

    private fun template(id: String, body: String) = CaptureTemplate(
        id = id,
        name = "Template $id",
        targetFile = "bookmarks.org",
        location = TargetLocation.BottomOfFile,
        template = body,
    )

    private val savedEntry = ShareIntake.SavedEntry("bookmarks.org", 0, "Saved", null)

    private val oneTap = template("bookmark", "* [[%shared_url][%shared_text]] :link:")
    private val needsInput = template("lit", "* %shared_url\n%?")

    private fun TestScope.viewModel(payload: SharedPayload = linkA) = ShareSheetViewModel(
        handle = SavedStateHandle(),
        launchPayload = payload,
        writeScope = this,
        saveToDefault = { ShareIntake.consumeShare(deps, it) },
        saveToTemplate = { t, p -> templateSaves += t.id to p; savedEntry },
    )

    private suspend fun notes() = store.read("notes.org")!!

    /**
     * Waits for every write the view model launched on [TestScope]: the vault
     * hops to real IO dispatchers, so the test scheduler alone can't tell when
     * they finish.
     */
    private suspend fun TestScope.awaitWrites() =
        coroutineContext[Job]!!.children.toList().joinAll()

    private fun String.occurrences(of: String) = windowed(of.length).count { it == of }

    @Test
    fun `leaving the open sheet writes the share to the default target`() = runTest {
        val vm = viewModel()

        vm.leave()
        awaitWrites()

        assertEquals(original + "* [[https://a.example/][Link A]]\n", notes())
        assertEquals(ShareSheetState.Closed, vm.ui.value.state)
    }

    @Test
    fun `leaving twice writes once`() = runTest {
        val vm = viewModel()

        vm.leave()
        vm.leave()
        awaitWrites()
        vm.leave()
        awaitWrites()

        assertEquals(1, notes().occurrences("https://a.example/"))
    }

    @Test
    fun `leaving after Don't Save writes nothing`() = runTest {
        val vm = viewModel()

        vm.discard()
        vm.leave()
        awaitWrites()

        assertEquals(original, notes())
        assertEquals(ShareSheetState.Closed, vm.ui.value.state)
    }

    @Test
    fun `leaving after a one-tap template writes nothing to the default target`() = runTest {
        val vm = viewModel()

        vm.onTemplateTapped(oneTap)
        assertEquals(ShareSheetState.SavedTemplate("bookmark", "Template bookmark"), vm.ui.value.state)
        vm.leave()
        awaitWrites()

        assertEquals(original, notes())
        assertEquals(listOf("bookmark" to linkA), templateSaves)
        assertEquals(ShareSheetState.Closed, vm.ui.value.state)
    }

    @Test
    fun `leaving after an editor template writes nothing to the default target`() = runTest {
        val vm = viewModel()

        vm.onTemplateTapped(needsInput)
        vm.leave()
        awaitWrites()

        assertEquals(original, notes())
        assertEquals(emptyList<Pair<String, SharedPayload>>(), templateSaves)
        assertEquals(ShareSheetState.InEditor("lit"), vm.ui.value.state)
    }

    @Test
    fun `a second template tap after the first is ignored`() = runTest {
        val vm = viewModel()

        vm.onTemplateTapped(oneTap)
        vm.onTemplateTapped(needsInput)
        awaitWrites()

        assertEquals(listOf("bookmark" to linkA), templateSaves)
        assertEquals(ShareSheetState.SavedTemplate("bookmark", "Template bookmark", savedEntry), vm.ui.value.state)
    }

    @Test
    fun `a new share while open writes the first to the default target and shows the second`() = runTest {
        val vm = viewModel(linkA)

        vm.onNewShare(linkB)
        awaitWrites()

        val text = notes()
        assertEquals(1, text.occurrences("https://a.example/"))
        assertEquals(0, text.occurrences("https://b.example/"))
        assertEquals(ShareSheetUi(linkB, ShareSheetState.Open), vm.ui.value)

        // The second share is resolved on its own: leaving now writes link B once.
        vm.leave()
        awaitWrites()
        assertEquals(1, notes().occurrences("https://b.example/"))
        assertEquals(1, notes().occurrences("https://a.example/"))
    }

    @Test
    fun `a new share after a template claimed the first writes nothing to the default target`() = runTest {
        val vm = viewModel(linkA)

        vm.onTemplateTapped(oneTap)
        vm.onNewShare(linkB)
        awaitWrites()

        assertEquals(original, notes())
        assertEquals(ShareSheetUi(linkB, ShareSheetState.Open), vm.ui.value)
    }
}

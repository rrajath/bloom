package com.rrajath.grove.testing.lifecycle

import android.os.Bundle
import android.os.Parcel
import androidx.lifecycle.SavedStateHandle
import com.rrajath.grove.capture.CaptureTemplate
import com.rrajath.grove.capture.ShareIntake
import com.rrajath.grove.capture.SharedPayload
import com.rrajath.grove.capture.TargetLocation
import com.rrajath.grove.ui.capture.ShareSheetState
import com.rrajath.grove.ui.capture.ShareSheetUi
import com.rrajath.grove.ui.capture.ShareSheetViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.testing.savedTextChars

/**
 * The share sheet holds a share in saved state, not application memory. After
 * process death a fresh view model over the restored state must come back with
 * the same payload and state, and its first emitted state must be the restored
 * one: a share a template already claimed must never reappear as an open sheet,
 * or leaving it would write it to the default target too.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestGroveApplication::class, sdk = [34])
class ShareSheetProcessDeathTest {

    private val payload = SharedPayload(text = "Article: note", url = "https://example.com/a")
    private val defaultWrites = mutableListOf<SharedPayload>()
    private val savedEntry = ShareIntake.SavedEntry("bookmarks.org", 3, "Article", "entry-id")

    private fun template(id: String, body: String) = CaptureTemplate(
        id = id,
        name = "Template $id",
        targetFile = "bookmarks.org",
        location = TargetLocation.BottomOfFile,
        template = body,
    )

    private fun TestScope.viewModel(handle: SavedStateHandle, launch: SharedPayload = payload) = ShareSheetViewModel(
        handle = handle,
        launchPayload = launch,
        writeScope = this,
        saveToDefault = { defaultWrites += it },
        saveToTemplate = { _, _ -> savedEntry },
    )

    /** Save [handle] the way the activity does, parcel it, and restore a new handle from it. */
    private fun processDeath(handle: SavedStateHandle): SavedStateHandle {
        val saved = savedState(handle)
        val parcel = Parcel.obtain()
        val restored = try {
            parcel.writeBundle(saved)
            parcel.setDataPosition(0)
            parcel.readBundle(javaClass.classLoader)!!
        } finally {
            parcel.recycle()
        }
        // The production handle has no defaults: the launch share comes from the intent instead.
        return SavedStateHandle.createHandle(restored, null)
    }

    private fun savedState(handle: SavedStateHandle): Bundle = handle.savedStateProvider().saveState()

    private fun newHandle() = SavedStateHandle.createHandle(null, null)

    @Test
    fun `a share claimed by an editor template restores into the editor, not the sheet`() = runTest {
        val handle = newHandle()
        viewModel(handle).onTemplateTapped(template("lit", "* %shared_url %?"))

        val restored = viewModel(processDeath(handle))

        assertEquals(ShareSheetUi(payload, ShareSheetState.InEditor("lit")), restored.ui.first())
        restored.leave()
        advanceUntilIdle()
        assertEquals(emptyList<SharedPayload>(), defaultWrites)
    }

    @Test
    fun `a one-tap save restores its confirmation`() = runTest {
        val handle = newHandle()
        viewModel(handle).onTemplateTapped(template("bookmark", "* [[%shared_url][%shared_text]]"))
        advanceUntilIdle()

        val restored = viewModel(processDeath(handle))

        // Where the entry landed survives too, so "Open in Editor" still works.
        assertEquals(
            ShareSheetUi(payload, ShareSheetState.SavedTemplate("bookmark", "Template bookmark", savedEntry)),
            restored.ui.first(),
        )
    }

    @Test
    fun `a one-tap save into an ignored file restores still marked ignored`() = runTest {
        val handle = newHandle()
        val ignoredEntry = savedEntry.copy(ignored = true)
        ShareSheetViewModel(
            handle = handle,
            launchPayload = payload,
            writeScope = this,
            saveToDefault = { defaultWrites += it },
            saveToTemplate = { _, _ -> ignoredEntry },
        ).onTemplateTapped(template("bookmark", "* [[%shared_url][%shared_text]]"))
        advanceUntilIdle()

        val restored = viewModel(processDeath(handle))

        // Restored without the flag, the sheet would offer "Open in Editor" for a file the app doesn't list.
        assertEquals(
            ShareSheetUi(payload, ShareSheetState.SavedTemplate("bookmark", "Template bookmark", ignoredEntry)),
            restored.ui.first(),
        )
    }

    @Test
    fun `an unclaimed share restores as an open sheet and leaving writes it once`() = runTest {
        val handle = newHandle()
        viewModel(handle)

        val restored = viewModel(processDeath(handle))

        assertEquals(ShareSheetUi(payload, ShareSheetState.Open), restored.ui.first())
        restored.leave()
        advanceUntilIdle()
        assertEquals(listOf(payload), defaultWrites)
    }

    @Test
    fun `a share already left restores closed and is not written again`() = runTest {
        val handle = newHandle()
        viewModel(handle).leave()
        advanceUntilIdle()

        val restored = viewModel(processDeath(handle))
        restored.leave()
        advanceUntilIdle()

        assertEquals(ShareSheetState.Closed, restored.ui.first().state)
        assertEquals(listOf(payload), defaultWrites)
    }

    @Test
    fun `a second share replacing the first is what restores`() = runTest {
        val handle = newHandle()
        val second = SharedPayload(text = "Second", url = "https://example.com/b")
        viewModel(handle).onNewShare(second)
        advanceUntilIdle()

        val restored = viewModel(processDeath(handle))

        assertEquals(ShareSheetUi(second, ShareSheetState.Open), restored.ui.first())
    }

    /** About 100,000 characters: on a device, three saved copies of this crashed the app on Home. */
    private val longArticle = SharedPayload.from(
        subject = "Long read",
        sharedText = "A paragraph of a long article.\n".repeat(3_300) + " https://example.com/long",
    )

    @Test
    fun `a long launch share is not saved and restores from the launch intent`() = runTest {
        val handle = newHandle()
        viewModel(handle, launch = longArticle).onTemplateTapped(template("lit", "* %shared_url %?"))

        val saved = savedState(handle)
        val restored = viewModel(processDeath(handle), launch = longArticle)

        assertTrue("saved ${savedTextChars(saved)} characters", savedTextChars(saved) < 1_000)
        assertEquals(ShareSheetUi(longArticle, ShareSheetState.InEditor("lit")), restored.ui.first())
    }

    @Test
    fun `a long replacing share is saved once and is what restores`() = runTest {
        val handle = newHandle()
        viewModel(handle).onNewShare(longArticle)
        advanceUntilIdle()

        val chars = savedTextChars(savedState(handle))
        val restored = viewModel(processDeath(handle))

        val oneCopy = longArticle.text.length + longArticle.url.length + longArticle.subject.length
        assertTrue("saved $chars characters for a $oneCopy-character share", chars < oneCopy + 1_000)
        assertEquals(ShareSheetUi(longArticle, ShareSheetState.Open), restored.ui.first())
    }
}

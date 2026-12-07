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
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import com.rrajath.grove.testing.TestGroveApplication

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

    private fun TestScope.viewModel(handle: SavedStateHandle) = ShareSheetViewModel(
        handle = handle,
        writeScope = this,
        saveToDefault = { defaultWrites += it },
        saveToTemplate = { _, _ -> savedEntry },
    )

    /** The intent extras the activity starts with: what a SavedStateHandle defaults to. */
    private fun launchExtras() = Bundle().apply { putBundle(SharedPayload.EXTRA, payload.toBundle()) }

    /** Save [handle] the way the activity does, parcel it, and restore a new handle from it. */
    private fun processDeath(handle: SavedStateHandle): SavedStateHandle {
        val saved = handle.savedStateProvider().saveState()
        val parcel = Parcel.obtain()
        val restored = try {
            parcel.writeBundle(saved)
            parcel.setDataPosition(0)
            parcel.readBundle(javaClass.classLoader)!!
        } finally {
            parcel.recycle()
        }
        return SavedStateHandle.createHandle(restored, launchExtras())
    }

    @Test
    fun `a share claimed by an editor template restores into the editor, not the sheet`() = runTest {
        val handle = SavedStateHandle.createHandle(null, launchExtras())
        viewModel(handle).onTemplateTapped(template("lit", "* %shared_url %?"))

        val restored = viewModel(processDeath(handle))

        assertEquals(ShareSheetUi(payload, ShareSheetState.InEditor("lit")), restored.ui.first())
        restored.leave()
        advanceUntilIdle()
        assertEquals(emptyList<SharedPayload>(), defaultWrites)
    }

    @Test
    fun `a one-tap save restores its confirmation`() = runTest {
        val handle = SavedStateHandle.createHandle(null, launchExtras())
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
    fun `an unclaimed share restores as an open sheet and leaving writes it once`() = runTest {
        val handle = SavedStateHandle.createHandle(null, launchExtras())
        viewModel(handle)

        val restored = viewModel(processDeath(handle))

        assertEquals(ShareSheetUi(payload, ShareSheetState.Open), restored.ui.first())
        restored.leave()
        advanceUntilIdle()
        assertEquals(listOf(payload), defaultWrites)
    }

    @Test
    fun `a share already left restores closed and is not written again`() = runTest {
        val handle = SavedStateHandle.createHandle(null, launchExtras())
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
        val handle = SavedStateHandle.createHandle(null, launchExtras())
        val second = SharedPayload(text = "Second", url = "https://example.com/b")
        viewModel(handle).onNewShare(second)
        advanceUntilIdle()

        val restored = viewModel(processDeath(handle))

        assertEquals(ShareSheetUi(second, ShareSheetState.Open), restored.ui.first())
    }
}

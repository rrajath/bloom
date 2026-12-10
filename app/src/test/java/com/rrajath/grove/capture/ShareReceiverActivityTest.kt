package com.rrajath.grove.capture

import android.content.Intent
import android.os.Bundle
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.testing.savedTextChars
import com.rrajath.grove.vault.TestVaultHook
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * [ShareReceiverActivity] end to end over a real directory vault
 * ([TestVaultHook]): each way of leaving the sheet or the Capture Editor it
 * hosts, judged by the files on disk and whether the activity finished.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, sdk = [34], qualifiers = "w411dp-h891dp")
class ShareReceiverActivityTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @get:Rule
    val compose = createEmptyComposeRule()

    private val app = ApplicationProvider.getApplicationContext<TestGroveApplication>()
    private var controller: ActivityController<ShareReceiverActivity>? = null

    private val literature = CaptureTemplate(
        id = "lit",
        name = "Literature",
        targetFile = "reading.org",
        location = TargetLocation.BottomOfFile,
        template = "* %shared_text\n%shared_url%?",
    )

    @Before
    fun setUp() {
        TestVaultHook.useDirectory(tmp.root)
        // The templates DataStore is process-wide: drop share templates an earlier test added.
        runBlocking {
            app.templatesRepository.templates.first()
                .filter { ShareTemplateRules.isShareCapable(it) }
                .forEach { app.templatesRepository.delete(it.id) }
        }
        waitReal(10_000) { app.vault.value != null }
    }

    @After
    fun tearDown() {
        controller?.let { c -> if (!c.get().isDestroyed) c.pause().stop().destroy() }
        TestVaultHook.reset()
    }

    private fun send(text: String) = Intent(app, ShareReceiverActivity::class.java)
        .setAction(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_TEXT, text)

    private fun launch(intent: Intent, saved: Bundle? = null): ActivityController<ShareReceiverActivity> =
        Robolectric.buildActivity(ShareReceiverActivity::class.java, intent)
            .let { if (saved == null) it.setup() else it.setup(saved) }
            .also { controller = it }

    /** Wall-clock wait: the share's writes run on real background dispatchers. */
    private fun waitReal(timeoutMillis: Long = 5_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMillis
        while (!condition()) {
            check(System.currentTimeMillis() < deadline) { "Condition still not satisfied after ${timeoutMillis}ms" }
            org.robolectric.shadows.ShadowLooper.idleMainLooper()
            compose.mainClock.advanceTimeByFrame()
            Thread.sleep(10)
        }
    }

    private fun file(name: String): String? = File(tmp.root, name).takeIf { it.isFile }?.readText()

    private fun awaitTag(tag: String) = waitReal(10_000) {
        compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    }

    private fun withTemplates(vararg templates: CaptureTemplate) = runBlocking {
        templates.forEach { app.templatesRepository.upsert(it) }
    }

    @Test
    fun stoppingTheOpenSheetSavesTheShareToTheDefaultOnce() {
        val c = launch(send("A thought worth keeping"))
        awaitTag("share_sheet")

        c.pause().stop()

        waitReal { file("inbox.org")?.contains("A thought worth keeping") == true }
        assertEquals(1, file("inbox.org")!!.split("A thought worth keeping").size - 1)
        assertTrue(c.get().isFinishing)
    }

    @Test
    fun dontSaveWritesNothingAndFinishes() {
        val c = launch(send("Throwaway"))
        awaitTag("share_dont_save")

        compose.onNodeWithTag("share_dont_save", useUnmergedTree = true).performClick()
        c.pause().stop()

        waitReal { c.get().isFinishing }
        assertNull(file("inbox.org"))
    }

    @Test
    fun theNoTemplatesCardSavesToTheDefaultAndOpensTemplateSettings() {
        val c = launch(send("Route me later"))
        awaitTag("share_no_templates")

        compose.onNodeWithTag("share_no_templates", useUnmergedTree = true).performClick()

        waitReal { file("inbox.org")?.contains("Route me later") == true }
        assertEquals("bloom://settings/templates", shadowOf(app).nextStartedActivity?.data?.toString())
        waitReal { c.get().isFinishing }
    }

    @Test
    fun editorSaveWritesTheTemplateTargetAndFinishes() {
        withTemplates(literature)
        val c = launch(send("Shared passage"))
        awaitTag("share_template_lit")

        compose.onNodeWithTag("share_template_lit", useUnmergedTree = true).performClick()
        awaitTag("capture_save")
        compose.onNodeWithTag("capture_save").performClick()

        waitReal { file("reading.org")?.contains("* Shared passage") == true }
        waitReal { c.get().isFinishing }
        assertNull(file("inbox.org"))
    }

    @Test
    fun editorDiscardWritesNothingAndFinishes() {
        withTemplates(literature)
        val c = launch(send("Not this one"))
        awaitTag("share_template_lit")

        compose.onNodeWithTag("share_template_lit", useUnmergedTree = true).performClick()
        awaitTag("capture_body_field")
        compose.onNodeWithText("×").performClick()
        waitReal { compose.onAllNodesWithText("Discard").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Discard").performClick()
        c.pause().stop()

        waitReal { c.get().isFinishing }
        assertNull(file("reading.org"))
        assertNull(file("inbox.org"))
    }

    @Test
    fun aNewShareWhileTheEditorIsOpenKeepsTheDraftAndShowsTheNewShare() {
        withTemplates(literature)
        val c = launch(send("First share"))
        awaitTag("share_template_lit")
        compose.onNodeWithTag("share_template_lit", useUnmergedTree = true).performClick()
        awaitTag("capture_body_field")

        c.newIntent(send("Second share"))

        waitReal { file("reading.org")?.contains("* First share") == true }
        awaitTag("share_sheet")
        assertTrue(compose.onAllNodesWithText("Second share", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        assertNull(file("inbox.org"))
    }

    @Test
    fun theEditorDraftSurvivesProcessDeath() {
        withTemplates(literature)
        val intent = send("Survives https://example.com/kept")
        val first = launch(intent)
        awaitTag("share_template_lit")
        compose.onNodeWithTag("share_template_lit", useUnmergedTree = true).performClick()
        awaitTag("capture_body_field")

        // Process death: the saved state outlives the activity and its view models.
        val saved = Bundle().also { first.saveInstanceState(it) }
        first.pause().stop().destroy()
        launch(intent, saved)

        awaitTag("capture_body_field")
        val field = compose.onNodeWithTag("capture_body_field").fetchSemanticsNode()
        val text = field.config.toString()
        assertTrue("draft lost the shared text: $text", text.contains("Survives"))
        assertTrue("draft lost the shared URL: $text", text.contains("https://example.com/kept"))
        assertNull(file("inbox.org"))
    }

    /** About 100,000 characters: on a device, three copies of this in saved state crashed `activityStopped`. */
    private val longArticle = "A paragraph of a long article that someone shared as its full text.\n".repeat(1_500)

    private fun assertShareNotInSavedState(c: ActivityController<ShareReceiverActivity>) {
        val saved = Bundle().also { c.saveInstanceState(it) }
        val chars = savedTextChars(saved)
        assertTrue("saved state holds $chars characters of text for a ${longArticle.length}-character share", chars < 10_000)
    }

    @Test
    fun aLongShareInTheEditorIsNotCopiedIntoSavedState() {
        withTemplates(literature)
        val c = launch(send("$longArticle https://example.com/long"))
        awaitTag("share_template_lit")
        compose.onNodeWithTag("share_template_lit", useUnmergedTree = true).performClick()
        awaitTag("capture_body_field")

        assertShareNotInSavedState(c)
    }

    @Test
    fun aLongShareInTheOpenSheetIsNotCopiedIntoSavedState() {
        val c = launch(send("$longArticle https://example.com/long"))
        awaitTag("share_sheet")

        assertShareNotInSavedState(c)
    }

    @Test
    fun aLongShareRestoresFromTheLaunchIntentAfterProcessDeath() {
        withTemplates(literature)
        val intent = send("Long read $longArticle https://example.com/long")
        val first = launch(intent)
        awaitTag("share_template_lit")
        compose.onNodeWithTag("share_template_lit", useUnmergedTree = true).performClick()
        awaitTag("capture_body_field")

        val saved = Bundle().also { first.saveInstanceState(it) }
        first.pause().stop().destroy()
        // The system hands the restored activity its original launch intent.
        launch(intent, saved)

        awaitTag("capture_body_field")
        val text = compose.onNodeWithTag("capture_body_field").fetchSemanticsNode().config.toString()
        assertTrue("draft lost the shared text", text.contains("Long read A paragraph"))
        assertTrue("draft lost the shared URL", text.contains("https://example.com/long"))
    }

    @Test
    fun aReplacingShareIsWhatRestoresAfterProcessDeath() {
        val launchIntent = send("First share")
        val c = launch(launchIntent)
        awaitTag("share_sheet")
        c.newIntent(send("Second share"))
        waitReal { compose.onAllNodesWithText("Second share", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }

        val saved = Bundle().also { c.saveInstanceState(it) }
        c.pause().stop().destroy()
        // The restored activity gets the launch intent back, not the replacing share's.
        launch(launchIntent, saved)

        awaitTag("share_sheet")
        assertTrue(compose.onAllNodesWithText("Second share", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        assertFalse(compose.onAllNodesWithText("First share", useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
    }
}

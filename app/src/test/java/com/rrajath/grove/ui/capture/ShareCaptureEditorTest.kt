package com.rrajath.grove.ui.capture

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.lifecycle.Lifecycle
import com.rrajath.grove.capture.CaptureContext
import com.rrajath.grove.capture.CaptureTemplate
import com.rrajath.grove.capture.SharedPayload
import com.rrajath.grove.capture.TargetLocation
import com.rrajath.grove.capture.TemplateKind
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.support.RobolectricScreenTestEnv
import com.rrajath.grove.ui.support.setGroveContent
import com.rrajath.grove.ui.support.waitUntilRealTime
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDateTime

/**
 * The Capture Editor opened from the share sheet: a draft filled in from the
 * share counts as content, so leaving keeps it even when the user typed
 * nothing (spec: "Prefilled share draft counts as content"), while an untitled
 * Roam draft still writes nothing. Assertions are on the vault's stored bytes.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h891dp")
class ShareCaptureEditorTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var env: RobolectricScreenTestEnv
    private val vm by lazy { env.captureViewModel() }

    private val payload = SharedPayload(text = "A good read", url = "https://example.com/a")

    private val literature = CaptureTemplate(
        id = "lit",
        name = "Literature",
        targetFile = "reading.org",
        location = TargetLocation.BottomOfFile,
        template = "* [[%shared_url][%shared_text]]\n%?",
    )

    private val roamNote = CaptureTemplate(
        id = "roam-lit",
        name = "Roam Literature",
        targetFile = "",
        location = TargetLocation.BottomOfFile,
        template = "",
        kind = TemplateKind.ROAM_NODE,
        roamDirectory = "roam",
        newFileTemplate = "#+title: %?\n\nSource: %shared_url",
    )

    @Before
    fun setUp() {
        env = RobolectricScreenTestEnv()
        env.fakeSettings.update { it.copy(vaultTreeUri = "content://grove-test-vault", roamFeaturesEnabled = true) }
        runBlocking {
            env.templatesRepository.upsert(literature)
            env.templatesRepository.upsert(roamNote)
        }
    }

    @After
    fun tearDown() {
        env.close()
    }

    private val flush = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    private fun editor(templateId: String, onClose: () -> Unit = {}, onSaved: (String?) -> Unit = {}) {
        composeRule.setGroveContent {
            CaptureEditorScreen(
                templateId = templateId,
                onClose = onClose,
                onSaved = onSaved,
                share = payload,
                flushRequests = flush,
                viewModel = vm,
            )
        }
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("capture_body_field").fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun reading(): String? = runBlocking { runCatching { env.store.read("reading.org") }.getOrNull() }

    private fun files(): Set<String> = runBlocking { env.store.list().map { it.name }.toSet() }

    @Test
    fun backWithoutTypingKeepsTheSharedDraft() {
        var saved = false
        editor("lit", onSaved = { saved = true })

        composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.onBackPressed() }

        composeRule.waitUntilRealTime { saved }
        composeRule.waitUntilRealTime { reading() != null }
        assertEquals("* [[https://example.com/a][A good read]]\n", reading())
    }

    @Test
    fun goingHomeWithoutTypingKeepsTheSharedDraft() {
        editor("lit")

        composeRule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)

        composeRule.waitUntilRealTime { reading() != null }
        assertEquals("* [[https://example.com/a][A good read]]\n", reading())
    }

    @Test
    fun aFlushRequestWritesTheUntouchedDraft() {
        editor("lit")

        flush.tryEmit(Unit)

        composeRule.waitUntilRealTime { reading() != null }
        assertEquals("* [[https://example.com/a][A good read]]\n", reading())
    }

    @Test
    fun anUntitledRoamShareDraftLeftInTheBackgroundWritesNothing() {
        val before = files()
        val inboxBefore = runBlocking { runCatching { env.store.read("inbox.org") }.getOrNull() }
        editor("roam-lit")

        composeRule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        // A sentinel queued behind anything ON_STOP started (same view model, same
        // draft lock, first come first served): once it lands, a Roam write would have too.
        vm.autosave(literature, "* sentinel", CaptureContext(now = LocalDateTime.of(2026, 12, 7, 9, 0)))
        composeRule.waitUntilRealTime { reading()?.contains("sentinel") == true }

        assertEquals(before + "reading.org", files())
        assertEquals(inboxBefore, runBlocking { runCatching { env.store.read("inbox.org") }.getOrNull() })
        assertTrue(files().none { it.startsWith("roam/") })
    }
}

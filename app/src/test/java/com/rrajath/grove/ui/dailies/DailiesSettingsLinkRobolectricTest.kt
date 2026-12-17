package com.rrajath.grove.ui.dailies

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.LayoutDirection
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.rrajath.grove.attach.AttachConfig
import com.rrajath.grove.capture.CaptureTemplate
import com.rrajath.grove.capture.TargetLocation
import com.rrajath.grove.capture.TemplateKind
import com.rrajath.grove.dailies.DailiesConfig
import com.rrajath.grove.dailies.DailyNoteLookup
import com.rrajath.grove.linkednotes.LinkedNotesScope
import com.rrajath.grove.settings.LinkedNotesSystem
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.capture.CaptureEditorScreen
import com.rrajath.grove.ui.nav.Routes
import com.rrajath.grove.ui.screens.settings.SettingSpecs
import com.rrajath.grove.ui.screens.settings.SettingsLinkedNotesScreen
import com.rrajath.grove.ui.screens.settings.dailiesLocationSettingsRoute
import com.rrajath.grove.ui.settingsScreen
import com.rrajath.grove.ui.support.RobolectricScreenTestEnv
import com.rrajath.grove.ui.support.waitUntilRealTime
import com.rrajath.grove.ui.theme.GroveTheme
import com.rrajath.grove.AppDispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate

/**
 * The Dailies not-set prompts' "Settings › Linked Notes" link
 * (`openspec/changes/linked-notes-folder-scope`, task 9.9, design §6a): tapping it in the
 * Dailies screen or in a Dailies capture opens Settings › Linked Notes with the Dailies
 * location row in view and named as the page's `highlight` (the row settings search
 * flashes). The NavHost registers the settings page with the app's own `settingsScreen`
 * and the link navigates to the app's own [dailiesLocationSettingsRoute]. The viewport is
 * short enough that the Dailies row starts off screen, so "in view" proves the scroll.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h640dp")
class DailiesSettingsLinkRobolectricTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var env: RobolectricScreenTestEnv
    private val vmScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private lateinit var nav: NavHostController

    private val dailiesRow = SettingSpecs.LinkedNotesDailiesLocation.testTag

    private val linkText = "Settings › Linked Notes"

    /** The prompt's text (the node holding the link) inside the prompt tagged [promptTag]. */
    private fun promptText(promptTag: String) =
        composeRule.onNode(hasText(linkText, substring = true) and hasAnyAncestor(hasTestTag(promptTag)), useUnmergedTree = true)

    /** Taps the middle of the link's glyphs, as a finger would. */
    private fun tapLink(promptTag: String) {
        val node = promptText(promptTag)
        val results = mutableListOf<TextLayoutResult>()
        node.fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action!!(results)
        val layout = results.single()
        val start = layout.layoutInput.text.text.indexOf(linkText)
        // The middle character's box: the link can wrap, so not the span's overall middle.
        val center = layout.getBoundingBox(start + linkText.length / 2).center
        node.performTouchInput { click(center) }
    }

    @Before
    fun setUp() {
        env = RobolectricScreenTestEnv()
        env.fakeSettings.update {
            it.copy(
                vaultTreeUri = "content://grove-test-vault",
                linkedNotesSystem = LinkedNotesSystem.ORG_ROAM,
                orgRoamFolder = "org-roam",
                orgRoamDailiesDirectory = null,
            )
        }
    }

    @After
    fun tearDown() {
        vmScope.cancel()
        env.close()
    }

    /** [prompt] is the start destination; its link navigates to the app's own route. */
    private fun host(
        direction: LayoutDirection,
        prompt: @androidx.compose.runtime.Composable (onLink: () -> Unit) -> Unit,
    ) {
        val initial = runBlocking { env.fakeSettings.settings.first() }
        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                GroveTheme {
                    nav = rememberNavController()
                    NavHost(nav, startDestination = "prompt") {
                        composable("prompt") { prompt { nav.navigate(dailiesLocationSettingsRoute()) } }
                        settingsScreen(Routes.SETTINGS_LINKED_NOTES, deepLink = true) {
                            // Seeded with the current settings, as the app's are loaded before Settings opens.
                            val settings by env.fakeSettings.settings.collectAsState(initial)
                            SettingsLinkedNotesScreen(
                                settings = settings,
                                state = LinkedNotesScope.of(settings, folderExists = { true }, attach = AttachConfig.Default).state,
                                directories = listOf("org-roam", "org-roam/daily"),
                                onBack = {}, onSetSystem = {}, onSetFolder = {}, onChangeFolder = {},
                                onSetShowBacklinks = {}, onSetShowSuggestions = {}, onSetOpenWholeFile = {},
                                onSetDailiesDirectory = {},
                            )
                        }
                    }
                }
            }
        }
    }

    private fun dailiesScreen(direction: LayoutDirection = LayoutDirection.Ltr, linkTo: String? = null) {
        val config = DailiesConfig.flow(env.fakeSettings.settings, flowOf(emptyList()), env.linkedNotesScope)
        val lookup = DailyNoteLookup(env.vaultFlow, config, vmScope, Dispatchers.IO)
        val dailies = DailiesViewModel(env.vaultFlow, config, AppDispatchers(), lookup)
        host(direction) { onLink ->
            DailyNoteScreen(
                initialDate = LocalDate.of(2026, 12, 16),
                onBack = {}, onOpenNote = {}, onOpenOutline = {},
                showBacklinks = false,
                roamSuggestionsEnabled = false,
                showPreface = true, showPropertyDrawers = true,
                readModeFontSize = com.rrajath.grove.settings.FontSizePreference.MEDIUM,
                editModeFontSize = com.rrajath.grove.settings.FontSizePreference.MEDIUM,
                capitalizeHeadings = true, highlightCurrentLine = false,
                onOpenDailiesSettings = linkTo?.let { route -> { nav.navigate(route) } } ?: onLink,
                dailiesViewModel = dailies,
                documentViewModel = env.documentViewModel(),
                editorViewModel = env.editorViewModel(),
            )
        }
        composeRule.waitUntilRealTime {
            composeRule.onAllNodesWithTag("dailies_location_not_set").fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun dailiesCapture(direction: LayoutDirection = LayoutDirection.Ltr) {
        runBlocking {
            env.templatesRepository.save(
                listOf(
                    CaptureTemplate(
                        id = "journal", name = "Journal", targetFile = "", location = TargetLocation.BottomOfFile,
                        template = "", kind = TemplateKind.DAILY, filenamePattern = "%<%Y-%m-%d>",
                        newFileTemplate = "#+title: %date\n\n* %time %?",
                    ),
                ),
            )
        }
        val vm = env.captureViewModel()
        host(direction) { onLink ->
            CaptureEditorScreen(
                templateId = "journal", onClose = {}, onSaved = {},
                onOpenDailiesSettings = onLink,
                viewModel = vm,
            )
        }
        composeRule.waitUntilRealTime {
            composeRule.onAllNodesWithTag("capture_dailies_location_not_set").fetchSemanticsNodes().isNotEmpty()
        }
    }

    /** Taps the prompt's link, then checks the page opened on the Dailies location row. */
    private fun tapLinkAndAssertDailiesRowRevealed(promptTag: String) {
        val before = runBlocking { env.store.snapshot() }
        tapLink(promptTag)
        composeRule.waitForIdle()

        assertEquals(
            "the page's highlight (the row settings search flashes) is the Dailies location",
            SettingSpecs.LinkedNotesDailiesLocation.id,
            nav.currentBackStackEntry?.arguments?.getString("highlight"),
        )
        composeRule.onNodeWithTag(dailiesRow, useUnmergedTree = true).assertIsDisplayed()
        assertEquals("following the link writes nothing", before, runBlocking { env.store.snapshot() })
    }

    @Test
    fun `the Dailies screen link opens Linked Notes on the Dailies location row`() {
        dailiesScreen()
        tapLinkAndAssertDailiesRowRevealed("dailies_location_not_set")
    }

    @Test
    fun `the Dailies screen link works in RTL`() {
        dailiesScreen(LayoutDirection.Rtl)
        tapLinkAndAssertDailiesRowRevealed("dailies_location_not_set")
    }

    @Test
    fun `the Dailies capture link opens Linked Notes on the Dailies location row`() {
        dailiesCapture()
        tapLinkAndAssertDailiesRowRevealed("capture_dailies_location_not_set")
    }

    @Test
    fun `the Dailies capture link works in RTL`() {
        dailiesCapture(LayoutDirection.Rtl)
        tapLinkAndAssertDailiesRowRevealed("capture_dailies_location_not_set")
    }

    @Test
    fun `TalkBack's click on the prompt follows the link`() {
        dailiesScreen()
        promptText("dailies_location_not_set").performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(SettingSpecs.LinkedNotesDailiesLocation.id, nav.currentBackStackEntry?.arguments?.getString("highlight"))
    }

    @Test
    fun `a tap on the prompt outside the link does nothing`() {
        dailiesScreen()
        promptText("dailies_location_not_set").performTouchInput { click(Offset(2f, centerY)) }
        composeRule.waitForIdle()
        assertEquals("prompt", nav.currentDestination?.route)
    }

    @Test
    fun `without the highlight the Dailies row starts off screen`() {
        // Control: proves the viewport is short enough that "in view" above means scrolled.
        dailiesScreen(linkTo = Routes.SETTINGS_LINKED_NOTES)
        tapLink("dailies_location_not_set")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(dailiesRow, useUnmergedTree = true).assertIsNotDisplayed()
    }
}

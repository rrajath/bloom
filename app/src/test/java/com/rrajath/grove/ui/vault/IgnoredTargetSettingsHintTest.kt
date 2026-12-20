package com.rrajath.grove.ui.vault

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.R
import com.rrajath.grove.attach.AttachConfig
import com.rrajath.grove.capture.TemplateKind
import com.rrajath.grove.linkednotes.LinkedNotesScope
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.capture.TemplateEditScreen
import com.rrajath.grove.ui.screens.settings.SettingsLinkedNotesScreen
import com.rrajath.grove.ui.screens.settings.SettingsSharingScreen
import com.rrajath.grove.ui.screens.settings.SettingsWidgetScreen
import com.rrajath.grove.ui.support.RobolectricScreenTestEnv
import com.rrajath.grove.ui.theme.GroveTheme
import com.rrajath.grove.vault.IgnorePatterns
import com.rrajath.grove.vault.JvmFileStore
import com.rrajath.grove.vault.Vault
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Task 6.4: each setting that picks a save target (capture template target, Dailies
 * folder, widget quick-add target, Sharing destination) says when the ignore rules hide
 * it, and the hint follows a rule change (a Settings edit or a new `.orgzlyignore` read
 * at sync, both of which rebuild the vault) without leaving the screen.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h2400dp")
class IgnoredTargetSettingsHintTest {

    @get:Rule
    val composeRule = createComposeRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val appName get() = context.getString(R.string.app_name)
    private val fileHint get() = context.getString(R.string.ignored_target_hint_file, appName)
    private val folderHint get() = context.getString(R.string.ignored_target_hint_folder, appName)

    private val env = RobolectricScreenTestEnv(vaultFiles = mapOf("inbox.org" to "* a\n"))

    @After
    fun tearDown() = env.close()

    /** The live vault with [rules] as its ignore list, as the app rebuilds it on a rule change. */
    private fun vaultWith(rules: String) = Vault(JvmFileStore(tmp.root, IgnorePatterns(rules)))

    private val vault by lazy { MutableStateFlow<Vault?>(vaultWith("")) }

    private fun show(content: @Composable () -> Unit) {
        composeRule.setContent {
            CompositionLocalProvider(LocalIgnoredTargetVault provides vault) {
                GroveTheme { content() }
            }
        }
        composeRule.waitForIdle()
    }

    private fun count(text: String) =
        composeRule.onAllNodes(hasText(text), useUnmergedTree = true).fetchSemanticsNodes().size

    /** No hint under [rules] that don't match, the hint once they do, and gone again after. */
    private fun assertHintFollowsRules(hint: String, ignoring: String) {
        assertEquals("hint shown for a target the rules don't hide", 0, count(hint))

        vault.value = vaultWith(ignoring)
        composeRule.waitForIdle()
        assertEquals("no hint for an ignored target", 1, count(hint))

        vault.value = vaultWith("archive/")
        composeRule.waitForIdle()
        assertEquals("hint stayed after the rule was removed", 0, count(hint))
    }

    @Test
    fun `sharing destination hint follows the rules`() {
        show {
            SettingsSharingScreen(
                settings = GroveSettings(shareTargetFile = "inbox"),
                onBack = {}, onOpenShareTargetPicker = {}, onSetShareInsertPlacement = {},
                onSetFetchSharedLinkTitles = {},
            )
        }
        assertHintFollowsRules(fileHint, ignoring = "inbox.org")
    }

    @Test
    fun `widget quick-add target hint follows the rules`() {
        show {
            SettingsWidgetScreen(
                settings = GroveSettings(quickAddTargetFile = "tasks/todo.org"),
                onBack = {}, onSetAgendaWidgetTransparency = {}, onSetAgendaWidgetDaysAhead = {},
                onSetAgendaWidgetShowFileName = {}, onSetAgendaWidgetShowTags = {},
                onSetAgendaWidgetShowPriority = {}, onSetAgendaWidgetFontSize = {},
                onOpenQuickAddTargetPicker = {},
            )
        }
        // A file inside an ignored folder is ignored too.
        assertHintFollowsRules(fileHint, ignoring = "tasks/")
    }

    @Test
    fun `dailies folder hint follows the rules`() {
        val settings = GroveSettings(orgRoamFolder = "org-roam", orgRoamDailiesDirectory = "daily")
        show {
            SettingsLinkedNotesScreen(
                settings = settings,
                state = LinkedNotesScope.of(settings, folderExists = { true }, attach = AttachConfig.Default).state,
                directories = listOf("org-roam", "org-roam/daily"),
                onBack = {}, onSetFolder = {}, onChangeFolder = {}, onSetShowBacklinks = {},
                onSetShowSuggestions = {}, onSetOpenWholeFile = {}, onSetDailiesDirectory = {},
            )
        }
        // The rule names the vault path (linked notes folder + Dailies subfolder), not the field's text.
        assertHintFollowsRules(folderHint, ignoring = "org-roam/daily/")
    }

    @Test
    fun `capture template target hint follows the rules`() {
        runBlocking { env.templatesRepository.templates.first() }
        val vm = env.templatesViewModel()
        // A new plain template targets inbox.org.
        show { TemplateEditScreen(templateId = "new", newKind = TemplateKind.PLAIN, onBack = {}, viewModel = vm) }
        assertHintFollowsRules(fileHint, ignoring = "inbox.org")
    }
}

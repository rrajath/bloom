package com.rrajath.grove.ui.screenshot

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.settings.ThemePreference
import com.rrajath.grove.sync.remote.CopyProgress
import com.rrajath.grove.sync.remote.CopyQuestions
import com.rrajath.grove.sync.remote.MoveOnSummary
import com.rrajath.grove.sync.remote.webdav.ConnectionFailure
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.screens.settings.AddressError
import com.rrajath.grove.ui.screens.settings.MoveOffFailure
import com.rrajath.grove.ui.screens.settings.MoveOffQuestions
import com.rrajath.grove.ui.screens.settings.MoveOffStart
import com.rrajath.grove.ui.screens.settings.MoveOffState
import com.rrajath.grove.ui.screens.settings.MoveOnSummaryContent
import com.rrajath.grove.ui.screens.settings.PendingChangesDialog
import com.rrajath.grove.ui.screens.settings.PendingPromptState
import com.rrajath.grove.ui.screens.settings.ServerChange
import com.rrajath.grove.ui.screens.settings.SettingsSyncScreen
import com.rrajath.grove.ui.screens.settings.SetupNotice
import com.rrajath.grove.ui.screens.settings.WebDavSetupContent
import com.rrajath.grove.ui.screens.settings.WebDavSetupState
import com.rrajath.grove.ui.theme.GroveTheme
import com.rrajath.grove.ui.theme.grove
import com.rrajath.grove.vault.VaultConfig
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Plates for Settings › Sync's storage choice, the WebDAV setup screen and leaving a server, in Bloom Light,
 * Bloom Dark, RTL, and Bloom Light at a 1.3 system font scale.
 *
 * Record goldens:  `./gradlew :app:recordRoborazziDebug`
 * Verify goldens:  `./gradlew :app:verifyRoborazziDebug`
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h891dp-xxhdpi")
class RemoteVaultSettingsScreenshotTest(private val variant: Variant) {

    enum class Variant(
        val suffix: String,
        val theme: ThemePreference,
        val direction: LayoutDirection,
        val fontScale: Float = 1f,
    ) {
        BLOOM_LIGHT("bloom_light", ThemePreference.BLOOMLIGHT, LayoutDirection.Ltr),
        BLOOM_DARK("bloom_dark", ThemePreference.BLOOMDARK, LayoutDirection.Ltr),
        BLOOM_LIGHT_RTL("bloom_light_rtl", ThemePreference.BLOOMLIGHT, LayoutDirection.Rtl),
        BLOOM_LIGHT_LARGE_FONT("bloom_light_font130", ThemePreference.BLOOMLIGHT, LayoutDirection.Ltr, fontScale = 1.3f),
    }

    companion object {
        private const val ROOT_TAG = "remote_vault_settings_screenshot_root"
        private val FORM = WebDavSetupState(
            address = "https://cloud.example.com/dav/notes", username = "alex", password = "secret-pwd",
        )

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun variants(): List<Array<Any>> = Variant.entries.map { arrayOf(it) }
    }

    @get:Rule
    val composeRule = createComposeRule()

    private val outDir get() = System.getProperty("roborazzi.output.dir") ?: "src/test/snapshots/images"

    private fun show(content: @Composable () -> Unit) {
        RuntimeEnvironment.setFontScale(variant.fontScale)
        composeRule.setContent {
            GroveTheme(theme = variant.theme) {
                CompositionLocalProvider(LocalLayoutDirection provides variant.direction) {
                    Box(Modifier.width(411.dp).height(891.dp).background(MaterialTheme.grove.bg).testTag(ROOT_TAG)) {
                        content()
                    }
                }
            }
        }
        composeRule.waitForIdle()
    }

    private fun plate(name: String, content: @Composable () -> Unit) {
        show(content)
        composeRule.onNodeWithTag(ROOT_TAG).captureRoboImage(filePath = "$outDir/${name}_${variant.suffix}.png")
    }

    @Composable
    private fun Sync(vault: VaultConfig) = SettingsSyncScreen(
        settings = GroveSettings(vaults = listOf(vault)),
        onBack = {}, onSetSyncMode = {}, onSetPeriodicMinutes = {}, onOpenSyncLog = {}, onSetVaultUri = {},
        server = "cloud.example.com · alex",
        remoteVaults = true,
    )

    @Composable
    private fun Setup(state: WebDavSetupState) = WebDavSetupContent(state, {}, {}, {}, {}, {}, {}, {}, {})

    @Test
    fun sync_local() = plate("sync_storage_local") {
        Sync(VaultConfig.local("content://com.android.externalstorage.documents/tree/primary%3ANotes"))
    }

    @Test
    fun sync_webdav() = plate("sync_storage_webdav") { Sync(VaultConfig.webDav()) }

    @Test
    fun setup_empty() = plate("webdav_setup_empty") { Setup(WebDavSetupState()) }

    @Test
    fun setup_works() = plate("webdav_setup_works") { Setup(FORM.copy(notice = SetupNotice.Works(42))) }

    @Test
    fun setup_failed() = plate("webdav_setup_failed") {
        Setup(FORM.copy(notice = SetupNotice.Failed(ConnectionFailure.SIGN_IN_REJECTED)))
    }

    @Test
    fun setup_public_http() = plate("webdav_setup_public_http") {
        Setup(FORM.copy(address = "http://cloud.example.com/dav", addressError = AddressError.PUBLIC_HTTP))
    }

    @Test
    fun setup_unencrypted_dialog() = dialogPlate("webdav_setup_unencrypted") {
        Setup(FORM.copy(address = "http://192.168.1.20:8080/dav", confirmHttp = true))
    }

    private fun dialogPlate(name: String, content: @Composable () -> Unit) {
        show(content)
        composeRule.onNode(isDialog()).captureRoboImage(filePath = "$outDir/${name}_${variant.suffix}.png")
    }

    private val summary = MoveOnSummary(onlyHere = 28, onlyOnServer = 14, onBoth = 2)

    @Test
    fun move_on_summary() = plate("server_move_on_summary") { MoveOnSummaryContent(summary, null, {}, {}) }

    @Test
    fun move_on_copying() = plate("server_move_on_copying") {
        MoveOnSummaryContent(summary, CopyProgress("projects/garden.org", 18, 44), {}, {})
    }

    @Composable
    private fun MoveOff(state: MoveOffState) = MoveOffStart(state, {}, {}, {}, {})

    @Test
    fun move_off_start() = plate("server_move_off_start") { MoveOff(MoveOffState(pending = 3, canSync = true)) }

    @Test
    fun move_off_blocked() = plate("server_move_off_blocked") {
        MoveOff(MoveOffState(pending = 0, conflicts = listOf("inbox.org")))
    }

    @Test
    fun move_off_failed() = plate("server_move_off_failed") {
        MoveOff(MoveOffState(pending = 0, failure = MoveOffFailure("projects/a:b.org")))
    }

    @Test
    fun move_off_questions() = plate("server_move_off_questions") {
        val questions = CopyQuestions(
            differing = listOf("inbox.org", "projects/garden.org"), casePairs = listOf(listOf("Ideas.org", "ideas.org")),
        )
        MoveOffQuestions(
            MoveOffState(pending = 0, questions = questions, keepsName = listOf("Ideas.org")), questions, {}, {}, {}, {},
        )
    }

    @Composable
    private fun Prompt(state: PendingPromptState) = PendingChangesDialog(state, {}, {}, {}, {})

    @Test
    fun change_address() = dialogPlate("server_change_address") {
        Prompt(PendingPromptState(ServerChange.ADDRESS, changes = 3, canExport = true, canSync = true))
    }

    @Test
    fun disconnect_pending() = dialogPlate("server_disconnect_pending") {
        Prompt(PendingPromptState(ServerChange.DISCONNECT, changes = 3, canExport = true, canSync = true))
    }

    @Test
    fun disconnect_clean() = dialogPlate("server_disconnect_clean") {
        Prompt(PendingPromptState(ServerChange.DISCONNECT, changes = 0))
    }

    @Test
    fun discard_confirm() = dialogPlate("server_discard_confirm") {
        Prompt(PendingPromptState(ServerChange.DISCONNECT, changes = 3, confirmDiscard = true))
    }
}

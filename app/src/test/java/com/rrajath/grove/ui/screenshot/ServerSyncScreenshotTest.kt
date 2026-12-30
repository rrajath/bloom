package com.rrajath.grove.ui.screenshot

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.settings.ThemePreference
import com.rrajath.grove.sync.SyncProblem
import com.rrajath.grove.sync.remote.NameCollision
import com.rrajath.grove.sync.remote.PendingChange
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.screens.HeldDeletesQuestion
import com.rrajath.grove.ui.screens.ServerSignInDialog
import com.rrajath.grove.ui.screens.ServerSyncBanners
import com.rrajath.grove.ui.screens.ServerSyncDetails
import com.rrajath.grove.ui.screens.ServerSyncIcon
import com.rrajath.grove.ui.screens.SkippedFiles
import com.rrajath.grove.ui.screens.serverStatusSummary
import com.rrajath.grove.ui.screens.settings.SettingsSyncScreen
import com.rrajath.grove.ui.theme.GroveTheme
import com.rrajath.grove.ui.theme.grove
import com.rrajath.grove.ui.vault.PendingFile
import com.rrajath.grove.ui.vault.ServerSyncState
import com.rrajath.grove.ui.vault.SyncProgress
import com.rrajath.grove.vault.VaultConfig
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Plates for the status of a server vault: icon, banners, detail sheet, mass-delete question,
 * password dialog and Settings › Sync, in Bloom Light, Bloom Dark and RTL.
 *
 * Record goldens:  `./gradlew :app:recordRoborazziDebug`
 * Verify goldens:  `./gradlew :app:verifyRoborazziDebug`
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = TestGroveApplication::class, qualifiers = "w411dp-h1400dp-xxhdpi")
class ServerSyncScreenshotTest(private val variant: Variant) {

    enum class Variant(val suffix: String, val theme: ThemePreference, val direction: LayoutDirection) {
        BLOOM_LIGHT("bloom_light", ThemePreference.BLOOMLIGHT, LayoutDirection.Ltr),
        BLOOM_DARK("bloom_dark", ThemePreference.BLOOMDARK, LayoutDirection.Ltr),
        BLOOM_LIGHT_RTL("bloom_light_rtl", ThemePreference.BLOOMLIGHT, LayoutDirection.Rtl),
    }

    companion object {
        private const val ROOT_TAG = "server_sync_screenshot_root"

        // A fixed day: "today" would change with the date the test runs on.
        private val SYNCED = LocalDateTime.of(2026, 12, 21, 14, 32)
            .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        private val PENDING = persistentListOf(
            PendingFile("inbox.org", PendingChange.EDITED),
            PendingFile("projects/bloom.org", PendingChange.NEW),
            PendingFile("archive/2024.org", PendingChange.DELETED),
        )
        private val OK = ServerSyncState(host = "cloud.example.com", lastSyncedAt = SYNCED)
        private val PAUSED = ServerSyncState(pending = PENDING, lastSyncedAt = SYNCED, isPaused = true)
        private val DELETED = List(12) { "journal/2026-12-%02d.org".format(it + 1) }.toImmutableList()

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun variants(): List<Array<Any>> = Variant.entries.map { arrayOf(it) }
    }

    @get:Rule
    val composeRule = createComposeRule()

    private val outDir get() = System.getProperty("roborazzi.output.dir") ?: "src/test/snapshots/images"

    private fun plate(name: String, background: @Composable () -> Color = { MaterialTheme.grove.bg }, content: @Composable () -> Unit) {
        composeRule.setContent {
            GroveTheme(theme = variant.theme) {
                CompositionLocalProvider(LocalLayoutDirection provides variant.direction) {
                    Box(Modifier.width(411.dp).background(background()).testTag(ROOT_TAG)) { content() }
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(ROOT_TAG).captureRoboImage(filePath = "$outDir/${name}_${variant.suffix}.png")
    }

    @Composable
    private fun Banners(state: ServerSyncState) = ServerSyncBanners(state, {}, {}, {}, {})

    @Test
    fun icons() = plate("server_sync_icons") {
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ServerSyncIcon(OK) {}
            ServerSyncIcon(OK.copy(pending = PENDING)) {}
            ServerSyncIcon(OK.copy(pending = PENDING, problem = SyncProblem.UNREACHABLE)) {}
            ServerSyncIcon(OK.copy(heldDeletes = DELETED)) {}
            ServerSyncIcon(OK.copy(pending = List(120) { PENDING[0] }.toImmutableList())) {}
        }
    }

    @Test
    fun banners() = plate("server_sync_banners") {
        Column(Modifier.padding(horizontal = 16.dp)) {
            for (problem in SyncProblem.entries) Banners(OK.copy(pending = PENDING, problem = problem))
            Banners(OK.copy(pending = PENDING, problem = SyncProblem.UNREACHABLE, isAutomatic = false))
            Banners(OK.copy(heldDeletes = DELETED))
            Banners(OK.copy(lastSyncedAt = null, progress = SyncProgress(18, 44, "projects/bloom.org")))
        }
    }

    @Test
    fun paused() = plate("server_sync_paused") {
        Column(Modifier.padding(horizontal = 16.dp)) {
            ServerSyncIcon(PAUSED) {}
            Banners(PAUSED)
        }
    }

    @Test
    fun details_paused() = plate("server_sync_details_paused", { MaterialTheme.grove.surface }) {
        ServerSyncDetails(PAUSED, {}, {}, {})
    }

    @Test
    fun settings_paused() = plate("server_sync_settings_paused") {
        Box(Modifier.height(480.dp)) {
            SettingsSyncScreen(
                settings = GroveSettings(vaults = listOf(VaultConfig.webDav())),
                onBack = {}, onSetSyncMode = {}, onSetPeriodicMinutes = {}, onOpenSyncLog = {}, onSetVaultUri = {},
                serverStatus = serverStatusSummary(PAUSED),
                remoteVaults = false,
            )
        }
    }

    @Test
    fun details_pending() = plate("server_sync_details_pending", { MaterialTheme.grove.surface }) {
        ServerSyncDetails(OK.copy(pending = PENDING), {}, {}, {})
    }

    @Test
    fun details_conflicts() = plate("server_sync_details_conflicts", { MaterialTheme.grove.surface }) {
        val conflicts = persistentListOf("agenda.org_archive", "data/3f/2504e0-4f89-11d3-9a0c-0305e82c3301/harbour photo.jpg", "inbox.org")
        ServerSyncDetails(OK.copy(pending = PENDING, conflicts = conflicts), {}, {}, {})
    }

    @Test
    fun details_synced_http() = plate("server_sync_details_synced_http", { MaterialTheme.grove.surface }) {
        ServerSyncDetails(OK.copy(host = "192.168.1.20:8080", isEncrypted = false), {}, {}, {})
    }

    @Test
    fun deletes() = plate("server_sync_deletes", { MaterialTheme.grove.surface }) {
        HeldDeletesQuestion(DELETED, { _, _ -> }, {})
    }

    @Test
    fun sign_in() = plate("server_sync_sign_in") {
        Box(Modifier.padding(24.dp)) { ServerSignInDialog(notSaved = false, {}, {}) }
    }

    @Test
    fun settings() = plate("server_sync_settings") {
        Box(Modifier.height(780.dp)) { Settings() }
    }

    @Composable
    private fun Settings() {
        SettingsSyncScreen(
            settings = GroveSettings(vaults = listOf(VaultConfig.webDav())),
            onBack = {}, onSetSyncMode = {}, onSetPeriodicMinutes = {}, onOpenSyncLog = {}, onSetVaultUri = {},
            server = "cloud.example.com · alex",
            serverStatus = serverStatusSummary(OK.copy(pending = PENDING)),
            remoteVaults = true,
        )
    }

    @Test
    fun skipped_files() = plate("server_sync_skipped_files") {
        Box(Modifier.height(420.dp)) {
            SkippedFiles(listOf(NameCollision(listOf("caf\u00e9.org", "cafe\u0301.org"), onServer = true)), {})
        }
    }

    @Test
    fun skipped_banner() = plate("server_sync_skipped_banner") {
        Column(Modifier.padding(horizontal = 16.dp)) {
            Banners(OK.copy(collisions = persistentListOf(NameCollision(listOf("a", "b"), onServer = true))))
        }
    }
}

package com.rrajath.grove.ui.screens.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.rrajath.grove.BuildConfig
import com.rrajath.grove.R
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.settings.SyncMode
import com.rrajath.grove.ui.components.SegmentedControl
import com.rrajath.grove.ui.newbadge.MarkNewFeatureSeen
import com.rrajath.grove.ui.newbadge.NewAnchors
import com.rrajath.grove.ui.newbadge.NewDot
import com.rrajath.grove.ui.theme.PlexMono
import com.rrajath.grove.ui.theme.PlexSans
import com.rrajath.grove.ui.theme.grove
import com.rrajath.grove.vault.VaultBackend

/** Settings § Sync. */
@Composable
fun SettingsSyncScreen(
    settings: GroveSettings,
    onBack: () -> Unit,
    onSetSyncMode: (SyncMode) -> Unit,
    onSetPeriodicMinutes: (Int) -> Unit,
    onOpenSyncLog: () -> Unit,
    onSetVaultUri: (String) -> Unit,
    onOpenWebDav: () -> Unit = {},
    /** Host and username of a remote vault's server; null until known. */
    server: String? = null,
    /** What the user calls that server; null for no name. */
    serverName: String? = null,
    /** Pending changes and last sync of a remote vault, in one line; null hides the row. */
    serverStatus: String? = null,
    onOpenServerStatus: () -> Unit = {},
    /** Replaces the vault on a server with a local folder. */
    onSwitchToFolder: () -> Unit = {},
    onDisconnect: () -> Unit = {},
    remoteVaults: Boolean = BuildConfig.REMOTE_VAULTS,
) {
    val c = MaterialTheme.grove
    val context = androidx.compose.ui.platform.LocalContext.current
    val folderPicker = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        // Switching the vault never releases the old folder's grant. If it ever does, it
        // needs the mirror of BackupFolderPermissions' check: never release a grant the
        // automatic backup (autoBackupTreeUri) still uses.
        if (uri != null) {
            context.contentResolver.takePersistableUriPermission(
                uri,
                android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
            onSetVaultUri(uri.toString())
        }
    }

    SettingsPageScaffold(title = stringResource(R.string.settings_page_sync_title), onBack = onBack) {
        val onServer = remoteVaults && settings.vault?.backend is VaultBackend.Remote
        if (remoteVaults) {
            MarkNewFeatureSeen(NewAnchors.SETTINGS_SYNC_WEBDAV)
            SectionLabel(stringResource(R.string.remote_storage_section))
            SettingsGroup {
                StorageChoiceRow(
                    label = stringResource(R.string.remote_storage_local),
                    hint = stringResource(R.string.remote_storage_local_hint),
                    selected = settings.vault?.backend is VaultBackend.Local,
                    onClick = {
                        // Changes the server doesn't have must not be left behind unasked.
                        if (onServer) onSwitchToFolder() else if (settings.vaultTreeUri == null) folderPicker.launch(null)
                    },
                )
                RowDivider()
                StorageChoiceRow(
                    label = SettingSpecs.SyncWebDav.labelText(),
                    hint = SettingSpecs.SyncWebDav.descriptionText().orEmpty(),
                    selected = onServer,
                    modifier = Modifier.settingAnchor(SettingSpecs.SyncWebDav),
                    badge = {
                        ExperimentalPill()
                        NewDot(NewAnchors.SETTINGS_SYNC_WEBDAV)
                    },
                    onClick = onOpenWebDav,
                )
            }
            Text(
                stringResource(R.string.remote_backup_note),
                fontFamily = PlexSans, fontSize = 12.sp, lineHeight = 1.5.em, color = c.ink2,
                modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 8.dp, bottom = 12.dp),
            )
        }
        if (onServer && serverStatus != null) {
            SectionLabel(stringResource(R.string.server_status_section))
            SettingsGroup {
                SettingsRow(
                    spec = SettingSpecs.SyncStatus, description = serverStatus, onClick = onOpenServerStatus,
                ) {
                    Text("›", fontFamily = PlexMono, fontSize = 14.sp, color = c.ink2)
                }
                RowDivider()
                SyncLogRow(onOpenSyncLog)
            }
            Spacer(Modifier.height(12.dp))
        }
        SettingsGroup {
            val vaultUri = settings.vaultTreeUri
            if (onServer) {
                SettingsRow(
                    label = stringResource(R.string.remote_server_row),
                    // Isolated, so a right-to-left layout doesn't reorder "host · user".
                    description = server?.let { "\u2066$it\u2069" },
                    descriptionContent = serverName?.let { name ->
                        {
                            Column {
                                Text("\u2068$name\u2069", fontFamily = PlexSans, fontSize = 12.sp, color = c.ink)
                                server?.let {
                                    Text(
                                        "\u2066$it\u2069", fontFamily = PlexSans, fontSize = 11.5.sp, color = c.ink3,
                                        modifier = Modifier.padding(top = 2.dp),
                                    )
                                }
                            }
                        }
                    },
                    onClick = onOpenWebDav,
                ) {
                    Text("›", fontFamily = PlexMono, fontSize = 14.sp, color = c.ink2)
                }
                RowDivider()
                SettingsRow(spec = SettingSpecs.SyncDisconnect, onClick = onDisconnect, destructive = true) {}
            } else if (settings.vault?.backend is VaultBackend.Remote) {
                // This build can't sync the vault. Its changes must not be left behind unasked.
                SettingsRow(
                    label = stringResource(R.string.remote_switch_folder),
                    description = stringResource(R.string.server_paused_title),
                    onClick = onSwitchToFolder,
                    modifier = Modifier.settingAnchor(SettingSpecs.SyncFolder),
                ) {
                    Text("›", fontFamily = PlexMono, fontSize = 14.sp, color = c.ink2)
                }
            } else {
                SettingsRow(spec = SettingSpecs.SyncFolder, onClick = { folderPicker.launch(null) }) {
                    Text(
                        vaultUri?.let { uriDisplayName(it) } ?: stringResource(R.string.settings_sync_folder_none),
                        fontFamily = PlexMono, fontSize = 12.sp, color = c.accent,
                    )
                }
            }
            // Full-width under the row, not in its label column (which the folder id
            // squeezes). Pulled 8dp up into the row's 14dp bottom padding, so it sits
            // 6dp under "Folder" and keeps a 14dp gap before the divider.
            if (vaultUri != null && com.rrajath.grove.vault.VaultProvider.isNonLocal(vaultUri)) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(start = 15.dp, end = 15.dp, bottom = 6.dp)
                        .offset(y = (-8).dp),
                ) {
                    com.rrajath.grove.ui.vault.ProviderWarningNote(vaultUri)
                }
            }
            RowDivider()
            Column(Modifier.settingAnchor(SettingSpecs.SyncAuto).padding(horizontal = 15.dp, vertical = 10.dp)) {
                Text(
                    SettingSpecs.SyncAuto.labelText(),
                    fontFamily = PlexSans, fontWeight = FontWeight.Medium,
                    fontSize = 14.5.sp, color = c.ink,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                SyncMode.entries.forEach { mode ->
                    val active = settings.syncMode == mode
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(9.dp))
                            .background(if (active) c.accentSoft else c.surface)
                            .clickable { onSetSyncMode(mode) }
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                    ) {
                        Text(
                            stringResource(mode.labelRes),
                            fontFamily = PlexSans,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            fontSize = 13.5.sp,
                            color = if (active) c.accent else c.ink,
                        )
                    }
                }
            }
            if (settings.syncMode == SyncMode.PERIODIC) {
                RowDivider()
                SettingsRow(spec = SettingSpecs.SyncInterval) {
                    SegmentedControl(
                        options = listOf(15, 30, 60).map { stringResource(R.string.settings_sync_interval_minutes, it) },
                        selectedIndex = when (settings.periodicSyncMinutes) {
                            15 -> 0
                            60 -> 2
                            else -> 1
                        },
                        onSelect = { onSetPeriodicMinutes(listOf(15, 30, 60)[it]) },
                        modifier = Modifier.width(180.dp),
                    )
                }
            }
            if (!onServer || serverStatus == null) {
                RowDivider()
                SyncLogRow(onOpenSyncLog)
            }
        }
    }
}

@Composable
private fun SyncLogRow(onOpenSyncLog: () -> Unit) {
    SettingsRow(spec = SettingSpecs.SyncLog, onClick = onOpenSyncLog) {
        Text("›", fontFamily = PlexMono, fontSize = 14.sp, color = MaterialTheme.grove.ink2)
    }
}

/** One place the notes can live. The 18dp ring fills to a 5dp `accent` ring when [selected]. */
@Composable
internal fun StorageChoiceRow(
    label: String,
    hint: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    badge: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    val c = MaterialTheme.grove
    Row(
        modifier
            .fillMaxWidth()
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 15.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(18.dp)
                .border(if (selected) 5.dp else 2.dp, if (selected) c.accent else c.line2, CircleShape),
        )
        Column(Modifier.weight(1f)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    label,
                    fontFamily = PlexSans, fontWeight = FontWeight.Medium, fontSize = 14.5.sp, color = c.ink,
                )
                badge?.invoke()
            }
            Text(
                hint,
                fontFamily = PlexSans, fontSize = 12.sp, color = c.ink2,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
    }
}

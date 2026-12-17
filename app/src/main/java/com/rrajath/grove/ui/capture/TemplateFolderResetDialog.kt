package com.rrajath.grove.ui.capture

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.rrajath.grove.R
import com.rrajath.grove.capture.TemplateFolderReset
import com.rrajath.grove.ui.theme.PlexSans
import com.rrajath.grove.ui.theme.grove

/**
 * The one-time notice after the first linked notes folder pick: which Roam node
 * templates saved outside the folder and now save to its root, each with its old
 * folder. Same shell as [com.rrajath.grove.ui.attach.AttachDirNoticeDialog]; OK is
 * the only choice and dismissing counts as OK.
 */
@Composable
fun TemplateFolderResetDialog(resets: List<TemplateFolderReset>, onOk: () -> Unit) {
    val c = MaterialTheme.grove
    val folder = resets.first().newFolder.ifEmpty { stringResource(R.string.settings_linked_notes_change_folder_vault_root) }
    AlertDialog(
        onDismissRequest = onOk,
        containerColor = c.surface,
        shape = RoundedCornerShape(24.dp),
        modifier = Modifier.testTag("template_folder_reset_notice"),
        title = {
            Text(
                stringResource(R.string.template_folder_reset_title),
                fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 19.sp, color = c.ink,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    stringResource(R.string.template_folder_reset_body, folder),
                    fontFamily = PlexSans, fontSize = 14.sp, lineHeight = 1.5.em, color = c.ink2,
                )
                resets.forEach { reset ->
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            reset.name,
                            fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = c.ink,
                        )
                        Text(
                            stringResource(R.string.template_folder_reset_item, reset.oldFolder, folder),
                            fontFamily = PlexSans, fontSize = 14.sp, lineHeight = 1.5.em, color = c.ink2,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onOk, modifier = Modifier.testTag("template_folder_reset_ok")) {
                Text(
                    stringResource(R.string.action_ok),
                    fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = c.accent,
                )
            }
        },
    )
}

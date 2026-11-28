package com.rrajath.grove.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.rrajath.grove.R
import com.rrajath.grove.ui.theme.PlexSans
import com.rrajath.grove.ui.theme.grove

/**
 * "Cancel this clock?": asked before a long-press on Read mode's running clock
 * chip cancels it (`org-clock-cancel`, nothing is logged). Same card as
 * [ClockSwitchDialog]; Leave it on changes nothing.
 */
@Composable
fun ClockCancelDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val c = MaterialTheme.grove
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val shape = RoundedCornerShape(22.dp)
        Column(
            Modifier
                .padding(horizontal = 22.dp)
                .fillMaxWidth()
                .shadow(18.dp, shape)
                .clip(shape)
                .background(c.surface)
                .border(1.dp, c.line2, shape)
                .padding(20.dp)
                .testTag("clock_cancel_dialog"),
        ) {
            Text(
                stringResource(R.string.clock_cancel_title),
                fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, color = c.ink,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                stringResource(R.string.clock_cancel_body),
                fontFamily = PlexSans, fontSize = 13.5.sp, lineHeight = 21.sp, color = c.ink2,
            )
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                DialogButton(stringResource(R.string.clock_cancel_keep), fg = c.ink2, bg = Color.Transparent, onClick = onDismiss)
                DialogButton(stringResource(R.string.clock_cancel_confirm), fg = c.red, bg = c.redSoft, onClick = onConfirm)
            }
        }
    }
}

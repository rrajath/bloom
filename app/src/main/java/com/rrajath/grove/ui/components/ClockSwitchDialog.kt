package com.rrajath.grove.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.os.ConfigurationCompat
import androidx.compose.ui.window.DialogProperties
import com.rrajath.grove.R
import com.rrajath.grove.clock.RunningClock
import com.rrajath.grove.org.OrgClock
import com.rrajath.grove.ui.components.clock.ClockFigure
import com.rrajath.grove.ui.theme.PlexMono
import com.rrajath.grove.ui.theme.PlexSans
import com.rrajath.grove.ui.theme.grove

/**
 * "Switch active clock?" (prototype `internal/org-clock-in-out`, A2): asked
 * before any clock-in while [current] runs on another heading. The two rows
 * name the task that stops, with its live session, and [targetTitle], which
 * starts at `0:00:00`. Confirming clocks in; Keep current changes nothing.
 */
@Composable
fun ClockSwitchDialog(
    current: RunningClock,
    targetTitle: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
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
                .padding(20.dp),
        ) {
            Text(
                stringResource(R.string.clock_switch_title),
                fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, color = c.ink,
            )
            Spacer(Modifier.height(8.dp))
            // i18n: org drawer name, never translated.
            val drawer = ":LOGBOOK:"
            val body = stringResource(R.string.clock_switch_body, drawer)
            Text(
                buildAnnotatedString {
                    val at = body.indexOf(drawer)
                    if (at < 0) {
                        append(body)
                    } else {
                        append(body.substring(0, at))
                        withStyle(SpanStyle(fontFamily = PlexMono, color = c.violet)) { append(drawer) }
                        append(body.substring(at + drawer.length))
                    }
                },
                fontFamily = PlexSans, fontSize = 13.5.sp, lineHeight = 21.sp, color = c.ink2,
            )
            Spacer(Modifier.height(14.dp))
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(c.surface2)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SwitchRow(
                    tag = stringResource(R.string.clock_switch_tag_out),
                    tagFg = c.amber, tagBg = c.amberSoft,
                    title = orgInlinePlainText(current.title),
                    timer = {
                        ClockFigure(
                            start = current.start,
                            closedMinutes = null,
                            color = c.amber,
                            fontSize = 12.5.sp,
                        )
                    },
                )
                SwitchRow(
                    tag = stringResource(R.string.clock_switch_tag_in),
                    tagFg = c.green, tagBg = c.greenSoft,
                    title = orgInlinePlainText(targetTitle),
                    timer = {
                        Text(OrgClock.hmmss(0), fontFamily = PlexMono, fontWeight = FontWeight.SemiBold, fontSize = 12.5.sp, color = c.green)
                    },
                )
            }
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                DialogButton(stringResource(R.string.clock_switch_keep), fg = c.ink2, bg = Color.Transparent, onClick = onDismiss)
                DialogButton(stringResource(R.string.clock_switch_confirm), fg = c.greenInk, bg = c.green, onClick = onConfirm)
            }
        }
    }
}

@Composable
private fun SwitchRow(tag: String, tagFg: Color, tagBg: Color, title: String, timer: @Composable () -> Unit) {
    val c = MaterialTheme.grove
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            tag.uppercase(ConfigurationCompat.getLocales(LocalConfiguration.current)[0] ?: java.util.Locale.ROOT),
            fontFamily = PlexSans, fontWeight = FontWeight.Bold, fontSize = 10.sp, letterSpacing = 0.4.sp, color = tagFg,
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(tagBg)
                .padding(horizontal = 6.dp, vertical = 2.dp),
        )
        Text(
            title,
            fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 12.5.sp, color = c.ink,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        timer()
    }
}

/** The clock dialogs' text button: 10dp radius, 14x9dp padding, 13sp semibold. */
@Composable
internal fun DialogButton(label: String, fg: Color, bg: Color, onClick: () -> Unit) {
    Text(
        label,
        fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = fg,
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp),
    )
}

package com.rrajath.grove.widget

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.widget.RemoteViews
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.glance.GlanceId
import androidx.glance.ColorFilter
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.AndroidRemoteViews
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionSendBroadcast
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.MainActivity
import com.rrajath.grove.R
import com.rrajath.grove.clock.ClockActionReceiver
import com.rrajath.grove.clock.RunningClock
import com.rrajath.grove.clock.toRunningClocks
import com.rrajath.grove.ui.components.orgInlinePlainText
import com.rrajath.grove.ui.nav.DeepLinks
import com.rrajath.grove.ui.nav.Routes
import com.rrajath.grove.ui.theme.GroveColors
import com.rrajath.grove.ui.theme.groveColorsFor
import com.rrajath.grove.ui.theme.systemDarkThemeSupported
import com.rrajath.grove.ui.vault.NoteRef
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.time.ZoneId

/**
 * Home-screen "Clock in/out" widget: the running clock's heading and its time
 * so far, with Clock out and Cancel, or "Not clocked in". The open clocks are
 * collected from the index inside the composition, as [LedgerWidget] collects
 * its rows (see its doc for why that placement matters); the elapsed time is a
 * RemoteViews Chronometer, which the launcher advances itself.
 *
 * The layout follows the widget's size ([SizeMode.Responsive]): one row when it
 * is one cell tall (the title only when there is width for it, icon-only
 * buttons), two rows when taller (title, then the time and the buttons, labeled
 * when wide enough).
 */
class ClockWidget : GlanceAppWidget() {

    override val sizeMode: SizeMode = SizeMode.Responsive(setOf(COMPACT, COMPACT_WIDE, TALL, TALL_WIDE))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val app = context.applicationContext as GroveApplication
        val dao = app.database.indexDao()
        val initialSettings = app.settingsRepository.settings.first()
        val initialClocks = dao.runningClocks().first().toRunningClocks()

        provideContent {
            val settings by app.settingsRepository.settings.collectAsState(initial = initialSettings)
            val clocks by remember { app.runningClockRows.map { rows -> rows.toRunningClocks() } }
                .collectAsState(initial = initialClocks)
            // Light/Dark/System like the Agenda widget: System follows the phone's night mode.
            val systemIsDark by app.systemNightMode.collectAsState()
            val theme = settings.themeSelection.resolve(systemIsDark, systemDarkThemeSupported)
            ClockTile(context, groveColorsFor(theme), clocks.firstOrNull(), ClockWidgetLayout.of(LocalSize.current))
        }
    }

    companion object {
        /** The default 2x1 tile. */
        val COMPACT = DpSize(110.dp, 57.dp)
        val COMPACT_WIDE = DpSize(ClockWidgetLayout.WIDE_MIN, 57.dp)
        val TALL = DpSize(110.dp, ClockWidgetLayout.TALL_MIN)
        val TALL_WIDE = DpSize(ClockWidgetLayout.WIDE_MIN, ClockWidgetLayout.TALL_MIN)
    }
}

/**
 * Which arrangement a widget of a given size gets. [tall]: two rows (title, then
 * time and buttons). [wide]: the compact row has room for the title, the tall
 * one for button labels.
 */
internal data class ClockWidgetLayout(val tall: Boolean, val wide: Boolean) {
    companion object {
        /** Two launcher cells tall, give or take the launcher's padding. */
        val TALL_MIN = 100.dp
        /** Room for the title beside the time and two buttons, or for two labeled buttons. */
        val WIDE_MIN = 220.dp

        fun of(size: DpSize): ClockWidgetLayout = ClockWidgetLayout(tall = size.height >= TALL_MIN, wide = size.width >= WIDE_MIN)
    }
}

@Composable
private fun ClockTile(context: Context, colors: GroveColors, clock: RunningClock?, layout: ClockWidgetLayout) {
    val open = if (clock != null) {
        val noteId = Routes.encode(NoteRef(clock.fileName, clock.lineIndex).encode())
        Intent(Intent.ACTION_VIEW, DeepLinks.note(noteId, mode = "read", isNew = false).toUri())
            .setClass(context, MainActivity::class.java)
    } else {
        Intent(context, MainActivity::class.java)
    }
    val tile = GlanceModifier
        .fillMaxSize()
        .cornerRadius(17.dp)
        .background(ColorProvider(colors.surface))
        .clickable(actionStartActivity(open))
    when {
        clock == null -> Row(
            tile.padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TimerMark(colors.ink3)
            Spacer(GlanceModifier.width(10.dp))
            Text(
                context.getString(R.string.widget_clock_not_clocked_in),
                maxLines = 1,
                style = TextStyle(color = ColorProvider(colors.ink3), fontSize = 13.5.sp),
                modifier = GlanceModifier.defaultWeight(),
            )
        }
        layout.tall -> Column(
            tile.padding(start = 14.dp, end = 10.dp, top = 12.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TimerMark(colors.green)
                Spacer(GlanceModifier.width(10.dp))
                Title(clock, colors, GlanceModifier.defaultWeight())
            }
            Spacer(GlanceModifier.defaultWeight())
            Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(GlanceModifier.defaultWeight()) { Chronometer(context, clock, colors) }
                ClockButtons(context, colors, clock, labeled = layout.wide)
            }
        }
        else -> Row(
            tile.padding(start = 14.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TimerMark(colors.green)
            Spacer(GlanceModifier.width(10.dp))
            Column(GlanceModifier.defaultWeight()) {
                if (layout.wide) Title(clock, colors)
                Chronometer(context, clock, colors)
            }
            ClockButtons(context, colors, clock, labeled = false)
        }
    }
}

/**
 * Vector drawables, not "◷" / "◼" text: launcher fonts may lack those glyphs
 * (the same tofu problem as the Capture widget's mark).
 */
@Composable
private fun TimerMark(tint: Color) {
    Image(
        provider = ImageProvider(R.drawable.ic_clock_timer),
        contentDescription = null,
        colorFilter = ColorFilter.tint(ColorProvider(tint)),
        modifier = GlanceModifier.size(18.dp),
    )
}

@Composable
private fun Title(clock: RunningClock, colors: GroveColors, modifier: GlanceModifier = GlanceModifier) {
    Text(
        orgInlinePlainText(clock.title),
        maxLines = 1,
        style = TextStyle(color = ColorProvider(colors.ink), fontSize = 13.5.sp, fontWeight = FontWeight.Medium),
        modifier = modifier,
    )
}

@Composable
private fun Chronometer(context: Context, clock: RunningClock, colors: GroveColors) {
    val chronometer = remember(clock.start, colors) { chronometerViews(context, clock, colors) }
    AndroidRemoteViews(chronometer)
}

/**
 * Clock out and Cancel, through [ClockActionReceiver] as the notification's buttons
 * are. Icon-only: 40dp targets (12dp radius), the filled stop in `green` and the
 * close in `red`. [labeled]: the app's button colors, Clock out `greenInk` on
 * `green` and Cancel `red` on `surface2`, 6dp apart.
 */
@Composable
private fun ClockButtons(context: Context, colors: GroveColors, clock: RunningClock, labeled: Boolean) {
    val out = actionSendBroadcast(ClockActionReceiver.intent(context, ClockActionReceiver.ACTION_CLOCK_OUT, clock))
    val cancel = actionSendBroadcast(ClockActionReceiver.intent(context, ClockActionReceiver.ACTION_CANCEL, clock))
    if (labeled) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            LabeledButton(
                R.drawable.ic_clock_stop, context.getString(R.string.widget_clock_out),
                fg = colors.greenInk, bg = colors.green, onClick = out,
            )
            Spacer(GlanceModifier.width(6.dp))
            LabeledButton(
                R.drawable.ic_clock_cancel, context.getString(R.string.widget_clock_cancel),
                fg = colors.red, bg = colors.surface2, onClick = cancel,
            )
        }
    } else {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(R.drawable.ic_clock_stop, context.getString(R.string.widget_clock_out), colors.green, 20.dp, out)
            IconButton(R.drawable.ic_clock_cancel, context.getString(R.string.widget_clock_cancel_description), colors.red, 18.dp, cancel)
        }
    }
}

@Composable
private fun IconButton(icon: Int, description: String, tint: Color, iconSize: Dp, onClick: Action) {
    Box(
        modifier = GlanceModifier
            .size(40.dp)
            .cornerRadius(12.dp)
            .clickable(onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Image(
            provider = ImageProvider(icon),
            contentDescription = null,
            colorFilter = ColorFilter.tint(ColorProvider(tint)),
            modifier = GlanceModifier.size(iconSize),
        )
    }
}

@Composable
private fun LabeledButton(icon: Int, label: String, fg: Color, bg: Color, onClick: Action) {
    Row(
        modifier = GlanceModifier
            .height(34.dp)
            .cornerRadius(10.dp)
            .background(ColorProvider(bg))
            .clickable(onClick)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            provider = ImageProvider(icon),
            contentDescription = null,
            colorFilter = ColorFilter.tint(ColorProvider(fg)),
            modifier = GlanceModifier.size(15.dp),
        )
        Spacer(GlanceModifier.width(5.dp))
        Text(
            label,
            maxLines = 1,
            style = TextStyle(color = ColorProvider(fg), fontSize = 12.sp, fontWeight = FontWeight.Medium),
        )
    }
}

/** A Chronometer counting from [clock]'s start, in the widget's muted ink. */
private fun chronometerViews(context: Context, clock: RunningClock, colors: GroveColors): RemoteViews =
    RemoteViews(context.packageName, R.layout.widget_clock_chronometer).apply {
        val start = (context.applicationContext as? GroveApplication)?.clockService?.startSeconds
            ?.displayStart(clock.start, clock.fileName) ?: clock.start
        val elapsedMillis = System.currentTimeMillis() -
            start.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        setChronometer(R.id.clock_chronometer, SystemClock.elapsedRealtime() - elapsedMillis, null, true)
        setTextColor(R.id.clock_chronometer, colors.ink2.toArgb())
    }

class ClockWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = ClockWidget()
}

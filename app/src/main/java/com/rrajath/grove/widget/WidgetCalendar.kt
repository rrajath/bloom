package com.rrajath.grove.widget

import android.content.Context
import android.content.Intent
import android.os.Build
import android.text.format.DateFormat
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.datastore.preferences.core.Preferences
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.actionParametersOf
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.Spacer
import androidx.glance.layout.width
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.state.GlanceStateDefinition
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.glance.text.FontFamily
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.MainActivity
import com.rrajath.grove.PerfTrace
import com.rrajath.grove.R
import com.rrajath.grove.data.PlannedNoteRow
import com.rrajath.grove.icon.AppIconManager
import com.rrajath.grove.org.DateLocales
import com.rrajath.grove.org.LocalDates
import com.rrajath.grove.org.uiDateLocale
import com.rrajath.grove.settings.AgendaCalendarView
import com.rrajath.grove.settings.FontSizePreference
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.settings.ThemeSelection
import com.rrajath.grove.settings.WeekStart
import com.rrajath.grove.traceEmissions
import com.rrajath.grove.ui.agenda.calendar.CalendarEntry
import com.rrajath.grove.ui.agenda.calendar.CalendarKind
import com.rrajath.grove.ui.agenda.calendar.CalendarProjection
import com.rrajath.grove.ui.agenda.calendar.CalendarRange
import com.rrajath.grove.ui.components.systemFirstDayOfWeek
import com.rrajath.grove.ui.nav.DeepLinks
import com.rrajath.grove.ui.theme.GroveColors
import com.rrajath.grove.ui.theme.groveColorsFor
import com.rrajath.grove.ui.theme.systemDarkThemeSupported
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.TextStyle as DayNameStyle
import com.rrajath.grove.widget.CalendarWidgetMetrics as M

private const val TAG = "GroveWidget" // i18n: log tag

/** The settings this widget reads, so an unrelated write doesn't redraw it (mirrors `WidgetPrefs`). */
private data class CalendarPrefs(
    val themeSelection: ThemeSelection,
    val syncIcon: Boolean,
    val transparency: Float,
    val fontSize: FontSizePreference,
    val weekStart: WeekStart,
    val showDone: Boolean,
) {
    constructor(s: GroveSettings) : this(
        s.themeSelection,
        s.syncAppIconWithTheme,
        s.agendaWidgetTransparency,
        s.agendaWidgetFontSize,
        s.weekStart,
        s.agendaCalendarShowDone,
    )
}

/**
 * Where a calendar widget reads its data from. The receivers use the app's own
 * singletons; tests pass fakes so a widget can be composed without the app's
 * process-start wiring.
 */
class CalendarWidgetSource(
    val settings: Flow<GroveSettings>,
    /** Planned notes, mapped once; in the app, [GroveApplication.widgetNotes], shared by every widget and size. */
    val notes: Flow<WidgetNotes>,
    val systemNightMode: StateFlow<Boolean>,
) {
    companion object {
        /** A source over raw rows, each emission mapped on its own (tests and previews). */
        fun fromRows(
            settings: Flow<GroveSettings>,
            plannedNotes: Flow<List<PlannedNoteRow>>,
            systemNightMode: StateFlow<Boolean>,
        ) = CalendarWidgetSource(settings, plannedNotes.map { WidgetNotes(it) }, systemNightMode)

        fun of(context: Context): CalendarWidgetSource {
            val app = context.applicationContext as GroveApplication
            val notes = app.widgetNotes.traceEmissions(PerfTrace.CALENDAR_WIDGET_NOTES)
            return CalendarWidgetSource(app.settingsRepository.settings, notes, app.systemNightMode)
        }
    }
}

/**
 * Home-screen calendar widget in one of the [CalendarWidgetLayout]s (mockup
 * `internal/calendar-view/widgets.html`). Each placed widget keeps its own page and
 * picked day in its Glance state, written by the header and day actions
 * (`CalendarWidgetActions.kt`) and resolved on every draw by
 * [CalendarWidgetState.resolve], so a widget drawn after process death shows its
 * page until the snap-back window ends, then today.
 */
class CalendarWidget(
    private val layout: CalendarWidgetLayout,
    private val source: (Context) -> CalendarWidgetSource = CalendarWidgetSource::of,
) : GlanceAppWidget() {

    override val sizeMode: SizeMode = SizeMode.Exact

    override val stateDefinition: GlanceStateDefinition<*> = PreferencesGlanceStateDefinition

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val data = source(context)
        val initialSettings = data.settings.first()
        DateLocales.uiOverride = initialSettings.uiDateLocale.toLocaleOverride()
        val initialNotes = data.notes.first()
        CalendarWidgetSnapBack.scheduleMidnight(context)

        WidgetSessions.track(id) { provideCalendar(context, data, initialSettings, initialNotes) }
    }

    private suspend fun provideCalendar(
        context: Context,
        data: CalendarWidgetSource,
        initialSettings: GroveSettings,
        initialNotes: WidgetNotes,
    ): Nothing {
        provideContent {
            val settingsFlow = remember { data.settings.distinctUntilChangedBy { CalendarPrefs(it) } }
            val settings by settingsFlow.collectAsState(initial = initialSettings)
            val notes by data.notes.collectAsState(initial = initialNotes)
            val systemIsDark by data.systemNightMode.collectAsState()
            SideEffect { PerfTrace.mark(PerfTrace.CALENDAR_WIDGET_DRAW) }

            // Resolved here rather than handed to the launcher as day/night colors: see LedgerWidget.
            val theme = settings.themeSelection.resolve(systemIsDark, systemDarkThemeSupported)
            val now = ZonedDateTime.now(CalendarWidgetStore.clock)
            val today = now.toLocalDate()
            val firstDay = remember(settings.weekStart) { CalendarRange.firstDay(settings.weekStart, systemFirstDayOfWeek()) }
            val page = CalendarWidgetState.resolve(CalendarWidgetKeys.read(currentState<Preferences>()), now, firstDay, layout)
            val metas = notes.metas
            val showDone = settings.agendaCalendarShowDone
            val entries = remember(metas, page.days, today, showDone) {
                try {
                    PerfTrace.section(PerfTrace.CALENDAR_WIDGET_PROJECTION) {
                        CalendarProjection.entries(metas, page.days, today, showDone)
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "failed to place calendar entries; showing none", e)
                    emptyMap()
                }
            }
            val ui = CalendarWidgetUi(
                context = context,
                layout = layout,
                colors = groveColorsFor(theme),
                scale = settings.agendaWidgetFontSize.scale,
                page = page,
                // Themed mipmaps only exist as <adaptive-icon> (API 26+), as in the Agenda widget.
                iconRes = AppIconManager.mipmapRes(settings.syncAppIconWithTheme && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O, theme),
                is24Hour = DateFormat.is24HourFormat(context),
            )

            Column(
                modifier = GlanceModifier
                    .fillMaxSize()
                    .cornerRadius(M.CARD_RADIUS.dp)
                    .background(ColorProvider(ui.colors.surface.copy(alpha = 1f - settings.agendaWidgetTransparency)))
                    .padding(
                        start = M.CARD_PADDING_SIDE.dp,
                        end = M.CARD_PADDING_SIDE.dp,
                        top = M.CARD_PADDING_TOP.dp,
                        bottom = M.CARD_PADDING_BOTTOM.dp,
                    ),
            ) {
                CalendarHeader(ui)
                val gap = GlanceModifier.padding(top = M.SECTION_GAP.dp)
                when (layout) {
                    CalendarWidgetLayout.MONTH_GRID, CalendarWidgetLayout.TWO_WEEK_GRID -> {
                        WeekdayRow(ui, gap)
                        BarsGrid(ui, entries, GlanceModifier.defaultWeight().padding(top = M.SECTION_GAP.dp))
                    }
                    CalendarWidgetLayout.MONTH_AGENDA -> {
                        WeekdayRow(ui, gap)
                        DotGrid(ui, entries, gap)
                        DayList(ui, metas, settings, entries, GlanceModifier.defaultWeight().padding(top = M.SECTION_GAP.dp))
                    }
                    CalendarWidgetLayout.WEEK_AGENDA -> {
                        WeekStrip(ui, entries, gap)
                        DayList(ui, metas, settings, entries, GlanceModifier.defaultWeight().padding(top = M.SECTION_GAP.dp))
                    }
                }
            }
        }
    }
}

/** What every part of a calendar widget needs, resolved once per draw. */
internal class CalendarWidgetUi(
    val context: Context,
    val layout: CalendarWidgetLayout,
    val colors: GroveColors,
    val scale: Float,
    val page: CalendarWidgetPage,
    val iconRes: Int,
    val is24Hour: Boolean,
) {
    val today: LocalDate get() = page.today

    /** Every Glance `Text` gets an explicit family: Glance can't load the bundled Plex fonts. */
    fun text(
        color: Color,
        size: Float,
        mono: Boolean = false,
        weight: FontWeight = FontWeight.Medium,
        align: TextAlign? = null,
        decoration: androidx.glance.text.TextDecoration? = null,
    ) = calendarTextStyle(color, size * scale, mono, weight, align, decoration)
}

/**
 * A calendar widget text style at [size] sp (already font-scaled). The family is
 * always explicit, since Glance can't load the bundled Plex fonts.
 *
 * Sans Medium is the `sans-serif-medium` family at Normal weight: Glance draws
 * `FontWeight.Medium` as a medium text appearance, then adds a span for an
 * explicit family after it, which wins and drew Medium text at regular weight.
 * Monospace has no medium face, so mono Medium stays as asked.
 */
internal fun calendarTextStyle(
    color: Color,
    size: Float,
    mono: Boolean = false,
    weight: FontWeight = FontWeight.Medium,
    align: TextAlign? = null,
    decoration: androidx.glance.text.TextDecoration? = null,
): TextStyle {
    val sansMedium = !mono && weight == FontWeight.Medium
    return TextStyle(
        color = ColorProvider(color),
        fontSize = size.sp,
        fontWeight = if (sansMedium) FontWeight.Normal else weight,
        fontFamily = when {
            mono -> FontFamily.Monospace
            sansMedium -> SANS_MEDIUM // i18n: font family name
            else -> FontFamily.SansSerif
        },
        textAlign = align,
        textDecoration = decoration,
    )
}

private val SANS_MEDIUM = FontFamily("sans-serif-medium") // i18n: font family name

class CalendarMonthWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = CalendarWidget(CalendarWidgetLayout.MONTH_GRID)
}

class CalendarMonthAgendaWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = CalendarWidget(CalendarWidgetLayout.MONTH_AGENDA)
}

class CalendarWeekAgendaWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = CalendarWidget(CalendarWidgetLayout.WEEK_AGENDA)
}

class CalendarTwoWeeksWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = CalendarWidget(CalendarWidgetLayout.TWO_WEEK_GRID)
}

/**
 * Opens the app on the Calendar tab in [view] at [date], with the Day Detail sheet
 * when [sheet]. Each date is its own data URI, so the launcher keeps one
 * PendingIntent per cell instead of collapsing them.
 */
internal fun calendarIntent(context: Context, view: AgendaCalendarView, date: LocalDate, sheet: Boolean): Intent =
    Intent(Intent.ACTION_VIEW, DeepLinks.calendar(view, date, sheet).toUri())
        .setClass(context, MainActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

/** The header's range title: the month and year, or the first and last visible days. */
internal fun calendarWidgetTitle(context: Context, page: CalendarWidgetPage): String =
    if (page.layout.view == AgendaCalendarView.MONTH) {
        LocalDates.format(page.range.month, "yMMMM", "MMMM yyyy")
    } else {
        context.getString(
            R.string.agenda_calendar_range,
            LocalDates.format(page.days.first(), "MMMd", "MMM d"),
            LocalDates.format(page.days.last(), "MMMd", "MMM d"),
        )
    }

/**
 * TalkBack text of a day cell or day pill: its full date, then today, selected
 * and the entry count when they apply.
 */
internal fun calendarCellDescription(context: Context, day: LocalDate, isToday: Boolean, isSelected: Boolean, count: Int): String {
    val date = LocalDates.format(day, "yMMMMEEEEd", "EEEE, MMMM d, yyyy")
    var text = if (isToday) context.getString(R.string.agenda_calendar_cell_today, date) else date
    if (isSelected) text = context.getString(R.string.calendar_widget_cell_selected, text)
    return if (count == 0) text else context.resources.getQuantityString(R.plurals.agenda_calendar_cell_items, count, text, count)
}

@Composable
private fun CalendarHeader(ui: CalendarWidgetUi) {
    val context = ui.context
    val page = ui.page
    Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        // The icon and title are one tap target into the Calendar tab, on this range.
        Row(
            modifier = GlanceModifier
                .defaultWeight()
                .clickable(actionStartActivity(calendarIntent(context, ui.layout.view, page.anchor, sheet = false))),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(
                provider = ImageProvider(ui.iconRes),
                contentDescription = context.getString(R.string.calendar_widget_open, context.getString(R.string.app_name)),
                modifier = GlanceModifier.size(M.ICON.dp).cornerRadius(M.ICON_RADIUS.dp),
            )
            Text(
                calendarWidgetTitle(context, page),
                modifier = GlanceModifier.defaultWeight().padding(start = M.HEADER_GAP.dp),
                maxLines = 1,
                style = ui.text(ui.colors.ink, M.TITLE_SP),
            )
        }
        Row(modifier = GlanceModifier.padding(start = M.HEADER_GAP.dp), verticalAlignment = Alignment.CenterVertically) {
            // Spacers, not padding: Glance draws a background under a view's own padding.
            val (previous, next) = pagingDescriptions(ui.layout.view)
            ArrowButton(ui, R.drawable.widget_arrow_prev, context.getString(previous), delta = -1)
            if (page.showToday) {
                Spacer(modifier = GlanceModifier.width(M.ACTION_GAP.dp))
                TodayButton(ui)
            }
            Spacer(modifier = GlanceModifier.width(M.ACTION_GAP.dp))
            ArrowButton(ui, R.drawable.widget_arrow_next, context.getString(next), delta = 1)
            Spacer(modifier = GlanceModifier.width(M.ACTION_GAP.dp))
            PlusButton(ui)
        }
    }
}

private fun pagingDescriptions(view: AgendaCalendarView): Pair<Int, Int> = when (view) {
    AgendaCalendarView.MONTH -> R.string.agenda_calendar_previous_month to R.string.agenda_calendar_next_month
    AgendaCalendarView.TWO_WEEKS -> R.string.agenda_calendar_previous_two_weeks to R.string.agenda_calendar_next_two_weeks
    AgendaCalendarView.WEEK -> R.string.agenda_calendar_previous_week to R.string.agenda_calendar_next_week
}

/**
 * A tinted drawable layer: these shapes stay round on API 23 to 30, where `cornerRadius` does nothing.
 * The tint is SRC_ATOP over a white shape, so a translucent [color] would show white through it:
 * it is flattened over [over], the color the shape sits on, first.
 */
internal fun GlanceModifier.shape(res: Int, color: Color, over: Color): GlanceModifier =
    background(ImageProvider(res), colorFilter = ColorFilter.tint(ColorProvider(color.flattenOver(over))))

/** This color composited over an opaque [base]. */
internal fun Color.flattenOver(base: Color): Color =
    if (alpha >= 1f) this else compositeOver(base.copy(alpha = 1f))

@Composable
private fun ArrowButton(ui: CalendarWidgetUi, arrow: Int, description: String, delta: Int) {
    Box(
        modifier = GlanceModifier
            .size(M.BUTTON.dp)
            .shape(R.drawable.widget_fill_r8, ui.colors.bg, ui.colors.surface)
            .clickable(
                actionRunCallback<CalendarPageAction>(
                    actionParametersOf(
                        CalendarWidgetParams.LAYOUT to ui.layout.storageKey,
                        CalendarWidgetParams.DELTA to delta,
                    ),
                ),
            ),
    ) {
        Box(
            modifier = GlanceModifier.fillMaxSize().shape(R.drawable.widget_stroke_r8, ui.colors.line, ui.colors.surface),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                provider = ImageProvider(arrow),
                contentDescription = description,
                modifier = GlanceModifier.size(M.ARROW.dp),
                colorFilter = ColorFilter.tint(ColorProvider(ui.colors.ink2)),
            )
        }
    }
}

@Composable
private fun TodayButton(ui: CalendarWidgetUi) {
    val context = ui.context
    Box(
        modifier = GlanceModifier
            .height(M.BUTTON.dp)
            .shape(R.drawable.widget_fill_r8, ui.colors.accentSoft, ui.colors.surface)
            .clickable(actionRunCallback<CalendarTodayAction>())
            .semantics { contentDescription = context.getString(R.string.agenda_calendar_today_description) },
    ) {
        Box(
            modifier = GlanceModifier
                .fillMaxHeight()
                .shape(R.drawable.widget_stroke_r8, ui.colors.accent, ui.colors.surface)
                .padding(horizontal = M.TODAY_PADDING.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                context.getString(R.string.agenda_calendar_today),
                maxLines = 1,
                style = ui.text(ui.colors.accent, M.TODAY_SP, mono = true),
            )
        }
    }
}

@Composable
private fun PlusButton(ui: CalendarWidgetUi) {
    val context = ui.context
    Box(
        modifier = GlanceModifier
            .size(M.BUTTON.dp)
            .shape(R.drawable.widget_fill_r8, ui.colors.accent, ui.colors.surface)
            .clickable(actionStartActivity(WidgetQuickAddActivity.intent(context)))
            .semantics { contentDescription = context.getString(R.string.calendar_widget_quick_add) },
        contentAlignment = Alignment.Center,
    ) {
        Text("+", style = ui.text(ui.colors.accentInk, M.PLUS_SP)) // i18n: a symbol, the same in every language
    }
}

/** The weekday letters over a grid, uppercased, in week-start order. */
@Composable
private fun WeekdayRow(ui: CalendarWidgetUi, modifier: GlanceModifier) {
    Row(modifier = modifier.fillMaxWidth()) {
        WeekStart.weekdays(ui.page.firstDay).forEach { weekday ->
            Text(
                weekdayLetter(ui, weekday),
                modifier = GlanceModifier.defaultWeight(),
                maxLines = 1,
                style = ui.text(ui.colors.ink3, M.WEEKDAY_SP, mono = true, align = TextAlign.Center),
            )
        }
    }
}

/** A weekday's narrow name in the UI language, uppercased. */
internal fun weekdayLetter(ui: CalendarWidgetUi, weekday: DayOfWeek): String =
    weekday.getDisplayName(DayNameStyle.NARROW, uiDateLocale()).uppercaseForWidget(ui.context.resources)

/** How a day's date number is drawn: its text color, whether it is bold, and today's circle color. */
internal data class DateStyle(val text: Color, val bold: Boolean, val circle: Color?)

/**
 * The accent-date rule, the one day marker all four calendar widgets draw: today
 * keeps its accent circle with accent-ink text; otherwise at least one open entry
 * makes the date bold in the accent color, and no entries or only done ones leave
 * it plain. The marker never varies by kind. [alpha] dims an outside-month day
 * with the rest of it.
 */
internal fun dateStyle(colors: GroveColors, entries: List<CalendarEntry>, isToday: Boolean, alpha: Float): DateStyle = when {
    isToday -> DateStyle(colors.accentInk.dim(alpha), bold = false, circle = colors.accent.dim(alpha))
    entries.any { !it.isDone } -> DateStyle(colors.accent.dim(alpha), bold = true, circle = null)
    else -> DateStyle(colors.ink.dim(alpha), bold = false, circle = null)
}

/** [day]'s date number as text in [style]: mono, Bold for an accent date, else Medium. */
internal fun CalendarWidgetUi.dateText(style: DateStyle, textSp: Float, align: TextAlign? = null) =
    text(style.text, textSp, mono = true, weight = if (style.bold) FontWeight.Bold else FontWeight.Medium, align = align)

/**
 * Top padding that centers a [lineDp] text line in a [sizeDp] box: a Glance
 * `Text` can't center itself vertically, and a wrapping Box would cost a view.
 */
internal fun centerPad(sizeDp: Float, lineDp: Float): Float = maxOf(0f, (sizeDp - lineDp) / 2f)

/**
 * A day's date number as one [sizeDp]-square `Text`, styled by [dateStyle]: today's
 * is the accent circle. [lineDp] is its text's line height, for [centerPad].
 * [alpha] dims an outside-month day.
 */
@Composable
internal fun DateNumber(
    ui: CalendarWidgetUi,
    day: LocalDate,
    entries: List<CalendarEntry>,
    sizeDp: Float,
    textSp: Float,
    lineDp: Float,
    alpha: Float,
) {
    val style = dateStyle(ui.colors, entries, day == ui.today, alpha)
    val base = GlanceModifier.size(sizeDp.dp)
    Text(
        day.dayOfMonth.toString(),
        modifier = (style.circle?.let { base.shape(R.drawable.widget_circle, it, ui.colors.surface) } ?: base)
            .padding(top = centerPad(sizeDp, lineDp).dp),
        maxLines = 1,
        style = ui.dateText(style, textSp, align = TextAlign.Center),
    )
}

/**
 * [text] as a bidi isolate (FSI ... PDI), so a time range or an untranslated
 * "+3 more" keeps its own order inside a right-to-left widget instead of being
 * reordered around it ("14:30-13:30").
 */
internal fun bidiIsolate(text: String): String = "\u2068$text\u2069"

/** This color at [alpha] of its own alpha: Glance has no subtree opacity, so dimming applies per color. */
internal fun Color.dim(alpha: Float): Color = if (alpha >= 1f) this else copy(alpha = this.alpha * alpha)

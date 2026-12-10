package com.rrajath.grove.widget

import android.content.Context
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.RemoteViews
import android.widget.TextView
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.compose
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.state.PreferencesGlanceStateDefinition
import com.rrajath.grove.data.PlannedNoteRow
import com.rrajath.grove.settings.GroveSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The calendar widget mockup's sample vault (`internal/calendar-view/widgets.html`,
 * `BASE_ITEMS`), as index rows: today is Sunday, Nov 29, 2026.
 */
internal object CalendarWidgetFixtures {
    val TODAY: LocalDate = LocalDate.of(2026, 11, 29)
    val ZONE: ZoneId = ZoneId.of("America/Los_Angeles")

    /** The mockup's default widget sizes: W1 fills a phone's home screen, the others are fixed heights. */
    fun defaultSize(layout: CalendarWidgetLayout): DpSize = when (layout) {
        CalendarWidgetLayout.MONTH_GRID -> DpSize(360.dp, 560.dp)
        CalendarWidgetLayout.MONTH_AGENDA -> DpSize(360.dp, 486.dp)
        CalendarWidgetLayout.WEEK_AGENDA -> DpSize(360.dp, 298.dp)
        CalendarWidgetLayout.TWO_WEEK_GRID -> DpSize(360.dp, 392.dp)
    }

    fun clockAt(time: String = "09:00", day: LocalDate = TODAY): Clock =
        Clock.fixed(ZonedDateTime.of(day, LocalTime.parse(time), ZONE).toInstant(), ZONE)

    private val DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd EEE", Locale.ENGLISH)

    /** `<2026-11-29 Sun 07:00-07:45>`, the form the index stores. */
    fun ts(date: String, time: String? = null, end: String? = null, repeater: String? = null): String {
        val d = LocalDate.parse(date)
        val clock = time?.let { " $it" + (end?.let { e -> "-$e" } ?: "") } ?: ""
        return "<${d.format(DAY)}$clock${repeater?.let { " $it" } ?: ""}>"
    }

    private var line = 0

    fun row(
        title: String,
        file: String,
        keyword: String? = null,
        scheduled: String? = null,
        deadline: String? = null,
        active: String? = null,
        priority: String? = null,
        lineIndex: Int = line++,
    ) = PlannedNoteRow(
        fileName = file,
        lineIndex = lineIndex,
        title = title,
        keyword = keyword,
        priority = priority,
        tags = "",
        inheritedTags = "",
        scheduled = scheduled,
        deadline = deadline,
        closed = null,
        activeTimestamps = active,
        createdAt = null,
        isDone = keyword == "DONE",
        lastModified = 0L,
    )

    /** `BASE_ITEMS`, one row per heading (the dual SCHEDULED + DEADLINE "Cut Bloom 1.14 beta" is one). */
    val rows: List<PlannedNoteRow> by lazy {
        line = 0
        listOf(
            row("Renew passport", "travel.org", "TODO", deadline = ts("2026-11-24"), priority = "A"),
            row("Book Kyoto ryokan", "travel.org", "TODO", scheduled = ts("2026-11-25")),
            row("Call the dentist to reschedule", "inbox.org", "TODO", scheduled = ts("2026-11-26")),
            row("Reply to Priya about the offsite", "inbox.org", "TODO", scheduled = ts("2026-11-27", "10:00", "10:45")),
            row("Piranesi", "reading.org", "TODO", scheduled = ts("2026-11-28")),
            row("Farmers market run", "inbox.org", "DONE", scheduled = ts("2026-11-28")),
            row("Coffee with Sam", "journal.org", active = ts("2026-11-26", "15:00", "16:00")),
            row("Pick up dry cleaning", "inbox.org", "TODO", scheduled = ts("2026-11-29")),
            row("Morning park run", "journal.org", "TODO", scheduled = ts("2026-11-29", "07:00", "07:45")),
            row("Sunday brunch w/ Maya", "journal.org", active = ts("2026-11-29", "11:00", "12:30")),
            row("Outline calendar view specs", "work.org", "TODO", scheduled = ts("2026-11-29", "16:00", "17:30")),
            row("Read Piranesi Ch. 4", "reading.org", "TODO", scheduled = ts("2026-11-29", "21:00", "22:00")),
            row("Team standup", "work.org", active = ts("2026-11-30", "09:30", "10:30")),
            row("Call insurance agent", "inbox.org", "TODO", scheduled = ts("2026-11-30", "12:00")),
            row("Submit Q4 expense receipts", "work.org", "TODO", deadline = ts("2026-11-30"), priority = "A"),
            row("Design review: Agenda calendar", "work.org", active = ts("2026-12-01", "14:00", "15:30")),
            row("Sync check-in w/ Alex", "work.org", "TODO", scheduled = ts("2026-12-01", "14:30", "15:30")),
            row("Cut Bloom 1.14 beta", "work.org", "NEXT", scheduled = ts("2026-12-01"), deadline = ts("2026-12-03"), priority = "B"),
            row("Buy saffron for paella", "recipes.org", "TODO", scheduled = ts("2026-12-02")),
            row("Compose calendar grid spike", "work.org", "TODO", scheduled = ts("2026-12-02", "09:00", "11:30")),
            row("Send signed contract", "work.org", "TODO", deadline = ts("2026-12-02", "15:00"), priority = "A"),
            row("Dentist appointment", "inbox.org", active = ts("2026-12-03", "13:30", "14:30")),
            row("Update Play Store screenshots", "work.org", "TODO", scheduled = ts("2026-12-03")),
            row("Bike tune-up drop-off", "inbox.org", active = ts("2026-12-03")),
            row("Review RTL calendar strings", "work.org", "TODO", scheduled = ts("2026-12-03")),
            row("Strength session", "journal.org", "TODO", scheduled = ts("2026-12-03", "18:00", "19:15")),
            row("Weekly review", "inbox.org", "TODO", scheduled = ts("2026-11-27", repeater = "+1w")),
            row("Coffee drop-in w/ Dev", "journal.org", active = ts("2026-12-04", "10:30")),
            row("Paella night at home", "recipes.org", active = ts("2026-12-04", "19:00", "21:00")),
            row("Mt. Tamalpais ridge hike", "journal.org", active = ts("2026-12-05", "08:30", "12:00")),
            row("Lock in Japan spring airfare", "travel.org", "TODO", deadline = ts("2026-12-07"), priority = "A"),
            row("Run 10k-note macrobenchmark", "work.org", "TODO", scheduled = ts("2026-12-08", "10:00", "11:30")),
            row("Book club: Piranesi discussion", "reading.org", active = ts("2026-12-09", "18:30", "20:00")),
            row("Dinner with Priya", "journal.org", active = ts("2026-12-10", "19:00", "20:30")),
            row("Test Syncthing conflict copy flow", "work.org", "TODO", scheduled = ts("2026-12-10")),
            row("Order dog heartworm refill", "inbox.org", "TODO", deadline = ts("2026-12-10")),
            row("Draft Bloom 1.14 release post", "work.org", "TODO", scheduled = ts("2026-12-11", "11:00", "12:30")),
            row("Android Dev Summit (Day 1)", "work.org", active = ts("2026-12-14")),
            row("Android Dev Summit (Day 2)", "work.org", active = ts("2026-12-15")),
            row("Android Dev Summit (Day 3)", "work.org", active = ts("2026-12-16")),
            row("Ship holiday packages", "inbox.org", "TODO", deadline = ts("2026-12-16"), priority = "B"),
            row("Car 30k-mile service", "inbox.org", active = ts("2026-12-18", "09:00", "11:00")),
            row("Winter solstice dinner", "journal.org", active = ts("2026-12-21")),
            row("Annual org-mode archive & review", "journal.org", "TODO", scheduled = ts("2026-12-28")),
            row("Confirm apartment lease renewal", "inbox.org", "TODO", deadline = ts("2026-12-31"), priority = "A"),
            row("Q1 roadmap kickoff", "work.org", active = ts("2027-01-04", "10:00", "11:00")),
            row("Pay Kyoto ryokan deposit", "travel.org", "TODO", deadline = ts("2027-01-08")),
        )
    }

    /** The first and last day any calendar layout draws on the fixtures' date: November's grid runs Sun Nov 1 to Sat Dec 12. */
    private val BUDGET_FIRST: LocalDate = LocalDate.of(2026, 11, 1)
    private val BUDGET_LAST: LocalDate = LocalDate.of(2026, 12, 12)

    /**
     * Entries per day for the view-budget content, cycling by day of month: days
     * with 0, 1, 2 and 4 dots. Only [TODAY]'s two weeks hold any, the range every
     * layout draws: Month and day agenda already passes Glance's view cap at about
     * one entry on every day of its six weeks (see [worstCaseRows]).
     */
    private val BUDGET_DAY_COUNTS = listOf(0, 1, 2, 4)

    /** Entries on [TODAY] in the view-budget content: more than any cell shows, so pills overflow into "+N more". */
    const val BUDGET_OVERFLOW_COUNT = 10

    /**
     * The view-budget test's standard content (not the mockup's): every drawn day
     * from [TODAY] on holds entries per [BUDGET_DAY_COUNTS], [TODAY] holds [BUDGET_OVERFLOW_COUNT],
     * and the kinds rotate (scheduled, deadline, timed event, done) so every dot
     * color and pill form shows. Changing it changes the counts, so regenerate
     * `widget-view-budget.txt` after an edit.
     */
    val budgetRows: List<PlannedNoteRow> by lazy {
        budgetContent { day -> if (day.isBefore(TODAY)) 0 else BUDGET_DAY_COUNTS[day.dayOfMonth % BUDGET_DAY_COUNTS.size] }
    }

    /**
     * "Today" for the worst case: January 2027 starts on a Friday, so its grid spans
     * six weeks whether the week starts on Sunday (Dec 27 to Feb 6) or Monday
     * (Dec 28 to Feb 7). November 2026, the fixtures' month, spans only five.
     */
    val WORST_TODAY: LocalDate = LocalDate.of(2027, 1, 13)
    private val WORST_FIRST: LocalDate = LocalDate.of(2026, 12, 27)
    private val WORST_LAST: LocalDate = LocalDate.of(2027, 2, 7)

    /** Open entries on every day of the worst case: more than any cell shows, so every cell overflows. */
    const val WORST_DAY_COUNT = 8

    /**
     * The busiest page a calendar widget can draw, with the clock at [WORST_TODAY]:
     * [WORST_DAY_COUNT] open entries on every drawn day of a six-week month. Glance
     * 1.2 allows a layout (and each list item) at most 500 view ids and throws
     * "There are too many views" past that, so the launcher shows its error
     * placeholder instead of the widget.
     */
    val worstCaseRows: List<PlannedNoteRow> by lazy {
        entriesPerDay(WORST_FIRST, WORST_LAST, open = true) { WORST_DAY_COUNT }
    }

    private fun budgetContent(countFor: (LocalDate) -> Int): List<PlannedNoteRow> =
        entriesPerDay(BUDGET_FIRST, BUDGET_LAST, open = false) { day -> if (day == TODAY) BUDGET_OVERFLOW_COUNT else countFor(day) }

    /**
     * [countFor] entries on each day from [first] to [last], kinds rotating
     * (scheduled, deadline, timed event, then done unless [open]).
     */
    private fun entriesPerDay(first: LocalDate, last: LocalDate, open: Boolean, countFor: (LocalDate) -> Int): List<PlannedNoteRow> {
        var index = 0
        val kinds = if (open) 3 else 4
        return generateSequence(first) { it.plusDays(1) }.takeWhile { !it.isAfter(last) }.flatMap { day ->
            val date = day.toString()
            (0 until countFor(day)).map { j ->
                val title = "Budget item $date #$j"
                when (j % kinds) {
                    0 -> row(title, "budget.org", "TODO", scheduled = ts(date), lineIndex = index++)
                    1 -> row(title, "budget.org", "TODO", deadline = ts(date), priority = "A", lineIndex = index++)
                    2 -> row(title, "budget.org", active = ts(date, "10:00", "11:00"), lineIndex = index++)
                    else -> row(title, "budget.org", "DONE", scheduled = ts(date), lineIndex = index++)
                }
            }
        }.toList()
    }

    /** The mockup draws done items, so the plates do too. */
    val settings = GroveSettings(agendaCalendarShowDone = true)

    fun use24HourClock(context: Context) {
        Settings.System.putString(context.contentResolver, Settings.System.TIME_12_24, "24")
    }

    fun source(
        dark: Boolean = false,
        rows: List<PlannedNoteRow> = this.rows,
        settings: GroveSettings = this.settings,
    ) = CalendarWidgetSource.fromRows(
        settings = flowOf(settings),
        plannedNotes = flowOf(rows),
        systemNightMode = MutableStateFlow(dark),
    )

    /**
     * The widget's views as a launcher would show them: a fresh [CalendarWidget]
     * composed over [glanceId]'s stored state at [size], applied into a host laid
     * out at that size.
     */
    fun render(
        context: Context,
        glanceId: GlanceId,
        layout: CalendarWidgetLayout,
        source: CalendarWidgetSource,
        size: DpSize = defaultSize(layout),
        rtl: Boolean = false,
    ): View = renderWidget(context, CalendarWidget(layout) { source }, glanceId, size, rtl)

    /**
     * Any widget's views as a launcher would show them: [widget] composed over
     * [glanceId]'s stored state at [size], applied into a host laid out at that
     * size, with its list rows bound.
     */
    fun renderWidget(
        context: Context,
        widget: GlanceAppWidget,
        glanceId: GlanceId,
        size: DpSize,
        rtl: Boolean = false,
    ): View = runBlocking {
        val state = getAppWidgetState(context, PreferencesGlanceStateDefinition, glanceId)
        val views = widget.compose(context, glanceId, size = size, state = state)
        val density = context.resources.displayMetrics.density
        val w = (size.width.value * density).toInt()
        val h = (size.height.value * density).toInt()
        val host = FrameLayout(context).apply {
            layoutDirection = if (rtl) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        }
        host.addView(views.apply(context, host))
        attachListItems(views, host)
        host.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        host.layout(0, 0, w, h)
        host
    }

    /**
     * `RemoteViews.FLAG_WIDGET_IS_COLLECTION_CHILD` (hidden): the launcher's collection
     * adapter sets it on every list item, and without it RemoteViews drops the item's
     * fill-in click responses, so a tap inside a list item would do nothing here.
     */
    private const val FLAG_WIDGET_IS_COLLECTION_CHILD = 2
    private val addFlags = RemoteViews::class.java.getDeclaredMethod("addFlags", Int::class.javaPrimitiveType).apply { isAccessible = true }

    /**
     * Robolectric leaves a RemoteViews list without its adapter, so the composed items
     * (Glance's SetRemoteCollectionItemListAdapterAction) are bound by hand: each item
     * view is applied the way the launcher would, so the plates show the agenda rows.
     */
    private fun attachListItems(views: RemoteViews, host: View) {
        val actions = RemoteViews::class.java.getDeclaredField("mActions").apply { isAccessible = true }
            .get(views) as? List<*> ?: return
        val lists = host.allViews().filterIsInstance<AbsListView>()
        actions.filterNotNull().filter { it.javaClass.simpleName == "SetRemoteCollectionItemListAdapterAction" }.forEach { action ->
            val viewId = generateSequence<Class<*>>(action.javaClass) { it.superclass }
                .firstNotNullOf { c -> c.declaredFields.firstOrNull { it.name == "mViewId" || it.name == "viewId" } }
                .apply { isAccessible = true }.getInt(action)
            val items = action.javaClass.getDeclaredField("mItems").apply { isAccessible = true }
                .get(action) as RemoteViews.RemoteCollectionItems
            val list = lists.firstOrNull { it.id == viewId } ?: return@forEach
            @Suppress("UNCHECKED_CAST")
            (list as android.widget.AdapterView<android.widget.ListAdapter>).adapter = object : BaseAdapter() {
                override fun getCount() = items.itemCount
                override fun getItem(position: Int) = items.getItemView(position)
                override fun getItemId(position: Int) = items.getItemId(position)
                override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
                    items.getItemView(position).also { addFlags.invoke(it, FLAG_WIDGET_IS_COLLECTION_CHILD) }.apply(parent.context, parent)
            }
        }
    }

    fun View.texts(): List<String> = when (this) {
        is TextView -> listOf(text.toString())
        is ViewGroup -> (0 until childCount).flatMap { getChildAt(it).texts() }
        else -> emptyList()
    }

    fun View.allViews(): List<View> = listOf(this) + if (this is ViewGroup) (0 until childCount).flatMap { getChildAt(it).allViews() } else emptyList()

    /** The view TalkBack would announce as [prefix]..., climbing to the view that handles the tap. */
    fun View.clickableDescribed(prefix: String): View {
        val described = allViews().firstOrNull { it.contentDescription?.startsWith(prefix) == true }
            ?: error("no view described as \"$prefix...\" in ${allViews().mapNotNull { it.contentDescription }}")
        var v: View = described
        while (!v.hasOnClickListeners()) v = v.parent as? View ?: error("\"$prefix\" has no clickable ancestor")
        return v
    }
}

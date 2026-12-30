package com.rrajath.grove.widget

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import com.rrajath.grove.org.CookieRecount
import com.rrajath.grove.ui.components.GroveDropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.R
import com.rrajath.grove.capture.CaptureInserter
import com.rrajath.grove.org.DateShorthandParser
import com.rrajath.grove.org.OrgDocument
import com.rrajath.grove.org.OrgHeadline
import com.rrajath.grove.org.OrgKeywords
import com.rrajath.grove.org.OrgMutations
import com.rrajath.grove.org.OrgParser
import com.rrajath.grove.org.OrgTimestamp
import com.rrajath.grove.org.PlanningDates
import com.rrajath.grove.org.ShorthandParse
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.settings.SettingsSource
import com.rrajath.grove.vault.Vault
import com.rrajath.grove.ui.components.PlanningDatesScreen
import com.rrajath.grove.ui.theme.GroveTheme
import com.rrajath.grove.ui.theme.resolveForSystem
import com.rrajath.grove.ui.theme.PlexMono
import com.rrajath.grove.ui.theme.PlexSans
import com.rrajath.grove.ui.theme.grove
import com.rrajath.grove.ui.vault.headlineAtLine
import com.rrajath.grove.ui.vault.IgnoredTarget
import com.rrajath.grove.ui.util.resolve
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * Host for the widget's "+" button: a small composer overlaid on whatever app the
 * user was in, reproducing `design/Grove.dc.html`'s widget quick-capture sheet
 * (`wCapOpen`) rather than the full multi-step Capture Picker/template flow.
 * Same one-shot-task pattern as [com.rrajath.grove.ui.reminders.RescheduleActivity]:
 * empty `taskAffinity`, finishes back to whatever was underneath, and the write
 * runs on [GroveApplication.appScope] so finishing early can't cancel it.
 */
class WidgetQuickAddActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Manages the IME inset itself (via Modifier.imePadding() below) rather
        // than leaning on windowSoftInputMode's window-resize behavior, which is
        // unreliable on a translucent/floating window like this one.
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContent {
            val app = LocalContext.current.applicationContext as GroveApplication
            var theme by remember { mutableStateOf<GroveSettings?>(null) }
            LaunchedEffect(Unit) { theme = app.settingsRepository.settings.first() }
            theme?.let { s ->
                GroveTheme(theme = s.themeSelection.resolveForSystem()) {
                    QuickAddSheet(onDismiss = ::finish)
                }
            }
        }
    }

    companion object {
        fun intent(context: Context): Intent = Intent(context, WidgetQuickAddActivity::class.java)
    }
}

/** [shorthand] is [DateShorthandParser] input, not UI text, so it stays English. */
private enum class QuickAddDate(@StringRes val labelRes: Int, val shorthand: String?) {
    TODAY(R.string.widget_quick_add_date_today, "today"),
    TOMORROW(R.string.widget_quick_add_date_tomorrow, "tomorrow"),
    WEEKEND(R.string.widget_quick_add_date_weekend, "weekend"),
    NEXT_WEEK(R.string.widget_quick_add_date_next_week, "next week"), // i18n: parser shorthand
    NONE(R.string.widget_quick_add_date_none, null),
}

private val PRIORITIES: List<Char?> = listOf(null, 'A', 'B', 'C')

@Composable
private fun QuickAddSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as GroveApplication

    var keywords by remember { mutableStateOf(listOf("TODO")) }
    // Fixed by Settings § Widget's "Quick add target" (a file, or a heading in
    // one), not picked here: a vault with hundreds of files made a per-capture
    // file menu more hindrance than help.
    var target by remember { mutableStateOf<QuickAddTarget?>(null) }
    LaunchedEffect(Unit) {
        val settings = app.settingsRepository.settings.first()
        keywords = app.keywords.first().active.ifEmpty { listOf("TODO") }
        target = QuickAddTarget.from(settings)
    }

    var text by remember { mutableStateOf("") }
    var keyword by remember(keywords) { mutableStateOf(keywords.first()) }
    var priority by remember { mutableStateOf<Char?>(null) }
    // Exactly one of these two is "live" at a time: picking a preset clears
    // customDates, confirming the custom picker clears dateOption (null). Kept
    // separate rather than one eagerly-resolved OrgTimestamp so a preset like
    // "Today" still resolves at *send* time (see savedDates below), staying
    // correct even if the sheet is left open across midnight.
    var dateOption by remember { mutableStateOf<QuickAddDate?>(QuickAddDate.TODAY) }
    var customDates by remember { mutableStateOf<PlanningDates?>(null) }
    // False while "Today" is only the composer's default. The custom picker then
    // opens empty, so adding just an event or a deadline doesn't also schedule
    // the task today.
    var presetPicked by remember { mutableStateOf(false) }
    var dateMenuOpen by remember { mutableStateOf(false) }
    var customDateOpen by remember { mutableStateOf(false) }

    // Resolved lazily on every recomposition (not eagerly at pick time) so a
    // preset like "Today" still reflects the actual date whenever it's read,
    // staying correct even if the sheet is left open across midnight.
    val resolvedPresetDate = dateOption?.shorthand?.let { sh ->
        (DateShorthandParser.parse(sh, LocalDate.now()) as? ShorthandParse.Ok)?.value?.date
            ?.let { OrgTimestamp(it, active = true) }
    }
    val selectedDates = customDates ?: PlanningDates.None.copy(scheduled = resolvedPresetDate)
    val dateChipLabel = customDates?.let { customDatesLabel(it) }
        ?: stringResource((dateOption ?: QuickAddDate.NONE).labelRes)
    val moreDates = customDates?.let { listOfNotNull(it.scheduled, it.deadline).size + it.active.size - 1 } ?: 0

    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
        keyboardController?.show()
    }

    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.32f))
                .clickable(onClick = onDismiss),
        )
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .imePadding()
                .padding(horizontal = 10.dp)
                .padding(bottom = 14.dp)
                .clip(RoundedCornerShape(20.dp))
                .background(MaterialTheme.grove.surface)
                // Swallow taps on the sheet's own empty space so they don't fall
                // through to the scrim and dismiss; children consume their own taps first.
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .padding(13.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                KeywordChip(keyword) { keyword = keywords.next(keyword) }
                Spacer(Modifier.width(9.dp))
                BasicTextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier.weight(1f).focusRequester(focusRequester),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    textStyle = TextStyle(color = MaterialTheme.grove.ink, fontSize = 15.sp, fontFamily = PlexSans),
                    cursorBrush = SolidColor(MaterialTheme.grove.accent),
                    decorationBox = { inner ->
                        if (text.isEmpty()) {
                            Text(stringResource(R.string.widget_quick_add_placeholder), color = MaterialTheme.grove.ink3, fontSize = 15.sp, fontFamily = PlexSans)
                        }
                        inner()
                    },
                )
            }
            Spacer(Modifier.height(11.dp))
            Box(Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.grove.line))
            Spacer(Modifier.height(11.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box {
                    ComposerChip(
                        dateChipLabel,
                        active = !selectedDates.isEmpty,
                        // Capped so a long custom date can't push the send button off the row.
                        modifier = Modifier.widthIn(max = 164.dp),
                        suffix = if (moreDates > 0) stringResource(R.string.widget_quick_add_date_more, moreDates) else null,
                    ) {
                        dateMenuOpen = true
                    }
                    GroveDropdownMenu(
                        expanded = dateMenuOpen,
                        onDismissRequest = { dateMenuOpen = false },
                    ) {
                        QuickAddDate.entries.forEach { preset ->
                            DropdownMenuItem(
                                text = { Text(stringResource(preset.labelRes), fontFamily = PlexSans, color = MaterialTheme.grove.ink) },
                                onClick = { dateOption = preset; presetPicked = true; customDates = null; dateMenuOpen = false },
                            )
                        }
                        HorizontalDivider(color = MaterialTheme.grove.line)
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.widget_quick_add_date_custom), fontFamily = PlexSans, color = MaterialTheme.grove.accent) },
                            onClick = { dateMenuOpen = false; customDateOpen = true },
                        )
                    }
                }
                Spacer(Modifier.width(7.dp))
                ComposerChip(priority?.let { "#$it" } ?: stringResource(R.string.widget_quick_add_priority), active = priority != null) {
                    priority = PRIORITIES.next(priority)
                }
                Spacer(Modifier.width(7.dp))
                // Plain label, not a chip: the target is changed in Settings § Widget.
                Text(
                    target?.label.orEmpty(),
                    color = MaterialTheme.grove.ink3,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    fontFamily = PlexSans,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(horizontal = 10.dp),
                )
                val canSend = text.isNotBlank() && target != null
                Box(
                    Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (canSend) MaterialTheme.grove.accent else MaterialTheme.grove.surface2)
                        .clickable(enabled = canSend) {
                            val savedText = text.trim()
                            val savedKeyword = keyword
                            val savedPriority = priority
                            val savedDates = selectedDates
                            val savedTarget = target ?: return@clickable
                            app.appScope.launch {
                                val headingFound = submitQuickAdd(app, savedTarget, savedKeyword, savedPriority, savedText, savedDates)
                                // The toast waits for the write so a missing heading can be
                                // reported; the app context outlives this finished activity.
                                val vault = app.vault.value
                                val message = quickAddMessage(vault, savedTarget, headingFound).resolve(app)
                                val long = !headingFound || IgnoredTarget.isIgnored(vault, savedTarget.fileName)
                                withContext(Dispatchers.Main) {
                                    Toast.makeText(app, message, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
                                }
                            }
                            onDismiss()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        "↑",
                        color = if (canSend) MaterialTheme.grove.accentInk else MaterialTheme.grove.ink3,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Medium,
                        fontFamily = PlexSans,
                    )
                }
            }
        }
    }

    if (customDateOpen) {
        val shown = if (customDates != null || presetPicked) selectedDates else PlanningDates.None
        PlanningDatesScreen(
            title = text.ifBlank { stringResource(R.string.widget_quick_add_new_task) },
            dates = shown,
            focus = shown.firstKind,
            onDismiss = { customDateOpen = false },
            onConfirm = { dates ->
                presetPicked = true
                if (dates.isEmpty) {
                    dateOption = QuickAddDate.NONE
                    customDates = null
                } else {
                    dateOption = null
                    customDates = dates
                }
                customDateOpen = false
            },
        )
    }
}

@Composable
private fun KeywordChip(keyword: String, onClick: () -> Unit) {
    val (fg, bg) = when (keyword) {
        "NEXT" -> MaterialTheme.grove.green to MaterialTheme.grove.greenSoft
        "WAITING" -> MaterialTheme.grove.ink3 to MaterialTheme.grove.surface2
        else -> MaterialTheme.grove.synTodo to MaterialTheme.grove.amberSoft
    }
    Box(
        Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 7.dp, vertical = 4.dp),
    ) {
        Text(keyword, color = fg, fontSize = 10.sp, fontWeight = FontWeight.Bold, fontFamily = PlexMono)
    }
}

/** The date chip's text for a custom pick: its first date, named unless it is the usual SCHEDULED. */
@Composable
private fun customDatesLabel(dates: PlanningDates): String {
    dates.scheduled?.let { return it.formatHuman() }
    dates.deadline?.let { return stringResource(R.string.planning_toast_deadline, it.formatHuman()) }
    return stringResource(R.string.planning_toast_event, dates.active.first().formatHuman())
}

/** [suffix] stays whole when [label] is too long for the chip and gets an ellipsis. */
@Composable
private fun ComposerChip(
    label: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    suffix: String? = null,
    onClick: () -> Unit,
) {
    val c = MaterialTheme.grove
    val style = TextStyle(
        color = if (active) c.accent else c.ink2,
        fontSize = 11.5.sp,
        fontWeight = FontWeight.SemiBold,
        fontFamily = PlexSans,
    )
    Row(
        modifier
            .clip(RoundedCornerShape(9.dp))
            .background(if (active) c.accentSoft else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
    ) {
        Text(
            label,
            style = style,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        if (suffix != null) Text(suffix, style = style, maxLines = 1, modifier = Modifier.padding(start = 4.dp))
    }
}

private fun <T> List<T>.next(current: T): T {
    val i = indexOf(current)
    return if (i == -1 || isEmpty()) current else this[(i + 1) % size]
}

/**
 * Adds the task as the last child of [target]'s heading, or as a top-level heading
 * at the bottom of its file when it names no heading (creating the file if
 * needed). A heading that no longer exists (renamed, deleted, or not synced yet)
 * falls back to the bottom of the file so the typed task is never lost; returns
 * false in that case so the caller can say so. Priority and dates are applied the
 * same way every other mutation surface does ([OrgMutations.setPriority]/
 * [OrgMutations.setPlanningAndActiveTimestamps]) so the on-disk formatting is identical to a
 * heading edited from the Outline or Agenda.
 */
private suspend fun submitQuickAdd(
    app: GroveApplication,
    target: QuickAddTarget,
    keyword: String,
    priority: Char?,
    title: String,
    dates: PlanningDates,
): Boolean {
    if (title.isBlank()) return true
    val vault = app.vault.filterNotNull().first()
    val headingFound = quickAddToFile(
        vault = vault,
        target = target,
        entry = "$keyword $title",
        priority = priority,
        dates = dates,
        settings = app.settingsRepository,
        nextId = { app.orgIdAllocator.next() },
    ) { text ->
        app.reindexNow(target.fileName, text)
        app.syncManager.requestReindex(target.fileName, text, "widget quick add")
    }
    Widgets.refreshAll(app)
    return headingFound
}

/**
 * The file side of [submitQuickAdd], split out so race tests can drive it
 * without a [GroveApplication]. Under [Vault.withWriteLock]: creates the
 * notebook if missing, re-reads it, inserts [entry] via [composeQuickAdd],
 * saves, and runs [onSaved] with the new text while still holding the lock.
 * Returns whether the target heading was found.
 */
internal suspend fun quickAddToFile(
    vault: Vault,
    target: QuickAddTarget,
    entry: String,
    priority: Char?,
    dates: PlanningDates,
    settings: SettingsSource,
    nextId: suspend () -> String,
    now: () -> LocalDateTime = LocalDateTime::now,
    composeDispatcher: CoroutineDispatcher = Dispatchers.Default,
    onSaved: suspend (String) -> Unit = {},
): Boolean = vault.withWriteLock {
    val notebook = target.fileName
    if (vault.open(notebook) == null) vault.createNotebook(notebook)
    val s = settings.settings.first()
    val newId = if (s.addIdToNewNotes) nextId() else null
    val baseText = vault.open(notebook)?.text ?: ""
    val keywords = OrgKeywords.parse(s.todoKeywords)
    val (composed, headingFound) = withContext(composeDispatcher) {
        composeQuickAdd(
            baseText = baseText,
            headingPath = target.headingPath,
            entry = entry,
            keywords = keywords,
            priority = priority,
            dates = dates,
            id = newId,
            createdAt = if (s.addCreatedToNewNotes) now() else null,
        )
    }
    val text = CookieRecount.recount(OrgParser.parse(baseText, keywords), composed)
    vault.save(notebook, text)
    onSaved(text)
    headingFound
}

/**
 * Pure text side of [submitQuickAdd]: inserts [entry] under [headingPath] (or at
 * the bottom of the file when that heading is gone), then applies priority,
 * [dates], and the "add ID / CREATED to new notes" properties. Returns the new
 * file text and whether the target heading was found. Properties go last so the
 * drawer lands after the planning line, matching org's required order.
 */
internal fun composeQuickAdd(
    baseText: String,
    headingPath: List<String>,
    entry: String,
    keywords: OrgKeywords,
    priority: Char?,
    dates: PlanningDates,
    id: String?,
    createdAt: LocalDateTime?,
): Pair<String, Boolean> {
    var headingFound = true
    val insertion = CaptureInserter.insertUnderPath(baseText, headingPath, entry, keywords)
        ?: CaptureInserter.insertUnderPath(baseText, emptyList(), entry, keywords)!!
            .also { headingFound = false }
    val line = insertion.insertedAtLine
    var text = insertion.newText
    fun apply(edit: (OrgDocument, OrgHeadline) -> String) {
        val doc = OrgParser.parse(text, keywords)
        doc.headlineAtLine(line)?.let { text = edit(doc, it) }
    }
    if (priority != null) apply { d, h -> OrgMutations.setPriority(d, h, priority) }
    if (!dates.isEmpty) apply { d, h -> OrgMutations.setPlanningAndActiveTimestamps(d, h, dates) }
    if (id != null) apply { d, h -> OrgMutations.upsertProperty(d, h, "ID", id) }
    if (createdAt != null) {
        val stamp = OrgTimestamp(
            createdAt.toLocalDate(),
            time = createdAt.toLocalTime().withSecond(0).withNano(0),
            active = false,
        ).format()
        apply { d, h -> OrgMutations.upsertProperty(d, h, "CREATED", stamp) }
    }
    return text to headingFound
}

package com.rrajath.grove.ui.dailies

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rrajath.grove.R
import com.rrajath.grove.org.LocalDates
import com.rrajath.grove.settings.WeekStart
import com.rrajath.grove.ui.components.WeekdayHeaderRow
import com.rrajath.grove.ui.components.rememberFirstDayOfWeek
import com.rrajath.grove.ui.theme.PlexSans
import com.rrajath.grove.ui.theme.grove
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DailyDatePickerSheet(
    initialMonth: LocalDate,
    existingDates: Set<LocalDate>,
    onPick: (LocalDate) -> Unit,
    onDismiss: () -> Unit,
) {
    val c = MaterialTheme.grove
    val base = remember { YearMonth.from(initialMonth) }
    val today = LocalDate.now()
    val firstDay = rememberFirstDayOfWeek()
    // Months page like the app's other calendars (Agenda, Planning dates): a swipe
    // follows the finger and the ‹ / › arrows animate the same slide.
    val pagerState = rememberPagerState(initialPage = MONTH_CENTER_PAGE) { MONTH_PAGE_COUNT }
    val scope = rememberCoroutineScope()
    // The label follows the page under the finger (it flips at the halfway point).
    val shownMonth by remember(pagerState) {
        derivedStateOf { base.plusMonths((pagerState.currentPage - MONTH_CENTER_PAGE).toLong()) }
    }
    fun step(by: Int) {
        scope.launch {
            // targetPage, not currentPage: a second tap mid-slide goes one further.
            pagerState.animateScrollToPage((pagerState.targetPage + by).coerceIn(0, MONTH_PAGE_COUNT - 1))
        }
    }

    com.rrajath.grove.ui.components.GroveModalBottomSheet(onDismissRequest = onDismiss, containerColor = c.surface) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MonthArrow("‹", stringResource(R.string.dailies_previous_month), Modifier.testTag("dailies_month_prev")) { step(-1) }
                Text(
                    LocalDates.format(shownMonth, "yMMMM", "MMMM yyyy"),
                    fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = c.ink,
                    modifier = Modifier.testTag("dailies_month_label"),
                )
                MonthArrow("›", stringResource(R.string.dailies_next_month), Modifier.testTag("dailies_month_next")) { step(1) }
            }
            // Equal-weight columns with no gaps, matching the grid's seven cells.
            WeekdayHeaderRow(firstDay, Modifier.padding(top = 8.dp))
            HorizontalPager(
                state = pagerState,
                key = { it },
                verticalAlignment = Alignment.Top,
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp).testTag("dailies_calendar_pager"),
            ) { index ->
                MonthDays(
                    month = base.plusMonths((index - MONTH_CENTER_PAGE).toLong()),
                    today = today,
                    firstDay = firstDay,
                    existingDates = existingDates,
                    onPick = onPick,
                )
            }
        }
    }
}

/** Pages either side of the opening month (about 833 years), like the Agenda's CalendarPager. */
private const val MONTH_CENTER_PAGE = 10_000
private const val MONTH_PAGE_COUNT = MONTH_CENTER_PAGE * 2 + 1

/** One page of [DailyDatePickerSheet]: [month]'s days, with a dot on each day that has a note. */
@Composable
private fun MonthDays(
    month: YearMonth,
    today: LocalDate,
    firstDay: DayOfWeek,
    existingDates: Set<LocalDate>,
    onPick: (LocalDate) -> Unit,
) {
    val c = MaterialTheme.grove
    val firstOfMonth = month.atDay(1)
    // Columns start at Settings § Agenda "Start of week".
    val leadingBlanks = WeekStart.leadingBlanks(firstOfMonth.dayOfWeek, firstDay)
    val days = (1..month.lengthOfMonth()).map { month.atDay(it) }
    // Always six rows (the most any month needs), so the sheet keeps one height
    // as the user pages between months.
    val cells: List<LocalDate?> = (List(leadingBlanks) { null } + days).let { it + List(42 - it.size) { null } }
    Column(Modifier.fillMaxWidth()) {
        cells.chunked(7).forEach { week ->
            Row(Modifier.fillMaxWidth()) {
                week.forEach { date ->
                    if (date == null) {
                        Box(Modifier.weight(1f).aspectRatio(1f))
                    } else {
                        val hasEntry = date in existingDates
                        Box(
                            Modifier
                                .weight(1f)
                                .aspectRatio(1f)
                                .padding(2.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .then(
                                    if (date == today) {
                                        Modifier.border(1.dp, c.accent.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                                    } else {
                                        Modifier
                                    },
                                )
                                .clickable { onPick(date) },
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    date.dayOfMonth.toString(),
                                    fontFamily = PlexSans,
                                    fontWeight = if (date == today) FontWeight.SemiBold else FontWeight.Normal,
                                    fontSize = 13.5.sp,
                                    color = if (date == today) c.accent else c.ink,
                                )
                                Box(
                                    Modifier
                                        .padding(top = 2.dp)
                                        .size(4.dp)
                                        .clip(CircleShape)
                                        .background(if (hasEntry) c.accent else androidx.compose.ui.graphics.Color.Transparent),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Square touch target, so the ripple reads as a square button rather than a tall text line. */
@Composable
private fun MonthArrow(glyph: String, description: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = MaterialTheme.grove
    Box(
        modifier
            .size(40.dp)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Text(glyph, fontFamily = PlexSans, fontSize = 20.sp, color = c.ink2)
    }
}

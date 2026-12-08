package com.rrajath.grove.ui.agenda.calendar

import com.rrajath.grove.search.NoteMeta
import java.time.LocalDate

/** Index rows for calendar engine tests: only the fields placement reads are meaningful. */
internal fun note(
    title: String,
    scheduled: String? = null,
    deadline: String? = null,
    active: String? = null,
    done: Boolean = false,
    closed: String? = null,
    fileName: String = "cal.org",
    lineIndex: Int = 0,
) = NoteMeta(
    fileName = fileName,
    lineIndex = lineIndex,
    title = title,
    keyword = if (done) "DONE" else "TODO",
    isDoneKeyword = done,
    priority = null,
    tags = emptyList(),
    inheritedTags = emptyList(),
    scheduled = scheduled,
    deadline = deadline,
    closed = closed,
    active = active,
    createdAt = null,
    lastModified = 0L,
    searchText = title,
)

internal fun d(month: Int, day: Int, year: Int = 2026): LocalDate = LocalDate.of(year, month, day)

/** December 2026's Sunday-start Month grid: Nov 29 .. Jan 9. */
internal val DECEMBER: List<LocalDate> = generateSequence(d(11, 29)) { it.plusDays(1) }.take(42).toList()

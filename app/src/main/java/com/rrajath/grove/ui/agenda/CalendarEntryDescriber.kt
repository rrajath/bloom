package com.rrajath.grove.ui.agenda

import android.content.res.Configuration
import android.content.res.Resources
import com.rrajath.grove.R
import com.rrajath.grove.ui.agenda.calendar.CalendarEntry
import com.rrajath.grove.ui.agenda.calendar.CalendarKind

/**
 * Builds the TalkBack text for calendar entries from templates read once per
 * [Resources] configuration.
 *
 * A Month page turn describes every entry while the page is applied: with an
 * accessibility service, UiAutomator or content capture active, node reuse runs
 * each `semantics` block at once, so "lazy" semantics are not lazy on a phone.
 * Calling `getString(id, args)` per entry (a resource lookup plus a
 * `java.util.Formatter` parse each time) took most of that frame.
 */
internal class CalendarEntryDescriber private constructor(res: Resources) {
    private val scheduled = res.getString(R.string.agenda_calendar_entry_scheduled)
    private val deadline = res.getString(R.string.agenda_calendar_entry_deadline)
    private val active = res.getString(R.string.agenda_calendar_entry_active)
    private val withTime = res.getString(R.string.agenda_calendar_entry_with_time)
    private val done = res.getString(R.string.agenda_calendar_entry_done)
    private val repeat = res.getString(R.string.agenda_calendar_entry_repeat)

    fun describe(entry: CalendarEntry, time: String?): String {
        var text = fillTemplate(
            when (entry.kind) {
                CalendarKind.SCHEDULED -> scheduled
                CalendarKind.DEADLINE -> deadline
                CalendarKind.ACTIVE -> active
            },
            entry.plainTitle,
        )
        if (time != null) text = fillTemplate(withTime, text, time)
        if (entry.isDone) text = fillTemplate(done, text)
        if (entry.isRepeat) text = fillTemplate(repeat, text)
        return text
    }

    companion object {
        private class Cached(val res: Resources, val config: Configuration, val describer: CalendarEntryDescriber)

        @Volatile private var cached: Cached? = null

        /** The describer for [res] as currently configured (locale changes rebuild it). */
        fun of(res: Resources): CalendarEntryDescriber {
            val c = cached
            if (c != null && c.res === res && c.config == res.configuration) return c.describer
            return CalendarEntryDescriber(res).also { cached = Cached(res, Configuration(res.configuration), it) }
        }
    }
}

/**
 * `String.format` for the positional `%1$s`-style templates in string resources,
 * without a `Formatter`. Supports `%n$s` and `%%`; any other conversion falls back
 * to [String.format] so the result is always what `getString(id, args)` gives.
 */
internal fun fillTemplate(template: String, vararg args: String): String {
    val out = StringBuilder(template.length + args.sumOf { it.length })
    var i = 0
    while (i < template.length) {
        val ch = template[i]
        if (ch != '%') {
            out.append(ch)
            i++
            continue
        }
        if (i + 1 < template.length && template[i + 1] == '%') {
            out.append('%')
            i += 2
            continue
        }
        var j = i + 1
        while (j < template.length && template[j].isDigit()) j++
        val positional = j > i + 1 && j + 1 < template.length && template[j] == '$' && template[j + 1] == 's'
        val index = if (positional) template.substring(i + 1, j).toIntOrNull()?.minus(1) else null
        if (index == null || index !in args.indices) return String.format(template, *args)
        out.append(args[index])
        i = j + 2
    }
    return out.toString()
}

package com.rrajath.grove.ui.agenda.calendar

import java.time.LocalTime

/** One positioned item in a Week view day column, in minutes from midnight (0..1440). */
sealed interface WeekItem {
    /** Display top, in minutes from midnight. */
    val top: Int

    /** Display bottom, in minutes from midnight, at least `minMinutes` below [top]. */
    val bottom: Int

    /** This item's lane, 0 at the start edge (mirrored at draw time in RTL). */
    val lane: Int

    /** Lanes in this item's overlap cluster, overflow lane included; the item is `1 / laneCount` wide. */
    val laneCount: Int

    /** A timed entry. [isRanged] entries (with an end time) draw filled; single-time ones outlined. */
    data class Block(
        val entry: CalendarEntry,
        override val top: Int,
        override val bottom: Int,
        override val lane: Int,
        override val laneCount: Int,
    ) : WeekItem {
        val isRanged: Boolean get() = entry.end != null
    }

    /** The "+N" block standing in for [hidden] entries that did not fit in the visible lanes. */
    data class Overflow(
        val hidden: List<CalendarEntry>,
        override val top: Int,
        override val bottom: Int,
        override val lane: Int,
        override val laneCount: Int,
    ) : WeekItem {
        val count: Int get() = hidden.size
    }
}

/**
 * Side-by-side lanes for one day's timed entries in the Week time grid
 * (mockup `layoutTimedEvents`): entries whose display spans overlap,
 * directly or through a chain, form a cluster; each cluster assigns lanes
 * greedily in start order. A cluster needing more than `maxLanes` lanes keeps
 * the first `maxLanes` and folds the rest into one [WeekItem.Overflow] in an
 * extra lane. Pure arithmetic: dp, pixels and RTL are the caller's.
 */
object WeekLayout {
    const val DAY_MINUTES = 24 * 60

    /** Single-time entries (no end) draw as one hour. */
    const val DEFAULT_MINUTES = 60

    /** The shortest block: 24dp at the 48dp-per-hour grid. */
    const val MIN_MINUTES = 30

    /**
     * Lays out [entries] (untimed ones are ignored; they belong to the all-day
     * tray). Blocks come back in [CalendarEntry.ORDER] within each cluster,
     * clusters in time order, each followed by its overflow block if any.
     */
    fun lay(entries: List<CalendarEntry>, maxLanes: Int = 3, minMinutes: Int = MIN_MINUTES): List<WeekItem> {
        require(maxLanes >= 1) { "maxLanes must be at least 1" }
        val spans = entries.filter { it.isTimed }
            .sortedWith(CalendarEntry.ORDER)
            .map { span(it, minMinutes) }
            // Longer first on equal starts, so the long block takes the start-edge lane.
            .sortedWith(compareBy<Span> { it.top }.thenByDescending { it.bottom - it.top })

        val out = ArrayList<WeekItem>(spans.size + 1)
        var i = 0
        while (i < spans.size) {
            // A cluster runs until a span starts at or after everything before it has ended.
            var j = i + 1
            var clusterEnd = spans[i].bottom
            while (j < spans.size && spans[j].top < clusterEnd) {
                clusterEnd = maxOf(clusterEnd, spans[j].bottom)
                j++
            }
            layCluster(spans.subList(i, j), maxLanes, out)
            i = j
        }
        return out
    }

    private fun layCluster(cluster: List<Span>, maxLanes: Int, out: MutableList<WeekItem>) {
        val laneEnds = ArrayList<Int>()
        val placed = ArrayList<Pair<Span, Int>>(cluster.size)
        val hidden = ArrayList<Span>()
        for (s in cluster) {
            val free = laneEnds.indexOfFirst { it <= s.top }
            when {
                free >= 0 -> {
                    laneEnds[free] = s.bottom
                    placed += s to free
                }
                laneEnds.size < maxLanes -> {
                    laneEnds += s.bottom
                    placed += s to laneEnds.lastIndex
                }
                else -> hidden += s
            }
        }
        val laneCount = laneEnds.size + if (hidden.isEmpty()) 0 else 1
        placed.forEach { (s, lane) -> out += WeekItem.Block(s.entry, s.top, s.bottom, lane, laneCount) }
        if (hidden.isNotEmpty()) {
            out += WeekItem.Overflow(
                hidden = hidden.map { it.entry }.sortedWith(CalendarEntry.ORDER),
                top = hidden.minOf { it.top },
                bottom = hidden.maxOf { it.bottom },
                lane = laneEnds.size,
                laneCount = laneCount,
            )
        }
    }

    private class Span(val entry: CalendarEntry, val top: Int, val bottom: Int)

    private fun span(e: CalendarEntry, minMinutes: Int): Span {
        val start = minutes(e.start!!)
        val end = e.end?.let { if (it == LocalTime.MAX) DAY_MINUTES else minutes(it) } ?: (start + DEFAULT_MINUTES)
        var bottom = minOf(maxOf(end, start + minMinutes), DAY_MINUTES)
        var top = start
        // Keep the minimum height inside the day: a 23:50 block grows upward, not past midnight.
        if (bottom - top < minMinutes) top = maxOf(0, bottom - minMinutes)
        if (bottom <= top) bottom = minOf(DAY_MINUTES, top + minMinutes)
        return Span(e, top, bottom)
    }

    private fun minutes(t: LocalTime): Int = t.hour * 60 + t.minute
}

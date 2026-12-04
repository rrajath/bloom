package com.rrajath.grove.clock

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.time.Duration
import java.time.LocalDateTime

/**
 * The exact moment each clock-in made on this device happened. A `CLOCK:` stamp
 * holds minutes only, as Emacs writes it, so a clock started at 11:31:45 is
 * saved as `[... 11:31]`; counting a live timer from the stamp would open it at
 * 0:00:45. Live timers count from [displayStart] instead, which is the exact
 * moment when this device clocked in, and the stamp otherwise (a clock started
 * in Emacs or on another device). Logged durations still use the stamps.
 *
 * Device-only: never exported, never synced. Entries for clocks that stopped
 * running are dropped by [prune] once they are a day old.
 */
class ClockStartSeconds(private val store: Store = Store.InMemory()) {

    /** Where entries persist between process starts. */
    interface Store {
        fun load(): Map<ClockId, LocalDateTime>
        fun save(entries: Map<ClockId, LocalDateTime>)

        class InMemory : Store {
            private var entries: Map<ClockId, LocalDateTime> = emptyMap()
            override fun load() = entries
            override fun save(entries: Map<ClockId, LocalDateTime>) {
                this.entries = entries
            }
        }
    }

    private val _exact = MutableStateFlow(store.load())

    /** Exact clock-in moments by clock. */
    val exact: StateFlow<Map<ClockId, LocalDateTime>> = _exact

    /** Remember that the clock [id] (stamped to the minute) was started at [exact]. */
    fun record(id: ClockId, exact: LocalDateTime) {
        if (!fits(id.start, exact)) return
        _exact.update { it + (id.copy(occurrence = 0) to exact) }
        store.save(_exact.value)
    }

    /** Where a live timer for the clock stamped [start] (in [fileName], when known) should count from. */
    fun displayStart(start: LocalDateTime, fileName: String? = null): LocalDateTime =
        displayStart(_exact.value, start, fileName)

    /**
     * Drop the entries of clocks no longer in [running] that were recorded more
     * than a day before [now]. A day keeps an entry through an undo or an
     * Edit-mode clock-in that hasn't been saved yet.
     */
    fun prune(running: Collection<ClockId>, now: LocalDateTime) {
        val keep = running.mapTo(HashSet()) { it.copy(occurrence = 0) }
        val cutoff = now.minus(KEEP_STOPPED)
        val before = _exact.value
        val after = before.filter { (id, at) -> id in keep || at.isAfter(cutoff) }
        if (after.size == before.size) return
        _exact.value = after
        store.save(after)
    }

    /** [ClockStartSeconds] backed by a private SharedPreferences file. */
    class PrefsStore(context: Context) : Store {
        private val prefs = context.getSharedPreferences("clock_start_seconds", Context.MODE_PRIVATE)

        override fun load(): Map<ClockId, LocalDateTime> = prefs.all.mapNotNull { (key, value) ->
            val sep = key.lastIndexOf(SEP)
            if (sep < 0 || value !is String) return@mapNotNull null
            val start = runCatching { LocalDateTime.parse(key.substring(sep + 1)) }.getOrNull() ?: return@mapNotNull null
            val exact = runCatching { LocalDateTime.parse(value) }.getOrNull() ?: return@mapNotNull null
            ClockId(key.substring(0, sep), start) to exact
        }.toMap()

        override fun save(entries: Map<ClockId, LocalDateTime>) {
            prefs.edit {
                clear()
                entries.forEach { (id, at) -> putString(id.fileName + SEP + id.start, at.toString()) }
            }
        }

        private companion object {
            // i18n: a storage key separator, never shown
            const val SEP = '\u0000'
        }
    }

    companion object {
        private val KEEP_STOPPED: Duration = Duration.ofDays(1)

        /** Whether [exact] lies inside the minute [start] names. */
        internal fun fits(start: LocalDateTime, exact: LocalDateTime): Boolean =
            !exact.isBefore(start) && exact.isBefore(start.plusMinutes(1))

        /**
         * The exact moment in [entries] for the clock stamped [start]: the one in
         * [fileName] when given and held, else any clock with that stamp (a
         * capture draft's clock is recorded before its file is known), else [start].
         */
        fun displayStart(entries: Map<ClockId, LocalDateTime>, start: LocalDateTime, fileName: String?): LocalDateTime {
            if (entries.isEmpty()) return start
            val exact = fileName?.let { entries[ClockId(it, start)] }
                ?: entries.entries.firstOrNull { it.key.start == start }?.value
            return exact?.takeIf { fits(start, it) } ?: start
        }
    }
}

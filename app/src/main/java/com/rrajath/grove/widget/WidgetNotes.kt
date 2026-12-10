package com.rrajath.grove.widget

import androidx.glance.GlanceId
import com.rrajath.grove.PerfTrace
import com.rrajath.grove.data.PlannedNoteRow
import com.rrajath.grove.data.toNoteMeta
import com.rrajath.grove.search.NoteMeta
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.shareIn

/**
 * One read of the planned-notes index for the home-screen widgets, mapped once.
 * Equality is identity, so composition keys compare in O(1); [widgetNotesFlow]
 * makes a new one only when the rows changed.
 */
class WidgetNotes(val rows: List<PlannedNoteRow>) {
    val metas: List<NoteMeta> = rows.map { it.toNoteMeta() }
}

/**
 * The planned notes every widget session shares: one Room query and one mapping
 * per index change for all placed widgets and every size Glance composes them at
 * (PERFORMANCE_AUDIT_2026-12-09 #1, #4), instead of one per session and size.
 * `conflate()` after `flowOn` keeps the sharing buffer at one snapshot (a slow
 * widget can't make it queue mapped lists).
 */
fun widgetNotesFlow(
    rows: Flow<List<PlannedNoteRow>>,
    scope: CoroutineScope,
    mapContext: CoroutineContext,
): SharedFlow<WidgetNotes> = rows
    .distinctUntilChanged()
    .map { WidgetNotes(it) }
    .onEach { PerfTrace.mark(PerfTrace.WIDGET_NOTES) }
    .flowOn(mapContext)
    .conflate()
    // Kept briefly after the last session ends: refreshAll starts the next ones right away.
    .shareIn(scope, SharingStarted.WhileSubscribed(stopTimeoutMillis = 5_000), replay = 1)

/**
 * Calendar widgets whose Glance session is running in this process. A live session
 * collects [widgetNotesFlow] and redraws itself on an index change, so the debounced
 * index-change refresh skips it instead of drawing it a second time
 * (PERFORMANCE_AUDIT_2026-12-09 #2).
 */
object WidgetSessions {
    private val live: MutableSet<GlanceId> = ConcurrentHashMap.newKeySet()

    fun isLive(id: GlanceId): Boolean = id in live

    /** Runs [session] (a `provideContent` call, which only ends by cancellation) with [id] marked live. */
    suspend fun track(id: GlanceId, session: suspend () -> Nothing): Nothing {
        live += id
        try {
            session()
        } finally {
            live -= id
        }
    }
}

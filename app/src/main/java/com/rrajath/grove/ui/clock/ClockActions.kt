package com.rrajath.grove.ui.clock

import com.rrajath.grove.R
import com.rrajath.grove.clock.ClockFix
import com.rrajath.grove.clock.ClockId
import com.rrajath.grove.clock.ClockResult
import com.rrajath.grove.clock.RunningClock
import com.rrajath.grove.org.OrgClock
import com.rrajath.grove.org.OrgDocument
import com.rrajath.grove.org.OrgKeywords
import com.rrajath.grove.org.OrgParser
import com.rrajath.grove.org.clockSummary
import com.rrajath.grove.org.clocks
import com.rrajath.grove.ui.util.UiText
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.time.LocalDateTime

/** A confirmation a clock-in waits on, shown by `ClockDialogsHost`. */
sealed interface ClockDialog {
    /** "Switch active clock?": [current] runs elsewhere; clocking in on [targetTitle] stops it. */
    data class Switch(val current: RunningClock, val targetTitle: String) : ClockDialog

    /** Open clocks that look dangling: pick how to close each before clocking in. */
    data class Resolve(val clocks: List<RunningClock>) : ClockDialog
}

/** Which clock action produced a [ClockResult], for its message. */
enum class ClockAction { IN, OUT, CANCEL }

/**
 * The clock-in confirmations every surface shares (Read mode, the Outline,
 * Agenda, the editor, Capture), so each one asks the same way: a surface runs
 * its clock-in, hands the result to [offer], and when that result asks for a
 * switch or a resolve, the dialog shows and the surface's own retry runs again
 * with the answer. Each surface keeps its own routing (disk or buffer) and its
 * own undo, which shares one Undo with its other edits; [undoFiles] gives the
 * files to put back.
 */
class ClockActions {
    private val _dialog = MutableStateFlow<ClockDialog?>(null)
    val dialog: StateFlow<ClockDialog?> = _dialog

    // The retry for the shown dialog: (fixes, switchConfirmed). It re-finds its
    // heading itself, so a file that changed under the dialog gives NotFound.
    private var retry: ((Map<ClockId, ClockFix>, Boolean) -> Unit)? = null

    /**
     * Show the dialog [result] asks for, keeping [retry] for its answer, and
     * return true; false for any other result, which the caller handles.
     */
    fun offer(result: ClockResult, targetTitle: String, retry: (Map<ClockId, ClockFix>, Boolean) -> Unit): Boolean {
        val dialog = when (result) {
            is ClockResult.NeedsSwitch -> ClockDialog.Switch(result.current, targetTitle)
            is ClockResult.NeedsResolution -> ClockDialog.Resolve(result.clocks)
            else -> return false
        }
        this.retry = retry
        _dialog.value = dialog
        return true
    }

    /** "Switch clock": clock in, closing the running clock. */
    fun confirmSwitch() = answer(emptyMap())

    /** The resolve dialog's answers: clock in, closing each clock as picked. */
    fun resolve(fixes: Map<ClockId, ClockFix>) = answer(fixes)

    /** "Keep current" or a dismiss: nothing changes. */
    fun dismiss() {
        retry = null
        _dialog.value = null
    }

    private fun answer(fixes: Map<ClockId, ClockFix>) {
        val r = retry ?: return
        dismiss()
        r(fixes, true)
    }

    companion object {
        /**
         * What to tell the user after [action] gave [result]; null for the
         * results that open a dialog instead. [minutes] is a clock-out's logged
         * time, when known.
         */
        fun message(action: ClockAction, result: ClockResult, minutes: Int? = null): UiText? = when (result) {
            is ClockResult.Done -> when (action) {
                ClockAction.IN -> UiText.res(R.string.clock_snack_clocked_in)
                ClockAction.OUT -> minutes?.let { UiText.res(R.string.clock_snack_clocked_out_after, OrgClock.hmm(it)) }
                    ?: UiText.res(R.string.clock_snack_clocked_out)
                ClockAction.CANCEL -> UiText.res(R.string.clock_snack_canceled)
            }
            ClockResult.Continues -> UiText.res(R.string.clock_toast_continues)
            ClockResult.NotFound -> UiText.res(R.string.clock_toast_changed_on_disk)
            is ClockResult.NeedsSwitch, is ClockResult.NeedsResolution -> null
        }

        /** Each file [result] wrote, with the text an undo puts back. */
        fun undoFiles(result: ClockResult.Done): List<com.rrajath.grove.vault.UndoFile> =
            result.writes.map { com.rrajath.grove.vault.UndoFile(it.fileName, it.before, it.after) }

        /**
         * The mode-line total, without the session, of the heading whose clock
         * started at [start] still runs in [doc]; null when no such heading is there.
         */
        fun runningClosedMinutes(doc: OrgDocument?, start: LocalDateTime, now: LocalDateTime = LocalDateTime.now()): Int? {
            val d = doc ?: return null
            val h = d.headlines.firstOrNull { h -> d.clocks(h).any { it.isRunning && it.start == start } } ?: return null
            return d.clockSummary.modeLineClosedMinutes(h, now)
        }

        /** Wrap a buffer-only clock mutation's new text as a [ClockResult]. */
        fun bufferResult(text: String?): ClockResult =
            text?.let { ClockResult.Done(emptyList(), buffer = it) } ?: ClockResult.NotFound

        /** Minutes the clock started at [start] logged in [doc] once closed; null when it isn't there. */
        fun loggedMinutes(doc: OrgDocument?, start: LocalDateTime): Int? = doc?.let { d ->
            d.headlines.firstNotNullOfOrNull { h -> d.clocks(h).firstOrNull { it.start == start && !it.isRunning } }
        }?.minutes()

        /** Minutes the clock started at [start] logged in raw buffer [text] once closed; null when it isn't there. */
        fun loggedMinutes(text: String?, keywords: OrgKeywords, start: LocalDateTime): Int? =
            text?.let { loggedMinutes(OrgParser.parse(it, keywords), start) }
    }
}

package com.rrajath.grove.ui.dailies

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.rrajath.grove.AppDispatchers
import com.rrajath.grove.capture.ExpandedTemplate
import com.rrajath.grove.capture.FilenamePattern
import com.rrajath.grove.capture.PlaceholderExpander
import com.rrajath.grove.dailies.DailiesConfig
import com.rrajath.grove.dailies.DailiesRepository
import com.rrajath.grove.dailies.DailyNoteLookup
import com.rrajath.grove.org.OrgDocument
import com.rrajath.grove.org.newOrgId
import com.rrajath.grove.ui.vault.factory
import com.rrajath.grove.vault.Vault
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.rrajath.grove.ui.vault.IgnoredTarget
import java.time.LocalDate

data class DailiesNavState(
    val date: LocalDate,
    val fileName: String,
    val exists: Boolean,
    val isToday: Boolean,
    val nextDate: LocalDate,
    /** [nextDate] is today: the forward pill reads "Today" instead of a date. */
    val nextIsToday: Boolean,
    val previousDate: LocalDate,
    val existingDates: Set<LocalDate>,
    /**
     * The ignore rules hide [fileName]: it still opens and saves here, but won't show in
     * Notebooks, search or Agenda, so the screen says so. Re-read on every [DailiesViewModel.refresh].
     */
    val ignored: Boolean = false,
)

/**
 * Date navigation state for `DailyNoteScreen`, which switches days in place (one
 * screen instance, one ViewModel) rather than re-navigating per date.
 *
 * Day-to-day switching has to feel instant, so nothing on that path touches the
 * disk: the sorted list of existing days is built once by [refresh] (a listing of
 * the dailies folder only, see FileStore.listDir) and every [select] derives the
 * new [DailiesNavState] from it synchronously. The documents for the selected day
 * and both of its neighbours are parsed ahead of time into [docCache], so the screen
 * can render the next/previous day from memory the moment it's selected.
 *
 * Before that index exists (opening the screen), [select] doesn't wait for it: a
 * [DailyNoteLookup] answers for the one requested day (warmed from the drawer, or a
 * single-file lookup), and a provisional [DailiesNavState] with plain ±1-day
 * neighbours and no date-picker dots is published until the index replaces it.
 */
class DailiesViewModel(
    private val vaultFlow: StateFlow<Vault?>,
    /** Folder, file name pattern and header for day files ([DailiesConfig]). */
    private val config: Flow<DailiesConfig>,
    private val dispatchers: AppDispatchers,
    private val lookup: DailyNoteLookup? = null,
    /** [count] fresh vault-unique IDs ([com.rrajath.grove.org.OrgIdAllocator] in the app). */
    private val orgIds: suspend (count: Int) -> List<String> = { n -> List(n) { newOrgId() } },
    private val today: () -> LocalDate = LocalDate::now,
) : ViewModel() {

    private val _state = MutableStateFlow<DailiesNavState?>(null)
    val state: StateFlow<DailiesNavState?> = _state

    /** True once [refresh] has observed a null [vaultFlow]: distinguishes "no sync folder
     *  configured" from "still loading" for a [state] that is null either way. */
    private val _vaultMissing = MutableStateFlow(false)
    val vaultMissing: StateFlow<Boolean> = _vaultMissing

    /** True once [refresh] has seen no Dailies location ([DailiesConfig.directory] null):
     *  the screen asks the user to pick one, and nothing is listed, read or written. */
    private val _locationNotSet = MutableStateFlow(false)
    val locationNotSet: StateFlow<Boolean> = _locationNotSet

    /** Everything [select] needs to resolve a day without I/O. [existing] is empty (and
     *  [parseable] false) when the filename pattern can't be reverse-parsed, in which
     *  case [select] falls back to [resolveSlow]. */
    private class DayIndex(
        val vault: Vault,
        val repo: DailiesRepository,
        val config: DailiesConfig,
        /** [config]'s Dailies folder, known to be set. */
        val directory: String,
        val existing: List<LocalDate>,
        val existingSet: Set<LocalDate>,
        val parseable: Boolean,
    )

    private var index: DayIndex? = null
    private var currentDate: LocalDate? = null
    private var refreshJob: Job? = null
    private var slowJob: Job? = null
    private var quickJob: Job? = null

    /** fileName -> parsed document, for the selected day and its neighbours. Only touched
     *  on the main thread (the prefetch writes back after its IO hop). */
    private val docCache = object : LinkedHashMap<String, OrgDocument>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, OrgDocument>?) = size > 12
    }

    /** The new file an empty [date] starts from: the [DailiesConfig] header [refresh] last
     *  resolved, expanded for [date] (not today) with its file `:ID:` (see
     *  [DailiesRepository.newDayText]), so the "start typing" affordance needs no [Vault]. */
    suspend fun expandedHeaderFor(date: LocalDate): ExpandedTemplate {
        val idx = index ?: return ExpandedTemplate("", 0)
        val template = idx.config.headerTemplate
        val ids = orgIds(maxOf(1, PlaceholderExpander.idCount(template)))
        return idx.repo.newDayText(template, date, ids)
    }

    /** The prefetched parse of [fileName], if the prefetch has reached it. */
    fun cachedDocument(fileName: String): OrgDocument? = docCache[fileName]

    /**
     * Make [date] the current day. Returns its [DailiesNavState] synchronously once the
     * day index exists (always, after the first [refresh]). Before that, returns the
     * provisional state when [lookup] already holds [date], else null and [state]
     * updates when the lookup (or the index) lands. Never starts a listing itself:
     * the screen calls [refresh] on every resume, including the first.
     */
    fun select(date: LocalDate): DailiesNavState? {
        currentDate = date
        val idx = index ?: return selectProvisional(date)
        quickJob?.cancel()
        if (!idx.parseable) {
            resolveSlow(idx, date)
            return null
        }
        val nav = navFor(idx, date)
        _state.value = nav
        prefetch(idx, nav)
        return nav
    }

    /**
     * (Re)build the day index in the background (on first use, after a save, and on
     * screen resume, since a sync may have added days), then re-publish the current day.
     */
    fun refresh() {
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            val vault = vaultFlow.value ?: run {
                _vaultMissing.value = true
                _state.value = null
                return@launch
            }
            _vaultMissing.value = false
            val c = config.first()
            val directory = c.directory
            _locationNotSet.value = directory == null
            if (directory == null) {
                index = null
                _state.value = null
                return@launch
            }
            val repo = DailiesRepository(vault.fileStore())
            val existing = withContext(dispatchers.default) {
                repo.existingDates(directory, c.fileNamePattern)
            }
            val parseable = FilenamePattern.toDateRegex(c.fileNamePattern) != null
            index = DayIndex(vault, repo, c, directory, existing, existing.toSet(), parseable)
            currentDate?.let { select(it) }
        }
    }

    /**
     * [fileName] (the note for [date]) was just written. Updates the index in place so
     * the day reads as existing right away (a brand-new note's day would otherwise show
     * the empty state until the background re-listing lands) and drops the stale parse.
     * Re-lists only when the save created the day (or no index exists yet): re-saving an
     * existing day, which the idle autosave does every few seconds while typing, can't
     * change the index, and external changes are picked up by the resume refresh.
     */
    fun noteSaved(date: LocalDate, fileName: String) {
        docCache.remove(fileName)
        val idx = index
        val newDay = idx == null || (idx.parseable && date !in idx.existingSet)
        if (idx != null && idx.parseable && date !in idx.existingSet) {
            val existing = (idx.existing + date).sorted()
            index = DayIndex(idx.vault, idx.repo, idx.config, idx.directory, existing, existing.toSet(), true)
        }
        currentDate?.let { select(it) }
        if (newDay) refresh()
    }

    /** Keep [docCache] current with a document the screen already holds (e.g. after a
     *  Read-mode checkbox toggle), so coming back to that day doesn't flash an old parse. */
    fun rememberDocument(fileName: String, document: OrgDocument) {
        if (fileName in docCache) docCache[fileName] = document
    }

    private fun navFor(idx: DayIndex, date: LocalDate): DailiesNavState {
        val s = idx.config
        val existing = idx.existing
        val today = today()
        val next = dailiesForwardTarget(date, today, existing)
        return DailiesNavState(
            date = date,
            fileName = idx.repo.resolveFileName(idx.directory, s.fileNamePattern, date),
            exists = date in idx.existingSet,
            isToday = date == today,
            nextDate = next,
            nextIsToday = next == today,
            previousDate = existing.lastOrNull { it < date } ?: date.minusDays(1),
            existingDates = idx.existingSet,
        ).withIgnored(idx.vault)
    }

    private fun selectProvisional(date: LocalDate): DailiesNavState? {
        quickJob?.cancel()
        val lookup = lookup ?: return null
        lookup.cached(date)?.let { return publishProvisional(it) }
        quickJob = viewModelScope.launch {
            val result = lookup.resolve(date) ?: return@launch
            // The index may have landed (it wins) or the user moved on meanwhile.
            if (index == null && currentDate == date) publishProvisional(result)
        }
        return null
    }

    private fun publishProvisional(r: DailyNoteLookup.Result): DailiesNavState {
        r.document?.let { docCache[r.fileName] = it }
        val nav = DailiesNavState(
            date = r.date,
            fileName = r.fileName,
            exists = r.exists,
            isToday = r.date == today(),
            nextDate = r.date.plusDays(1),
            nextIsToday = r.date.plusDays(1) == today(),
            previousDate = r.date.minusDays(1),
            existingDates = if (r.exists) setOf(r.date) else emptySet(),
        ).withIgnored(vaultFlow.value)
        _state.value = nav
        return nav
    }

    /** Unparseable-pattern fallback: there's no index to derive from, so existence and
     *  the previous day come from direct (bounded) lookups instead. */
    private fun resolveSlow(idx: DayIndex, date: LocalDate) {
        slowJob?.cancel()
        slowJob = viewModelScope.launch {
            val s = idx.config
            val nav = withContext(dispatchers.default) {
                DailiesNavState(
                    date = date,
                    fileName = idx.repo.resolveFileName(idx.directory, s.fileNamePattern, date),
                    exists = idx.repo.existsForDate(idx.directory, s.fileNamePattern, date),
                    isToday = date == today(),
                    nextDate = date.plusDays(1),
                    nextIsToday = date.plusDays(1) == today(),
                    previousDate = idx.repo.previousExistingDate(idx.directory, s.fileNamePattern, date),
                    existingDates = emptySet(),
                ).withIgnored(idx.vault)
            }
            _state.value = nav
            prefetch(idx, nav)
        }
    }

    private fun DailiesNavState.withIgnored(vault: Vault?): DailiesNavState =
        copy(ignored = IgnoredTarget.isIgnored(vault, fileName))

    /** Parse the current day and both neighbours into [docCache], current day first. */
    private fun prefetch(idx: DayIndex, nav: DailiesNavState) {
        val s = idx.config
        val targets = listOf(nav.date, nav.previousDate, nav.nextDate)
            .filter { !idx.parseable || it in idx.existingSet }
            .map { idx.repo.resolveFileName(idx.directory, s.fileNamePattern, it) }
            .filter { it !in docCache }
        if (targets.isEmpty()) return
        viewModelScope.launch {
            for (fileName in targets) {
                val doc = withContext(dispatchers.io) { runCatching { idx.vault.open(fileName) }.getOrNull() }
                if (doc != null) docCache[fileName] = doc
            }
        }
    }

    companion object {
        val Factory = factory {
            DailiesViewModel(it.vault, it.dailiesConfig, it.dispatchers, it.dailyNoteLookup, it.orgIdAllocator::allocate)
        }
    }
}

/**
 * Where the forward pill (and a forward swipe) goes from [date], given the sorted
 * days that have a note.
 *
 * - From today: tomorrow, note or not. Today is the day the user is adding to, so
 *   skipping to the next existing note would trap them on it.
 * - From a past day: the nearest later note, but never past today. With no note
 *   between [date] and today, that is today itself, so walking forward through
 *   the past always comes back to today instead of stepping one empty day at a time.
 * - From a future day: the nearest later note, or the next day when there is none.
 */
internal fun dailiesForwardTarget(date: LocalDate, today: LocalDate, existing: List<LocalDate>): LocalDate {
    val nextNote = existing.firstOrNull { it > date }
    return when {
        date == today -> date.plusDays(1)
        date < today -> if (nextNote != null && nextNote < today) nextNote else today
        else -> nextNote ?: date.plusDays(1)
    }
}

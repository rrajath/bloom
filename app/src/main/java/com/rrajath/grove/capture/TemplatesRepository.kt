package com.rrajath.grove.capture

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

private val Context.templatesDataStore: DataStore<Preferences> by preferencesDataStore(name = "templates")
private val KEY = stringPreferencesKey("templates_json")

/** The kinds [TemplatesRepository] seeds a starter template for, each once per install. */
private val SEEDED_KINDS = listOf(TemplateKind.ROAM_NODE, TemplateKind.DAILY)

/** Set once [kind]'s starter template was seeded (or one already existed), so a deleted seed stays deleted. */
private fun seededKey(kind: TemplateKind) = booleanPreferencesKey("seeded_${kind.name.lowercase()}")

/**
 * Capture templates persisted as JSON; [DefaultTemplates] until the first save. One list
 * holds every kind; the Settings sections are views of it filtered by [TemplateKind].
 */
class TemplatesRepository(
    private val store: DataStore<Preferences>,
    /** The seeded list shown until the first save; read each time so it follows the UI language. */
    private val defaults: () -> List<CaptureTemplate> = { DefaultTemplates.all },
) {

    constructor(context: Context) : this(context.templatesDataStore, { DefaultTemplates.localized(context) })

    /** Bumped after every [save]; see [templates]. */
    private val saves = MutableStateFlow(0)

    /**
     * Re-subscribes to [DataStore.data] after each [save] because DataStore 1.2.1 can
     * lose a write for a collector that subscribes while that write is in flight: the
     * writer bumps the version before writing the file, the new collector reads the old
     * file tagged with the new version, then drops the cache update as already seen.
     * That happens when the templates list resumes while the editor's save is landing.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val templates: Flow<List<CaptureTemplate>> = flow {
        ensureSeeded()
        emitAll(saves.flatMapLatest { store.data })
    }
        .map { prefs -> prefs[KEY]?.let { TemplateSerializer.decode(it) } ?: defaults() }
        .distinctUntilChanged()

    private val seedLock = Mutex()
    @Volatile private var seedChecked = false

    /**
     * One-time starter templates for lists saved before a kind existed: for each of
     * [SEEDED_KINDS] not yet flagged, appends that kind's [DefaultTemplates] entry when
     * the saved list has no template of the kind, then sets the kind's flag, all in one
     * DataStore transaction. A list never saved needs no append ([defaults] already has
     * the seeds); only the flags are set, so deleting a seed later doesn't bring it back.
     * Runs before the first read of [templates] in this process.
     */
    suspend fun ensureSeeded() {
        if (seedChecked) return
        seedLock.withLock {
            if (seedChecked) return
            var wrote = false
            store.edit { prefs ->
                val pending = SEEDED_KINDS.filter { prefs[seededKey(it)] != true }
                if (pending.isEmpty()) return@edit
                prefs[KEY]?.let { json ->
                    val saved = TemplateSerializer.decode(json)
                    val seeds = defaults().filter { d -> d.kind in pending && saved.none { it.kind == d.kind } }
                    if (seeds.isNotEmpty()) prefs[KEY] = TemplateSerializer.encode(saved + seeds)
                }
                pending.forEach { prefs[seededKey(it)] = true }
                wrote = true
            }
            seedChecked = true
            if (wrote) saves.update { it + 1 }
        }
    }

    /** Replaces the whole list. Seeding runs first, so a seed can't be appended to [list] afterwards. */
    suspend fun save(list: List<CaptureTemplate>) {
        ensureSeeded()
        store.edit { it[KEY] = TemplateSerializer.encode(list) }
        saves.update { it + 1 }
    }

    suspend fun upsert(template: CaptureTemplate) {
        val current = templates.first()
        val updated = if (current.any { it.id == template.id }) {
            current.map { if (it.id == template.id) template else it }
        } else {
            current + template
        }
        save(updated)
    }

    suspend fun delete(id: String) {
        save(templates.first().filterNot { it.id == id })
    }

    /**
     * Moves template [id] one place up ([delta] < 0) or down within its section: it swaps
     * with the nearest template of the same [TemplateKind] in that direction, so templates
     * of other kinds keep their positions. A no-op at either end of its section.
     */
    suspend fun move(id: String, delta: Int) {
        if (delta == 0) return
        val current = templates.first().toMutableList()
        val from = current.indexOfFirst { it.id == id }
        if (from == -1) return
        val kind = current[from].kind
        val indices = if (delta < 0) (from - 1 downTo 0) else (from + 1..current.lastIndex)
        val to = indices.firstOrNull { current[it].kind == kind } ?: return
        current[from] = current[to].also { current[to] = current[from] }
        save(current)
    }

    companion object {
        fun newId(): String = UUID.randomUUID().toString()
    }
}

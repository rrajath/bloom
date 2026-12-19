package com.rrajath.grove.linkednotes

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** A collapsible section of the Linked Notes Lookup sheet. [storageKey] is persisted: never rename one. */
enum class LookupSection(val storageKey: String) {
    RECENT("recent"),
    FOLDER("folder"),
    DAILIES("dailies"),
    ;

    companion object {
        fun fromStorageOrNull(value: String): LookupSection? = entries.firstOrNull { it.storageKey == value }
    }
}

/** What the Lookup sheet remembers between openings: recent picks (org ids, newest first) and collapsed sections. */
data class LookupPrefs(
    val recent: List<String> = emptyList(),
    val collapsed: Set<LookupSection> = emptySet(),
)

/**
 * The Linked Notes Lookup sheet's own memory. Deliberately kept out of
 * [com.rrajath.grove.settings.GroveSettings] and its DataStore, so settings
 * export never sees it and import never touches it (design D5).
 */
interface LinkedNotesLookupStore {
    val prefs: Flow<LookupPrefs>

    /** Puts [id] first in Recent, dropping any earlier copy and anything past [RECENT_LIMIT]. */
    suspend fun recordPick(id: String)

    /** Drops [id] from Recent (a node that no longer exists). */
    suspend fun removeRecent(id: String)

    suspend fun setCollapsed(section: LookupSection, collapsed: Boolean)

    companion object {
        const val RECENT_LIMIT = 10
    }
}

/** [recent] with [id] moved (or added) to the front, deduplicated and capped at [limit]. */
fun pushRecent(recent: List<String>, id: String, limit: Int = LinkedNotesLookupStore.RECENT_LIMIT): List<String> =
    (listOf(id) + recent.filter { it != id }).take(limit)

private val Context.linkedNotesLookupDataStore: DataStore<Preferences> by preferencesDataStore(name = "linked_notes_lookup")

/**
 * [LinkedNotesLookupStore] over its own preferences file (`linked_notes_lookup`).
 * Every write is a single `updateData` read-modify-write, so two picks racing each
 * other both land.
 */
class DataStoreLinkedNotesLookupStore(private val dataStore: DataStore<Preferences>) : LinkedNotesLookupStore {

    constructor(context: Context) : this(context.linkedNotesLookupDataStore)

    override val prefs: Flow<LookupPrefs> = dataStore.data.map { p ->
        LookupPrefs(
            recent = decodeRecent(p[RECENT_KEY]),
            collapsed = p[COLLAPSED_KEY].orEmpty().mapNotNullTo(mutableSetOf(), LookupSection::fromStorageOrNull),
        )
    }.distinctUntilChanged()

    override suspend fun recordPick(id: String) {
        if (id.isBlank()) return
        update { p -> p[RECENT_KEY] = encodeRecent(pushRecent(decodeRecent(p[RECENT_KEY]), id)) }
    }

    override suspend fun removeRecent(id: String) {
        update { p -> p[RECENT_KEY] = encodeRecent(decodeRecent(p[RECENT_KEY]).filter { it != id }) }
    }

    override suspend fun setCollapsed(section: LookupSection, collapsed: Boolean) {
        update { p ->
            val current = p[COLLAPSED_KEY].orEmpty()
            p[COLLAPSED_KEY] = if (collapsed) current + section.storageKey else current - section.storageKey
        }
    }

    private suspend fun update(block: (MutablePreferences) -> Unit) {
        dataStore.updateData { it.toMutablePreferences().apply(block) }
    }

    private companion object {
        val RECENT_KEY = stringPreferencesKey("recent_ids")
        val COLLAPSED_KEY = stringSetPreferencesKey("collapsed_sections")

        // An org id never holds a newline, so one per line round-trips exactly.
        fun encodeRecent(ids: List<String>): String = ids.joinToString("\n")

        fun decodeRecent(raw: String?): List<String> =
            raw?.split('\n')?.filter { it.isNotBlank() }?.take(LinkedNotesLookupStore.RECENT_LIMIT).orEmpty()
    }
}

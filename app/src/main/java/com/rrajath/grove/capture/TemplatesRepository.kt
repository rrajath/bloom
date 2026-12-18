package com.rrajath.grove.capture

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.rrajath.grove.attach.normalizeVaultPath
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
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.util.UUID

private val Context.templatesDataStore: DataStore<Preferences> by preferencesDataStore(name = "templates")
private val KEY = stringPreferencesKey("templates_json")

/** The kinds [TemplatesRepository] seeds a starter template for, each once per install. */
private val SEEDED_KINDS = listOf(TemplateKind.ROAM_NODE, TemplateKind.DAILY)

/**
 * The linked notes folder the stored Roam node template folders are relative to ("" =
 * whole vault). Absent until the first folder pick, while they are still vault paths.
 */
private val FOLDERS_RELATIVE_TO = stringPreferencesKey("folders_relative_to")

/** Pending one-time notice of templates the first folder pick reset to the folder root (JSON). */
private val FOLDER_RESET_NOTICE = stringPreferencesKey("folder_reset_notice")

private val noticeJson = Json { ignoreUnknownKeys = true }
private val noticeSerializer = ListSerializer(TemplateFolderReset.serializer())

/** A Roam node template whose folder was outside the linked notes folder, reset to its root. */
@Serializable
data class TemplateFolderReset(
    val name: String,
    /** The template's folder before the reset, a vault path. */
    val oldFolder: String,
    /** The linked notes folder it now writes to ("" = whole vault). */
    val newFolder: String,
)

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
        .map { prefs -> prefs[KEY]?.let(::decodeOnce) ?: defaults() }
        .distinctUntilChanged()

    /** The last stored JSON and its decoded list; see [decodeOnce]. */
    @Volatile private var lastDecoded: Pair<String, List<CaptureTemplate>>? = null

    /**
     * [json] decoded, reusing the last result while the stored JSON is unchanged.
     * [templates] is cold: every collector (the Dailies config, each
     * `DailyNoteLookup.resolve`, the capture picker) re-reads DataStore, and
     * without this each one decoded the whole list again.
     */
    private fun decodeOnce(json: String): List<CaptureTemplate> {
        lastDecoded?.let { (cached, list) -> if (cached == json) return list }
        return TemplateSerializer.decode(json).also { lastDecoded = json to it }
    }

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

    /**
     * The linked notes folder the stored node template folders are relative to, or null
     * while they are still vault paths (no folder picked yet). Carried in backups.
     */
    suspend fun foldersRelativeTo(): String? = store.data.first()[FOLDERS_RELATIVE_TO]

    /** Templates the first folder pick reset, until [dismissFolderResetNotice]; empty when none. */
    val folderResetNotice: Flow<List<TemplateFolderReset>> = store.data
        .map { prefs -> prefs[FOLDER_RESET_NOTICE]?.let { decodeNotice(it) }.orEmpty() }
        .distinctUntilChanged()

    suspend fun dismissFolderResetNotice() {
        store.edit { it.remove(FOLDER_RESET_NOTICE) }
    }

    /**
     * Keeps node template folders relative to the linked notes [folder]
     * (`openspec/changes/linked-notes-folder-scope`, design §5), keyed on the
     * [FOLDERS_RELATIVE_TO] marker: the folder the stored template folders are relative to.
     *
     * - Marker absent (the first pick): each Roam node template folder, stored until now
     *   as a vault path, becomes relative to [folder]. One inside it loses the folder
     *   prefix; one outside it is reset to the folder root and recorded for the one-time
     *   notice ([folderResetNotice]). A blank folder (the vault root) already means the
     *   folder root, so it's left as is and not listed.
     * - Marker set but not [folder] (a confirmed later change): every Roam node template
     *   folder is reset to the new folder's root. No notice; the change-folder dialog
     *   already said so.
     *
     * The templates and the marker (and the notice) are written in one DataStore
     * transaction, so neither step can run twice or be lost: the app calls this whenever
     * the folder setting emits, and a crash between storing the folder and this call is
     * repaired on the next start. A no-op while the marker matches or no folder is picked.
     */
    suspend fun relativizeFolders(folder: String?) {
        if (folder == null) return
        val f = normalizeVaultPath(folder) ?: ""
        // The usual cold start: already relative to this folder. A plain read
        // instead of an edit transaction (the edit below re-checks the marker).
        if (store.data.first()[FOLDERS_RELATIVE_TO] == f) return
        ensureSeeded()
        var changed = false
        store.edit { prefs ->
            val marker = prefs[FOLDERS_RELATIVE_TO]
            if (marker == f) return@edit
            val saved = prefs[KEY]?.let { TemplateSerializer.decode(it) }
            val resets = mutableListOf<TemplateFolderReset>()
            val list = (saved ?: defaults()).map { t ->
                if (t.kind != TemplateKind.ROAM_NODE) return@map t
                if (marker != null) return@map t.copy(roamDirectory = "")
                val dir = normalizeVaultPath(t.roamDirectory) ?: ""
                when {
                    f.isEmpty() || dir.isEmpty() -> t
                    dir == f -> t.copy(roamDirectory = "")
                    dir.startsWith("$f/") -> t.copy(roamDirectory = dir.removePrefix("$f/"))
                    else -> {
                        resets += TemplateFolderReset(t.name, oldFolder = dir, newFolder = f)
                        t.copy(roamDirectory = "")
                    }
                }
            }
            // An unsaved list keeps following [defaults] unless a template actually changed.
            if (list != (saved ?: defaults())) prefs[KEY] = TemplateSerializer.encode(list)
            if (resets.isNotEmpty()) prefs[FOLDER_RESET_NOTICE] = noticeJson.encodeToString(noticeSerializer, resets)
            prefs[FOLDERS_RELATIVE_TO] = f
            changed = true
        }
        if (changed) saves.update { it + 1 }
    }

    /**
     * Replaces the list from a backup, with the folder its node template folders are
     * relative to ([foldersRelativeTo]; null for a backup whose folders are vault paths,
     * so the first-pick rewrite runs on them), in one transaction.
     */
    suspend fun restore(list: List<CaptureTemplate>, foldersRelativeTo: String?) {
        ensureSeeded()
        store.edit {
            it[KEY] = TemplateSerializer.encode(list)
            if (foldersRelativeTo == null) it.remove(FOLDERS_RELATIVE_TO) else it[FOLDERS_RELATIVE_TO] = foldersRelativeTo
        }
        saves.update { it + 1 }
    }

    private fun decodeNotice(text: String): List<TemplateFolderReset>? =
        runCatching { noticeJson.decodeFromString(noticeSerializer, text) }.getOrNull()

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

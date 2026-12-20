package com.rrajath.grove.vault

import java.io.FileNotFoundException
import kotlinx.coroutines.CancellationException

/**
 * The vault-root `.orgzlyignore` that Bloom shares with Orgzly Revived. Bloom only reads it,
 * at the start of every sync pass ([OrgzlyIgnoreReloader]); its lines come before the
 * Settings ignore list, so the last matching line of either decides ([rulesFor]).
 */
object OrgzlyIgnoreFile {
    /** Only this exact name is read; Syncthing's `.orgzlyignore.sync-conflict-*` copies never are. */
    const val NAME = ".orgzlyignore" // i18n: file name

    /** What one read of the file found. */
    sealed interface ReadResult {
        /** The file exists; [text] is normalized (see [normalize]). */
        data class Present(val text: String) : ReadResult

        /** The store reports no such file. On SAF that is also what an unreachable provider looks like. */
        data object NotFound : ReadResult

        /** The read failed outright; the cached rules should stay. */
        data class Failed(val error: Throwable) : ReadResult
    }

    /** Drops a leading byte-order mark and turns CRLF into LF, so line-ending churn isn't a change. */
    fun normalize(text: String): String = text.removePrefix("\uFEFF").replace("\r\n", "\n")

    /** The store's ignore rules: [fileText] (null when absent) followed by Bloom's own [ignoreList]. */
    fun rulesFor(fileText: String?, ignoreList: String): IgnorePatterns =
        IgnorePatterns(if (fileText == null) ignoreList else "$fileText\n$ignoreList")

    /**
     * Reads the file with the raw API, which never applies skip or ignore rules, so a `*` line
     * can't hide the rule file itself.
     */
    suspend fun read(store: FileStore): ReadResult = try {
        ReadResult.Present(normalize(store.openInput(NAME).use { it.readBytes().toString(Charsets.UTF_8) }))
    } catch (e: FileNotFoundException) {
        ReadResult.NotFound
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        ReadResult.Failed(e)
    }

    /**
     * Whether the vault root answers with at least one entry. SAF turns a failed query into
     * "no such file", so a missing rule file only counts as deleted when this holds; else a
     * provider outage would drop every rule at once and flash the whole vault into view.
     */
    suspend fun rootReachable(store: FileStore): Boolean = runCatching {
        store.listDirRaw("").isNotEmpty() || store.listSubdirs("").isNotEmpty()
    }.getOrDefault(false)
}

/**
 * Re-reads `.orgzlyignore` at the start of each sync pass and caches what it found through
 * [save]. [reload] returns true when the rules changed: the caller ends that pass, because
 * the cache change rebuilds the file store (fresh listing caches) and the rebuilt store's
 * attach runs a sync under the new rules. An unchanged file costs one small read and no write.
 */
class OrgzlyIgnoreReloader(
    /** The cached text (null: absent) and when it was read (null: never). */
    private val cached: suspend () -> Pair<String?, Long?>,
    private val save: suspend (text: String?, readAt: Long) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** True when the rules changed; [log] gets sync-log lines. */
    suspend fun reload(store: FileStore, log: (String) -> Unit = {}): Boolean {
        val (text, readAt) = cached()
        val found = when (val r = OrgzlyIgnoreFile.read(store)) {
            is OrgzlyIgnoreFile.ReadResult.Present -> r.text
            OrgzlyIgnoreFile.ReadResult.NotFound -> {
                if (text != null && !OrgzlyIgnoreFile.rootReachable(store)) {
                    return keepCached("vault root unreachable", log) // i18n: sync log, stays English
                }
                null
            }
            is OrgzlyIgnoreFile.ReadResult.Failed -> return keepCached(r.error.message, log)
        }
        val changed = found != text
        if (changed || readAt == null) save(found, now())
        if (changed) log("${OrgzlyIgnoreFile.NAME} changed, re-syncing under the new rules") // i18n: sync log, stays English
        return changed
    }

    private fun keepCached(why: String?, log: (String) -> Unit): Boolean {
        log("${OrgzlyIgnoreFile.NAME} unreadable ($why), keeping the cached rules") // i18n: sync log, stays English
        return false
    }
}

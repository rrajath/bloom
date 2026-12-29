package com.rrajath.grove.sync.remote

import com.rrajath.grove.PerfTrace
import com.rrajath.grove.vault.FileEntry
import com.rrajath.grove.vault.isAppleDouble
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * What the device and the server last agreed on for one file: its content [hash], the server's
 * [revision] of that content, and the server's own spelling of the path. [deleteHeld] marks a file
 * the server deleted in a mass delete that the user hasn't answered yet. [refusal] marks another
 * client's conflict copy that is settled and deleted here, but that the server won't delete.
 */
@Serializable
internal data class Baseline(
    val hash: String,
    val revision: String,
    val serverPath: String,
    val deleteHeld: Boolean = false,
    val refusal: DeleteRefusal? = null,
)

/** Whether the user has been told to delete the file on the server. */
@Serializable
internal enum class DeleteRefusal { UNTOLD, TOLD }

/**
 * The baselines of one vault, by [nameKey]. This is all sync remembers: whatever
 * differs from it is a pending change, so nothing pending can be lost with the process.
 *
 * Losing the file is safe. With no baselines the next pass is a first sync, where files that
 * differ become conflicts and nothing is overwritten.
 */
internal class BaselineStore(stateDir: File) {
    private val file = JsonMapFile(File(stateDir, "baselines.json"), Baseline.serializer())
    // Earlier builds synced `._*` files. A baseline left for one would read as a delete on the
    // server, so it is forgotten; the file itself stays on both sides.
    private val byPath = ConcurrentHashMap(file.read().filterKeys { !isAppleDouble(it) })

    @Volatile
    private var dirty = false

    val paths: Set<String> get() = byPath.keys.toSet()

    val size: Int get() = byPath.size

    operator fun get(path: String): Baseline? = byPath[path]

    operator fun set(path: String, baseline: Baseline) {
        if (byPath.put(path, baseline) != baseline) dirty = true
    }

    fun remove(path: String) {
        if (byPath.remove(path) != null) dirty = true
    }

    fun clear() {
        byPath.clear()
        dirty = true
    }

    fun save() {
        if (!dirty) return
        dirty = false // First: a change made during the write needs another one.
        try {
            PerfTrace.section(PerfTrace.REMOTE_SAVE_BASELINES) { file.write(byPath) }
        } catch (e: IOException) {
            dirty = true
            throw e
        }
    }
}

/** How old a file's time has to be before a later edit is sure to get another one. */
internal const val SETTLE_MS = 2_000L

/**
 * Content hashes of the working copy, remembered by `mtime:size` so a pass doesn't reread an
 * unchanged vault. A file modified within the last [SETTLE_MS] is hashed but not remembered: a
 * second edit in the same clock tick could leave both its time and its size unchanged.
 */
internal class LocalHashes(
    stateDir: File,
    private val copy: WorkingCopy,
    private val now: () -> Long,
) {
    @Serializable
    private data class Known(val stamp: String, val hash: String)

    private val file = JsonMapFile(File(stateDir, "local-hashes.json"), Known.serializer())
    private val byPath = ConcurrentHashMap(file.read())

    @Volatile
    private var dirty = false

    /** Hash of the file at [path] as it is now, or null when there is none. */
    fun hashOf(path: String): String? {
        val before = copy.stat(path) ?: return null
        val stamp = stampOf(before)
        byPath[path]?.takeIf { it.stamp == stamp }?.let { return it.hash }
        val hash = try {
            PerfTrace.section(PerfTrace.REMOTE_HASH) { copy.open(path).use { it.sha256() } }
        } catch (e: FileNotFoundException) {
            if (copy.stat(path) == null) return null
            throw e
        }
        if (copy.stat(path) == before && before.lastModified < now() - SETTLE_MS) {
            byPath[path] = Known(stamp, hash)
            dirty = true
        }
        return hash
    }

    /** Remembers [hash] for a file just written here, as [WorkingCopy.install] returned it. */
    fun remember(installed: FileEntry, hash: String) {
        byPath[installed.name] = Known(stampOf(installed), hash)
        dirty = true
    }

    private fun stampOf(file: FileEntry) = "${file.lastModified}:${file.size}"

    /** Drops entries for files that are gone, then writes the rest. */
    fun save(existing: Set<String>) {
        if (byPath.keys.retainAll(existing)) dirty = true
        if (!dirty) return
        PerfTrace.section(PerfTrace.REMOTE_SAVE_HASHES) { file.write(byPath) }
        dirty = false
    }
}

/** The files the last pass left alone because of their names, so they are still named after a restart. */
internal class CollisionStore(stateDir: File) {
    private val file = JsonMapFile(File(stateDir, "name-collisions.json"), NameCollision.serializer())

    @Volatile
    var current: List<NameCollision> = file.read().values.toList()
        private set

    fun save(collisions: List<NameCollision>) {
        if (collisions == current) return
        file.write(collisions.associateBy { (if (it.onServer) "server:" else "here:") + it.key })
        current = collisions
    }
}

/** When the last pass that got through ended, by this device's clock. Only ever shown, never compared. */
internal class LastSync(stateDir: File) {
    private val file = File(stateDir, "last-sync")

    @Volatile
    var at: Long? = try {
        file.readText().toLongOrNull()
    } catch (_: IOException) {
        null
    }
        private set

    fun save(now: Long) {
        file.parentFile?.mkdirs()
        val temp = File(file.path + ".tmp")
        temp.writeText(now.toString())
        if (!temp.renameTo(file)) throw IOException("Couldn't replace ${file.name}")
        at = now
    }
}

/** A map stored as one JSON file, replaced as a whole. A missing or unreadable file is an empty map. */
private class JsonMapFile<V>(private val file: File, values: KSerializer<V>) {
    private val serializer = MapSerializer(String.serializer(), values)

    fun read(): Map<String, V> = try {
        json.decodeFromString(serializer, file.readText())
    } catch (_: IOException) {
        emptyMap()
    } catch (_: IllegalArgumentException) { // SerializationException is one
        emptyMap()
    }

    fun write(map: Map<String, V>) {
        file.parentFile?.mkdirs()
        val temp = File(file.path + ".tmp")
        temp.writeSynced { it.write(json.encodeToString(serializer, map.toSortedMap()).toByteArray()) }
        if (!temp.renameTo(file)) throw IOException("Couldn't replace ${file.name}")
    }

    private companion object {
        val json = Json { ignoreUnknownKeys = true }
    }
}

/**
 * Writes this file and forces it to storage. Without that, a power cut after the rename can leave
 * an empty file behind, which sync would take for an edit that emptied the note.
 */
internal fun <T> File.writeSynced(write: (FileOutputStream) -> T): T = FileOutputStream(this).use { out ->
    write(out).also {
        out.flush()
        out.fd.sync()
    }
}

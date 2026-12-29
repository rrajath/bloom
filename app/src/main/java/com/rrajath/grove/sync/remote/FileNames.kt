package com.rrajath.grove.sync.remote

import kotlinx.serialization.Serializable
import java.text.Normalizer

/**
 * The name by which the device's file and the server's are the same one. "café" can be stored with
 * one character for the "é" or with two, and a Mac client may send the second form.
 */
internal fun nameKey(path: String): String = Normalizer.normalize(path, Normalizer.Form.NFC)

/** Whether the name [key] is the same in every Unicode form, so no other file can share it. */
internal fun hasOneSpelling(key: String): Boolean = Normalizer.isNormalized(key, Normalizer.Form.NFD)

/**
 * Files whose names differ only in Unicode form, so nothing tells which of them the other side's
 * file is. None of them syncs until one is renamed. [files] has each path as it is really spelled,
 * and [onServer] says where they are.
 */
@Serializable
data class NameCollision(val files: List<String>, val onServer: Boolean) {
    internal val key: String get() = nameKey(files.first())
}

/** One side's files by [nameKey]. */
internal class FilesByName<T : Any>(files: Collection<T>, private val pathOf: (T) -> String) {
    private val all: Map<String, List<T>> = files.groupBy { nameKey(pathOf(it)) }

    val keys: Set<String> get() = all.keys

    /** The file called [key]; any one of them if several are. */
    operator fun get(key: String): T? = all[key]?.first()

    fun collisions(onServer: Boolean): List<NameCollision> =
        all.values.filter { it.size > 1 }.map { files -> NameCollision(files.map(pathOf).sorted(), onServer) }
}

/** The folders one side has, for putting a new file into the one that is there, however it is spelled. */
internal class FolderNames(folders: Iterable<String>) {
    private val byKey = HashMap<String, String>()

    init {
        for (folder in folders) {
            var dir = folder
            while (dir.isNotEmpty() && byKey.putIfAbsent(nameKey(dir), dir) == null) dir = parentOf(dir)
        }
    }

    /** Where the file called [key] goes on this side. */
    fun place(key: String): String {
        var dir = parentOf(key)
        while (dir.isNotEmpty()) {
            byKey[dir]?.let { return it + key.removePrefix(dir) }
            dir = parentOf(dir)
        }
        return key
    }

    /** [place], or null when the folder itself isn't one of these. */
    fun placeInKnown(key: String): String? {
        val dir = parentOf(key)
        return if (dir.isEmpty()) key else byKey[dir]?.let { it + key.removePrefix(dir) }
    }
}

internal fun parentOf(path: String): String = path.substringBeforeLast('/', "")

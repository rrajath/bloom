package com.rrajath.grove.sync.remote

import com.rrajath.grove.vault.FileEntry
import com.rrajath.grove.vault.FileStore
import com.rrajath.grove.vault.isAppleDouble
import com.rrajath.grove.vault.vaultPath
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException

/** The file at [path] couldn't be copied. */
class FolderCopyException(val path: String, cause: Throwable? = null) : IOException("Couldn't copy $path", cause)

/** [done] of [total] files are copied. */
data class CopyProgress(val done: Int, val total: Int)

/**
 * Exports a vault's files, all but dot-folders and macOS `._*` files, from one store into another, byte for byte. Never
 * changes a file the target already has: a file whose name is taken there gets a new one, unless
 * the one there has the same content. Reads every copy back, because the originals may be deleted
 * afterwards.
 *
 * The working copy may hold what the target can't: two names that differ only in case. Such names
 * count as the same one, whether or not the target would tell them apart.
 */
internal class FolderCopy(
    private val from: FileStore,
    private val to: FileStore,
    /** Copies only these files. */
    private val only: Set<String>? = null,
) {
    /** Returns how many of the files are in the target now. Files that are gone meanwhile are left out. */
    suspend fun copy(onProgress: (CopyProgress) -> Unit = {}): Int {
        val there = Folder(to.listAllRaw())
        val sources = from.listAllRaw()
            .filter { !isAppleDouble(it.name) && (only == null || it.name in only) }
        // No renamed file may take a name that another one still needs.
        val needed = sources.mapTo(HashSet()) { fold(it.name) }
        var copied = 0
        sources.forEachIndexed { done, file ->
            currentCoroutineContext().ensureActive()
            onProgress(CopyProgress(done, sources.size))
            if (place(there, file, needed)) copied++
        }
        return copied
    }

    /** False when the file is gone since it was listed. */
    private suspend fun place(there: Folder, file: FileEntry, needed: Set<String>): Boolean {
        val hash = guarded(file.name) { hash(from, file.name) } ?: return false
        val wanted = there.place(file.name)
        val names = sequenceOf(wanted) + freeNames(wanted).filter { fold(it) !in needed }
        for (name in names) {
            val existing = there.find(name)
            if (existing == null) {
                write(there, file, name)
                return true
            }
            // There already, perhaps from an earlier try that didn't get to the end.
            if (guarded(file.name) { hash(to, existing) } == hash) return true
        }
        error("freeNames never ends")
    }

    private suspend fun write(there: Folder, file: FileEntry, target: String) = guarded(file.name) {
        if (!to.createBinary(target)) throw FolderCopyException(file.name)
        var isDone = false
        try {
            val sent = from.openInput(file.name).use { input ->
                to.openOutput(target).use { output -> input.sha256(output).also { (output as? FileOutputStream)?.force() } }
            }
            if (hash(to, target) != sent) throw FolderCopyException(file.name)
            isDone = true
            there.add(target)
        } finally {
            // Half a file would count as another one when the user tries again.
            if (!isDone) withContext(NonCancellable) { runCatching { to.deleteRaw(target) } }
        }
    }

    private suspend fun hash(store: FileStore, path: String): String? = try {
        store.openInput(path).use { it.sha256() }
    } catch (e: FileNotFoundException) {
        if (store.statRaw(path) != null) throw e
        null
    }

    /** Names [path]'s error. Storage providers throw more than IOExceptions. */
    private suspend fun <T> guarded(path: String, block: suspend () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: FolderCopyException) {
        throw e
    } catch (e: IOException) {
        throw FolderCopyException(path, e)
    } catch (e: RuntimeException) {
        throw FolderCopyException(path, e)
    }

    /** What is in the target, kept up to date as files are added. */
    private class Folder(files: List<FileEntry>) {
        private val byName = HashMap<String, String>()
        private val dirs = HashMap<String, String>()

        init {
            files.forEach { add(it.name) }
        }

        fun add(path: String) {
            byName.putIfAbsent(fold(path), path)
            var dir = parentOf(path)
            while (dir.isNotEmpty() && dirs.putIfAbsent(fold(dir), dir) == null) dir = parentOf(dir)
        }

        fun find(path: String): String? = byName[fold(path)]

        /** [path], in the folder that is there already however it is spelled. */
        fun place(path: String): String {
            var dir = parentOf(path)
            while (dir.isNotEmpty()) {
                dirs[fold(dir)]?.let { return it + path.substring(dir.length) }
                dir = parentOf(dir)
            }
            return path
        }
    }
}

/** [wanted], or the first free name after it, where names that differ only in case count as the same one. */
internal fun freeName(wanted: String, taken: Collection<String>): String {
    val folded = taken.mapTo(HashSet(), ::fold)
    return (sequenceOf(wanted) + freeNames(wanted)).first { fold(it) !in folded }
}

private fun fold(path: String): String = nameKey(path).lowercase()

/** `notes/inbox (1).org`, `notes/inbox (2).org`, and so on for `notes/inbox.org`. */
private fun freeNames(path: String): Sequence<String> {
    val leaf = path.substringAfterLast('/')
    val dot = leaf.lastIndexOf('.').takeIf { it > 0 } ?: leaf.length
    return generateSequence(1) { it + 1 }
        .map { vaultPath(parentOf(path), "${leaf.substring(0, dot)} ($it)${leaf.substring(dot)}") }
}

/** Not every provider hands out a real file; the read-back afterwards covers those as well as it can. */
private fun FileOutputStream.force() = try {
    flush()
    fd.sync()
} catch (_: IOException) {
}

package com.rrajath.grove.sync.remote

import com.rrajath.grove.vault.FileEntry
import com.rrajath.grove.vault.FileStore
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

/** What happens where the folder already has another file under a name that is needed. */
enum class OnDifferent {
    OVERWRITE,

    /** The vault's file gets the name, and the folder's own is renamed. */
    KEEP_BOTH,

    /** The folder's file stays as it is, and the vault's gets another name. */
    LEAVE_THERE,
}

/** What the user has to decide before files are copied into a folder. */
data class CopyQuestions(
    /** Files the folder has too, with other content. */
    val differing: List<String> = emptyList(),
    /** Files whose names differ only in case, so the folder may not tell them apart. */
    val casePairs: List<List<String>> = emptyList(),
)

/** [done] of [total] files are copied; [path] is next. */
data class CopyProgress(val path: String, val done: Int, val total: Int)

/**
 * Copies a vault's files, all but dot-folders, from one store into another, byte for byte. Never
 * replaces a file the target already has unless told to, and reads every copy back, because the
 * originals may be deleted afterwards.
 *
 * Copying takes no lock, so files can change meanwhile. [catchUp], called under the vault's write
 * lock, brings the copy up to date with them.
 *
 * The working copy may hold what the target can't: two names that differ only in case. Unless
 * [ignoreCase] is off, such names count as the same one, whether or not the target would.
 */
internal class FolderCopy(
    private val from: FileStore,
    private val to: FileStore,
    private val ignoreCase: Boolean = true,
    /** Copies only these files. */
    private val only: Set<String>? = null,
    private val now: () -> Long = System::currentTimeMillis,
    private val onCopied: (target: String, source: FileEntry) -> Unit = { _, _ -> },
) {
    /** [isOurs]: this copy made the file, rather than finding it there with the same content. */
    private class Copied(
        val source: FileEntry, val isSettled: Boolean, val hash: String, val target: String, val isOurs: Boolean,
    )

    private val copied = LinkedHashMap<String, Copied>()
    private var known: Folder? = null

    /** The names the vault's files need, which no renamed file may take. */
    private var needed: Set<String> = emptySet()

    /** Compares the two sides. Changes nothing. */
    suspend fun questions(): CopyQuestions {
        val there = Folder(to.listAllRaw()).also { known = it }
        val differing = mutableListOf<String>()
        val casePairs = mutableListOf<List<String>>()
        for (group in sources().groupBy { fold(it.name) }.values) {
            currentCoroutineContext().ensureActive()
            if (group.size > 1) {
                if (group.any { !isSame(it.name, there.exactly(it.name)) }) casePairs += group.map { it.name }
                continue
            }
            val path = group.single().name
            val existing = there.find(path) ?: continue
            if (!isSame(path, existing)) differing += path
        }
        return CopyQuestions(differing, casePairs)
    }

    /**
     * Copies everything. [onDifferent] answers [CopyQuestions.differing]. Of names that differ only
     * in case, the one in [keepsName] keeps it (the first if none is), and the others get a new one;
     * the folder's own file of that name is then never overwritten, since nobody was asked.
     */
    suspend fun copy(
        onDifferent: OnDifferent,
        keepsName: Set<String> = emptySet(),
        onProgress: (CopyProgress) -> Unit = {},
    ) {
        val there = folder()
        val sources = sources()
        val groups = sources.groupBy { fold(it.name) }
        needed = groups.keys
        var done = 0
        for (group in groups.values) {
            val first = group.firstOrNull { it.name in keepsName } ?: group.first()
            for (file in listOf(first) + (group - first)) {
                currentCoroutineContext().ensureActive()
                onProgress(CopyProgress(file.name, done++, sources.size))
                val same = there.exactly(file.name)
                val how = when {
                    group.size == 1 -> onDifferent
                    file == first || (same != null && isSame(file.name, same)) -> OnDifferent.KEEP_BOTH
                    else -> null
                }
                place(there, file, how)
            }
        }
    }

    /** Repeats what happened to the vault's files since they were copied. */
    suspend fun catchUp() {
        val there = folder()
        val sources = sources()
        needed = sources.mapTo(HashSet()) { fold(it.name) }
        val names = sources.mapTo(HashSet()) { it.name }
        for ((path, done) in copied.entries.toList()) {
            if (path in names) continue
            guarded(path) {
                if (done.isOurs && hash(to, done.target) == done.hash && to.deleteRaw(done.target)) there.remove(done.target)
            }
            copied -= path
        }
        for (file in sources) {
            val done = copied[file.name]
            when {
                done == null -> place(there, file, OnDifferent.LEAVE_THERE)
                done.source == file && done.isSettled -> Unit
                guarded(file.name) { hash(from, file.name) } == done.hash -> Unit
                guarded(file.name) { hash(to, done.target) } == done.hash -> write(there, file, done.target, isNew = false)
                else -> place(there, file, OnDifferent.LEAVE_THERE)
            }
        }
    }

    /** Null [onDifferent]: the file must take a new name whatever is there. */
    private suspend fun place(there: Folder, file: FileEntry, onDifferent: OnDifferent?) {
        val hash = guarded(file.name) { hash(from, file.name) } ?: return // Gone since it was listed.
        val wanted = there.place(file.name)
        val existing = there.find(wanted)
        when {
            onDifferent == null -> placeRenamed(there, file, wanted, hash)
            existing == null -> write(there, file, wanted, isNew = true)
            guarded(file.name) { hash(to, existing) } == hash -> remember(file, hash, existing, isOurs = false)
            onDifferent == OnDifferent.OVERWRITE -> write(there, file, existing, isNew = false)
            onDifferent == OnDifferent.LEAVE_THERE -> placeRenamed(there, file, wanted, hash)
            else -> {
                val aside = freeNames(existing).first { there.find(it) == null && fold(it) !in needed }
                guarded(file.name) {
                    if (!to.renameRaw(existing, aside.substringAfterLast('/'))) throw FolderCopyException(file.name)
                }
                there.remove(existing)
                there.add(aside)
                write(there, file, wanted, isNew = true)
            }
        }
    }

    private suspend fun placeRenamed(there: Folder, file: FileEntry, wanted: String, hash: String) {
        for (name in freeNames(wanted)) {
            if (fold(name) in needed) continue
            val existing = there.find(name) ?: return write(there, file, name, isNew = true)
            // Copied by an earlier try that didn't get to the end.
            if (guarded(file.name) { hash(to, existing) } == hash) return remember(file, hash, existing, isOurs = false)
        }
    }

    private suspend fun write(there: Folder, file: FileEntry, target: String, isNew: Boolean) = guarded(file.name) {
        if (isNew && !to.createBinary(target)) throw FolderCopyException(file.name)
        var isDone = false
        try {
            val sent = from.openInput(file.name).use { input ->
                to.openOutput(target).use { output -> input.sha256(output).also { (output as? FileOutputStream)?.force() } }
            }
            if (hash(to, target) != sent) throw FolderCopyException(file.name)
            isDone = true
            there.add(target)
            onCopied(target, file)
            remember(file, sent, target, isOurs = true)
        } finally {
            // Half a file would count as one that differs when the user tries again.
            if (isNew && !isDone) withContext(NonCancellable) { runCatching { to.deleteRaw(target) } }
        }
    }

    private fun remember(file: FileEntry, hash: String, target: String, isOurs: Boolean) {
        copied[file.name] = Copied(file, file.lastModified < now() - SETTLE_MS, hash, target, isOurs)
    }

    private suspend fun folder(): Folder = known ?: Folder(to.listAllRaw()).also { known = it }

    private suspend fun sources(): List<FileEntry> =
        from.listAllRaw().let { all -> if (only == null) all else all.filter { it.name in only } }

    private suspend fun isSame(path: String, target: String?): Boolean = target != null && guarded(path) {
        hash(from, path) == hash(to, target)
    }

    private suspend fun hash(store: FileStore, path: String): String? = try {
        store.openInput(path).use { it.sha256() }
    } catch (e: FileNotFoundException) {
        if (store.statRaw(path) != null) throw e
        null
    }

    private fun fold(path: String): String = if (ignoreCase) nameKey(path).lowercase() else path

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
    private inner class Folder(files: List<FileEntry>) {
        private val exact = HashSet<String>()
        private val byName = HashMap<String, String>()
        private val dirs = HashMap<String, String>()

        init {
            files.forEach { add(it.name) }
        }

        fun add(path: String) {
            exact += path
            byName.putIfAbsent(fold(path), path)
            var dir = parentOf(path)
            while (dir.isNotEmpty() && dirs.putIfAbsent(fold(dir), dir) == null) dir = parentOf(dir)
        }

        fun remove(path: String) {
            exact -= path
            byName.remove(fold(path), path)
        }

        fun exactly(path: String): String? = path.takeIf { it in exact }

        fun find(path: String): String? = exactly(path) ?: byName[fold(path)]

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

    private companion object {
        /** A second edit this soon after the first could leave a file's time and size as they were. */
        const val SETTLE_MS = 2_000L
    }
}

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

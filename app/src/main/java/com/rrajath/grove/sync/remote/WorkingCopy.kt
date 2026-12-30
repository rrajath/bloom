package com.rrajath.grove.sync.remote

import com.rrajath.grove.PerfTrace
import com.rrajath.grove.vault.FileEntry
import com.rrajath.grove.vault.isAppleDouble
import com.rrajath.grove.vault.vaultPath
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream

/** The device's own file or folder couldn't be read or changed. Other files are unaffected. */
internal class LocalFileException(message: String) : IOException(message)

/**
 * A remote vault's working copy as sync sees it: every file outside dot-folders, whatever the
 * ignore rules and attachment skips hide from the rest of the app. Only macOS `._*` files stay out.
 *
 * [install] and [delete] change notes, so they are called only under `Vault.withWriteLock`, after
 * checking that the file still holds what sync last read. `WritePathRegistryTest` tracks callers.
 */
internal class WorkingCopy(private val root: File) {
    /** A dot-folder, so no vault listing shows it; on the same filesystem, so a rename is atomic. */
    private val tempDir = File(root, ".bloom-sync")

    fun exists(): Boolean = root.isDirectory

    /**
     * Every file, by vault-relative path. Throws when a folder can't be read: files missing from
     * this list count as deleted here, and would be deleted on the server.
     */
    fun list(): Set<String> {
        val files = sortedSetOf<String>()
        fun walk(dir: File, path: String) {
            val children = dir.listFiles() ?: throw IOException("Couldn't list the working copy folder \"$path\"")
            for (child in children) {
                val childPath = vaultPath(path, child.name)
                when {
                    child.isFile -> if (!isAppleDouble(child.name)) files += childPath
                    child.isDirectory && !isSystemFolder(child.name) -> walk(child, childPath)
                }
            }
        }
        PerfTrace.section(PerfTrace.REMOTE_SCAN) { if (exists()) walk(root, "") }
        return files
    }

    fun stat(path: String): FileEntry? =
        resolve(path).takeIf { it.isFile }?.let { FileEntry(path, it.lastModified(), it.length()) }

    fun open(path: String): InputStream = FileInputStream(resolve(path))

    fun newTemp(): File {
        if (!tempDir.isDirectory && !tempDir.mkdirs()) throw IOException("Couldn't create ${tempDir.name}")
        return File.createTempFile("download", null, tempDir)
    }

    /** Removes downloads a killed process left behind. */
    fun clearTemps() {
        tempDir.deleteRecursively()
    }

    /**
     * Puts the finished download [temp] at [path] in one step, replacing what is there.
     *
     * Returns the file with a time and size that no other content of it has, so that its hash can
     * be remembered without reading it again. For that the file is dated back by [SETTLE_MS]: an
     * edit right after this would otherwise fall in the same clock tick. Null when that can't be
     * had, because the replaced file is about as new or the time can't be set.
     */
    fun install(temp: File, path: String): FileEntry? {
        val target = resolve(path)
        val datedBack = temp.lastModified() - SETTLE_MS
        val isDatedBack = datedBack > target.lastModified() && temp.setLastModified(datedBack)
        // Read before the rename: afterwards it could already be an edit's.
        val installed = FileEntry(path, temp.lastModified(), temp.length())
        val parent = target.parentFile
        if (parent != null && !parent.isDirectory && !parent.mkdirs()) {
            throw LocalFileException("Couldn't create the folder for $path")
        }
        if (!temp.renameTo(target)) throw LocalFileException("Couldn't replace $path")
        return installed.takeIf { isDatedBack }
    }

    /** Dates [path] [millis]. Best effort: nothing but what the user is shown depends on it. */
    fun setModified(path: String, millis: Long) {
        resolve(path).setLastModified(millis)
    }

    /** Deletes [path], and the folders this leaves empty. */
    fun delete(path: String) {
        val target = resolve(path)
        if (!target.delete()) throw LocalFileException("Couldn't delete $path")
        var dir = target.parentFile
        // File.delete refuses a folder that still holds something.
        while (dir != null && dir != root && dir.delete()) dir = dir.parentFile
    }

    private fun resolve(path: String): File {
        require(path.split('/').all(::isPlainName)) { "Not a vault path: $path" }
        return File(root, path)
    }
}

/** Dot-folders (`.git`, `.stfolder`) never sync in either direction. */
internal fun isSystemFolder(leaf: String): Boolean = leaf.startsWith(".")

/** Whether [leaf] names one file or folder. Guards against a server that lists `../` names. */
internal fun isPlainName(leaf: String): Boolean =
    leaf.isNotEmpty() && leaf != "." && leaf != ".." && leaf.none { it == '/' || it == '\u0000' }

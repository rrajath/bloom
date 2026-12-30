package com.rrajath.grove.sync.remote

import com.rrajath.grove.sync.SyncProblem
import java.io.IOException
import java.io.InputStream

/**
 * One file or folder on the server. [path] is relative to the vault's folder on the server, with
 * `/` separators, spelled exactly as the server spells it.
 *
 * [revision] changes whenever the file's content does: the server's ETag, else `mtime:size` as
 * the server reports them. It is only ever compared for equality, never ordered, and never
 * compared with anything from the device. Meaningless for a folder.
 *
 * [modified] is when the file was last changed as the server puts it, an HTTP date. Only ever shown
 * to the user, so nobody parses it for a whole listing.
 */
data class RemoteEntry(
    val path: String,
    val isDir: Boolean,
    val revision: String,
    val size: Long,
    val modified: String? = null,
)

/**
 * A client for one kind of server. It only moves bytes and reports revisions: every rule about
 * what to send, fetch, keep or delete lives in [Reconciler], and every write goes through
 * [RemoteWriter]. There are no capability flags. A server that ignores the expected revision is
 * still safe to use, because [RemoteWriter] also checks before and after each write.
 *
 * Failures: [StaleRevisionException] when the server refused a write because the file moved on,
 * [RemoteFileException] when it refused this one file, and any other [IOException] when the
 * server can't be used at all right now (which ends the pass). That one is a
 * [RemoteProblemException] whenever the user can be told why.
 */
interface RemoteBackend {
    /** A pass begins. A client that remembers whom it may send the login to forgets it here. */
    fun onPassStart() = Unit

    /**
     * Files and folders directly inside [dir] ("" for the vault's folder). Must throw when the
     * listing failed, can't be shown to be complete, or [dir] isn't there; never return a partial one.
     */
    suspend fun listFolder(dir: String): List<RemoteEntry>

    /** What is at [path] now, or null when nothing is there. */
    suspend fun stat(path: String): RemoteEntry?

    /** Hands the content of [path] to [read]. The stream must throw, not end, if it is cut short. */
    suspend fun <T> get(path: String, read: (InputStream) -> T): T

    /**
     * Writes [body] to [path], creating missing parent folders. The server is asked to do so only
     * if the file is still at [expected], or, when that is null, only if there is no file.
     * Returns the new revision if the server's answer named it, in the form [stat] gives.
     */
    suspend fun put(path: String, expected: String?, body: UploadBody): String?

    /** Deletes [path] if it is still at [expected]. Does nothing when it is already gone. */
    suspend fun delete(path: String, expected: String)

    /**
     * Moves the file [from] to [to], creating missing parent folders, if [from] is still at
     * [expected]. Never replaces a file at [to]. False when the server can't or won't move it.
     */
    suspend fun move(from: String, to: String, expected: String): Boolean
}

/** The server refused a write because the file is no longer at the expected revision (HTTP 412). */
class StaleRevisionException(path: String) : IOException("Changed on the server: $path")

/**
 * The server's listing can't be right: it is empty or leaves out files that are there. Ends the
 * pass, because a file missing from a listing counts as deleted.
 */
class SuspectListingException(message: String) : IOException(message)

/**
 * The server can't be used right now, for a reason the UI has a name for. A client doesn't know
 * whether the device is offline: it reports [SyncProblem.UNREACHABLE], and [RemoteSync] looks.
 */
abstract class RemoteProblemException(
    val problem: SyncProblem,
    message: String,
    cause: Throwable? = null,
) : IOException(message, cause)

/** The server refused or can't handle this one file. Other files are unaffected. */
class RemoteFileException(message: String, cause: Throwable? = null) : IOException(message, cause)

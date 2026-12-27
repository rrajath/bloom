package com.rrajath.grove.vault

import android.content.Context
import android.provider.DocumentsContract
import androidx.core.net.toUri
import com.rrajath.grove.BuildConfig
import com.rrajath.grove.attach.AttachSkipRoots
import com.rrajath.grove.attach.AttachmentFileProvider
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/**
 * One configured vault. Persisted as a list so several vaults can come later without another
 * settings migration; today the list holds at most one.
 *
 * [id] is a UUID made once, when the vault is first configured. It is never derived from the
 * folder or server address, because both can change while the vault stays the same.
 */
data class VaultConfig(
    val id: String,
    /** The vault folder's own name ("" when it can't be read), or the kind of server. */
    val name: String,
    val backend: VaultBackend,
) {
    /**
     * True when this build has no sync client for the vault's backend (a kind added by another
     * version, or remote vaults turned off). Such a vault stays readable and editable from its
     * working copy, but nothing may be sent to or fetched from its server.
     */
    val isSyncPaused: Boolean get() = isSyncPaused(BuildConfig.REMOTE_VAULTS)

    internal fun isSyncPaused(remoteVaults: Boolean): Boolean = when (backend) {
        is VaultBackend.Local -> false
        is VaultBackend.Remote -> !remoteVaults || backend.kind != VaultBackend.Remote.WEBDAV
    }

    companion object {
        /**
         * A new vault on a WebDAV server. Its name says only what kind of server it is: settings
         * are backed up, and must not hold the address.
         */
        fun webDav(): VaultConfig = VaultConfig(
            id = UUID.randomUUID().toString(),
            name = "WebDAV", // i18n: a protocol name
            backend = VaultBackend.Remote(VaultBackend.Remote.WEBDAV),
        )

        /**
         * The vault for the folder at [treeUri]. Keeps [previous]'s ID if that is a folder too, so
         * picking another folder (or the same one again) changes where the vault is, not which
         * vault it is. A vault on a server is another one.
         */
        fun local(treeUri: String, previous: VaultConfig? = null): VaultConfig = VaultConfig(
            id = previous?.takeIf { it.backend is VaultBackend.Local }?.id ?: UUID.randomUUID().toString(),
            name = vaultFolderName(treeUri),
            backend = VaultBackend.Local(treeUri),
        )
    }
}

/** Where a vault's files live. */
sealed interface VaultBackend {
    /** A folder on the device, behind a persisted SAF tree URI. */
    data class Local(val treeUri: String) : VaultBackend

    /**
     * A server, synced through a working copy on the device. [kind] stays a plain string so a
     * kind this build doesn't know survives being read and written back.
     */
    data class Remote(val kind: String) : VaultBackend {
        companion object {
            const val WEBDAV = "webdav"
        }
    }
}

/** The app-private directory holding everything stored for the vault [vaultId]. */
fun vaultDir(filesDir: File, vaultId: String): File = File(filesDir, "vaults/$vaultId")

/** The working copy of the remote vault [vaultId]. */
fun vaultWorkingCopy(filesDir: File, vaultId: String): File = File(vaultDir(filesDir, vaultId), "tree")

/** What sync remembers about the remote vault [vaultId]. Outside the working copy, so no listing sees it. */
fun vaultSyncState(filesDir: File, vaultId: String): File = File(vaultDir(filesDir, vaultId), "state")

/**
 * The store holding [vault]'s files: its SAF folder, or a remote vault's working copy. The working
 * copy opens whether or not this build can sync it ([VaultConfig.isSyncPaused]).
 */
fun openVaultStore(
    context: Context,
    vault: VaultConfig,
    ignore: IgnorePatterns,
    attachRoots: AttachSkipRoots,
): FileStore = when (val backend = vault.backend) {
    is VaultBackend.Local -> SafFileStore(context, backend.treeUri.toUri(), ignore, attachRoots = attachRoots)
    is VaultBackend.Remote ->
        JvmFileStore(
            vaultWorkingCopy(context.filesDir, vault.id), ignore, attachRoots = attachRoots,
            uriFor = { AttachmentFileProvider.uriFor(context, it) },
        )
}

/**
 * The folder name in a SAF tree URI: `org` for the tree document id `primary:Documents/org`.
 * "" when the id can't be read.
 */
private fun vaultFolderName(treeUri: String): String = runCatching {
    DocumentsContract.getTreeDocumentId(treeUri.toUri())
        .substringAfterLast('/')
        .substringAfterLast(':')
}.getOrDefault("")

/**
 * The stored form of the vault list. The backend is flat (`kind` plus an optional `treeUri`)
 * rather than a polymorphic type, so an unknown kind decodes to [VaultBackend.Remote] instead
 * of failing the whole list.
 */
object VaultConfigCodec {
    private const val KIND_LOCAL = "local"
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private data class Stored(
        val id: String,
        val name: String = "",
        val kind: String,
        val treeUri: String? = null,
    )

    fun encode(vaults: List<VaultConfig>): String = json.encodeToString(
        ListSerializer(Stored.serializer()),
        vaults.map { v ->
            when (val b = v.backend) {
                is VaultBackend.Local -> Stored(v.id, v.name, KIND_LOCAL, b.treeUri)
                is VaultBackend.Remote -> Stored(v.id, v.name, b.kind)
            }
        },
    )

    /** The vaults in [encoded]; empty when it is missing or malformed. */
    fun decode(encoded: String?): List<VaultConfig> {
        if (encoded.isNullOrBlank()) return emptyList()
        val stored = runCatching { json.decodeFromString(ListSerializer(Stored.serializer()), encoded) }
            .getOrDefault(emptyList())
        return stored.mapNotNull { s ->
            val backend = when {
                s.kind != KIND_LOCAL -> VaultBackend.Remote(s.kind)
                s.treeUri != null -> VaultBackend.Local(s.treeUri)
                else -> return@mapNotNull null
            }
            VaultConfig(s.id, s.name, backend)
        }
    }
}

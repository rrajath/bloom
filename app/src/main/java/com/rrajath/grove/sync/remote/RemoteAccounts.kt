package com.rrajath.grove.sync.remote

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.rrajath.grove.vault.vaultDir
import com.rrajath.grove.vault.vaultSyncState
import com.rrajath.grove.vault.vaultWorkingCopy
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** How to reach one remote vault's folder. Never logged: [toString] hides all of it. */
@Serializable
data class RemoteAccount(
    val address: String,
    val username: String,
    val password: String,
    /** What the user calls this server; empty for none. */
    val name: String = "",
) {
    override fun toString(): String = "RemoteAccount(hidden)"

    /** Host and username, to show the user which server this is. */
    fun label(): String = "${server().host} · $username"

    /** Whether [other] is the same folder of the same user, so that what sync remembers still holds. */
    fun isSameFolder(other: RemoteAccount): Boolean = address == other.address && username == other.username

    fun server(): ServerInfo = ServerInfo(
        host = address.substringAfter("://").substringBefore('/'),
        isEncrypted = !address.startsWith("http://", ignoreCase = true),
    )
}

/**
 * The account of each remote vault, encrypted, in the vault's own folder. That folder is left out
 * of backups and device transfers (`data_extraction_rules.xml`), and the settings hold only the
 * kind of server, so neither they nor a settings export can reveal the address or the login.
 */
class RemoteAccounts(
    private val filesDir: File,
    /** The encryption key of a vault, by vault ID. Created when missing. */
    private val deleteKey: (String) -> Unit = ::deleteKeystoreKey,
    private val key: (String) -> SecretKey = ::keystoreKey,
) {
    /** The account of [vaultId], or null when there is none or its key is gone (a restored device). */
    fun load(vaultId: String): RemoteAccount? = try {
        val stored = file(vaultId).takeIf { it.isFile }?.readBytes()
        stored?.takeIf { it.size > IV_BYTES }?.let {
            val cipher = Cipher.getInstance(CIPHER)
            cipher.init(Cipher.DECRYPT_MODE, key(vaultId), GCMParameterSpec(TAG_BITS, it, 0, IV_BYTES))
            val plain = cipher.doFinal(it, IV_BYTES, it.size - IV_BYTES)
            Json.decodeFromString(RemoteAccount.serializer(), plain.decodeToString())
        }
    } catch (_: GeneralSecurityException) {
        null
    } catch (_: IOException) {
        null
    } catch (_: IllegalArgumentException) { // Not an account.
        null
    }

    /**
     * Stores [account] for [vaultId] and makes the vault ready to open. The working copy and what
     * sync remembers of it belong to one server folder, so a different address or username starts
     * over with an empty one. So does a login that can't be read any more.
     *
     * The order matters, because the process can die in between. Files deleted before the sync state
     * would count as deletes and go from the old server too. A login stored before the files are
     * gone would upload them to the new one.
     */
    fun connect(vaultId: String, account: RemoteAccount) {
        val secret = encrypt(vaultId, account) // Fails, if it does, before anything is deleted.
        val previous = load(vaultId)
        val sameFolder = previous?.isSameFolder(account) == true
        val state = vaultSyncState(filesDir, vaultId)
        if (!sameFolder && state.exists() && !state.deleteRecursively()) {
            throw IOException("Couldn't clear the old sync state")
        }
        val copy = vaultWorkingCopy(filesDir, vaultId)
        if (!sameFolder && copy.exists() && !copy.deleteRecursively()) {
            throw IOException("Couldn't clear the old working copy")
        }
        if (!copy.isDirectory && !copy.mkdirs()) throw IOException("Couldn't create the working copy")
        store(vaultId, secret)
    }

    /** Changes only what the user calls the server of [vaultId]. */
    fun rename(vaultId: String, name: String) {
        val account = load(vaultId) ?: throw IOException("No account to rename")
        store(vaultId, encrypt(vaultId, account.copy(name = name)))
    }

    private fun store(vaultId: String, secret: ByteArray) {
        val target = file(vaultId)
        val temp = File(target.path + ".tmp")
        temp.writeBytes(secret)
        if (!temp.renameTo(target)) throw IOException("Couldn't store the account")
    }

    /**
     * Deletes everything stored for [vaultId] on this device: working copy, sync state, login and
     * its key. The login goes first, so a delete cut short leaves nothing that would sync.
     */
    fun remove(vaultId: String) {
        val dir = vaultDir(filesDir, vaultId)
        file(vaultId).delete()
        vaultSyncState(filesDir, vaultId).deleteRecursively()
        if (dir.exists() && !dir.deleteRecursively()) throw IOException("Couldn't delete the working copy")
        try {
            deleteKey(vaultId)
        } catch (_: GeneralSecurityException) { // It protects nothing any more.
        }
    }

    private fun encrypt(vaultId: String, account: RemoteAccount): ByteArray {
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.ENCRYPT_MODE, key(vaultId))
        val secret = cipher.doFinal(Json.encodeToString(RemoteAccount.serializer(), account).toByteArray())
        return cipher.iv + secret
    }

    private fun file(vaultId: String) = File(vaultDir(filesDir, vaultId), "account")

    private companion object {
        const val CIPHER = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
    }
}

/** A key that never leaves the device's Android Keystore, one per vault. */
private fun keystoreKey(vaultId: String): SecretKey = try {
    findOrCreateKey("remote-vault-$vaultId")
} catch (e: ProviderException) { // The Keystore service itself failed; unchecked.
    throw GeneralSecurityException(e)
}

private fun deleteKeystoreKey(vaultId: String) = try {
    KeyStore.getInstance("AndroidKeyStore") // i18n: a system name
        .apply { load(null) }.deleteEntry("remote-vault-$vaultId")
} catch (e: ProviderException) {
    throw GeneralSecurityException(e)
}

private fun findOrCreateKey(alias: String): SecretKey {
    val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    (store.getKey(alias, null) as? SecretKey)?.let { return it }
    return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
        init(
            KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build(),
        )
        generateKey()
    }
}

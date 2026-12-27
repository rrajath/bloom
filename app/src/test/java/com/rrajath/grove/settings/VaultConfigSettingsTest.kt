package com.rrajath.grove.settings

import android.app.Application
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.attach.AttachSkipRoots
import com.rrajath.grove.vault.IgnorePatterns
import com.rrajath.grove.vault.VaultBackend
import com.rrajath.grove.vault.VaultConfig
import com.rrajath.grove.vault.VaultConfigCodec
import com.rrajath.grove.vault.openVaultStore
import com.rrajath.grove.vault.vaultWorkingCopy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * The vault setting on disk: the old single folder URI becomes a vault with an ID that never
 * changes afterwards. Each [session] opens the same file afresh, as an app start does, with the
 * migration the production store runs.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class VaultConfigSettingsTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val documents = "content://com.android.externalstorage.documents/tree/primary%3ADocuments%2Forg"
    private val sync = "content://com.android.externalstorage.documents/tree/primary%3ASync"

    private fun <T> session(migrate: Boolean = true, block: suspend (SettingsRepository, DataStore<Preferences>) -> T): T =
        runBlocking {
            val job = Job()
            val scope = CoroutineScope(Dispatchers.IO + job)
            val store = PreferenceDataStoreFactory.create(
                migrations = if (migrate) listOf(VaultConfigMigration) else emptyList(),
                scope = scope,
            ) { File(tmp.root, "settings.preferences_pb") }
            try {
                block(SettingsRepository(context, scope, store), store)
            } finally {
                job.cancelAndJoin() // DataStore allows one open store per file
            }
        }

    /** What a build from before the vault list does when the user picks a folder. */
    private fun oldBuildPicks(uri: String) = session(migrate = false) { _, store ->
        store.edit { it[SettingsRepository.Keys.legacyVaultTreeUri] = uri }
        Unit
    }

    private fun storedVault(): VaultConfig? = session { repo, _ -> repo.current().vault }

    @Test
    fun `an existing folder becomes one vault whose id survives restarts`() {
        oldBuildPicks(documents)

        val first = storedVault()!!
        assertEquals(VaultBackend.Local(documents), first.backend)
        assertEquals("org", first.name)
        assertTrue(first.id.isNotBlank())
        assertFalse(first.isSyncPaused)

        assertEquals(first, storedVault())
        session { repo, _ -> assertEquals(listOf(first), repo.current().vaults) }
    }

    @Test
    fun `picking the same or another folder keeps the vault id`() {
        oldBuildPicks(documents)
        val first = storedVault()!!

        session { repo, _ -> repo.setVaultTreeUri(documents) }
        assertEquals(first, storedVault())

        session { repo, _ -> repo.setVaultTreeUri(sync) }
        val moved = storedVault()!!
        assertEquals(first.id, moved.id)
        assertEquals(VaultBackend.Local(sync), moved.backend)
        assertEquals("Sync", moved.name)
    }

    @Test
    fun `a new install has no vault until a folder is picked, and ids are not derived from it`() {
        assertNull(storedVault())
        session { repo, _ -> repo.setVaultTreeUri(documents) }
        assertEquals(VaultBackend.Local(documents), storedVault()!!.backend)

        assertNotEquals(VaultConfig.local(documents).id, VaultConfig.local(documents).id)
    }

    @Test
    fun `a build from before the vault list still finds the folder, and its later pick wins`() {
        session { repo, _ -> repo.setVaultTreeUri(documents) }
        val id = storedVault()!!.id
        session(migrate = false) { _, store ->
            store.edit { assertEquals(documents, it[SettingsRepository.Keys.legacyVaultTreeUri]) }
        }

        oldBuildPicks(sync)

        val vault = storedVault()!!
        assertEquals(VaultBackend.Local(sync), vault.backend)
        assertEquals(id, vault.id)
    }

    @Test
    fun `a remote vault of an unknown kind is kept, paused, and never replaced by the old folder`() {
        val stored = """[{"id":"r1","name":"cloud","kind":"carrier-pigeon","later":true}]"""
        session(migrate = false) { _, store ->
            store.edit {
                it[SettingsRepository.Keys.vaults] = stored
                it[SettingsRepository.Keys.legacyVaultTreeUri] = documents
            }
        }

        val vault = storedVault()!!
        assertEquals(VaultConfig("r1", "cloud", VaultBackend.Remote("carrier-pigeon")), vault)
        assertTrue(vault.isSyncPaused)
        assertEquals(listOf(vault), VaultConfigCodec.decode(VaultConfigCodec.encode(listOf(vault))))
    }

    @Test
    fun `a paused remote vault's working copy can be read and edited`() = runBlocking {
        val vault = VaultConfig("r1", "cloud", VaultBackend.Remote("webdav"))
        assertTrue(vault.isSyncPaused(remoteVaults = false))
        val note = File(vaultWorkingCopy(context.filesDir, "r1"), "inbox.org")
        note.parentFile!!.mkdirs()
        note.writeText("* Never uploaded\n")

        val store = openVaultStore(context, vault, IgnorePatterns(""), AttachSkipRoots.DataOnly)

        assertEquals(listOf("inbox.org"), store.list().map { it.name })
        assertEquals("* Never uploaded\n", store.read("inbox.org"))
        store.write("inbox.org", "* Edited\n")
        assertEquals("* Edited\n", note.readText())
    }

    @Test
    fun `a server vault is another vault, and so is the folder picked again after it`() {
        oldBuildPicks(documents)
        val local = storedVault()!!

        session { repo, _ -> repo.setVault(VaultConfig.webDav()) }

        val remote = storedVault()!!
        assertNotEquals(local.id, remote.id)
        assertEquals(VaultBackend.Remote("webdav"), remote.backend)

        session { repo, _ -> repo.setVaultTreeUri(documents) }
        val again = storedVault()!!
        assertEquals(local.backend, again.backend)
        assertNotEquals(remote.id, again.id)
    }

    @Test
    fun `a WebDAV vault syncs only in builds with remote vaults, a local one always`() {
        val remote = VaultConfig.webDav()
        assertTrue(remote.isSyncPaused(remoteVaults = false))
        assertFalse(remote.isSyncPaused(remoteVaults = true))
        assertFalse(VaultConfig.local(documents).isSyncPaused(remoteVaults = false))
    }

    @Test
    fun `applying imported settings leaves the stored vault alone`() {
        session { repo, _ -> repo.setVaultTreeUri(documents) }
        val before = storedVault()
        val remote = GroveSettings(vaults = listOf(VaultConfig("r1", "cloud", VaultBackend.Remote("webdav"))))

        session { repo, _ -> repo.applyImported(remote) }

        assertEquals(before, storedVault())
    }

    @Test
    fun `malformed stored vaults read as none`() {
        assertEquals(emptyList<VaultConfig>(), VaultConfigCodec.decode("not json"))
        assertEquals(emptyList<VaultConfig>(), VaultConfigCodec.decode("""[{"id":"x","kind":"local"}]"""))
    }
}

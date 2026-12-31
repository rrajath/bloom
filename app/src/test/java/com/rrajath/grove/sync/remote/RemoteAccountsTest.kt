package com.rrajath.grove.sync.remote

import com.rrajath.grove.data.GroveDatabase
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.settings.SettingsSerialization
import com.rrajath.grove.vault.VaultConfig
import com.rrajath.grove.vault.vaultDir
import com.rrajath.grove.vault.vaultSyncState
import com.rrajath.grove.vault.vaultWorkingCopy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.w3c.dom.Element
import java.io.File
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.xml.parsers.DocumentBuilderFactory

/** Stands in for the Android Keystore, which the JVM doesn't have. */
class FakeKeys : (String) -> SecretKey {
    private val keys = mutableMapOf<String, SecretKey>()
    override fun invoke(vaultId: String): SecretKey =
        keys.getOrPut(vaultId) { KeyGenerator.getInstance("AES").apply { init(256) }.generateKey() }
}

class RemoteAccountsTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val keys = FakeKeys()
    private val accounts by lazy { RemoteAccounts(tmp.root, key = keys) }
    private val account = RemoteAccount("https://cloud.example.com/dav/notes/", "alex", "correct horse")
    private val secrets = listOf("cloud.example.com", "alex", "correct horse")

    private fun state(): File = vaultSyncState(tmp.root, "v1").apply { mkdirs() }.let { File(it, "baseline") }

    @Test
    fun `an account survives a restart, and other vaults don't see it`() {
        accounts.connect("v1", account)
        assertEquals(account, RemoteAccounts(tmp.root, key = keys).load("v1"))
        assertNull(accounts.load("v2"))
        assertTrue(vaultWorkingCopy(tmp.root, "v1").isDirectory)
    }

    @Test
    fun `renaming changes the name alone, and a new password keeps it`() {
        accounts.connect("v1", account)
        state().writeText("kept")

        accounts.rename("v1", "Nextcloud")
        assertEquals(account.copy(name = "Nextcloud"), accounts.load("v1"))
        assertEquals("kept", state().readText())

        accounts.connect("v1", accounts.load("v1")!!.copy(password = "new"))
        assertEquals("Nextcloud", accounts.load("v1")!!.name)
        assertEquals("kept", state().readText())
    }

    @Test
    fun `a login stored before names existed still reads`() {
        val old = """{"address":"https://cloud.example.com/dav/notes/","username":"alex","password":"correct horse"}"""
        assertEquals(account, kotlinx.serialization.json.Json.decodeFromString(RemoteAccount.serializer(), old))
    }

    @Test
    fun `nothing on disk holds the address or the login in the clear`() {
        accounts.connect("v1", account)
        val files = tmp.root.walk().filter { it.isFile }.toList()
        assertTrue(files.isNotEmpty())
        for (file in files) for (secret in secrets) {
            assertFalse(file.path, secret in file.readBytes().toString(Charsets.ISO_8859_1))
        }
    }

    @Test
    fun `a lost key or a damaged file reads as no account`() {
        accounts.connect("v1", account)
        assertNull(RemoteAccounts(tmp.root, key = FakeKeys()).load("v1"))

        val stored = File(vaultDir(tmp.root, "v1"), "account")
        stored.writeBytes(stored.readBytes().copyOf(20))
        assertNull(accounts.load("v1"))
        stored.writeBytes(ByteArray(0))
        assertNull(accounts.load("v1"))
    }

    @Test
    fun `another folder or user forgets what sync knew and clears the notes, a new password forgets nothing`() {
        accounts.connect("v1", account)
        val note = File(vaultWorkingCopy(tmp.root, "v1"), "inbox.org").apply { writeText("* Only here\n") }

        state().writeText("baseline")
        accounts.connect("v1", account.copy(password = "new"))
        assertTrue(state().exists())
        assertEquals("* Only here\n", note.readText())

        for (other in listOf(account.copy(address = "https://cloud.example.com/dav/other/"), account.copy(username = "sam"))) {
            state().writeText("baseline")
            note.writeText("* Only here\n")
            accounts.connect("v1", other)
            assertFalse(state().exists())
            assertFalse(note.exists())
        }
    }

    @Test
    fun `an unreadable account forgets what sync knew`() {
        accounts.connect("v1", account)
        state().writeText("baseline")
        RemoteAccounts(tmp.root, key = FakeKeys()).connect("v1", account)
        assertFalse(state().exists())
    }

    @Test
    fun `a settings export names no remote vault, address or login`() {
        accounts.connect("v1", account)
        val export = SettingsSerialization.export(GroveSettings(vaults = listOf(VaultConfig.webDav())), emptyList())
        for (word in secrets + listOf("webdav", "vaults", "\"kind\"")) {
            assertFalse(word, export.contains(word, ignoreCase = true))
        }
    }

    @Test
    fun `backups and device transfers leave out every vault folder`() {
        val vaults = "file:" + vaultDir(File("/"), "").path.trim('/') + "/"
        assertEquals("file:vaults/", vaults)
        assertTrue(vaults in excludes("backup_rules.xml", "full-backup-content"))
        assertTrue(vaults in excludes("data_extraction_rules.xml", "cloud-backup"))
        assertTrue(vaults in excludes("data_extraction_rules.xml", "device-transfer"))
    }

    @Test
    fun `backups and device transfers leave out the search index`() {
        for (suffix in listOf("", "-wal", "-shm", "-journal")) {
            val index = "database:" + GroveDatabase.FILE_NAME + suffix
            assertTrue(index, index in excludes("backup_rules.xml", "full-backup-content"))
            assertTrue(index, index in excludes("data_extraction_rules.xml", "cloud-backup"))
            assertTrue(index, index in excludes("data_extraction_rules.xml", "device-transfer"))
        }
    }

    private fun excludes(file: String, section: String): List<String> {
        val xml = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File("src/main/res/xml/$file"))
        val rules = (xml.getElementsByTagName(section).item(0) as Element).getElementsByTagName("exclude")
        return List(rules.length) { rules.item(it) as Element }
            .map { it.getAttribute("domain") + ":" + it.getAttribute("path") }
    }
}

package com.rrajath.grove

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.rrajath.grove.sync.remote.RemoteAccount
import com.rrajath.grove.sync.remote.RemoteAccounts
import com.rrajath.grove.vault.vaultDir
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.KeyStore
import java.util.UUID

/** The account store with its real key: the JVM tests use a stand-in for the Android Keystore. */
@RunWith(AndroidJUnit4::class)
class RemoteAccountsKeystoreTest {

    private val filesDir = InstrumentationRegistry.getInstrumentation().targetContext.filesDir
    private val vaultId = "test-" + UUID.randomUUID()
    private val alias = "remote-vault-$vaultId"
    private val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    private val account = RemoteAccount("https://cloud.example.com/dav/", "alex", "correct horse")

    @After
    fun cleanUp() {
        keys.deleteEntry(alias)
        vaultDir(filesDir, vaultId).deleteRecursively()
    }

    @Test
    fun anAccountIsReadBackWithTheKeystoreKeyAndLostWithIt() {
        RemoteAccounts(filesDir).connect(vaultId, account)

        assertEquals(account, RemoteAccounts(filesDir).load(vaultId))
        val stored = File(vaultDir(filesDir, vaultId), "account").readBytes().toString(Charsets.ISO_8859_1)
        assertFalse("correct horse" in stored)
        assertNull("The key must not leave the Keystore", keys.getKey(alias, null).encoded)

        keys.deleteEntry(alias)
        assertNull(RemoteAccounts(filesDir).load(vaultId))
    }
}

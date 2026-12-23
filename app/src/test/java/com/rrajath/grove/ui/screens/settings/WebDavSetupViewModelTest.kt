package com.rrajath.grove.ui.screens.settings

import androidx.lifecycle.SavedStateHandle
import com.rrajath.grove.sync.remote.FakeKeys
import com.rrajath.grove.sync.remote.RemoteAccount
import com.rrajath.grove.sync.remote.RemoteAccounts
import com.rrajath.grove.sync.remote.webdav.ConnectionFailure
import com.rrajath.grove.sync.remote.webdav.ConnectionResult
import com.rrajath.grove.testing.support.MainDispatcherRule
import com.rrajath.grove.vault.VaultBackend
import com.rrajath.grove.vault.VaultConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WebDavSetupViewModelTest {

    private val dispatcher = UnconfinedTestDispatcher()

    @get:Rule
    val main = MainDispatcherRule(dispatcher)

    @get:Rule
    val tmp = TemporaryFolder()

    private val accounts by lazy { RemoteAccounts(tmp.root, FakeKeys()) }
    private var vault: VaultConfig? = VaultConfig("v1", "org", VaultBackend.Local("content://org"))
    private var httpProblem: ConnectionFailure? = null
    private val tested = mutableListOf<RemoteAccount>()
    private var result: suspend () -> ConnectionResult = { ConnectionResult.Works(42) }

    private fun viewModel(
        handle: SavedStateHandle = SavedStateHandle(),
        accounts: RemoteAccounts = this.accounts,
    ) = WebDavSetupViewModel(
        handle = handle,
        accounts = accounts,
        connectAccount = accounts::connect,
        currentVault = { vault },
        saveVault = { vault = it },
        io = dispatcher,
        httpProblem = { httpProblem },
        test = { tested += it; result() },
    )

    private fun WebDavSetupViewModel.fill(address: String = "https://cloud.example.com/dav") {
        setAddress(address)
        setUsername("alex")
        setPassword("secret")
    }

    private val WebDavSetupViewModel.now get() = state.value

    @Test
    fun `only a passed test can be saved, and saving switches the vault but keeps its id`() {
        val vm = viewModel()
        vm.fill()
        vm.connect()
        assertEquals(VaultBackend.Local("content://org"), vault!!.backend)

        vm.testConnection()
        assertEquals(SetupNotice.Works(42), vm.now.notice)
        vm.connect()

        assertTrue(vm.now.connected)
        assertEquals(VaultConfig("v1", "WebDAV", VaultBackend.Remote("webdav")), vault)
        assertEquals(RemoteAccount("https://cloud.example.com/dav/", "alex", "secret"), accounts.load("v1"))
    }

    @Test
    fun `any edit after a passed test needs a new test`() {
        val edits = listOf<WebDavSetupViewModel.() -> Unit>(
            { setAddress("https://other.example.com") }, { setUsername("sam") }, { setPassword("other") },
        )
        for (edit in edits) {
            val vm = viewModel()
            vm.fill()
            vm.testConnection()
            vm.edit()
            assertFalse(vm.now.canConnect)
            vm.connect()
            assertFalse(vm.now.connected)
        }
    }

    @Test
    fun `an edit during a test drops its answer`() {
        val gate = CompletableDeferred<Unit>()
        result = { gate.await(); ConnectionResult.Works(1) }
        val vm = viewModel()
        vm.fill()
        vm.testConnection()
        assertTrue(vm.now.testing)

        vm.setPassword("other")
        gate.complete(Unit)

        assertNull(vm.now.notice)
        assertFalse(vm.now.testing)
    }

    @Test
    fun `http asks first, sends nothing until confirmed, and asks again for another address`() {
        val vm = viewModel()
        vm.fill("http://192.168.1.20:8080/dav")
        vm.testConnection()
        assertTrue(vm.now.confirmHttp)
        assertEquals(emptyList<RemoteAccount>(), tested)

        vm.cancelUnencrypted()
        assertFalse(vm.now.canConnect)
        assertEquals(emptyList<RemoteAccount>(), tested)

        vm.testConnection()
        vm.confirmUnencrypted()
        assertEquals(1, tested.size)
        assertTrue(vm.now.canConnect)

        vm.setPassword("other")
        vm.testConnection()
        assertFalse(vm.now.confirmHttp)

        vm.setAddress("http://192.168.1.21/dav")
        vm.testConnection()
        assertTrue(vm.now.confirmHttp)
    }

    @Test
    fun `public http is refused at the field without a dialog or a request`() {
        httpProblem = ConnectionFailure.PUBLIC_HTTP
        val vm = viewModel()
        vm.fill("http://cloud.example.com/dav")
        vm.testConnection()
        assertEquals(AddressError.PUBLIC_HTTP, vm.now.addressError)
        assertFalse(vm.now.confirmHttp)
        assertEquals(emptyList<RemoteAccount>(), tested)
    }

    @Test
    fun `an unusable address and a failed test are reported`() {
        val vm = viewModel()
        vm.fill("ftp://nope")
        vm.testConnection()
        assertEquals(AddressError.INVALID, vm.now.addressError)

        vm.setAddress("https://cloud.example.com")
        assertNull(vm.now.addressError)
        result = { ConnectionResult.Failed(ConnectionFailure.SIGN_IN_REJECTED) }
        vm.testConnection()
        assertEquals(SetupNotice.Failed(ConnectionFailure.SIGN_IN_REJECTED), vm.now.notice)
        assertFalse(vm.now.canConnect)
    }

    @Test
    fun `when the password can't be stored the vault stays where it was`() {
        val broken = RemoteAccounts(tmp.root) { throw java.security.GeneralSecurityException() }
        val vm = viewModel(accounts = broken)
        vm.fill()
        vm.testConnection()
        vm.connect()
        assertEquals(SetupNotice.NotSaved, vm.now.notice)
        assertFalse(vm.now.connected)
        assertEquals(VaultBackend.Local("content://org"), vault!!.backend)
    }

    @Test
    fun `process death keeps the address and username and never saves the password`() {
        val handle = SavedStateHandle()
        viewModel(handle).fill()

        assertFalse(handle.keys().any { handle.get<Any>(it) == "secret" })
        val restored = viewModel(SavedStateHandle(handle.keys().associateWith { handle.get<Any>(it) })).now
        assertEquals("https://cloud.example.com/dav", restored.address)
        assertEquals("alex", restored.username)
        assertEquals("", restored.password)
    }

    @Test
    fun `a connected vault's account is filled in`() {
        val stored = RemoteAccount("https://cloud.example.com/dav/", "alex", "secret")
        accounts.connect("v1", stored)
        val state = viewModel().now
        assertEquals(stored, RemoteAccount(state.address, state.username, state.password))
        assertFalse(state.canConnect)
    }
}

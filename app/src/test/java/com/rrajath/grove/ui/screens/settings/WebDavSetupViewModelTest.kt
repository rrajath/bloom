package com.rrajath.grove.ui.screens.settings

import androidx.lifecycle.SavedStateHandle
import com.rrajath.grove.sync.remote.MoverRig
import com.rrajath.grove.sync.remote.RemoteAccount
import com.rrajath.grove.sync.remote.webdav.ConnectionFailure
import com.rrajath.grove.sync.remote.webdav.ConnectionResult
import com.rrajath.grove.testing.support.MainDispatcherRule
import com.rrajath.grove.vault.VaultBackend
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.After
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

    private val scope = CoroutineScope(dispatcher + SupervisorJob())
    private val rig by lazy { MoverRig(tmp.root, scope, dispatcher) }
    private var httpProblem: ConnectionFailure? = null
    private val tested = mutableListOf<RemoteAccount>()
    private var result: suspend () -> ConnectionResult = { ConnectionResult.Works(42) }

    @After
    fun tearDown() = scope.cancel()

    private fun viewModel(handle: SavedStateHandle = SavedStateHandle()) = WebDavSetupViewModel(
        handle = handle,
        mover = rig.mover,
        io = dispatcher,
        httpProblem = { httpProblem },
        test = { tested += it; result() },
    )

    private fun tested(address: String = "https://cloud.example.com/dav") =
        viewModel().apply { fill(address); testConnection() }

    private fun WebDavSetupViewModel.fill(address: String = "https://cloud.example.com/dav") {
        setAddress(address)
        setUsername("alex")
        setPassword("secret")
    }

    private val WebDavSetupViewModel.now get() = state.value

    @Test
    fun `only a passed test can be saved, and without a vault it is connected right away`() {
        rig.config = null
        val vm = viewModel()
        vm.fill()
        vm.connect()
        assertNull(rig.config)

        vm.testConnection()
        assertEquals(SetupNotice.Works(42), vm.now.notice)
        vm.connect()

        assertTrue(vm.now.connected)
        assertEquals(VaultBackend.Remote("webdav"), rig.config!!.backend)
        assertEquals(rig.account, rig.accounts.load(rig.config!!.id))
    }

    @Test
    fun `a local vault is replaced only once confirmed, and cancel changes nothing`() = runBlocking {
        rig.write(rig.folder, "a.org", "a")
        rig.server.put("b.org", "b")
        rig.server.put("projects/c.org", "c")
        val before = rig.config
        val vm = tested()
        vm.connect()
        assertEquals("files in subfolders count too", 2, vm.now.confirmSwitch)
        assertFalse(vm.now.connected)

        vm.cancelSwitch()
        assertNull(vm.now.confirmSwitch)
        vm.confirmSwitch()
        assertFalse(vm.now.connected)
        assertEquals(before, rig.config)
        assertFalse(java.io.File(rig.filesDir, "vaults").exists())

        vm.connect()
        vm.confirmSwitch()
        assertTrue(vm.now.connected)
        assertNull(vm.now.confirmSwitch)
        rig.settle()
        rig.sync()
        assertEquals(mapOf("b.org" to "b", "projects/c.org" to "c"), rig.contents(rig.tree))
        assertEquals(mapOf("a.org" to "a"), rig.contents(rig.folder))
    }

    @Test
    fun `a server that stopped answering after the test is reported, not taken for empty`() {
        val vm = tested()
        rig.server.before = { _, _ -> throw java.io.IOException("down") }
        result = { ConnectionResult.Failed(ConnectionFailure.UNREACHABLE) }
        vm.connect()
        assertNull(vm.now.confirmSwitch)
        assertEquals(SetupNotice.Failed(ConnectionFailure.UNREACHABLE), vm.now.notice)
        assertEquals(VaultBackend.Local(rig.folder.path), rig.config!!.backend)
    }

    @Test
    fun `a new address asks first, and the pending changes never reach the new server`() = runBlocking {
        rig.startOnServer("a.org" to "a")
        rig.write(rig.tree, "a.org", "edited")
        val vm = tested("https://new.example.com/dav")
        vm.connect()
        assertEquals(ServerChange.ADDRESS, vm.prompt.state.value!!.reason)
        assertEquals(1, vm.prompt.state.value!!.changes)
        assertEquals(rig.account, rig.accounts.load("v1"))

        vm.prompt.cancel()
        assertFalse(vm.now.connected)
        assertEquals(rig.account, rig.accounts.load("v1"))

        vm.connect()
        vm.prompt.goAhead()
        assertTrue("asks once more before dropping a change", vm.prompt.state.value!!.confirmDiscard)
        vm.prompt.goAhead()
        assertTrue(vm.now.connected)
        assertNull(vm.prompt.state.value)
        rig.settle()
        rig.sync()
        assertEquals(emptyMap<String, String>(), rig.otherServer.contents())
        assertEquals(mapOf("a.org" to "a"), rig.server.contents())
    }

    @Test
    fun `another username is an account change, and asks since the notes are replaced`() = runBlocking {
        rig.startOnServer("a.org" to "a")
        val clean = tested()
        clean.setUsername("sam")
        clean.testConnection()
        clean.connect()
        assertEquals(0, clean.prompt.state.value!!.changes)
        assertFalse(clean.now.connected)
        clean.prompt.goAhead()
        assertTrue(clean.now.connected)
        rig.settle()
        rig.sync()

        rig.write(rig.tree, "new.org", "new")
        val vm = tested()
        vm.connect()
        assertEquals(ServerChange.ACCOUNT, vm.prompt.state.value!!.reason)
    }

    @Test
    fun `only a new password never asks`() = runBlocking {
        rig.startOnServer("a.org" to "a")
        rig.write(rig.tree, "a.org", "edited")
        val vm = viewModel()
        vm.setPassword("newer")
        vm.testConnection()
        vm.connect()
        assertNull(vm.prompt.state.value)
        assertTrue(vm.now.connected)
        assertEquals("newer", rig.accounts.load("v1")!!.password)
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
        rig.write(rig.folder, "a.org", "a")
        rig.keysFail = true
        val vm = tested()
        vm.connect()
        vm.confirmSwitch()
        assertEquals(SetupNotice.NotSaved, vm.now.notice)
        assertFalse(vm.now.connected)
        assertNull(vm.now.confirmSwitch)
        assertEquals(VaultBackend.Local(rig.folder.path), rig.config!!.backend)
        assertFalse(rig.vaultData.exists())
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
    fun `a connected vault's account is filled in`() = runBlocking {
        rig.startOnServer()
        val state = viewModel().now
        assertEquals(rig.account, RemoteAccount(state.address, state.username, state.password))
        assertFalse(state.canConnect)
    }

    @Test
    fun `a name is saved without a new test, and only the name changes`() = runBlocking {
        rig.startOnServer("a.org" to "a")
        rig.write(rig.tree, "a.org", "edited")
        val vm = viewModel()
        assertFalse(vm.now.canRename)

        vm.setName("  Nextcloud  ")
        assertTrue(vm.now.canRename)
        vm.rename()

        assertTrue(vm.now.connected)
        assertNull(vm.prompt.state.value)
        assertTrue(tested.isEmpty())
        assertEquals(rig.account.copy(name = "Nextcloud"), rig.accounts.load("v1"))
        assertEquals("edited", rig.contents(rig.tree)["a.org"])
        assertEquals("the pending change is still pending", setOf("a.org"), rig.mover.unsyncedChanges().files.keys)
    }

    @Test
    fun `a name can't be saved on its own once the login differs from the stored one`() = runBlocking {
        rig.startOnServer()
        val vm = viewModel()
        vm.setName("Nextcloud")
        vm.setUsername("sam")
        assertFalse(vm.now.canRename)
        vm.rename()
        assertFalse(vm.now.connected)
        assertEquals(rig.account, rig.accounts.load("v1"))
    }

    @Test
    fun `typing a name keeps a passed test, and connecting saves it`() {
        rig.config = null
        val vm = tested()
        vm.setName("Seafile")
        assertTrue(vm.now.canConnect)
        vm.connect()
        assertEquals("Seafile", rig.accounts.load(rig.config!!.id)!!.name)
    }

    @Test
    fun `a name is kept short`() {
        val vm = viewModel()
        vm.setName("x".repeat(60))
        assertEquals(40, vm.now.name.length)
    }

    @Test
    fun `the stored name is still there after process death`() = runBlocking {
        rig.startOnServer()
        rig.accounts.rename("v1", "Nextcloud")
        val handle = SavedStateHandle()
        viewModel(handle).setAddress("https://cloud.example.com/dav/")

        val restored = viewModel(SavedStateHandle(handle.keys().associateWith { handle.get<Any>(it) })).now
        assertEquals("Nextcloud", restored.name)
    }

    @Test
    fun `a typed name survives process death`() = runBlocking {
        rig.startOnServer()
        val handle = SavedStateHandle()
        viewModel(handle).setName("rclone")

        val restored = viewModel(SavedStateHandle(handle.keys().associateWith { handle.get<Any>(it) })).now
        assertEquals("rclone", restored.name)
        assertEquals("the rest is filled in from the stored login", rig.account.address, restored.address)
    }
}

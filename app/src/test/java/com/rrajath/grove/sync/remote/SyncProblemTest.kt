package com.rrajath.grove.sync.remote

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.sync.SyncProblem
import com.rrajath.grove.sync.SyncProblemNotifier
import com.rrajath.grove.sync.SyncState
import com.rrajath.grove.sync.remote.webdav.CHALLENGE
import com.rrajath.grove.sync.remote.webdav.FakeDns
import com.rrajath.grove.sync.remote.webdav.WebDavBackend
import com.rrajath.grove.sync.remote.webdav.account
import com.rrajath.grove.sync.remote.webdav.answer
import com.rrajath.grove.sync.remote.webdav.listing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** What a real WebDAV answer, or none, ends up being called, and which problems notify. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class SyncProblemTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val web = MockWebServer().apply { start() }
    private val scope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
    private val rig by lazy { ReconcilerRig(tmp.root) }
    private var online = true

    private fun sync(backend: RemoteBackend, followUp: RemoteSyncFollowUp = RemoteSyncFollowUp.None) = RemoteSync(
        "vault-a", scope, rig.newReconciler(backend), onPassDone = { _, _ -> },
        isOnline = { online }, followUp = followUp,
    )

    private fun webDav() = WebDavBackend(account(web.url("/notes/").toString()), dns = FakeDns(listOf("127.0.0.1")))

    @After
    fun tearDown() {
        scope.cancel()
        web.close()
    }

    /** The problem named by a pass with an edit waiting, which must still be waiting after it. */
    private fun problemAfter(vararg answers: MockResponse): SyncProblem? = runBlocking {
        rig.write("a.org", "edited")
        answers.forEach(web::enqueue)
        val sync = sync(webDav())
        sync.syncNow("test")
        assertEquals("kept", setOf("a.org"), sync.status.value?.pending?.keys)
        assertEquals("edited", rig.text("a.org"))
        assertEquals(sync.state.value, sync.status.value?.failure)
        (sync.state.value as? SyncState.Problem)?.problem
    }

    @Test
    fun `a rejected password`() = assertEquals(SyncProblem.SIGN_IN_REJECTED, problemAfter(CHALLENGE, CHALLENGE))

    @Test
    fun `a full server`() =
        assertEquals(SyncProblem.STORAGE_FULL, problemAfter(listing("/notes/"), answer(507)))

    @Test
    fun `too many requests`() = assertEquals(SyncProblem.RATE_LIMITED, problemAfter(answer(429)))

    @Test
    fun `a server that is down`() = assertEquals(SyncProblem.UNREACHABLE, problemAfter(answer(503)))

    @Test
    fun `a captive portal's sign-in page is an unreachable server`() {
        val page = answer(200, "<html><body>Welcome to Hotel WiFi</body></html>", "Content-Type", "text/html")
        assertEquals(SyncProblem.UNREACHABLE, problemAfter(page))
        assertEquals(mapOf("a.org" to "edited"), rig.contents())
    }

    @Test
    fun `no connection is offline only when the device has no network`() {
        web.close()
        assertEquals(SyncProblem.UNREACHABLE, problemAfter())
        online = false
        assertEquals(SyncProblem.OFFLINE, problemAfter())
    }

    @Test
    fun `being offline doesn't rename an answer the server gave`() {
        online = false
        assertEquals(SyncProblem.RATE_LIMITED, problemAfter(answer(429)))
    }

    // --- The notification ---

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    private fun posted(sync: RemoteSync): Notification? =
        shadowOf(manager).getNotification(sync.problemNotificationTag, RemoteSync.PROBLEM_NOTIFICATION_ID)

    private fun status(problem: SyncProblem?) = RemoteStatus(
        pending = mapOf("a.org" to PendingChange.EDITED), lastSyncedAt = 1, heldDeletes = emptySet(),
        failure = problem?.let { SyncState.Problem(it) },
    )

    @Test
    fun `only problems the user has to end notify, once each`() {
        shadowOf(context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val sync = sync(rig.server)
        fun update(problem: SyncProblem?) = SyncProblemNotifier(context).update(sync, status(problem))

        for (quiet in listOf(SyncProblem.OFFLINE, SyncProblem.UNREACHABLE, SyncProblem.RATE_LIMITED)) {
            update(quiet)
            assertNull("$quiet", posted(sync))
        }
        update(SyncProblem.SIGN_IN_REJECTED)
        val first = posted(sync)!!
        assertEquals("Re-enter password", first.actions.single().title)
        assertTrue("1 change is saved" in first.extras.getCharSequence(Notification.EXTRA_BIG_TEXT)!!)

        // Dismissed: the same problem, seen by a new process, doesn't bring it back.
        manager.cancel(sync.problemNotificationTag, RemoteSync.PROBLEM_NOTIFICATION_ID)
        update(SyncProblem.SIGN_IN_REJECTED)
        update(SyncProblem.OFFLINE)
        update(SyncProblem.SIGN_IN_REJECTED)
        assertNull(posted(sync))

        // Solved and back is a new problem.
        update(null)
        update(SyncProblem.SIGN_IN_REJECTED)
        assertFalse(posted(sync) == null)
        update(null)
        assertNull(posted(sync))
    }
}

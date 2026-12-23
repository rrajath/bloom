package com.rrajath.grove.sync.remote

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import com.rrajath.grove.settings.SyncMode
import com.rrajath.grove.sync.SyncProblem
import com.rrajath.grove.sync.SyncState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The job that tries again by itself: when it is enqueued, when it runs and how it backs off. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class RemoteRetryTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val scope = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
    private val rig by lazy { ReconcilerRig(tmp.root) }
    private var mode = SyncMode.CONTINUOUS
    private var passes = 0
    private lateinit var sync: RemoteSync

    private val work get() = WorkManager.getInstance(context)
    private val driver get() = WorkManagerTestInitHelper.getTestDriver(context)!!
    private fun job(): WorkInfo? = work.getWorkInfosForUniqueWork(sync.retryWorkName).get().singleOrNull()

    private class Down(problem: SyncProblem) : RemoteProblemException(problem, "down")

    private fun fail(problem: SyncProblem?) {
        rig.server.before = { op, path ->
            if (op == FakeRemoteBackend.Op.LIST && path.isEmpty()) passes++
            if (problem != null) throw Down(problem)
        }
    }

    @Before
    fun setUp() {
        val config = Configuration.Builder()
            .setExecutor(SynchronousExecutor())
            .setTaskExecutor(SynchronousExecutor())
            .setWorkerCoroutineContext(Dispatchers.Unconfined)
            .setWorkerFactory(object : WorkerFactory() {
                override fun createWorker(
                    appContext: Context, workerClassName: String, workerParameters: WorkerParameters,
                ): ListenableWorker = RemoteRetryWorker(appContext, workerParameters) { vaultId ->
                    assertEquals("vault-a", vaultId)
                    sync.syncNow("retry", byRetryJob = true)
                }
            })
            .build()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, config)
        sync = RemoteSync(
            "vault-a", scope, rig.reconciler, onPassDone = { _, _ -> },
            followUp = RemoteFollowUp(context, syncMode = { mode }),
        )
    }

    @After
    fun tearDown() = scope.cancel()

    /** The job may run: its pause is over and there is a network. */
    private fun letRun() {
        val id = job()!!.id
        driver.setInitialDelayMet(id)
        driver.setAllConstraintsMet(id)
    }

    @Test
    fun `a failed pass runs again once there is a network`() = runTest {
        rig.write("a.org", "edited")
        fail(SyncProblem.UNREACHABLE)
        sync.syncNow("test")
        assertEquals(WorkInfo.State.ENQUEUED, job()?.state)
        assertEquals(NetworkType.CONNECTED, job()?.constraints?.requiredNetworkType)

        fail(null)
        passes = 0
        driver.setInitialDelayMet(job()!!.id)
        assertEquals("no network yet", 0, passes)
        driver.setAllConstraintsMet(job()!!.id)

        assertEquals(1, passes)
        assertEquals("edited", rig.server.text("a.org"))
        assertEquals(WorkInfo.State.SUCCEEDED, job()?.state)
    }

    @Test
    fun `each failure waits longer, and other failing passes don't reset that`() = runTest {
        fail(SyncProblem.UNREACHABLE)
        sync.syncNow("test")
        val id = job()!!.id
        val pauses = (1..4).map { attempt ->
            letRun()
            assertEquals(attempt, job()?.runAttemptCount)
            sync.syncNow("another trigger")
            assertEquals("the same job", id, job()?.id)
            job()!!.nextScheduleTimeMillis - System.currentTimeMillis()
        }
        pauses.zipWithNext { a, b -> assertTrue("$pauses", b > a * 3 / 2) }
    }

    @Test
    fun `a pass that gets through ends the job`() = runTest {
        fail(SyncProblem.OFFLINE)
        sync.syncNow("test")
        assertEquals(WorkInfo.State.ENQUEUED, job()?.state)
        fail(null)
        sync.syncNow("test")
        assertEquals(WorkInfo.State.CANCELLED, job()?.state)
    }

    @Test
    fun `changes left over after a pass are tried again`() = runTest {
        rig.write("big.org", "too big")
        rig.server.before = { op, _ ->
            if (op == FakeRemoteBackend.Op.PUT) throw RemoteFileException("413")
        }
        sync.syncNow("test")
        assertEquals(SyncState.Idle, sync.state.value)
        assertEquals(WorkInfo.State.ENQUEUED, job()?.state)
    }

    @Test
    fun `a rejected sign-in is never repeated by itself`() = runTest {
        rig.write("a.org", "edited")
        fail(SyncProblem.SIGN_IN_REJECTED)
        sync.syncNow("test")
        assertEquals(null, job())
    }

    @Test
    fun `a conflict waits for the user, not for a job`() = runTest {
        rig.agreeOn("a.org", "same")
        rig.write("a.org", "here")
        rig.server.put("a.org", "there")
        sync.syncNow("test")
        assertEquals(setOf("a.org"), sync.status.value?.pending?.keys)
        assertEquals(null, job())
    }

    @Test
    fun `manual mode enqueues nothing`() = runTest {
        mode = SyncMode.MANUAL
        fail(SyncProblem.UNREACHABLE)
        sync.syncNow("test")
        assertEquals(null, job())
    }

    @Test
    fun `leaving the server takes its job along`() = runTest {
        fail(SyncProblem.UNREACHABLE)
        sync.syncNow("test")
        sync.close()
        assertEquals(WorkInfo.State.CANCELLED, job()?.state)
    }

    @Test
    fun `colliding names wait for the user, not for a job`() = runTest {
        rig.agreeOn("caf\u00e9.org", "same")
        rig.write("caf\u00e9.org", "here")
        rig.server.put("cafe\u0301.org", "there")
        sync.syncNow("test")
        assertEquals(setOf("caf\u00e9.org"), sync.status.value?.pending?.keys)
        assertEquals(null, job())
    }
}

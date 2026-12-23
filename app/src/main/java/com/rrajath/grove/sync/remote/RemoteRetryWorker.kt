package com.rrajath.grove.sync.remote

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.settings.SyncMode
import com.rrajath.grove.sync.SyncProblemNotifier
import java.util.concurrent.TimeUnit

/**
 * After a pass: keeps a retry job waiting while one is needed, and the sync problem notification
 * in step. The job is the only thing that notices a network coming back (design D7).
 */
class RemoteFollowUp(
    private val context: Context,
    private val syncMode: suspend () -> SyncMode,
    private val notifier: SyncProblemNotifier = SyncProblemNotifier(context),
) : RemoteSyncFollowUp {

    override suspend fun onPassSettled(
        sync: RemoteSync, status: RemoteStatus?, needsRetry: Boolean, byRetryJob: Boolean,
    ) {
        notifier.update(sync, status)
        if (byRetryJob) return // Cancelling or replacing the job from inside it would stop it halfway.
        val work = WorkManager.getInstance(context)
        if (needsRetry && syncMode() != SyncMode.MANUAL) {
            // KEEP: another trigger failing too must not reset how far the job has backed off.
            work.enqueueUniqueWork(sync.retryWorkName, ExistingWorkPolicy.KEEP, RemoteRetryWorker.request(sync.vaultId))
        } else {
            work.cancelUniqueWork(sync.retryWorkName)
        }
    }

    override fun onClosed(sync: RemoteSync) {
        notifier.clear(sync)
        WorkManager.getInstance(context).cancelUniqueWork(sync.retryWorkName)
    }
}

/** Runs one server pass once there is a network, and again with growing pauses until one gets through. */
class RemoteRetryWorker internal constructor(
    context: Context,
    params: WorkerParameters,
    /** Runs a pass for the vault with this ID; true when it should be tried again. */
    private val pass: suspend (vaultId: String) -> Boolean,
) : CoroutineWorker(context, params) {

    /** The one WorkManager calls, by reflection. */
    constructor(context: Context, params: WorkerParameters) : this(
        context, params, { (context.applicationContext as GroveApplication).syncManager.retryServerPass(it) },
    )

    override suspend fun doWork(): Result {
        val vaultId = inputData.getString(VAULT_ID) ?: return Result.failure()
        return if (pass(vaultId)) Result.retry() else Result.success()
    }

    companion object {
        private const val VAULT_ID = "vaultId"
        internal const val BACKOFF_SECONDS = 30L

        fun request(vaultId: String) = OneTimeWorkRequestBuilder<RemoteRetryWorker>()
            .setInputData(workDataOf(VAULT_ID to vaultId))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            // The pass that asks for this has only just failed.
            .setInitialDelay(BACKOFF_SECONDS, TimeUnit.SECONDS)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_SECONDS, TimeUnit.SECONDS)
            .build()
    }
}

/** Whether the device has a network that is meant to carry traffic. Says nothing about the server. */
fun isDeviceOnline(context: Context): Boolean {
    val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    val network = connectivity.activeNetwork ?: return false
    // Not NET_CAPABILITY_INTERNET alone: a server at home is reachable over a LAN without internet.
    return connectivity.getNetworkCapabilities(network)?.run {
        hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ||
            hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
            hasTransport(NetworkCapabilities.TRANSPORT_VPN)
    } == true
}

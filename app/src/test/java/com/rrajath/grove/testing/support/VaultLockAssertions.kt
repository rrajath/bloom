package com.rrajath.grove.testing.support

import com.rrajath.grove.vault.Vault
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import org.junit.Assert.assertEquals

/**
 * Proves the write path started by [act] takes [Vault.withWriteLock]: another
 * writer holds the lock while [act] runs and the scheduler drains, and the
 * vault must be unchanged ([snapshot] before == after). Then the lock is
 * released and the scheduler drained again, so the caller can assert the write
 * landed. A path that writes without the lock fails the first assertion.
 *
 * Needs the code under test to run on this [TestScope]'s scheduler (a
 * [MainDispatcherRule] dispatcher, or a test-dispatcher `parseDispatcher`).
 */
@OptIn(ExperimentalCoroutinesApi::class)
suspend fun TestScope.assertWaitsForVaultLock(vault: Vault, snapshot: suspend () -> Any?, act: () -> Unit) {
    val held = CompletableDeferred<Unit>()
    val release = CompletableDeferred<Unit>()
    val holder = launch { vault.withWriteLock { held.complete(Unit); release.await() } }
    held.await()
    val before = snapshot()

    act()
    advanceUntilIdle()
    assertEquals("wrote while another writer held the vault lock", before, snapshot())

    release.complete(Unit)
    holder.join()
    advanceUntilIdle()
}

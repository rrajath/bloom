package com.rrajath.grove.sync

import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ChannelResult
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select

/** How many parsed notebooks a sync writes to the index in one transaction. */
internal const val INDEX_BATCH_SIZE = 50

/** The longest a parsed notebook waits for its batch to fill before it is written anyway. */
internal const val INDEX_BATCH_WINDOW_MS = 250L

/**
 * Drains [source] into batches and hands each to [commit]: a batch closes at [maxSize]
 * items or [windowMs] after its first item arrived, whichever comes first, and once more
 * when [source] closes. Returns after the last batch is committed.
 *
 * The window is a timer racing the channel inside one `select`, so an item that arrives
 * as the window ends is never dropped: it goes either into this batch or the next.
 */
internal suspend fun <T> commitInBatches(
    source: ReceiveChannel<T>,
    maxSize: Int = INDEX_BATCH_SIZE,
    windowMs: Long = INDEX_BATCH_WINDOW_MS,
    commit: suspend (List<T>) -> Unit,
) = coroutineScope {
    val batch = ArrayList<T>(maxSize)
    var windowEnd: Channel<Unit>? = null
    var timer: Job? = null

    suspend fun flush() {
        timer?.cancel()
        timer = null
        windowEnd = null
        if (batch.isNotEmpty()) {
            val items = batch.toList()
            batch.clear()
            commit(items)
        }
    }

    while (true) {
        val window = windowEnd
        // null: the window ended before another item arrived.
        val next: ChannelResult<T>? = select {
            source.onReceiveCatching { it }
            window?.onReceive { null }
        }
        when {
            next == null -> flush()
            next.isClosed -> {
                next.exceptionOrNull()?.let { throw it }
                flush()
                break
            }
            else -> {
                batch += next.getOrThrow()
                if (batch.size >= maxSize) {
                    flush()
                } else if (batch.size == 1) {
                    val end = Channel<Unit>(Channel.CONFLATED)
                    windowEnd = end
                    timer = launch {
                        delay(windowMs)
                        end.trySend(Unit)
                    }
                }
            }
        }
    }
}

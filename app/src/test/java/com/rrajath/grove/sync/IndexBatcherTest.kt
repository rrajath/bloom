package com.rrajath.grove.sync

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class IndexBatcherTest {

    @Test
    fun `a burst is cut at the batch size and the rest is written when the source closes`() = runTest {
        val source = Channel<Int>(Channel.UNLIMITED)
        (1..120).forEach { source.trySend(it) }
        source.close()
        val batches = mutableListOf<List<Int>>()
        commitInBatches(source, maxSize = 50, windowMs = 250) { batches += it }
        assertEquals(listOf(50, 50, 20), batches.map { it.size })
        assertEquals((1..120).toList(), batches.flatten())
    }

    @Test
    fun `a slow trickle is written once the window after its first item ends`() = runTest {
        val source = Channel<Int>()
        val batches = mutableListOf<Pair<Long, List<Int>>>()
        val job = launch {
            commitInBatches(source, maxSize = 50, windowMs = 250) { batches += testScheduler.currentTime to it }
        }
        launch {
            (1..6).forEach {
                source.send(it)
                delay(100)
            }
            source.close()
        }
        job.join()
        // Items at t=0,100,200 close at 250; items at 300,400,500 close at 550; nothing waits longer.
        assertEquals(listOf(250L to listOf(1, 2, 3), 550L to listOf(4, 5, 6)), batches)
    }

    @Test
    fun `nothing is written before the window ends unless the batch fills`() = runTest {
        val source = Channel<Int>(Channel.UNLIMITED)
        val batches = mutableListOf<List<Int>>()
        val job = launch { commitInBatches(source, maxSize = 50, windowMs = 250) { batches += it } }
        source.trySend(1)
        source.trySend(2)
        runCurrent()
        advanceTimeBy(249)
        assertEquals(emptyList<List<Int>>(), batches)
        advanceTimeBy(2)
        assertEquals(listOf(listOf(1, 2)), batches)
        source.close()
        job.join()
    }

    @Test
    fun `every item is written exactly once whatever the timing`() = runTest {
        val source = Channel<Int>()
        val written = mutableListOf<Int>()
        val job = launch { commitInBatches(source, maxSize = 7, windowMs = 50) { written += it } }
        launch {
            // Gaps on and around the window edge, plus bursts that fill a batch.
            val gaps = listOf(0L, 49, 50, 51, 0, 0, 0, 0, 0, 0, 0, 0, 1, 100, 25, 25, 50)
            repeat(200) { i ->
                source.send(i)
                delay(gaps[i % gaps.size])
            }
            source.close()
        }
        job.join()
        assertEquals((0 until 200).toList(), written)
    }
}

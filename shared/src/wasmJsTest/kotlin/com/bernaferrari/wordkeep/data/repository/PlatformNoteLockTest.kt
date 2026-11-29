package com.bernaferrari.wordkeep.data.repository

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Exercises the real browser Web Locks API — this test must never run against a fake or
 * virtual lock implementation, or it proves nothing about cross-tab exclusion.
 */
class PlatformNoteLockTest {
    @Test
    fun heldLockQueuesSecondCallerUntilRelease() = runTest {
        val firstEntered = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()
        val events = mutableListOf<String>()

        val first = launch {
            withPlatformNoteLock {
                events += "first-enter"
                firstEntered.complete(Unit)
                releaseFirst.await()
                events += "first-exit"
            }
        }
        firstEntered.await()

        val secondEntered = CompletableDeferred<Unit>()
        val second = launch {
            withPlatformNoteLock {
                events += "second-enter"
                secondEntered.complete(Unit)
            }
        }

        // Give the second caller a real chance to enter — it must NOT while the first holds.
        pumpRealTime()
        assertEquals(listOf("first-enter"), events, "second caller must queue behind the held lock")

        releaseFirst.complete(Unit)
        pumpRealTime()
        secondEntered.await()
        first.join()
        second.join()
        assertTrue("first-exit" in events && events.indexOf("first-exit") < events.indexOf("second-enter"),
            "second caller must enter only after the first released: $events")
    }

    @Test
    fun cancelledQueuedCallerDoesNotBlockThird() = runTest {
        val firstEntered = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()

        val first = launch {
            withPlatformNoteLock {
                firstEntered.complete(Unit)
                releaseFirst.await()
            }
        }
        firstEntered.await()

        val second = async {
            withPlatformNoteLock { "second" }
        }
        pumpRealTime()
        second.cancelAndJoin()

        releaseFirst.complete(Unit)
        val third = async {
            withPlatformNoteLock { "third" }
        }
        pumpRealTime()
        first.join()
        assertEquals("third", third.await(), "third caller must acquire after cancelled second and released first")
    }

    private suspend fun pumpRealTime(rounds: Int = 60) {
        // Web Locks are a real browser API: grant and release callbacks arrive as real
        // event-loop tasks, which virtual-time delays can starve. Hopping onto
        // Dispatchers.Default makes the delay real and lets the browser pump its loop.
        repeat(rounds) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { delay(10) }
        }
    }
}

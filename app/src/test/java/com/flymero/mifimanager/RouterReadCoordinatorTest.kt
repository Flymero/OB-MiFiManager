@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
package com.flymero.mifimanager

import com.flymero.mifimanager.data.repository.RouterReadCoordinator
import com.flymero.mifimanager.data.repository.StaleRouterReadException
import java.net.ConnectException
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

class RouterReadCoordinatorTest {
    @Test fun concurrentReadsShareFlightAndSuccessfulTtlButManualBypassesCache() = runTest {
        var calls = 0
        val coordinator = RouterReadCoordinator(backgroundScope, MutableStateFlow(true), { currentTime }, {
            calls++; delay(100); Result.success(calls)
        })
        val first = async { coordinator.read<Int>("wlan") }
        val second = async { coordinator.read<Int>("wlan") }
        assertEquals(1, first.await().getOrThrow())
        assertEquals(1, second.await().getOrThrow())
        assertEquals(1, coordinator.read<Int>("wlan", 30_000).getOrThrow())
        assertEquals(2, coordinator.read<Int>("wlan").getOrThrow())
        advanceTimeBy(30_000)
        assertEquals(3, coordinator.read<Int>("wlan", 30_000).getOrThrow())
    }

    @Test fun shortestVisibleIntervalWinsAndNoConsumersMeansNoPolling() = runTest {
        var calls = 0
        val foreground = MutableStateFlow(true)
        val coordinator = RouterReadCoordinator(backgroundScope, foreground, { currentTime }, { calls++; Result.success(calls) })
        val slow = backgroundScope.launch { coordinator.observe<Int>("engineering", 30_000).collect() }
        runCurrent()
        val fast = backgroundScope.launch { coordinator.observe<Int>("engineering", 3_000).collect() }
        runCurrent(); assertEquals(1, calls)
        advanceTimeBy(9_001); runCurrent(); assertEquals(4, calls)
        fast.cancel(); runCurrent()
        advanceTimeBy(29_998); runCurrent(); assertEquals(4, calls)
        advanceTimeBy(2); runCurrent(); assertEquals(5, calls)
        foreground.value = false
        advanceTimeBy(60_000); runCurrent(); assertEquals(5, calls)
        foreground.value = true; runCurrent(); assertEquals(6, calls)
        slow.cancel(); runCurrent()
        advanceTimeBy(120_000); runCurrent(); assertEquals(6, calls)
    }

    @Test fun staticSubscriptionOnlyRefreshesOnStaleEntryOrInvalidation() = runTest {
        var calls = 0
        val coordinator = RouterReadCoordinator(backgroundScope, MutableStateFlow(true), { currentTime }, { calls++; Result.success(calls) })
        var visible = backgroundScope.launch { coordinator.observe<Int>("wifi", null, 30_000).collect() }
        runCurrent(); advanceTimeBy(90_000); runCurrent(); assertEquals(1, calls)
        visible.cancel(); runCurrent()
        visible = backgroundScope.launch { coordinator.observe<Int>("wifi", null, 30_000).collect() }
        runCurrent(); assertEquals(2, calls)
        coordinator.pausePolling(true)
        coordinator.invalidate("wifi"); runCurrent(); assertEquals(2, calls)
        coordinator.pausePolling(false); runCurrent(); assertEquals(3, calls)
        visible.cancel()
    }

    @Test fun preWriteReadCannotPublishOrConfirmAfterInvalidation() = runTest {
        var calls = 0
        val release = CompletableDeferred<Unit>()
        val published = mutableListOf<Int>()
        val coordinator = RouterReadCoordinator(backgroundScope, MutableStateFlow(true), { currentTime }, {
            val index = ++calls
            if (index == 1) release.await()
            Result.success(index)
        })
        val old = async { coordinator.read<Int>("wlan") }; runCurrent()
        coordinator.invalidate("wlan")
        assertEquals(2, coordinator.read<Int>("wlan").getOrThrow())
        backgroundScope.launch { coordinator.observe<Int>("wlan", null, 30_000).collect { it.getOrNull()?.let(published::add) } }
        runCurrent(); release.complete(Unit); runCurrent()
        assertTrue(old.await().exceptionOrNull() is StaleRouterReadException)
        assertEquals(listOf(2), published)
        assertEquals(2, coordinator.read<Int>("wlan", 30_000).getOrThrow())
    }

    @Test fun twoSlotsAndUserRequestsRunBeforeQueuedTimers() = runTest {
        val entered = mutableListOf<String>()
        val gate = CompletableDeferred<Unit>()
        var running = 0
        var peak = 0
        val coordinator = RouterReadCoordinator(backgroundScope, MutableStateFlow(true), { currentTime }, { key ->
            entered += key; running++; peak = maxOf(peak, running)
            try { if (key in listOf("a", "b")) gate.await(); Result.success(key) }
            finally { running-- }
        })
        val jobs = listOf("a", "b", "timer").map { key -> async { coordinator.read<String>(key, automatic = true) } }
        runCurrent()
        val manual = async { coordinator.read<String>("manual") }; runCurrent()
        assertEquals(listOf("a", "b"), entered)
        gate.complete(Unit); jobs.forEach { it.await() }; manual.await()
        assertEquals(2, peak)
        assertEquals(listOf("a", "b", "manual", "timer"), entered)
    }

    @Test fun outageUsesOneSharedProbeWithBackoffAndManualRetry() = runTest {
        val calls = mutableListOf<Pair<Long, String>>()
        var online = false
        val foreground = MutableStateFlow(true)
        val coordinator = RouterReadCoordinator(backgroundScope, foreground, { currentTime }, { key ->
            calls += currentTime to key
            if (online) Result.success(key) else Result.failure(ConnectException())
        })
        listOf("home", "wlan", "dhcp").forEach { key ->
            backgroundScope.launch { coordinator.observe<String>(key, 2_000).collect() }
        }
        runCurrent(); assertEquals(listOf(0L to "home"), calls)
        advanceTimeBy(35_001); runCurrent()
        assertEquals(listOf(5_000L, 15_000L, 35_000L), calls.drop(1).map { it.first })
        assertTrue(calls.drop(1).all { it.second == "getStatusInfo" })
        foreground.value = false; advanceTimeBy(60_000); runCurrent()
        assertEquals(4, calls.size)
        online = true; foreground.value = true
        coordinator.retryNow(); runCurrent()
        assertEquals(1, calls.count { it.second == "getStatusInfo" && it.first > 35_000 })
        assertTrue(listOf("home", "wlan", "dhcp").all { key -> calls.any { it.first > 35_000 && it.second == key } })
    }

    @Test fun resetCancelsOldSessionReadersAndSubscribers() = runTest {
        var calls = 0
        val coordinator = RouterReadCoordinator(backgroundScope, MutableStateFlow(true), { currentTime }, {
            calls++; delay(100); Result.success(calls)
        })
        val old = async { coordinator.read<Int>("wlan") }
        backgroundScope.launch { coordinator.observe<Int>("wlan", 2_000).collect() }
        runCurrent(); coordinator.reset(); runCurrent()
        assertTrue(old.isCancelled)
        advanceTimeBy(30_000); runCurrent(); assertEquals(1, calls)
        assertEquals(2, coordinator.read<Int>("wlan").getOrThrow())
    }

    @Test fun bufferedSuccessIsDiscardedIfInvalidatedBeforeUiConsumesIt() = runTest {
        var calls = 0
        val consumed = mutableListOf<Int>()
        val unblockUi = CompletableDeferred<Unit>()
        val coordinator = RouterReadCoordinator(backgroundScope, MutableStateFlow(true), { currentTime }, { Result.success(++calls) })
        backgroundScope.launch {
            coordinator.observe<Int>("wlan", null, 30_000).collect {
                consumed += it.getOrThrow()
                if (consumed.size == 1) unblockUi.await()
            }
        }
        runCurrent()
        coordinator.read<Int>("wlan") // This result is queued behind the suspended collector.
        coordinator.pausePolling(true)
        coordinator.invalidate("wlan")
        unblockUi.complete(Unit); runCurrent()
        assertEquals(listOf(1), consumed)
        coordinator.pausePolling(false); runCurrent()
        assertEquals(listOf(1, 3), consumed)
    }

    @Test fun manualJoiningAQueuedTimerPromotesTheSharedRequest() = runTest {
        val entered = mutableListOf<String>()
        val gate = CompletableDeferred<Unit>()
        val coordinator = RouterReadCoordinator(backgroundScope, MutableStateFlow(true), { currentTime }, { key ->
            entered += key
            if (key in listOf("a", "b")) gate.await()
            Result.success(key)
        })
        val jobs = listOf("a", "b", "slow-timer", "joined-timer").map { key -> async { coordinator.read<String>(key, automatic = true) } }
        runCurrent()
        val manual = async { coordinator.read<String>("joined-timer") }; runCurrent()
        gate.complete(Unit); jobs.forEach { it.await() }; manual.await()
        assertEquals(listOf("a", "b", "joined-timer", "slow-timer"), entered)
    }

    @Test fun alreadyQueuedPollingWaitsForMutationButConfirmationDoesNot() = runTest {
        val entered = mutableListOf<String>()
        val gate = CompletableDeferred<Unit>()
        val coordinator = RouterReadCoordinator(backgroundScope, MutableStateFlow(true), { currentTime }, { key ->
            entered += key
            if (key in listOf("a", "b")) gate.await()
            Result.success(key)
        })
        val jobs = listOf("a", "b").map { key -> async { coordinator.read<String>(key) } }
        runCurrent()
        backgroundScope.launch { coordinator.observe<String>("wlan", 30_000).collect() }
        runCurrent(); coordinator.pausePolling(true); gate.complete(Unit)
        jobs.forEach { it.await() }; runCurrent()
        assertEquals(listOf("a", "b"), entered)
        assertEquals("wlan", coordinator.read<String>("wlan").getOrThrow())
        assertEquals(listOf("a", "b", "wlan"), entered)
    }
}

@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
package com.flymero.mifimanager

import com.flymero.mifimanager.data.model.PlanInfo
import com.flymero.mifimanager.data.model.PlanLoginResponse
import com.flymero.mifimanager.data.repository.*
import kotlinx.coroutines.async
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

class RefreshCoordinatorTest {
    @Test fun coldStartIsOneAttemptAndOnlyManualRetriesFailure() = runTest {
        var count = 0
        val store = SharedPlanStore(backgroundScope, { "device-a" }) {
            count++; Result.failure(IllegalStateException("offline"))
        }
        assertTrue(store.load().isFailure)
        repeat(4) { assertTrue(store.load().isFailure) }
        assertEquals(1, count)
        assertTrue(store.load(manual = true).isFailure)
        assertEquals(2, count)
        assertFalse(store.state.value.refreshing)
    }

    @Test fun autoAndManualJoinTheSameFlight() = runTest {
        var count = 0
        val store = SharedPlanStore(backgroundScope, { "device-a" }) {
            count++; delay(100); Result.success(PlanLoginResponse(1, data = PlanInfo(packageName = "new")))
        }
        val first = async { store.load() }
        runCurrent()
        val manual = async { store.load(manual = true) }
        assertEquals("new", first.await().getOrThrow().data!!.packageName)
        assertEquals("new", manual.await().getOrThrow().data!!.packageName)
        assertEquals(1, count)
        assertFalse(store.state.value.refreshing)
        assertEquals(1L, store.state.value.ordersRevision)
    }

    @Test fun cancellingQueryClearsRefreshIndicator() = runTest {
        val queries = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val store = SharedPlanStore(queries, { "device" }) { delay(60_000); Result.success(PlanLoginResponse(1)) }
        val reader = async { store.load() }
        runCurrent()
        assertTrue(store.state.value.refreshing)
        queries.cancel(); runCurrent()
        assertFalse(store.state.value.refreshing)
        assertTrue(reader.isCancelled)
    }

    @Test fun previousIdentityCannotOverwriteNewResultEvenWhenItIgnoresCancellation() = runTest {
        var key = "old"
        val store = SharedPlanStore(backgroundScope, { key }) {
            val requestedKey = key
            if (requestedKey == "old") withContext(NonCancellable) { delay(1_000) }
            Result.success(PlanLoginResponse(1, data = PlanInfo(packageName = requestedKey)))
        }
        val old = async { store.load() }; runCurrent()
        key = "new"
        store.load()
        advanceTimeBy(1_001); runCurrent()
        assertEquals("new", store.state.value.info!!.packageName)
        assertFalse(store.state.value.refreshing)
        assertTrue(old.isCancelled)
    }

    @Test fun identityChangeClearsOldDataAndAllowsOneNewAttempt() = runTest {
        var key = "a"
        var count = 0
        val store = SharedPlanStore(backgroundScope, { key }) {
            count++; Result.success(PlanLoginResponse(1, data = PlanInfo(packageName = key)))
        }
        store.load(); store.load()
        assertEquals(1, count)
        key = "b"
        store.load()
        assertEquals(2, count)
        assertEquals("b", store.state.value.info!!.packageName)
    }

    @Test fun bothFailedAndEmptyPlanResponsesClearPreviousData() = runTest {
        var response = Result.success(PlanLoginResponse(1, data = PlanInfo(packageName = "old")))
        val store = SharedPlanStore(backgroundScope, { "a" }) { response }
        store.load()
        response = Result.failure(IllegalStateException("offline"))
        store.load(manual = true)
        assertNull(store.state.value.info)
        response = Result.success(PlanLoginResponse(1))
        store.load(manual = true)
        assertNull(store.state.value.info)
        assertEquals(2L, store.state.value.ordersRevision)
    }

    @Test fun blankIdentityDoesNotConsumeAutomaticAttempt() = runTest {
        var identity = ""
        var count = 0
        val store = SharedPlanStore(backgroundScope, { identity }) {
            count++; Result.success(PlanLoginResponse(1))
        }
        store.load(); assertEquals(0, count)
        identity = "valid"; store.load(); assertEquals(1, count)
    }

    @Test fun oneMatchingReadCompletesWithoutAStabilityDelay() = runTest {
        val tracker = OperationTracker(backgroundScope, MutableStateFlow(true))
        var writes = 0
        tracker.start("switch", 15_000, { writes++; true }, { true })
        runCurrent()
        assertEquals(OperationPhase.Pending, tracker.state.value.phase)
        advanceTimeBy(2_000); runCurrent()
        assertEquals(OperationPhase.Confirmed, tracker.state.value.phase)
        advanceTimeBy(10_000); runCurrent()
        assertEquals(OperationPhase.Confirmed, tracker.state.value.phase)
        assertEquals(1, writes)
    }

    @Test fun timeoutIncludesBackgroundAndDoesNotRepeatWrite() = runTest {
        val foreground = MutableStateFlow(true)
        val tracker = OperationTracker(backgroundScope, foreground)
        var writes = 0
        var reads = 0
        tracker.start("switch", 10_000, { writes++; true }, { reads++; false })
        runCurrent(); foreground.value = false
        advanceTimeBy(10_001); runCurrent()
        assertEquals(OperationPhase.Failed, tracker.state.value.phase)
        assertEquals(1, writes)
        assertEquals(0, reads)
        foreground.value = true
        advanceTimeBy(60_000); runCurrent()
        assertEquals(1, reads) // One foreground recovery read; the write is never replayed.
        assertEquals(OperationPhase.Failed, tracker.state.value.phase)
    }

    @Test fun manualRecoveryMustConfirmOriginalTarget() = runTest {
        var correct = false
        var writes = 0
        val tracker = OperationTracker(backgroundScope, MutableStateFlow(true))
        tracker.start("switch", 5_000, { writes++; true }, { correct })
        advanceTimeBy(5_001); runCurrent()
        tracker.recheck()
        assertEquals(OperationPhase.Failed, tracker.state.value.phase)
        correct = true
        tracker.recheck()
        assertEquals(OperationPhase.Confirmed, tracker.state.value.phase)
        assertEquals(1, writes)
    }

    @Test fun newOperationKeepsItsOwnPendingState() = runTest {
        val tracker = OperationTracker(backgroundScope, MutableStateFlow(true))
        tracker.start("first", 10_000, { true }, { true })
        advanceTimeBy(4_001); runCurrent()
        assertEquals(OperationPhase.Confirmed, tracker.state.value.phase)
        tracker.start("second", 10_000, { true }, { false })
        advanceTimeBy(2_001); runCurrent()
        assertEquals(OperationPhase.Pending, tracker.state.value.phase)
    }

    @Test fun failedRecoveryReadCanBeRetried() = runTest {
        var throwOnRead = false
        var correct = false
        val tracker = OperationTracker(backgroundScope, MutableStateFlow(true))
        tracker.start("switch", 5_000, { true }, {
            if (throwOnRead) throw IllegalStateException("unavailable")
            correct
        })
        advanceTimeBy(5_001); runCurrent()
        throwOnRead = true
        tracker.recheck()
        assertEquals(OperationPhase.Failed, tracker.state.value.phase)
        throwOnRead = false; correct = true
        tracker.recheck()
        assertEquals(OperationPhase.Confirmed, tracker.state.value.phase)
    }

    @Test fun elapsedDeadlinePreventsProbeAfterDeviceSleep() = runTest {
        var elapsed = 0L
        var reads = 0
        val foreground = MutableStateFlow(true)
        val tracker = OperationTracker(backgroundScope, foreground) { elapsed }
        tracker.start("switch", 15_000, { true }, { reads++; true })
        runCurrent(); foreground.value = false
        elapsed = 60_000 // Deep sleep may advance elapsed time without the coroutine delay clock.
        foreground.value = true
        advanceTimeBy(2_001); runCurrent()
        assertEquals(0, reads)
        assertEquals(OperationPhase.Failed, tracker.state.value.phase)
    }

    @Test fun settingsRecoveryHasNoOverallDeadlineAndNeverRepeatsWrite() = runTest {
        val foreground = MutableStateFlow(true)
        val tracker = OperationTracker(backgroundScope, foreground)
        var writes = 0
        var reads = 0
        var recovered = false
        tracker.start("restart", null, { writes++; true }, { reads++; recovered },
            owner = "settings", reconnecting = true)
        advanceTimeBy(180_000); runCurrent()
        assertTrue(tracker.busy)
        assertTrue(tracker.state.value.reconnecting)
        foreground.value = false
        val before = reads
        advanceTimeBy(60_000); runCurrent()
        assertEquals(before, reads)
        recovered = true
        foreground.value = true
        runCurrent()
        assertEquals(OperationPhase.Confirmed, tracker.state.value.phase)
        assertFalse(tracker.state.value.reconnecting)
        assertEquals(1, writes)
    }

    @Test fun explicitlyRejectedSettingsWriteEndsLoadingImmediately() = runTest {
        val tracker = OperationTracker(backgroundScope, MutableStateFlow(true))
        var reads = 0
        tracker.start("restart", null, { false }, { reads++; true }, owner = "settings", reconnecting = true)
        runCurrent()
        assertEquals(OperationPhase.Failed, tracker.state.value.phase)
        assertFalse(tracker.state.value.reconnecting)
        assertEquals(0, reads)
    }
}

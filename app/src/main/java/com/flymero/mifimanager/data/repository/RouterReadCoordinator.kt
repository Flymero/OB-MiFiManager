package com.flymero.mifimanager.data.repository

import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** One cache, flight and visible-consumer scheduler per router data block. */
class RouterReadCoordinator(
    private val scope: CoroutineScope,
    private val foreground: StateFlow<Boolean>,
    private val clock: () -> Long,
    private val load: suspend (String) -> Result<Any>,
    private val onOffline: () -> Unit = {},
    private val onFailure: (String) -> Unit = {}
) {
    private data class Cached(val value: Any, val at: Long)
    private class Consumer(val interval: Long?, var due: Long, val emit: (Result<Any>) -> Unit)
    private class Demand(val callers: MutableSet<Job> = mutableSetOf(), var urgent: Boolean = false)
    private class Flight(val task: Deferred<Result<Any>>, val demand: Demand)
    private data class Delivery(val entry: Entry, val revision: Long, val result: Result<Any>)
    private class Entry {
        var revision = 0L
        var cached: Cached? = null
        var flight: Flight? = null
        val flights = mutableSetOf<Flight>()
        var failures = 0
        val consumers = mutableSetOf<Consumer>()
        val wake = Channel<Unit>(Channel.CONFLATED)
        var worker: Job? = null
    }
    private val lock = Any()
    private val entries = mutableMapOf<String, Entry>()
    private val slots = ReadSlots(2)
    private val probeMutex = Mutex()
    private var paused = false
    private var offline = false
    private var connectionFailures = 0
    private var probeFailures = 0
    private var nextProbeAt = 0L
    private var probe: Deferred<Result<Any>>? = null
    private var generation = 0L

    fun age(key: String): Long = synchronized(lock) {
        entries[key]?.cached?.let { (clock() - it.at).coerceAtLeast(0) } ?: Long.MAX_VALUE
    }

    fun pausePolling(value: Boolean) = synchronized(lock) {
        paused = value
        entries.values.forEach { it.wake.trySend(Unit) }
    }

    /** Manual refresh may probe immediately; simultaneous gestures still join one probe. */
    fun retryNow() = synchronized(lock) {
        nextProbeAt = 0
        entries.values.forEach { it.wake.trySend(Unit) }
    }

    fun invalidate(vararg keys: String) = synchronized(lock) {
        keys.forEach { key -> entries[key]?.let { entry ->
            entry.revision++
            entry.cached = null
            // Old readers can finish, but cannot publish or confirm a subsequent write.
            entry.flight = null
            entry.consumers.forEach { it.due = clock() }
            entry.wake.trySend(Unit)
        } }
    }

    fun invalidateAll() = synchronized(lock) { invalidate(*entries.keys.toTypedArray()) }

    fun reset() = synchronized(lock) {
        generation++
        probe?.cancel(); probe = null
        entries.values.forEach { entry -> entry.flights.forEach { it.task.cancel() } }
        invalidateAll()
        // Consumers belong to the old authenticated session. They must subscribe again.
        entries.values.forEach { it.worker?.cancel(); it.consumers.clear() }
        entries.clear()
        offline = false; connectionFailures = 0; probeFailures = 0; nextProbeAt = 0
        paused = false
    }

    @Suppress("UNCHECKED_CAST")
    suspend fun <T : Any> read(key: String, maxAge: Long = 0, automatic: Boolean = false): Result<T> {
        synchronized(lock) {
            entries[key]?.cached?.takeIf { maxAge > 0 && clock() - it.at < maxAge }?.let {
                return Result.success(it.value as T)
            }
        }
        foreground.first { it }
        val recovered = ensureOnline()
        if (recovered?.isFailure == true) return Result.failure(recovered.exceptionOrNull()!!)
        // The shared status probe itself already supplied a fresh result.
        if (recovered != null && key == "getStatusInfo") return recovered as Result<T>
        return execute(key, automatic) as Result<T>
    }

    @Suppress("UNCHECKED_CAST")
    fun <T : Any> observe(key: String, interval: Long?, maxAge: Long = interval ?: 0): Flow<Result<T>> = callbackFlow {
        val entry: Entry
        val consumer: Consumer
        synchronized(lock) {
            entry = entries.getOrPut(key) { Entry() }
            val cache = entry.cached
            val fresh = cache != null && maxAge > 0 && clock() - cache.at < maxAge
            if (fresh) trySend(Delivery(entry, entry.revision, Result.success(cache!!.value)))
            val due = if (!fresh) clock() else interval?.let { cache!!.at + it } ?: Long.MAX_VALUE
            consumer = Consumer(interval, due) { trySend(Delivery(entry, entry.revision, it)) }
            entry.consumers += consumer
            if (entry.worker?.isActive != true) entry.worker = scope.launch { run(key, entry) }
            entry.wake.trySend(Unit)
        }
        awaitClose {
            synchronized(lock) {
                entry.consumers -= consumer
                if (entry.consumers.isEmpty()) { entry.worker?.cancel(); entry.worker = null }
                entry.wake.trySend(Unit)
            }
        }
    }.transform { delivery ->
        val current = synchronized(lock) {
            entries[key] === delivery.entry && delivery.entry.revision == delivery.revision
        }
        if (current) emit(delivery.result as Result<T>)
    }

    private suspend fun run(key: String, entry: Entry) {
        while (currentCoroutineContext().isActive) {
            val due = synchronized(lock) {
                if (paused) Long.MAX_VALUE else entry.consumers.minOfOrNull { it.due } ?: return
            }
            if (due == Long.MAX_VALUE) { entry.wake.receive(); continue }
            val remaining = due - clock()
            if (remaining > 0) { withTimeoutOrNull(remaining) { entry.wake.receive() }; continue }
            foreground.first { it }
            if (synchronized(lock) { paused }) continue
            val result = read<Any>(key, automatic = true)
            // Offline gating may return without starting this endpoint's own request.
            if (result.exceptionOrNull() is RouterOfflineException) synchronized(lock) {
                entry.consumers.forEach { it.due = maxOf(clock() + 1, nextProbeAt) }
            }
        }
    }

    private suspend fun execute(key: String, automatic: Boolean): Result<Any> {
        val entry: Entry
        val flight: Flight
        val caller = currentCoroutineContext().job
        synchronized(lock) {
            entry = entries.getOrPut(key) { Entry() }
            val revision = entry.revision
            val session = generation
            val demand = Demand()
            flight = entry.flight?.takeIf { it.task.isActive } ?: Flight(scope.async(start = CoroutineStart.LAZY) {
                val result = slots.withSlot({ demand.urgent }) {
                    foreground.first { it }
                    try {
                        if (synchronized(lock) { session != generation || revision != entry.revision }) Result.failure(StaleRouterReadException())
                        else if (synchronized(lock) { paused && !demand.urgent }) Result.failure(PollingPausedException())
                        else if (synchronized(lock) { offline && key != "getStatusInfo" }) Result.failure(RouterOfflineException())
                        else load(key)
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (error: Exception) { Result.failure(error) }
                }
                synchronized(lock) {
                    if (demand.callers.none { it.isActive }) throw CancellationException("No remaining readers")
                    if (result.exceptionOrNull() is PollingPausedException) return@async result
                    if (session == generation && revision == entry.revision && result.isFailure) recordConnection(key, result)
                    if (session != generation || revision != entry.revision) {
                        if (offline) entry.consumers.forEach { it.due = maxOf(clock() + 1, nextProbeAt) }
                        return@async if (result.isFailure) result else Result.failure(StaleRouterReadException())
                    }
                    if (result.isSuccess) {
                        entry.cached = Cached(result.getOrThrow(), clock()); entry.failures = 0
                    } else { entry.cached = null; entry.failures++; onFailure(key) }
                    if (result.isSuccess) recordConnection(key, result)
                    entry.consumers.forEach { consumer ->
                        consumer.emit(result)
                        consumer.due = when {
                            offline -> maxOf(clock() + 1, nextProbeAt)
                            consumer.interval == null -> Long.MAX_VALUE
                            result.isSuccess -> clock() + consumer.interval
                            else -> clock() + maxOf(consumer.interval, backoff(entry.failures))
                        }
                    }
                    entry.wake.trySend(Unit)
                }
                result
            }, demand).also { entry.flight = it; entry.flights += it }
            flight.demand.callers += caller
            if (!automatic) flight.demand.urgent = true
            flight.task.start()
        }
        try { return flight.task.await() }
        finally {
            synchronized(lock) {
                flight.demand.callers -= caller
                if (flight.demand.callers.isEmpty()) {
                    if (flight.task.isActive) flight.task.cancel()
                    entry.flights -= flight
                    if (entry.flight === flight) entry.flight = null
                }
            }
        }
    }

    private suspend fun ensureOnline(): Result<Any>? {
        if (!synchronized(lock) { offline }) return null
        val flight = probeMutex.withLock {
            synchronized(lock) {
                if (!offline) return null
                probe?.takeIf { it.isActive }?.let { return@synchronized it }
                if (clock() < nextProbeAt) return Result.failure(RouterOfflineException())
                scope.async { execute("getStatusInfo", automatic = false) }.also { probe = it }
            }
        }
        val result = flight.await()
        return if (result.isSuccess) result else Result.failure(RouterOfflineException())
    }

    private fun recordConnection(key: String, result: Result<Any>) {
        if (result.isSuccess) {
            connectionFailures = 0
            if (offline && key == "getStatusInfo") {
                offline = false; probeFailures = 0; nextProbeAt = 0
                entries.values.forEach { entry ->
                    entry.consumers.forEach { it.due = clock() }; entry.wake.trySend(Unit)
                }
            }
            return
        }
        val error = result.exceptionOrNull()
        val connectionError = error is SocketException || error is SocketTimeoutException ||
            error is UnknownHostException || error is NoRouteToHostException
        if (!connectionError) return
        connectionFailures++
        if (offline || error is ConnectException || error is NoRouteToHostException || connectionFailures >= 2) {
            val enteringOffline = !offline
            offline = true
            probeFailures++
            nextProbeAt = clock() + backoff(probeFailures)
            if (enteringOffline) { invalidateAll(); onOffline() }
        }
    }

    private fun backoff(failures: Int): Long = when (failures) { 0, 1 -> 5_000; 2 -> 10_000; 3 -> 20_000; else -> 30_000 }
}

class StaleRouterReadException : IOException("配置已变化，请重新读取")
class RouterOfflineException : IOException("无法连接设备，请检查 WiFi")
private class PollingPausedException : IOException()

/** Reads queued by a gesture or confirmation take the next free slot before timers. */
private class ReadSlots(private val limit: Int) {
    private val lock = Any()
    private var running = 0
    private class Ticket(val urgent: () -> Boolean, val ready: CompletableDeferred<Unit> = CompletableDeferred())
    private val waiting = mutableListOf<Ticket>()
    suspend fun <T> withSlot(priority: () -> Boolean, block: suspend () -> T): T {
        val ticket = synchronized(lock) {
            if (running < limit) { running++; null }
            else Ticket(priority).also { waiting += it }
        }
        try { ticket?.ready?.await() }
        catch (error: CancellationException) {
            synchronized(lock) { if (!waiting.remove(ticket)) release() }
            throw error
        }
        try { return block() } finally { synchronized(lock) { release() } }
    }
    private fun release() {
        val next = if (waiting.isEmpty()) null else waiting.removeAt(waiting.indexOfFirst { it.urgent() }.coerceAtLeast(0))
        if (next == null) running-- else next.ready.complete(Unit)
    }
}

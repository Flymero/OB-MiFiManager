package com.flymero.mifimanager.data.repository

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

enum class OperationPhase { Idle, Pending, Confirmed, Failed }
data class OperationStatus(
    val phase: OperationPhase = OperationPhase.Idle,
    val message: String? = null,
    val owner: String? = null,
    val reconnecting: Boolean = false,
    val blocksPage: Boolean = false
)

/** Session-owned writes run once. Confirmation reads pause in the background. */
class OperationTracker(private val scope: CoroutineScope, private val foreground: StateFlow<Boolean>,
                       private val clock: () -> Long = { System.nanoTime() / 1_000_000 }) {
    private val mutable = MutableStateFlow(OperationStatus())
    val state = mutable.asStateFlow()
    private var task: Job? = null
    private var generation = 0L
    private var verifyPending: (suspend () -> Boolean)? = null
    val busy get() = mutable.value.phase == OperationPhase.Pending

    init {
        scope.launch {
            var wasForeground = foreground.value
            foreground.collect { visible ->
                if (visible && !wasForeground) recheck()
                wasForeground = visible
            }
        }
    }

    fun markReconnecting() {
        if (busy && mutable.value.owner == "settings") mutable.value = mutable.value.copy(reconnecting = true)
    }

    fun start(label: String, timeout: Long?, submit: suspend () -> Boolean, verify: suspend () -> Boolean,
              owner: String? = null, reconnecting: Boolean = false,
              verifyImmediately: Boolean = false, verificationIntervalMillis: Long? = null,
              slowVerificationAfterMillis: Long = 30_000, blocksPage: Boolean = false,
              onResult: (Boolean, String) -> Unit = { _, _ -> }) {
        if (busy) return
        val token = ++generation
        task?.cancel()
        verifyPending = verify
        mutable.value = OperationStatus(OperationPhase.Pending, "正在$label…", owner, reconnecting, blocksPage)
        val startedAt = clock()
        val deadline = timeout?.let { startedAt + it }
        task = scope.launch {
            var submitted = false
            try {
                val run: suspend () -> Boolean = run@{
                    foreground.first { it }
                    if (deadline != null && clock() >= deadline) return@run false
                    submitted = submit()
                    if (!submitted) {
                        // An explicit rejection cannot become success just because a later read matches.
                        if (token == generation) verifyPending = null
                        return@run false
                    }
                    var checks = 0
                    while (true) {
                        if (checks != 0 || !verifyImmediately) {
                            delay(if (clock() - startedAt >= slowVerificationAfterMillis) 5_000 else verificationIntervalMillis ?: 2_000)
                        }
                        checks++
                        foreground.first { it }
                        if (deadline != null && clock() >= deadline) return@run false
                        val matches = verify()
                        if (deadline != null && clock() >= deadline) return@run false
                        if (matches) return@run true
                    }
                    @Suppress("UNREACHABLE_CODE") false
                }
                // The deadline includes submission, reads and time spent in the background.
                val confirmed = if (timeout == null) run() else withTimeoutOrNull(timeout) { run() } == true
                val message = when {
                    confirmed -> "${label}成功"
                    submitted -> "${label}结果未知，请刷新查看"
                    else -> "${label}失败"
                }
                if (token == generation) {
                    onResult(confirmed, message)
                    if (token == generation) finish(confirmed, message)
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                val message = "${label}异常，请刷新查看"
                if (token == generation) {
                    onResult(false, message)
                    if (token == generation) finish(false, message)
                }
            }
        }
    }

    /** A manual read verifies the original target, never just an arbitrary HTTP response. */
    suspend fun recheck() {
        if (mutable.value.phase != OperationPhase.Failed) return
        val verify = verifyPending ?: return
        val token = generation
        val confirmed = try {
            withTimeoutOrNull(15_000) { foreground.first { it }; verify() } == true
        } catch (e: CancellationException) { throw e } catch (_: Exception) { false }
        if (confirmed && token == generation) finish(true, "操作成功")
    }

    private fun finish(confirmed: Boolean, message: String) {
        mutable.value = mutable.value.copy(
            phase = if (confirmed) OperationPhase.Confirmed else OperationPhase.Failed,
            message = message, reconnecting = false, blocksPage = false
        )
        if (confirmed) verifyPending = null
    }

    fun reset() {
        generation++
        task?.cancel(); verifyPending = null
        mutable.value = OperationStatus()
    }
}

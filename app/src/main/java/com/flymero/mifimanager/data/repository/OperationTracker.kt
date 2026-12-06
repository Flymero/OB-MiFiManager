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
data class OperationStatus(val phase: OperationPhase = OperationPhase.Idle, val message: String? = null)

/** Foreground/session-owned confirmation. Timeout includes paused time and every network request. */
class OperationTracker(private val scope: CoroutineScope, private val foreground: StateFlow<Boolean>,
                       private val clock: () -> Long = { System.nanoTime() / 1_000_000 }) {
    private val mutable = MutableStateFlow(OperationStatus())
    val state = mutable.asStateFlow()
    private var task: Job? = null
    private var hide: Job? = null
    private var generation = 0L
    private var verifyPending: (suspend () -> Boolean)? = null
    val busy get() = mutable.value.phase == OperationPhase.Pending

    fun start(label: String, timeout: Long, submit: suspend () -> Boolean, verify: suspend () -> Boolean,
              onResult: (Boolean, String) -> Unit = { _, _ -> }) {
        if (busy) return
        generation++
        val token = generation
        hide?.cancel()
        task?.cancel()
        verifyPending = verify
        mutable.value = OperationStatus(OperationPhase.Pending, "正在$label，等待连接和数据确认")
        val deadline = clock() + timeout
        task = scope.launch {
            var submitted = false
            try {
                val confirmed = withTimeoutOrNull(timeout) {
                    foreground.first { it }
                    if (clock() >= deadline) return@withTimeoutOrNull false
                    submitted = submit()
                    if (!submitted) return@withTimeoutOrNull false
                    var stable = 0
                    var checks = 0
                    while (true) {
                        foreground.first { it }
                        delay(if (checks++ < 15) 2_000 else 5_000)
                        foreground.first { it }
                        if (clock() >= deadline) return@withTimeoutOrNull false
                        val matches = verify()
                        if (clock() >= deadline) return@withTimeoutOrNull false
                        stable = if (matches) stable + 1 else 0
                        if (stable >= 2) return@withTimeoutOrNull true
                    }
                    @Suppress("UNREACHABLE_CODE") false
                } == true
                val message = when {
                    confirmed -> "$label 已确认生效"
                    submitted -> "$label 结果尚未确认，请恢复连接后下拉检查"
                    else -> "$label 失败或结果不确定，请下拉检查"
                }
                if (token == generation) {
                    onResult(confirmed, message)
                    if (token == generation) finish(confirmed, message)
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                val message = "$label 结果异常，请恢复连接后下拉检查"
                if (token == generation) {
                    onResult(false, message)
                    if (token == generation) finish(false, message)
                }
            }
        }
    }

    /** A manual read must verify the ORIGINAL target, not merely any reachable endpoint. */
    suspend fun recheck() {
        if (mutable.value.phase != OperationPhase.Failed) return
        val verify = verifyPending ?: return
        val token = generation
        val deadline = clock() + 15_000
        val confirmed = try { withTimeoutOrNull(15_000) {
            foreground.first { it }
            if (clock() >= deadline) return@withTimeoutOrNull false
            if (!verify()) return@withTimeoutOrNull false
            delay(700)
            foreground.first { it }
            clock() < deadline && verify() && clock() < deadline
        } == true } catch (e: CancellationException) { throw e } catch (_: Exception) { false }
        if (confirmed && token == generation) finish(true, "连接与操作结果已确认恢复")
    }

    private fun finish(confirmed: Boolean, message: String) {
        mutable.value = OperationStatus(if (confirmed) OperationPhase.Confirmed else OperationPhase.Failed, message)
        if (confirmed) {
            verifyPending = null
            hide?.cancel()
            val expected = mutable.value
            hide = scope.launch {
                delay(2_000)
                if (mutable.value == expected) mutable.value = OperationStatus()
            }
        }
    }

    fun reset() {
        generation++
        task?.cancel(); hide?.cancel(); verifyPending = null
        mutable.value = OperationStatus()
    }
}

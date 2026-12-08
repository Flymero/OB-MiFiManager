package com.flymero.mifimanager.data.repository

import com.flymero.mifimanager.data.model.PlanInfo
import com.flymero.mifimanager.data.model.PlanLoginResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class SharedPlanState(
    val info: PlanInfo? = null,
    val refreshing: Boolean = false,
    val error: String? = null,
    val updatedAtMillis: Long? = null,
    val ordersRevision: Long = 0
)

/** One automatic attempt per process/data identity; all consumers share the same in-flight query. */
class SharedPlanStore(
    private val scope: CoroutineScope,
    private val identity: () -> String,
    private val wallClock: () -> Long = System::currentTimeMillis,
    private val query: suspend () -> Result<PlanLoginResponse>
) {
    private val mutex = Mutex()
    private val mutable = MutableStateFlow(SharedPlanState())
    val state = mutable.asStateFlow()
    private var key: String? = null
    private var attempted = false
    private var flight: Deferred<Result<PlanLoginResponse>>? = null
    private var last: Result<PlanLoginResponse>? = null
    private var generation = 0L

    suspend fun load(manual: Boolean = false): Result<PlanLoginResponse> {
        val request = mutex.withLock {
            val currentKey = identity()
            if (key != currentKey) resetLocked(currentKey)
            if (currentKey.isBlank()) return Result.failure(IllegalStateException("未设置充值号"))
            // A manual pull invalidates orders even when it joins the cold-start request.
            if (manual) mutable.value = mutable.value.copy(ordersRevision = mutable.value.ordersRevision + 1)
            flight?.takeIf { it.isActive }?.let { return@withLock it }
            if (attempted && !manual) return last ?: Result.failure(IllegalStateException("套餐查询已尝试，请在首页下拉刷新"))
            attempted = true
            val token = generation
            mutable.value = mutable.value.copy(refreshing = true, error = null)
            scope.async {
                try {
                    val result = try { query() } catch (e: CancellationException) { throw e } catch (e: Exception) { Result.failure(e) }
                    mutex.withLock {
                        if (token == generation) {
                            val latestKey = identity()
                            if (latestKey != currentKey) {
                                resetLocked(latestKey)
                                throw CancellationException("Plan identity changed")
                            }
                            last = result
                            val response = result.getOrNull()
                            val info = response?.takeIf { it.isSuccess }?.data
                            mutable.value = mutable.value.copy(
                                info = info,
                                updatedAtMillis = if (info != null) wallClock() else null,
                                error = if (info != null) null else
                                    response?.msg?.ifBlank { null } ?: result.exceptionOrNull()?.message ?: "套餐查询失败"
                            )
                        }
                    }
                    result
                } finally {
                    withContext(NonCancellable) {
                        mutex.withLock {
                            if (token == generation) {
                                val latestKey = identity()
                                if (latestKey != currentKey) resetLocked(latestKey)
                                else mutable.value = mutable.value.copy(refreshing = false)
                            }
                        }
                    }
                }
            }.also { flight = it }
        }
        return request.await()
    }

    suspend fun reset() = mutex.withLock { resetLocked(null) }
    private fun resetLocked(newKey: String?) {
        generation++
        flight?.cancel()
        flight = null
        key = newKey
        attempted = false
        last = null
        mutable.value = SharedPlanState(ordersRevision = mutable.value.ordersRevision + 1)
    }
}

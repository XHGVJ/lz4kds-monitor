package io.github.lz4kdsmonitor

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Status { CONNECTING, LIVE, NO_ROOT, MISSING, ERROR }

data class HistoryPoint(val logical: Long, val pool: Long)

data class UiState(
    val status: Status = Status.CONNECTING,
    val snapshot: Snapshot? = null,
    val history: List<HistoryPoint> = emptyList(),
    val intervalMs: Long = 2000,
    val error: String? = null,
    val vmRates: Map<String, Double> = emptyMap(),
)

const val HISTORY_MAX = 150

class MonitorViewModel : ViewModel() {
    private val shell = RootShell()
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()
    private var job: Job? = null

    fun start() {
        if (job?.isActive == true) return
        if (shell.isRoot == false) shell.close()
        job = viewModelScope.launch {
            while (isActive) {
                poll()
                delay(_state.value.intervalMs)
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    fun setInterval(ms: Long) {
        _state.update { it.copy(intervalMs = ms) }
        stop(); start()
    }

    private suspend fun poll() {
        val result = withContext(Dispatchers.IO) {
            runCatching { shell.run(READ_SCRIPT) }
        }
        result.onSuccess { text ->
            val snap = ZramParser.parse(text)
            val status = when {
                snap.present -> Status.LIVE
                shell.isRoot == false -> Status.NO_ROOT
                else -> Status.MISSING
            }
            _state.update { s ->
                // 先取值再判断：origSize / memUsed 是自定义 getter，Kotlin 不会做 smart cast
                val o = snap.origSize
                val p = snap.memUsed
                val last = s.history.lastOrNull()
                // 数值没变就不追加点：静止时避免曲线互相同构导致的无谓重组
                val hist = when {
                    o == null || p == null -> s.history
                    last != null && last.logical == o && last.pool == p -> s.history
                    else -> (s.history + HistoryPoint(o, p)).takeLast(HISTORY_MAX)
                }
                val prev = s.snapshot
                val rates = if (prev != null && snap.time > prev.time) {
                    val dt = (snap.time - prev.time) / 1000.0
                    snap.vmstat.mapNotNull { (k, v) ->
                        prev.vmstat[k]?.let { k to ((v - it).coerceAtLeast(0) / dt) }
                    }.toMap()
                } else emptyMap()
                s.copy(status = status, snapshot = snap, history = hist, error = null, vmRates = rates)
            }
        }.onFailure { e ->
            _state.update { it.copy(status = Status.ERROR, error = e.message ?: e.toString()) }
        }
    }

    override fun onCleared() {
        stop()
        shell.close()
    }
}

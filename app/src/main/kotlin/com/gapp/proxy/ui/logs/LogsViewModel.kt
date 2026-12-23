package com.gapp.proxy.ui.logs

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.gapp.proxy.core.xray.LogRingBuffer
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import javax.inject.Inject

data class LogsUiState(
    val lines: List<String> = emptyList(),
    val totalLineCount: Int = 0,
    val filterQuery: String = "",
    val autoScroll: Boolean = true,
)

private data class LogsExtras(
    val filterQuery: String = "",
    val autoScroll: Boolean = true,
)

@HiltViewModel
class LogsViewModel @Inject constructor(
    private val logRingBuffer: LogRingBuffer,
) : ViewModel() {

    private val extras = MutableStateFlow(LogsExtras())

    val uiState: StateFlow<LogsUiState> = combine(
        logRingBuffer.linesFlow,
        extras,
    ) { lines, extra ->
        val query = extra.filterQuery.trim()
        LogsUiState(
            lines = if (query.isEmpty()) {
                lines
            } else {
                lines.filter { it.contains(query, ignoreCase = true) }
            },
            totalLineCount = lines.size,
            filterQuery = extra.filterQuery,
            autoScroll = extra.autoScroll,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = LogsUiState(),
    )

    fun setFilterQuery(query: String) {
        extras.update { it.copy(filterQuery = query) }
    }

    fun setAutoScroll(enabled: Boolean) {
        extras.update { it.copy(autoScroll = enabled) }
    }

    fun clear() {
        logRingBuffer.clear()
    }
}
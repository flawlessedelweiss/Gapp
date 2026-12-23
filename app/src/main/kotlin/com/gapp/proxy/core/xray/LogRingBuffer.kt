package com.gapp.proxy.core.xray

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class LogRingBuffer(capacity: Int = 500) {
    private val maxLines: Int = capacity.also {
        require(it > 0) { "capacity must be positive" }
    }
    private val lock = Any()
    private val buffer = ArrayDeque<String>(maxLines)
    private val _linesFlow = MutableStateFlow<List<String>>(emptyList())
    val linesFlow: StateFlow<List<String>> = _linesFlow.asStateFlow()

    fun append(line: String) {
        synchronized(lock) {
            if (buffer.size == maxLines) buffer.removeFirst()
            buffer.addLast(line)
            _linesFlow.value = buffer.toList()
        }
    }

    fun clear() {
        synchronized(lock) {
            buffer.clear()
            _linesFlow.value = emptyList()
        }
    }
}

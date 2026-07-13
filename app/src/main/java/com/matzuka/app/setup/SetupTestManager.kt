package com.matzuka.app.setup

import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class SetupTestState(val attempts: Int = 0, val successes: Int = 0, val waiting: Boolean = false) {
    val passed: Boolean get() = attempts >= 5 && successes >= 3
}

class SetupTestManager(private val scope: CoroutineScope) {
    private val pending = AtomicBoolean(false)
    private val mutable = MutableStateFlow(SetupTestState())
    val state: StateFlow<SetupTestState> = mutable.asStateFlow()
    private var timeout: Job? = null

    fun startAttempt(): Boolean {
        if (mutable.value.attempts >= 5 || !pending.compareAndSet(false, true)) return false
        mutable.value = mutable.value.copy(waiting = true)
        timeout?.cancel()
        timeout = scope.launch {
            delay(8_000L)
            if (pending.compareAndSet(true, false)) mutable.value = mutable.value.copy(attempts = mutable.value.attempts + 1, waiting = false)
        }
        return true
    }

    fun consumeDetection(): Boolean {
        if (!pending.compareAndSet(true, false)) return false
        timeout?.cancel()
        mutable.value = mutable.value.copy(attempts = mutable.value.attempts + 1, successes = mutable.value.successes + 1, waiting = false)
        return true
    }

    fun reset() { pending.set(false); timeout?.cancel(); mutable.value = SetupTestState() }
}

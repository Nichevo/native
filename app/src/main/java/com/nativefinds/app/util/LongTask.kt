package com.nativefinds.app.util

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * A job that takes a while (downloading a pack, backing up) and must survive leaving the screen that
 * started it. Only one run at a time; any screen can watch [state].
 */
class LongTask(private val scope: CoroutineScope) {
    data class State(
        val running: Boolean = false,
        val progress: Float? = null,
        /** What it's doing now, or how the last run ended. */
        val message: String? = null,
        val failed: Boolean = false,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    fun progress(done: Int, total: Int) = _state.update { it.copy(progress = if (total > 0) done.toFloat() / total else 0f) }
    fun say(message: String) = _state.update { it.copy(message = message) }

    /** Runs [block], which returns the message to finish with. Ignored if a run is already going. */
    fun start(message: String, failure: String, block: suspend LongTask.() -> String) {
        while (true) {
            val cur = _state.value
            if (cur.running) return
            if (_state.compareAndSet(cur, State(running = true, message = message))) break
        }
        scope.launch {
            _state.value = try {
                State(message = block())
            } catch (e: Throwable) {
                State(message = "$failure: ${e.message ?: e.javaClass.simpleName}", failed = true)
            }
        }
    }
}

package com.rrajath.grove.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.rrajath.grove.ui.components.clock.ClockTickers
import kotlinx.coroutines.delay
import java.time.LocalDateTime

/**
 * The current time, updated on each minute boundary while the screen is at least
 * STARTED; it stops in the background and when the caller leaves composition.
 * Read it only in a small leaf so only that leaf recomposes each minute.
 */
@Composable
fun rememberMinuteTicker(): State<LocalDateTime> {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    return produceState(LocalDateTime.now(), lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            ClockTickers.started()
            try {
                while (true) {
                    val t = LocalDateTime.now()
                    value = t
                    delay(60_000L - (t.second * 1_000L + t.nano / 1_000_000))
                }
            } finally {
                ClockTickers.stopped()
            }
        }
    }
}

package com.rrajath.grove.ui.clock

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.rrajath.grove.ui.components.ClockResolveDialog
import com.rrajath.grove.ui.components.ClockSwitchDialog
import java.time.LocalDateTime

/** Shows whichever confirmation [actions] waits on: the switch dialog or the resolve dialog. One per screen. */
@Composable
fun ClockDialogsHost(actions: ClockActions) {
    val dialog by actions.dialog.collectAsStateWithLifecycle()
    when (val d = dialog) {
        is ClockDialog.Switch -> ClockSwitchDialog(
            current = d.current,
            targetTitle = d.targetTitle,
            onConfirm = actions::confirmSwitch,
            onDismiss = actions::dismiss,
        )
        is ClockDialog.Resolve -> {
            val now = remember(d) { LocalDateTime.now().withSecond(0).withNano(0) }
            ClockResolveDialog(clocks = d.clocks, now = now, onResolve = actions::resolve, onDismiss = actions::dismiss)
        }
        null -> Unit
    }
}

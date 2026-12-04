package com.rrajath.grove.clock

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.rrajath.grove.GroveApplication
import kotlinx.coroutines.launch

/**
 * Re-posts the clock notification (and redraws the clock widget) after a
 * reboot when the index still shows an open clock. The app start that this
 * broadcast causes also starts [ClockSurfaces.follow], but the process may be
 * gone before that first emission lands, so this draws once inside its own
 * [goAsync] window instead of relying on it.
 */
class ClockBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val app = context.applicationContext as GroveApplication
        val pending = goAsync()
        app.appScope.launch {
            try {
                app.clockSurfaces.refresh()
            } finally {
                pending.finish()
            }
        }
    }
}

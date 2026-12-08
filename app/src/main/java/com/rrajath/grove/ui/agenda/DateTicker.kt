package com.rrajath.grove.ui.agenda

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect

/**
 * Calls [onTick] whenever "today" or the clock format may have moved while
 * the screen is up: midnight ([Intent.ACTION_DATE_CHANGED]), a manual time or
 * 12/24-hour change ([Intent.ACTION_TIME_CHANGED]), a timezone change, and
 * every resume (broadcasts are not delivered while the app sits stopped).
 */
@Composable
internal fun DateTicker(onTick: () -> Unit) {
    val context = LocalContext.current
    val tick by rememberUpdatedState(onTick)
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { tick() }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = tick()
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        // System broadcasts only; nothing outside the OS needs to reach this receiver.
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose { context.unregisterReceiver(receiver) }
    }
}

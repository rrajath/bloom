package com.rrajath.grove.capture

import android.os.Bundle
import androidx.activity.ComponentActivity
import com.rrajath.grove.GroveApplication
import kotlinx.coroutines.launch

/**
 * Share-sheet target for ACTION_SEND (PRD §10). Sharing into Grove used to always
 * bring [com.rrajath.grove.MainActivity] to the foreground, because it was the
 * declared ACTION_SEND target and had to be created (and its Compose content set)
 * to run the save — this activity is the target instead, declared in the manifest
 * with `Theme.NoDisplay` and never calling `setContent`, so no window is ever
 * actually shown. [ShareIntake.consumeShare] runs on [GroveApplication.appScope]
 * rather than any activity-scoped scope (same reasoning as
 * [com.rrajath.grove.ui.reminders.RescheduleActivity]'s write), so finishing here
 * immediately can't cancel a page-title fetch or file write still in flight.
 *
 * The parsed payload is also stored on the intent as [SharedPayload.EXTRA], so
 * a `SavedStateHandle` created for this activity starts with it and the share
 * survives process death rather than living in application memory.
 */
class ShareReceiverActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as GroveApplication
        val payload = SharedPayload.fromSendIntent(intent)
        if (payload != null) {
            intent.putExtra(SharedPayload.EXTRA, payload.toBundle())
            app.appScope.launch { ShareIntake.consumeShare(app, payload) }
        }
        finish()
    }
}

package com.rrajath.grove.testing.support

import androidx.work.Configuration
import com.rrajath.grove.GroveApplication

/**
 * The application Robolectric boots (see robolectric.properties). On a device the
 * androidx.startup provider initializes WorkManager; Robolectric never runs it, so
 * [GroveApplication]'s own startup threw on a background coroutine and failed whichever
 * `runTest` came next. Providing a configuration lets WorkManager initialize on demand.
 */
class GroveTestApplication : GroveApplication(), Configuration.Provider {
    override val workManagerConfiguration: Configuration = Configuration.Builder().build()
}

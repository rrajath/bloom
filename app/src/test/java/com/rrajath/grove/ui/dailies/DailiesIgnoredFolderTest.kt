package com.rrajath.grove.ui.dailies

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.dailies.DailiesConfig
import com.rrajath.grove.dailies.DailyNoteLookup
import com.rrajath.grove.testing.support.MainDispatcherRule
import com.rrajath.grove.vault.FakeDocumentsProvider
import com.rrajath.grove.vault.IgnorePatterns
import com.rrajath.grove.vault.SafFileStore
import com.rrajath.grove.vault.Vault
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A dailies folder hidden by the ignore list still opens today's note: Dailies reads the
 * day file by path, not from the index, so the first state the screen shows must be the
 * existing note, not an empty day (which would then overwrite it on the first edit).
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class DailiesIgnoredFolderTest {

    @get:Rule
    val main = MainDispatcherRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private val day = LocalDate.of(2026, 12, 19)

    @Test
    fun `today's note in an ignored dailies folder is the first state the screen shows`() = runTest(main.dispatcher) {
        File(tmp.root, "daily").mkdirs()
        File(tmp.root, "daily/2026-12-19.org").writeText("* Standup\n")
        File(tmp.root, "notes.org").writeText("* Notes\n")
        FakeDocumentsProvider.install(tmp.root, FakeDocumentsProvider.OPAQUE_AUTHORITY)
        val saf = SafFileStore(
            ApplicationProvider.getApplicationContext(),
            FakeDocumentsProvider.treeUri(FakeDocumentsProvider.OPAQUE_AUTHORITY),
            IgnorePatterns("daily"),
        )
        saf.list() // a sync already ran, so the store's caches are authoritative
        val vault = MutableStateFlow<Vault?>(Vault(saf, parseDispatcher = main.dispatcher))
        val config = flowOf(DailiesConfig.of("daily", emptyList()))
        val lookup = DailyNoteLookup(vault, config, CoroutineScope(main.dispatcher), main.dispatcher)
        // The app prewarms today's lookup at launch; resolve is what that runs.
        assertNotNull(lookup.resolve(day))
        val vm = DailiesViewModel(vault, config, main.appDispatchers, lookup)

        val first = vm.select(day)

        assertNotNull("no synchronous first state", first)
        assertEquals("daily/2026-12-19.org", first!!.fileName)
        assertTrue("first state is an empty day", first.exists)
        assertEquals("* Standup\n", vm.cachedDocument("daily/2026-12-19.org")?.text)
        assertEquals(listOf("notes.org"), saf.list().map { it.name })
    }
}

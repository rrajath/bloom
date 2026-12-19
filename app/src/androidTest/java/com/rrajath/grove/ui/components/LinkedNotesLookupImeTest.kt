package com.rrajath.grove.ui.components

import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import com.rrajath.grove.AppDispatchers
import com.rrajath.grove.attach.AttachConfig
import com.rrajath.grove.linkednotes.DataStoreLinkedNotesLookupStore
import com.rrajath.grove.linkednotes.LinkedNotesScope
import com.rrajath.grove.linkednotes.LinkedNotesState
import com.rrajath.grove.settings.DockAction
import com.rrajath.grove.ui.screens.NotebooksScreen
import com.rrajath.grove.ui.support.ScreenTestEnv
import com.rrajath.grove.ui.support.setGroveContent
import com.rrajath.grove.ui.vault.LinkedNotesLookupViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.file.Files

/**
 * Task 5.2, device-only: opening Linked Notes Lookup from the Notebooks dock
 * leaves the cursor in the search field with the real keyboard up (design D7).
 * Robolectric has no IME, so this can only be seen here.
 */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 29) // WindowInspector
class LinkedNotesLookupImeTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private lateinit var env: ScreenTestEnv
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val dir: File = Files.createTempDirectory("lookup-ime").toFile()

    @Before
    fun setUp() {
        env = ScreenTestEnv()
    }

    @After
    fun tearDown() {
        env.close()
        scope.cancel()
        dir.deleteRecursively()
    }

    /** True when any window of this process (the sheet is its own dialog window) has the IME showing. */
    private fun imeShown(): Boolean = WindowInspector.getGlobalWindowViews().any { view ->
        ViewCompat.getRootWindowInsets(view)?.isVisible(WindowInsetsCompat.Type.ime()) == true
    }

    @Test
    fun openingFromTheDockFocusesTheFieldAndShowsTheKeyboard() {
        val lookupStore = DataStoreLinkedNotesLookupStore(
            PreferenceDataStoreFactory.create(scope = scope) { File(dir, "lookup.preferences_pb") },
        )
        val lookupVm = LinkedNotesLookupViewModel(
            env.vaultFlow, env.database, env.fakeSettings,
            MutableStateFlow(LinkedNotesScope(LinkedNotesState.Active(""), AttachConfig.Default)),
            lookupStore, AppDispatchers(),
        )
        composeRule.setGroveContent {
            NotebooksScreen(
                onOpenDrawer = {},
                onOpenSearch = {},
                onOpenCapture = {},
                onOpenNotebook = {},
                onOpenConflict = {},
                dock = DockAction.LINKED_NOTES_LOOKUP to DockAction.NEW_NOTEBOOK,
                lookupSheet = { onOpen, onDismiss -> LinkedNotesLookupSheet(onOpen, onDismiss, viewModel = lookupVm) },
                viewModel = env.notebooksViewModel(),
            )
        }
        composeRule.waitUntil(timeoutMillis = 10_000) {
            composeRule.onAllNodesWithTag("dock_linked_notes_lookup").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("dock_linked_notes_lookup").performClick()

        // No further tap: focus and the keyboard come from opening the sheet alone.
        composeRule.waitUntil(timeoutMillis = 10_000) { imeShown() }
        composeRule.onNode(hasSetTextAction()).assertIsFocused()
        composeRule.onNodeWithTag("linked_notes_lookup_sheet").assertExists()
    }
}

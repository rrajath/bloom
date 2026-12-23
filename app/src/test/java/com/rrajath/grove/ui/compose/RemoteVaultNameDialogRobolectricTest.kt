package com.rrajath.grove.ui.compose

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.ui.screens.NotebooksScreen
import com.rrajath.grove.ui.support.RobolectricScreenTestEnv
import com.rrajath.grove.ui.support.setGroveContent
import com.rrajath.grove.vault.RemoteVaultStore
import com.rrajath.grove.vault.Vault
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** New notebook in a vault on a server. No size qualifier: see [SettingsAttachFolderDialogRobolectricTest]. */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestGroveApplication::class)
class RemoteVaultNameDialogRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val env = RobolectricScreenTestEnv()

    @After
    fun tearDown() = env.close()

    @Test
    fun aForbiddenCharacterIsRefusedWhileItIsTyped() {
        env.vaultFlow.value = Vault(RemoteVaultStore("v", env.store, onChange = {}))
        val vm = env.notebooksViewModel()
        composeRule.setGroveContent {
            NotebooksScreen(
                onOpenDrawer = {}, onOpenSearch = {}, onOpenCapture = {}, onOpenNotebook = {}, onOpenConflict = {},
                viewModel = vm,
            )
        }
        composeRule.waitUntil(timeoutMillis = 5_000) {
            composeRule.onAllNodesWithTag("notebook_row").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithContentDescription("New notebook").performClick()

        composeRule.onNodeWithTag("name_dialog_field").performTextReplacement("meeting: notes")
        composeRule.onNodeWithText("Remote sync does not allow \\ : * ? \" < > | in names.").assertExists()
        composeRule.onNodeWithText("Create").assertIsNotEnabled()

        composeRule.onNodeWithTag("name_dialog_field").performTextReplacement("meeting notes")
        composeRule.onNodeWithText("Create").assertIsEnabled()
    }
}

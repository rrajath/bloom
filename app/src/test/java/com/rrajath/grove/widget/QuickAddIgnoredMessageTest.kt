package com.rrajath.grove.widget

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.R
import com.rrajath.grove.ui.util.resolve
import com.rrajath.grove.vault.IgnorePatterns
import com.rrajath.grove.vault.JvmFileStore
import com.rrajath.grove.vault.Vault
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The widget quick-add toast says when its target file is hidden by the ignore rules. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class QuickAddIgnoredMessageTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val app get() = context.getString(R.string.app_name)

    private fun vault(rules: String) = Vault(JvmFileStore(tmp.root, IgnorePatterns(rules)))

    private val target = QuickAddTarget("tasks.org", listOf("Work"))

    @Test
    fun `a quick add into an ignored file adds the ignored sentence`() {
        assertEquals(
            "Added to tasks › Work. It's in your ignore list, so it won't show in $app.",
            quickAddMessage(vault("tasks.org"), target, headingFound = true).resolve(context),
        )
    }

    @Test
    fun `a quick add into a listed file keeps today's toast`() {
        assertEquals("Added to tasks › Work", quickAddMessage(vault("archive/"), target, headingFound = true).resolve(context))
    }

    @Test
    fun `a missing heading in an ignored file keeps both messages`() {
        assertEquals(
            "Heading \"Work\" not found. Added to the bottom of tasks. It's in your ignore list, so it won't show in $app.",
            quickAddMessage(vault("*"), target, headingFound = false).resolve(context),
        )
    }
}

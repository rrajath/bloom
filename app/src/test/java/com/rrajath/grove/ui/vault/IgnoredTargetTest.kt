package com.rrajath.grove.ui.vault

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.R
import com.rrajath.grove.ui.util.UiText
import com.rrajath.grove.ui.util.resolve
import com.rrajath.grove.vault.IgnorePatterns
import com.rrajath.grove.vault.JvmFileStore
import com.rrajath.grove.vault.Vault
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The shared wording for saves into files the ignore rules hide. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class IgnoredTargetTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private fun vault(rules: String) = Vault(JvmFileStore(tmp.root, IgnorePatterns(rules)))

    private val app: String get() = context.getString(R.string.app_name)

    private val normal = UiText.res(R.string.share_saved_to, "inbox")

    @Test
    fun `a save into a listed file keeps today's confirmation`() {
        val message = IgnoredTarget.savedMessage(vault("archive/"), "inbox.org", normal)
        assertEquals("Saved to inbox", message.resolve(context))
    }

    @Test
    fun `a save into an ignored file adds the ignored sentence after today's text`() {
        val message = IgnoredTarget.savedMessage(vault("inbox.org"), "inbox.org", normal)
        assertEquals(
            "Saved to inbox. It's in your ignore list, so it won't show in $app.",
            message.resolve(context),
        )
    }

    @Test
    fun `a file inside an ignored folder counts as ignored`() {
        val vault = vault("journal/")
        val message = IgnoredTarget.savedMessage(vault, "journal/2026-12-19.org", normal)
        assertEquals("Saved to inbox. It's in your ignore list, so it won't show in $app.", message.resolve(context))
        assertEquals(
            "This file is in your ignore list. Saves still go to it, but it won't show in $app.",
            IgnoredTarget.hint(vault, "journal/2026-12-19.org")?.resolve(context),
        )
    }

    @Test
    fun `a whitelist ignores everything it doesn't re-include`() {
        val vault = vault("*\n!todos.org")
        assertNull(IgnoredTarget.hint(vault, "todos.org"))
        assertEquals(
            "This file is in your ignore list. Saves still go to it, but it won't show in $app.",
            IgnoredTarget.hint(vault, "inbox.org")?.resolve(context),
        )
    }

    @Test
    fun `a folder hint uses the folder wording, and a listed folder has none`() {
        val vault = vault("dailies/")
        assertEquals(
            "This folder is in your ignore list. Saves still go to it, but its notes won't show in $app.",
            IgnoredTarget.hint(vault, "dailies", isDir = true)?.resolve(context),
        )
        assertNull(IgnoredTarget.hint(vault, "notes", isDir = true))
    }

    @Test
    fun `no vault or a blank path is never ignored`() {
        assertEquals(normal, IgnoredTarget.savedMessage(null, "inbox.org", normal))
        assertNull(IgnoredTarget.hint(vault("*"), "  "))
    }

    @Test
    fun `leading and trailing slashes in a typed target don't change the answer`() {
        assertEquals(true, IgnoredTarget.isIgnored(vault("/inbox.org"), "/inbox.org "))
    }
}

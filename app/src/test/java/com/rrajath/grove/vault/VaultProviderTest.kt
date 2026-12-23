package com.rrajath.grove.vault

import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.testing.localVaults
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class VaultProviderTest {
    private val local = "content://com.android.externalstorage.documents/tree/primary%3ASync%2Forg"
    private val seafile = "content://com.seafile.seadroid2.documents/tree/abc%3A%2Fbloom"
    private val nextcloud = "content://org.nextcloud.documents/tree/1%2Fnotes"

    @Test
    fun `authority is parsed from tree uris`() {
        assertEquals(VaultProvider.LOCAL_STORAGE_AUTHORITY, VaultProvider.authorityOf(local))
        assertEquals("com.seafile.seadroid2.documents", VaultProvider.authorityOf(seafile))
        assertNull(VaultProvider.authorityOf("file:///sdcard/org"))
        assertNull(VaultProvider.authorityOf("content://"))
    }

    @Test
    fun `only the device's own storage counts as local`() {
        assertFalse(VaultProvider.isNonLocal(local))
        assertFalse(VaultProvider.isNonLocal(null))
        assertTrue(VaultProvider.isNonLocal(seafile))
        assertTrue(VaultProvider.isNonLocal(nextcloud))
    }

    @Test
    fun `dialog shows once per non-local folder after onboarding`() {
        val base = GroveSettings(onboardingDone = true, vaults = localVaults(seafile))
        assertTrue(VaultProvider.shouldShowWarningDialog(base))
        assertFalse(VaultProvider.shouldShowWarningDialog(base.copy(onboardingDone = false)))
        assertFalse(VaultProvider.shouldShowWarningDialog(base.copy(providerWarningAckedUri = seafile)))
        // Answered for one cloud folder, then a different one is picked: warn again.
        assertTrue(VaultProvider.shouldShowWarningDialog(base.copy(vaults = localVaults(nextcloud), providerWarningAckedUri = seafile)))
        assertFalse(VaultProvider.shouldShowWarningDialog(base.copy(vaults = localVaults(local))))
        assertFalse(VaultProvider.shouldShowWarningDialog(base.copy(vaults = emptyList())))
    }

    @Test
    fun `banner shows for a non-local folder until dismissed for it`() {
        val base = GroveSettings(vaults = localVaults(seafile))
        assertTrue(VaultProvider.shouldShowBanner(base))
        assertFalse(VaultProvider.shouldShowBanner(base.copy(providerBannerDismissedUri = seafile)))
        assertTrue(VaultProvider.shouldShowBanner(base.copy(vaults = localVaults(nextcloud), providerBannerDismissedUri = seafile)))
        assertFalse(VaultProvider.shouldShowBanner(base.copy(vaults = localVaults(local))))
    }

    @Test
    fun `a vault counts as configured whatever its backend`() {
        val remote = GroveSettings(vaults = listOf(VaultConfig("id", "cloud", VaultBackend.Remote("webdav"))))
        assertTrue(VaultProvider.isVaultConfigured(remote, testRoot = null))
        assertTrue(VaultProvider.isVaultConfigured(GroveSettings(vaults = localVaults(local)), testRoot = null))
        assertFalse(VaultProvider.isVaultConfigured(GroveSettings(), testRoot = null))
        assertTrue(VaultProvider.isVaultConfigured(GroveSettings(), testRoot = File("vault")))

        // Folder warnings are about SAF providers, so a remote vault never shows them.
        assertFalse(VaultProvider.shouldShowWarningDialog(remote.copy(onboardingDone = true)))
        assertFalse(VaultProvider.shouldShowBanner(remote))
    }
}

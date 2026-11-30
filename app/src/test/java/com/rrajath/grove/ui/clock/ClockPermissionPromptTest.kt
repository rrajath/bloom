package com.rrajath.grove.ui.clock

import com.rrajath.grove.settings.GroveSettings
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClockPermissionPromptTest {

    private val fresh = GroveSettings(clockNotification = true, clockNotificationPermissionAsked = false)

    private fun ask(
        running: Boolean = true,
        settings: GroveSettings = fresh,
        sdk: Int = 33,
        granted: Boolean = false,
    ) = shouldAskClockNotificationPermission(running, settings, sdk, granted)

    @Test
    fun `asks on the first running clock without access`() = assertTrue(ask())

    @Test
    fun `never asks twice`() = assertFalse(ask(settings = fresh.copy(clockNotificationPermissionAsked = true)))

    @Test
    fun `does not ask with no clock running`() = assertFalse(ask(running = false))

    @Test
    fun `does not ask with the clock notification off`() = assertFalse(ask(settings = fresh.copy(clockNotification = false)))

    @Test
    fun `does not ask when access is already granted`() = assertFalse(ask(granted = true))

    @Test
    fun `does not ask below Android 13, where there is no runtime prompt`() = assertFalse(ask(sdk = 32))

    private val spent = fresh.copy(clockNotificationPermissionAsked = true)

    private fun hint(
        running: Boolean = true,
        settings: com.rrajath.grove.settings.GroveSettings = spent,
        enabled: Boolean = false,
        askedNow: Boolean = false,
    ) = shouldHintClockNotificationsOff(running, settings, enabled, askedNow)

    @Test
    fun `hints once notifications stay blocked after the prompt was used`() = assertTrue(hint())

    @Test
    fun `no hint before the prompt was used`() = assertFalse(hint(settings = fresh))

    @Test
    fun `no hint right after asking in this session`() = assertFalse(hint(askedNow = true))

    @Test
    fun `no hint twice`() = assertFalse(hint(settings = spent.copy(clockNotificationsOffHintShown = true)))

    @Test
    fun `no hint when notifications work or are switched off in Bloom`() {
        assertFalse(hint(enabled = true))
        assertFalse(hint(settings = spent.copy(clockNotification = false)))
        assertFalse(hint(running = false))
    }
}

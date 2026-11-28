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
}

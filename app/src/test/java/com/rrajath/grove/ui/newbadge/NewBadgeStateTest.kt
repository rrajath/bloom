package com.rrajath.grove.ui.newbadge

import com.rrajath.grove.settings.GroveSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NewBadgeStateTest {

    private val feature = NewFeature(
        id = "f1",
        since = 10300,
        anchors = setOf("a.drawer", "a.row", "a.dest"),
        destination = "a.dest",
    )

    private fun settings(baseline: Int?, seen: Set<String> = emptySet()) =
        GroveSettings(newBadgeBaseline = baseline, seenNewFeatures = seen)

    @Test
    fun `no baseline recorded yet shows nothing`() {
        val state = NewBadgeState.from(settings(baseline = null), listOf(feature))
        assertFalse(state.isNew("a.drawer"))
    }

    @Test
    fun `fresh install seeded at the current build shows nothing`() {
        // Onboarding stamps the baseline with the current build, so a feature that
        // shipped in that same build is not "new" to this install.
        val state = NewBadgeState.from(settings(baseline = 10300), listOf(feature))
        assertFalse(state.isNew("a.drawer"))
        assertFalse(state.isNew("a.dest"))
    }

    @Test
    fun `update from an older build badges every anchor`() {
        val state = NewBadgeState.from(settings(baseline = 10200), listOf(feature))
        assertTrue(state.isNew("a.drawer"))
        assertTrue(state.isNew("a.row"))
        assertTrue(state.isNew("a.dest"))
        assertFalse(state.isNew("a.unrelated"))
    }

    @Test
    fun `a seen feature no longer badges`() {
        val state = NewBadgeState.from(settings(baseline = 10200, seen = setOf("f1")), listOf(feature))
        assertFalse(state.isNew("a.drawer"))
    }

    @Test
    fun `only the destination anchor retires the feature`() {
        val state = NewBadgeState.from(settings(baseline = 10200), listOf(feature))
        assertEquals(listOf("f1"), state.featuresReachedAt("a.dest"))
        assertTrue(state.featuresReachedAt("a.drawer").isEmpty())
    }

    @Test
    fun `reset drops the baseline to zero and re-arms the feature`() {
        val state = NewBadgeState.from(settings(baseline = 0), listOf(feature))
        assertTrue(state.isNew("a.dest"))
    }

    @Test
    fun `the Calendar tab dot shows on an update and clears once the tab is visited`() {
        // An install updating from 1.18.0 sees the dot on the menu, the drawer's
        // Agenda row and the Calendar segment.
        val before = NewBadgeState.from(settings(baseline = 11800))
        assertTrue(before.isNew(NewAnchors.TOPBAR_MENU))
        assertTrue(before.isNew(NewAnchors.DRAWER_AGENDA))
        assertTrue(before.isNew(NewAnchors.AGENDA_TAB_CALENDAR))

        // Leaving the Calendar tab body reports what it reached; storing that retires every dot.
        val reached = before.featuresReachedAt(NewAnchors.AGENDA_TAB_CALENDAR)
        assertEquals(listOf("agenda-calendar-tab"), reached)
        val after = NewBadgeState.from(settings(baseline = 11800, seen = reached.toSet()))
        assertFalse(after.isNew(NewAnchors.DRAWER_AGENDA))
        assertFalse(after.isNew(NewAnchors.AGENDA_TAB_CALENDAR))
    }

    @Test
    fun `the Linked Notes dot shows on the Settings hub row on an update and clears once the page is left`() {
        val before = NewBadgeState.from(settings(baseline = 11900))
        assertTrue(before.isNew(NewAnchors.DRAWER_SETTINGS))
        assertTrue(before.isNew(NewAnchors.SETTINGS_LINKED_NOTES))

        // What MarkNewFeatureSeen on the Linked Notes page reports when the user leaves it.
        val reached = before.featuresReachedAt(NewAnchors.SETTINGS_LINKED_NOTES_PAGE)
        assertTrue("linked-notes" in reached)
        val after = NewBadgeState.from(settings(baseline = 11900, seen = reached.toSet()))
        assertFalse(after.isNew(NewAnchors.SETTINGS_LINKED_NOTES))
    }

    @Test
    fun `an update to remote vaults badges the Sync row until the WebDAV choice is seen`() {
        val before = NewBadgeState.from(settings(baseline = 12000))
        assertTrue(before.isNew(NewAnchors.SETTINGS_SYNC))

        val reached = before.featuresReachedAt(NewAnchors.SETTINGS_SYNC_WEBDAV)
        val after = NewBadgeState.from(settings(baseline = 12000, seen = reached.toSet()))
        assertFalse(after.isNew(NewAnchors.SETTINGS_SYNC))
    }

    @Test
    fun `the shipped registry stays internally consistent`() {
        NEW_FEATURES.forEach { f ->
            assertTrue(
                "${f.id}: destination must be one of its anchors",
                f.destination in f.anchors,
            )
        }
    }
}

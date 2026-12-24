package com.rrajath.grove.macrobenchmark

import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.rrajath.grove.macrobenchmark.BenchmarkVault.awaitNotebooks
import com.rrajath.grove.macrobenchmark.BenchmarkVault.awaitObject
import com.rrajath.grove.macrobenchmark.BenchmarkVault.awaitSelector
import com.rrajath.grove.macrobenchmark.BenchmarkVault.backTo
import com.rrajath.grove.macrobenchmark.BenchmarkVault.withSeededVault
import java.time.LocalDate
import java.util.regex.Pattern
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Generates the baseline profile that ships in the APK, recording every
 * class/method each journey touches so ART can AOT-compile them ahead of first
 * run.
 *
 * Run: `./gradlew :app:generateBaselineProfile` (needs a connected API 33+
 * device or emulator). Output lands in `app/src/release/generated/baselineProfiles/`:
 * commit it, and regenerate before each release (`scripts/release.sh` refuses to tag without it).
 * All five tests' rules are merged into one profile.
 *
 * The clock journeys use the clocked synthetic vault (`grove_test_clock`), as
 * `ClockScrollBenchmark` does. The Roam journeys turn Linked Notes on
 * (`grove_test_roam`) over the bundled fixtures, whose `links-*.org` files are
 * org-roam nodes.
 */
@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {

    @get:Rule
    val rule = BaselineProfileRule()

    /**
     * Cold start into Notebooks, scroll, open a note's outline, back. The only
     * journey in the startup profile, which also drives the dex layout, so it
     * stays limited to what launch actually needs.
     */
    @Test
    fun startup() = rule.collect(
        packageName = BenchmarkVault.TARGET_PACKAGE,
        includeInStartupProfile = true,
    ) {
        pressHome()
        startActivityAndWait { it.withSeededVault() }
        device.awaitNotebooks()

        device.findObject(By.res(BenchmarkVault.NOTEBOOKS_LIST)).fling(Direction.DOWN)
        device.waitForIdle()

        device.findObject(By.res(BenchmarkVault.NOTEBOOK_ROW)).click()
        device.awaitObject(BenchmarkVault.OUTLINE_LIST, "Outline list")
        device.findObject(By.res(BenchmarkVault.OUTLINE_LIST)).fling(Direction.DOWN)
        device.waitForIdle()

        device.pressBack()
        device.awaitNotebooks()
    }

    /**
     * The everyday screens past launch: Outline bulk select and its structure
     * commands, the whole-file view, Read mode, Search, and Agenda with its
     * Calendar tab (Month paging, a day sheet, the Week time grid).
     */
    @Test
    fun journeys() = rule.collect(
        packageName = BenchmarkVault.TARGET_PACKAGE,
        includeInStartupProfile = false,
    ) {
        pressHome()
        startActivityAndWait { it.withSeededVault() }
        device.awaitNotebooks()

        outlineJourney()
        searchJourney()
        agendaJourney(calendar = true)
    }

    /**
     * The clock surfaces with one clock running (the clocked synthetic vault, card
     * placement at its default of Both): the Notebooks banner and row pill, the
     * Outline's running row, Read mode's clock chip, then the drawer's clock card
     * on the way to Agenda's clocked rows. These now draw on everyday screens
     * whenever a clock runs, so their code belongs in the profile.
     */
    @Test
    fun clockJourneys() = rule.collect(
        packageName = BenchmarkVault.TARGET_PACKAGE,
        includeInStartupProfile = false,
    ) {
        pressHome()
        startActivityAndWait { it.withSeededVault(CLOCK_VAULT_SIZE, clock = true) }
        device.awaitNotebooks()
        // The banner's own tag sits on a plain Column, which UiAutomator can't see;
        // its title is the clocked heading's.
        device.awaitSelector(By.text(CLOCKED_HEADING), "Notebooks clock banner")

        device.awaitSelector(By.desc(BIG_OUTLINE_ROW), "Big Outline notebook").click()
        device.awaitObject(BenchmarkVault.OUTLINE_LIST, "Outline list")
        device.awaitSelector(By.text(CLOCKED_HEADING), "Clocked heading").click()
        device.awaitObject(BenchmarkVault.READ_NOTE_SCROLL, "Read note")
        device.awaitObject(READ_CLOCK_CHIP, "Read clock chip")
        device.findObject(By.res(BenchmarkVault.READ_NOTE_SCROLL)).fling(Direction.DOWN)
        device.waitForIdle()
        device.backTo(BenchmarkVault.READ_NOTE_SCROLL, BenchmarkVault.OUTLINE_LIST, "Outline list")
        device.pressBack()
        device.awaitNotebooks()

        agendaJourney(awaitInDrawer = DRAWER_CLOCK_CARD)
    }

    /**
     * Surfaces entered from outside the app or behind a gesture (PERFORMANCE_AUDIT_2026-12-08 #2):
     * the share sheet, which a share from another app often opens in a cold process,
     * the capture editor it opens for a template that needs input, and Planning Dates
     * from an Outline row's Schedule swipe action.
     */
    @Test
    fun captureJourneys() = rule.collect(
        packageName = BenchmarkVault.TARGET_PACKAGE,
        includeInStartupProfile = false,
    ) {
        pressHome()
        // The share templates give the sheet a template that opens the editor for a link.
        startActivityAndWait { it.withSeededVault(shareTemplates = true) }
        device.awaitNotebooks()
        planningDatesJourney()

        shareJourney()
    }

    /**
     * Settings > Sync and the WebDAV setup form (benchmark builds have remote vaults on). The
     * screens for moving and leaving need a server to answer, so they have no journey.
     */
    @Test
    fun remoteVaultSetup() = rule.collect(
        packageName = BenchmarkVault.TARGET_PACKAGE,
        includeInStartupProfile = false,
    ) {
        pressHome()
        startActivityAndWait { it.withSeededVault() }
        device.awaitNotebooks()

        device.awaitSelector(By.text("☰"), "Drawer button").click()
        awaitSettled(By.text("Settings"), "Settings drawer item").click()
        awaitSettled(By.text("Sync"), "Sync settings row").click()
        awaitSettled(By.text("WebDAV"), "WebDAV storage choice").click()
        device.awaitObject(WEBDAV_ADDRESS, "WebDAV address field")
        // Not an address the client can use, so nothing leaves the device.
        device.findObject(By.res(WEBDAV_ADDRESS)).text = "ftp://benchmark"
        device.findObject(By.res(WEBDAV_USERNAME)).text = "benchmark"
        device.findObject(By.res(WEBDAV_PASSWORD)).text = "benchmark"
        device.waitForIdle()
        device.findObject(By.res(WEBDAV_TEST))?.click()
        device.waitForIdle()
        backToNotebooks()
    }

    /**
     * Linked Notes surfaces (PERFORMANCE_AUDIT_2026-12-20 #2): the Lookup sheet from the
     * Notebooks dock (sections, a typed filter, opening a node with its Backlinks bar), and
     * Dailies with the date picker's month pager.
     */
    @Test
    fun roamJourneys() = rule.collect(
        packageName = BenchmarkVault.TARGET_PACKAGE,
        includeInStartupProfile = false,
    ) {
        pressHome()
        startActivityAndWait { it.withSeededVault(roam = true) }
        device.awaitNotebooks()

        lookupJourney()
        dailiesJourney()
    }

    /** Lookup from the dock's start slot, type a node's title, open it, back out. */
    private fun MacrobenchmarkScope.lookupJourney() {
        device.awaitObject(DOCK_LOOKUP, "Lookup dock button")
        device.findObject(By.res(DOCK_LOOKUP)).click()
        device.awaitObject(LOOKUP_LIST, "Lookup list")
        // The sheet focuses its field on open, so keys go straight in.
        "hub".forEach { ch ->
            device.executeShellCommand("input text $ch")
            device.waitForIdle()
        }
        device.awaitSelector(By.text(LOOKUP_NODE_TITLE), "Lookup row for $LOOKUP_NODE_TITLE").click()
        check(device.wait(Until.hasObject(By.res(NODE_SCREEN)), BenchmarkVault.LAUNCH_TIMEOUT_MS)) {
            "Opening $LOOKUP_NODE_TITLE from Lookup showed no outline or Read screen"
        }
        device.waitForIdle()
        backToNotebooks()
    }

    /** Dailies from the dock's end slot, long-press Today for the picker, page a month, back out. */
    private fun MacrobenchmarkScope.dailiesJourney() {
        device.awaitObject(DOCK_DAILIES, "Dailies dock button")
        device.findObject(By.res(DOCK_DAILIES)).click()
        // A press that lands while the screen is still coming in can be dropped: retry.
        for (attempt in 1..MAX_PICKER_ATTEMPTS) {
            device.waitForIdle()
            awaitSettled(By.res(DAILIES_TODAY), "Dailies Today button").click(LONG_PRESS_MS)
            if (device.wait(Until.hasObject(By.res(DAILIES_PAGER)), PICKER_OPEN_MS)) break
        }
        device.awaitObject(DAILIES_PAGER, "Dailies month pager")
        device.findObject(By.res(DAILIES_PAGER)).swipe(Direction.LEFT, 0.8f)
        device.waitForIdle()
        device.findObject(By.res(DAILIES_PREV_MONTH))?.click()
        device.waitForIdle()
        backToNotebooks()
    }

    /** Back until Notebooks shows (a sheet, the keyboard and a screen can each take one). */
    private fun MacrobenchmarkScope.backToNotebooks() {
        repeat(MAX_BACKS) {
            if (device.hasObject(By.res(BenchmarkVault.NOTEBOOKS_LIST))) return
            device.pressBack()
            device.wait(Until.hasObject(By.res(BenchmarkVault.NOTEBOOKS_LIST)), BACK_WAIT_MS)
        }
        device.awaitNotebooks()
    }

    /** projects.org: swipe a heading's row open, Schedule, page the calendar a month, back out. */
    private fun MacrobenchmarkScope.planningDatesJourney() {
        device.awaitSelector(By.desc(PROJECTS_ROW), "projects notebook").click()
        device.awaitObject(BenchmarkVault.OUTLINE_LIST, "Outline list")
        // From the row's start edge across most of the screen: a swipe on the title
        // alone is too short to open the action panel.
        val title = device.awaitSelector(By.textContains("Backlog"), "Backlog heading").visibleBounds
        device.swipe(title.left, title.centerY(), device.displayWidth * 4 / 5, title.centerY(), SWIPE_STEPS)
        device.awaitSelector(By.text("Schedule"), "Schedule swipe action").click()
        // A full-screen dialog without testTagsAsResourceId, so found by its text.
        device.awaitSelector(By.text(PLANNING_APPLY), "Planning Dates")
        device.waitForIdle()
        device.findObject(By.text(PLANNING_MONTH_NEXT)).click()
        device.waitForIdle()
        // Nothing was picked, so Back closes it without a prompt.
        device.pressBack()
        check(device.wait(Until.gone(By.text(PLANNING_APPLY)), DRAWER_NAV_MS)) { "Planning Dates didn't close" }
        device.awaitObject(BenchmarkVault.OUTLINE_LIST, "Outline list")
        device.pressBack()
        device.awaitNotebooks()
    }

    /**
     * A shared link from outside the app: the sheet, the seeded editor template (its
     * `%?` opens the capture editor in place), then a second share, in a cold
     * process, left with Don't Save. The editor holds the shared text as unsaved
     * changes, so Back would save it and the close button asks first: the journey
     * kills the process instead, which writes nothing.
     */
    private fun MacrobenchmarkScope.shareJourney() {
        pressHome()
        // See ShareSheetStartupBenchmark: startActivityAndWait can't confirm this launch.
        device.executeShellCommand(BenchmarkVault.SHARE_AM_START)
        device.awaitSelector(By.res(SHARE_EDITOR_TEMPLATE), "Editor share template").click()
        device.awaitObject(CAPTURE_BODY_FIELD, "Capture editor")
        device.waitForIdle()
        killProcess()

        device.executeShellCommand(BenchmarkVault.SHARE_AM_START)
        device.awaitSelector(By.res(SHARE_DONT_SAVE), "Don't Save").click()
        leaveShare()
    }

    /** Back until no window of the app shows (the keyboard and the editor each take one). */
    private fun MacrobenchmarkScope.leaveShare() {
        repeat(MAX_BACKS_OUT_OF_SHARE) {
            if (device.wait(Until.gone(By.pkg(BenchmarkVault.TARGET_PACKAGE)), SHARE_GONE_MS)) return
            device.pressBack()
        }
        check(device.wait(Until.gone(By.pkg(BenchmarkVault.TARGET_PACKAGE)), DRAWER_NAV_MS)) { "Share sheet didn't close" }
    }

    /** projects.org: bulk-select a heading, move it up and back, whole-file view, Read mode. */
    private fun MacrobenchmarkScope.outlineJourney() {
        device.awaitSelector(By.desc(PROJECTS_ROW), "projects notebook").click()
        device.awaitObject(BenchmarkVault.OUTLINE_LIST, "Outline list")

        // Move up then down leaves projects.org as seeded for the next iteration.
        device.awaitSelector(By.textContains("Backlog"), "Backlog heading").click(LONG_PRESS_MS)
        device.awaitSelector(By.desc("Move up"), "Move up command").click()
        device.waitForIdle()
        device.findObject(By.desc("Move down")).click()
        device.waitForIdle()
        device.pressBack() // clears the selection
        device.waitForIdle()

        device.awaitSelector(By.text("⋮"), "Outline overflow menu").click()
        // The menu is a popup window, which doesn't carry testTagsAsResourceId.
        device.awaitSelector(By.text("View file"), "View file item").click()
        device.awaitObject(BenchmarkVault.READ_FILE_SCROLL, "Whole-file view")
        device.findObject(By.res(BenchmarkVault.READ_FILE_SCROLL)).fling(Direction.DOWN)
        device.waitForIdle()
        device.pressBack()
        device.awaitObject(BenchmarkVault.OUTLINE_LIST, "Outline list")

        device.awaitSelector(By.textContains("Backlog"), "Backlog heading").click()
        device.awaitObject(BenchmarkVault.READ_NOTE_SCROLL, "Read note")
        device.waitForIdle()
        device.pressBack()
        device.awaitObject(BenchmarkVault.OUTLINE_LIST, "Outline list")
        device.pressBack()
        device.awaitNotebooks()
    }

    /** Search from the Notebooks dock, open a result in Read mode, back out. */
    private fun MacrobenchmarkScope.searchJourney() {
        device.awaitSelector(By.desc("Search"), "Search dock button").click()
        device.awaitObject(BenchmarkVault.SEARCH_FIELD, "Search field")
        device.findObject(By.res(BenchmarkVault.SEARCH_FIELD)).text = "release"
        device.awaitObject(BenchmarkVault.SEARCH_RESULT_ROW, "Search result")
        device.findObject(By.res(BenchmarkVault.SEARCH_RESULT_ROW)).click()
        device.awaitObject(BenchmarkVault.READ_NOTE_SCROLL, "Read note")
        device.waitForIdle()
        device.backTo(BenchmarkVault.READ_NOTE_SCROLL, BenchmarkVault.SEARCH_RESULTS_LIST, "Search results")
        // Search spends Back in stages: hide the keyboard (the field refocuses on
        // return from Read), clear the query, then leave.
        repeat(MAX_BACKS_OUT_OF_SEARCH) {
            if (device.wait(Until.hasObject(By.res(BenchmarkVault.NOTEBOOKS_LIST)), 1_500)) return
            device.pressBack()
        }
        device.awaitNotebooks()
    }

    /**
     * Agenda from the drawer; [awaitInDrawer], when set, is a tag to see drawn in the
     * open drawer first. With [calendar], also visit the Calendar tab before leaving.
     */
    private fun MacrobenchmarkScope.agendaJourney(awaitInDrawer: String? = null, calendar: Boolean = false) {
        // The drawer item exists as soon as the open animation starts; a tap while it
        // is still sliding in doesn't navigate. Tap once its bounds settle, and retry.
        for (attempt in 1..MAX_DRAWER_ATTEMPTS) {
            if (!device.hasObject(By.text("Agenda"))) {
                device.awaitSelector(By.text("☰"), "Drawer button").click()
            }
            val agendaItem = awaitSettled(By.text("Agenda"), "Agenda drawer item")
            if (awaitInDrawer != null) device.awaitObject(awaitInDrawer, awaitInDrawer)
            agendaItem.click()
            if (device.wait(Until.hasObject(By.res(BenchmarkVault.AGENDA_LIST)), DRAWER_NAV_MS)) break
        }
        // waitForIdle can return mid drawer-close/nav transition; a Back sent
        // before Agenda is on screen lands on Notebooks and exits the app.
        device.awaitObject(BenchmarkVault.AGENDA_LIST, "Agenda list")
        device.waitForIdle()
        if (calendar) calendarJourney()
        device.pressBack()
        device.awaitNotebooks()
    }

    /** Calendar tab: Month, today's day sheet, one page forward, then the Week time grid. */
    private fun MacrobenchmarkScope.calendarJourney() {
        // A tap while the drawer is still closing can be dropped; retry until the toolbar shows.
        for (attempt in 1..MAX_DRAWER_ATTEMPTS) {
            device.awaitSelector(By.res(BenchmarkVault.AGENDA_TAB_CALENDAR), "Calendar tab").click()
            if (device.wait(Until.hasObject(By.res(BenchmarkVault.CALENDAR_VIEW_MONTH)), DRAWER_NAV_MS)) break
        }
        device.awaitSelector(By.res(BenchmarkVault.CALENDAR_VIEW_MONTH), "Month segment").click()
        device.waitForIdle()
        // Today's cell by its ISO-date tag: unique, unlike a pattern that can match a
        // neighbouring page the pager is composing or disposing. The instrumentation
        // runs on the device, so its date is the app's.
        awaitSettled(By.res("calendar_cell_${LocalDate.now()}"), "Today's calendar cell").click()
        device.awaitSelector(By.res(CALENDAR_DAY_SHEET), "Day sheet")
        device.waitForIdle()
        device.pressBack()
        device.wait(Until.gone(By.res(CALENDAR_DAY_SHEET)), DRAWER_NAV_MS)
        val pager = device.awaitSelector(By.res(BenchmarkVault.CALENDAR_PAGER), "Calendar pager")
        pager.setGestureMargin(device.displayWidth / 5)
        pager.swipe(Direction.LEFT, 0.8f)
        device.waitForIdle()
        device.awaitSelector(By.res(CALENDAR_VIEW_WEEK), "Week segment").click()
        device.awaitObject(CALENDAR_WEEK_GRID, "Week time grid")
        device.waitForIdle()
    }

    /** Wait for [selector], then until its on-screen bounds stop moving (an animation ended). */
    private fun MacrobenchmarkScope.awaitSettled(selector: BySelector, what: String): UiObject2 {
        var last = device.awaitSelector(selector, what).visibleBounds
        repeat(MAX_SETTLE_POLLS) {
            Thread.sleep(SETTLE_POLL_MS)
            val now = device.awaitSelector(selector, what).visibleBounds
            if (now == last) return device.awaitSelector(selector, what)
            last = now
        }
        return device.awaitSelector(selector, what)
    }

    private companion object {
        const val LONG_PRESS_MS = 800L
        const val MAX_BACKS_OUT_OF_SEARCH = 4
        const val MAX_DRAWER_ATTEMPTS = 3
        const val DRAWER_NAV_MS = 5_000L
        const val MAX_SETTLE_POLLS = 20
        const val SETTLE_POLL_MS = 100L

        const val SWIPE_STEPS = 20
        const val MAX_BACKS_OUT_OF_SHARE = 4
        const val SHARE_GONE_MS = 1_500L
        const val PLANNING_APPLY = "Apply dates"
        const val PLANNING_MONTH_NEXT = "›"
        const val SHARE_EDITOR_TEMPLATE = "share_template_maestro-share-editor"
        const val SHARE_DONT_SAVE = "share_dont_save"
        const val CAPTURE_BODY_FIELD = "capture_body_field"

        const val CLOCK_VAULT_SIZE = 60
        const val CLOCKED_HEADING = "Clocked heading"
        const val READ_CLOCK_CHIP = "read_clock_chip"
        const val DRAWER_CLOCK_CARD = "drawer_clock_card"
        val BIG_OUTLINE_ROW: Pattern = Pattern.compile("(?i)big[ -]outline(\\.org)?")

        /** The row reads its `#+TITLE:` ("Projects") once indexed, the file name before. */
        val PROJECTS_ROW: Pattern = Pattern.compile("(?i)projects(\\.org)?")

        /** The day sheet's rows list, or its empty state on a clear day. */
        val CALENDAR_DAY_SHEET: Pattern = Pattern.compile("calendar_day_sheet_(rows|empty)")
        const val CALENDAR_VIEW_WEEK = "calendar_view_week"
        const val CALENDAR_WEEK_GRID = "calendar_week_scroll"

        const val WEBDAV_ADDRESS = "webdav_address"
        const val WEBDAV_USERNAME = "webdav_username"
        const val WEBDAV_PASSWORD = "webdav_password"
        const val WEBDAV_TEST = "webdav_test"
        const val MAX_BACKS = 4
        const val BACK_WAIT_MS = 2_000L
        /** The dock's slots under `grove_test_roam`: Lookup at the start, Dailies at the end. */
        const val DOCK_LOOKUP = "dock_linked_notes_lookup"
        const val DOCK_DAILIES = "dock_dailies"
        const val LOOKUP_LIST = "linked_notes_lookup_list"
        /** links-hub.org's `#+TITLE:`, a file node in the bundled fixtures. */
        const val LOOKUP_NODE_TITLE = "Links Hub"
        /** Where opening a node lands: its outline or Read mode, depending on settings. */
        val NODE_SCREEN: Pattern = Pattern.compile("outline_list|read_file_scroll|read_note_scroll")
        const val DAILIES_TODAY = "dailies_today_button"
        const val DAILIES_PAGER = "dailies_calendar_pager"
        const val DAILIES_PREV_MONTH = "dailies_month_prev"
        const val MAX_PICKER_ATTEMPTS = 3
        const val PICKER_OPEN_MS = 3_000L
    }
}

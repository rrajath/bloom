package com.rrajath.grove.testing.invariant

/**
 * One file that opens the Dates screen, directly (`PlanningDatesScreen`) or
 * through the metadata sheet (`MetadataSheet`).
 *
 * @property file source path relative to `com/rrajath/grove/`
 * @property calls how many places in it open one of the two
 * @property tests at least one per call, as `TestClass.method`: opens that host
 *   through its UI, runs `pickAllThreeDates()` and asserts on the saved file
 */
data class DatesHost(val file: String, val calls: Int, val tests: List<String>)

/**
 * Every host of the Dates screen and the tap-to-file test that proves it saves
 * all three kinds of date. `PlanningDatesHostsGuardTest` keeps this complete:
 * the widget's quick add dropped deadlines and events for months because the
 * screen and the writer were each tested, and the host between them wasn't (RR-337).
 */
object PlanningDatesHosts {
    val entries = listOf(
        DatesHost("ui/agenda/AgendaScreen.kt", calls = 1, tests = listOf("PlanningDatesHostsTest.agendaSwipe")),
        DatesHost("ui/capture/CaptureEditorScreen.kt", calls = 1, tests = listOf("PlanningDatesHostsTest.captureEditor")),
        DatesHost("ui/editor/EditNoteScreen.kt", calls = 1, tests = listOf("PlanningDatesHostsTest.editor")),
        // The sheet itself; each screen that opens it is listed separately.
        DatesHost("ui/editor/MetadataSheet.kt", calls = 1, tests = listOf("PlanningDatesHostsTest.readModeHeading")),
        DatesHost("ui/reminders/RescheduleActivity.kt", calls = 1, tests = listOf("RescheduleActivityTest.allThreeKindsOfDateReachTheFile")),
        DatesHost(
            "ui/screens/OutlineScreen.kt", calls = 3,
            tests = listOf(
                "PlanningDatesHostsTest.outlineSwipe",
                "PlanningDatesHostsTest.outlineMetadataSheetForOneHeading",
                "PlanningDatesHostsTest.outlineMetadataSheetForSeveralHeadings",
            ),
        ),
        DatesHost(
            "ui/screens/ReadNoteScreen.kt", calls = 2,
            tests = listOf("PlanningDatesHostsTest.readModeHeading", "PlanningDatesHostsTest.readModeIntro"),
        ),
        DatesHost("ui/search/SearchScreen.kt", calls = 1, tests = listOf("PlanningDatesHostsTest.searchSwipe")),
        DatesHost("widget/WidgetQuickAddActivity.kt", calls = 1, tests = listOf("WidgetQuickAddActivityTest.allThreeKindsOfDateReachTheFile")),
    )
}

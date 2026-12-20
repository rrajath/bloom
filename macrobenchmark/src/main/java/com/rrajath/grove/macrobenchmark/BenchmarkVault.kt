package com.rrajath.grove.macrobenchmark

import android.content.Intent
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until

/**
 * Shared setup for every benchmark in this module: which package to measure and
 * how to launch :app straight into a populated Notebooks screen with no SAF
 * folder picker and no onboarding.
 *
 * The `benchmark` build type of :app carries `BuildConfig.TEST_HOOKS = true`, so
 * `MainActivity` honours these launch-intent extras (see
 * `com.rrajath.grove.debug.DebugTestVault` in the app module):
 *
 *  - `grove_test_direct_vault` — point the vault at an app-owned directory
 *  - `grove_test_seed`         — (re)seed it from the bundled `.org` fixtures
 *  - `grove_test_vault_size`   — instead of the fixtures, generate N synthetic
 *                                notebooks plus one large outline, for scroll tests
 *  - `grove_test_clock`        — with a vault size: add scheduled, clocked TODOs
 *                                and one running clock (the clock perf gate)
 *  - `grove_test_calendar_headings` — instead, N dated headings spread over
 *                                today ± 6 months (the calendar benchmark)
 *  - `grove_test_vault_dir`    — instead, an already-pushed folder in the app's
 *                                files dir, used as is (the Roam benchmarks)
 *  - `grove_test_roam`         — turn the Roam settings on
 */
object BenchmarkVault {

    /**
     * The "Performance" build: :app's `benchmarkRelease` / `nonMinifiedRelease`
     * variants install under their own applicationId (set in app/build.gradle.kts),
     * so they sit beside the production and debug installs instead of replacing them.
     */
    const val TARGET_PACKAGE = "com.rrajath.grove.perf"

    const val EXTRA_DIRECT_VAULT = "grove_test_direct_vault"
    const val EXTRA_SEED = "grove_test_seed"
    const val EXTRA_VAULT_SIZE = "grove_test_vault_size"
    const val EXTRA_CLOCK = "grove_test_clock"
    const val EXTRA_SEED_SHARE_TEMPLATES = "grove_test_seed_share_templates"
    const val EXTRA_CALENDAR_HEADINGS = "grove_test_calendar_headings"
    const val EXTRA_VAULT_DIR = "grove_test_vault_dir"
    const val EXTRA_ROAM = "grove_test_roam"

    /** testTag → resource-id (MainActivity sets testTagsAsResourceId = true). */
    const val NOTEBOOKS_LIST = "notebooks_list"
    const val NOTEBOOK_ROW = "notebook_row"
    const val OUTLINE_LIST = "outline_list"
    const val AGENDA_LIST = "agenda_list"
    const val AGENDA_TAB_CALENDAR = "agenda_tab_calendar"
    const val CALENDAR_VIEW_MONTH = "calendar_view_month"
    const val CALENDAR_VIEW_WEEK = "calendar_view_week"
    const val CALENDAR_NEXT = "calendar_next"
    const val CALENDAR_PAGER = "calendar_pager"
    const val CALENDAR_TITLE = "calendar_title"
    const val READ_FILE_SCROLL = "read_file_scroll"
    const val READ_NOTE_SCROLL = "read_note_scroll"
    const val SEARCH_FIELD = "search_field"
    const val SEARCH_RESULTS_LIST = "search_results_list"
    const val SEARCH_RESULT_ROW = "search_result_row"
    const val LINKED_REFS_BAR = "linked_refs_bar"
    const val LINKED_REFS_LIST = "linked_refs_list"
    const val EDIT_NOTE_FIELD = "edit_note_field"

    /**
     * Generous: the direct-directory test vault is seeded and fully indexed into
     * Room before the Notebooks list renders, and the scroll benchmarks' large
     * vault (~560 files) takes a while to index on CI's shared emulator the first
     * time. Seeding is idempotent (see `debug.DebugTestVault`), so only the first
     * COLD iteration actually waits this long; the rest resolve near-instantly.
     */
    const val LAUNCH_TIMEOUT_MS = 40_000L
    private const val BACK_SETTLE_MS = 5_000L
    private const val MAX_BACK_RETRIES = 3

    /** The share sheet's activity, which a share from another app starts. */
    const val SHARE_ACTIVITY = "com.rrajath.grove.capture.ShareReceiverActivity"

    /**
     * A link shared from another app, as an `am start` command: launches that wait on
     * the activity's window can't confirm this transparent activity. UiAutomation runs
     * it without a shell, so no argument may contain a space: the text is the link alone.
     * The direct-vault extra lets a cold share process find the seeded vault.
     */
    const val SHARE_AM_START = "am start -a android.intent.action.SEND -t text/plain " +
        "--es android.intent.extra.TEXT https://developer.android.com/topic/performance/baselineprofiles/overview " +
        "--ez $EXTRA_DIRECT_VAULT true -n $TARGET_PACKAGE/$SHARE_ACTIVITY"

    /**
     * Adds the extras that make MainActivity seed and open a directory vault.
     * Pass [vaultSize] > 0 for the large synthetic vault (scroll benchmarks);
     * 0 uses the small canonical fixture set (startup benchmark). [clock] adds
     * clock data and one running clock to the large vault.
     */
    fun Intent.withSeededVault(
        vaultSize: Int = 0,
        clock: Boolean = false,
        shareTemplates: Boolean = false,
        roam: Boolean = false,
    ): Intent = apply {
        putExtra(EXTRA_DIRECT_VAULT, true)
        if (vaultSize > 0) putExtra(EXTRA_VAULT_SIZE, vaultSize) else putExtra(EXTRA_SEED, true)
        if (clock) putExtra(EXTRA_CLOCK, true)
        if (shareTemplates) putExtra(EXTRA_SEED_SHARE_TEMPLATES, true)
        if (roam) putExtra(EXTRA_ROAM, true)
    }

    /** Block until the Notebooks list is on screen; fail loudly if it never is. */
    fun UiDevice.awaitNotebooks(timeoutMs: Long = LAUNCH_TIMEOUT_MS) {
        check(wait(Until.hasObject(By.res(NOTEBOOKS_LIST)), timeoutMs)) {
            "Notebooks list ($NOTEBOOKS_LIST) never appeared within ${timeoutMs}ms " +
                "— the seeded vault likely failed to index."
        }
    }

    /** Block until [res] is on screen; fail loudly with [what] if it never is. */
    fun UiDevice.awaitObject(res: String, what: String) {
        check(wait(Until.hasObject(By.res(res)), LAUNCH_TIMEOUT_MS)) {
            "$what ($res) never appeared within ${LAUNCH_TIMEOUT_MS}ms."
        }
    }

    /**
     * Press Back to leave [fromRes] for [toRes]. A Back sent while the keyboard is
     * dismissing or a nav transition is settling can be swallowed, leaving [fromRes]
     * on screen; re-press only while it is still there, so we never overshoot [toRes].
     */
    fun UiDevice.backTo(fromRes: String, toRes: String, what: String) {
        repeat(MAX_BACK_RETRIES) {
            pressBack()
            if (wait(Until.hasObject(By.res(toRes)), BACK_SETTLE_MS)) return
            if (!hasObject(By.res(fromRes))) return awaitObject(toRes, what)
        }
        awaitObject(toRes, what)
    }

    /** Wait for [selector] and return the match; fail loudly with [what] if it never shows. */
    fun UiDevice.awaitSelector(selector: BySelector, what: String): UiObject2 =
        checkNotNull(wait(Until.findObject(selector), LAUNCH_TIMEOUT_MS)) {
            "$what never appeared within ${LAUNCH_TIMEOUT_MS}ms."
        }
}

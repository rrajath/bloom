package com.rrajath.grove.ui.nav

import androidx.navigation.NavDeepLink
import androidx.navigation.navDeepLink

/**
 * The app's own deep links (widgets, notifications, launcher shortcuts, a
 * template's capture link). New links use [SCHEME]; [LEGACY_SCHEME] is the
 * pre-rename `grove://` and stays accepted for good, so pinned shortcuts and
 * automations made before the rename keep working.
 *
 * Every deep-link path equals its [Routes] pattern. Build URIs with the helpers
 * here rather than spelling out a scheme.
 */
object DeepLinks {
    const val SCHEME = "bloom"
    const val LEGACY_SCHEME = "grove"
    val SCHEMES = listOf(SCHEME, LEGACY_SCHEME)

    fun isAppScheme(scheme: String?): Boolean = scheme == SCHEME || scheme == LEGACY_SCHEME

    /** One [NavDeepLink] per accepted scheme for a NavHost destination's [routePattern]. */
    fun navDeepLinks(routePattern: String): List<NavDeepLink> =
        SCHEMES.map { scheme -> navDeepLink { uriPattern = "$scheme://$routePattern" } }

    fun capture(): String = "$SCHEME://${Routes.capture()}"

    /** [templateId] is a template id or a name slug (`templateSlug`). */
    fun captureTemplate(templateId: String): String = "$SCHEME://${Routes.capture(templateId)}"

    fun agenda(): String = "$SCHEME://${Routes.AGENDA}"

    /** The Search screen with [query] already run (the Agenda widget's saved-search view). */
    fun search(query: String): String = "$SCHEME://${Routes.search(query)}"

    /** [encodedNoteId] is already [Routes.encode]d. */
    fun note(encodedNoteId: String, mode: String, isNew: Boolean): String =
        "$SCHEME://note/$encodedNoteId?mode=$mode&isNew=$isNew"

    /** [clockIn]: the reminder's Clock in action, which clocks in on the heading once it opens. */
    fun reminder(fileName: String, headingPath: String, level: Int, clockIn: Boolean = false): String =
        "$SCHEME://reminder/${Routes.encode(fileName)}" +
            "?headingPath=${Routes.encode(headingPath)}&level=$level" +
            (if (clockIn) "&clockIn=true" else "")

    /**
     * Settings § AI, for surfaces outside the app's own navigation that need to
     * send the user to the endpoint/model/key fields — the widget's AI capture
     * has no settings link of its own, and an unconfigured provider is exactly
     * where a first attempt lands.
     *
     * Built from the bare route rather than [Routes.settingsPagePattern]: the
     * page's optional `highlight` argument is for Settings search, and omitting
     * it keeps this link usable from any surface.
     */
    fun aiSettings(): String = "$SCHEME://${Routes.SETTINGS_AI}"

    /**
     * The route a `bloom://settings/<page>` link opens, or null for a page that
     * isn't linked from outside the app.
     *
     * Settings pages are registered as `settings/<page>?highlight={highlight}`,
     * where `highlight` is Settings search's optional scroll target, so they are
     * navigated by [Routes] name rather than declared as NavDeepLinks — the link
     * must not have to carry an argument it doesn't use.
     */
    fun settingsRoute(page: String?): String? =
        if (page == Routes.SETTINGS_AI.substringAfter('/')) Routes.SETTINGS_AI else null
}

package com.rrajath.grove.dailies

import com.rrajath.grove.capture.CaptureTemplate
import com.rrajath.grove.capture.DefaultTemplates
import com.rrajath.grove.capture.RoamHead
import com.rrajath.grove.capture.TemplateKind
import com.rrajath.grove.linkednotes.LinkedNotesScope
import com.rrajath.grove.settings.GroveSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * What a Dailies day file is called and how a new one starts, for the Dailies screen
 * ([com.rrajath.grove.ui.dailies.DailiesViewModel], [DailyNoteLookup]). The folder is
 * Settings > Linked Notes > Dailies location, resolved inside the linked notes folder
 * ([LinkedNotesScope.resolve]); the pattern and header come from the
 * first template in the Dailies section of Settings > Capture Templates, so the screen
 * and a capture with that template agree on the day's file. With no Dailies template
 * the built-in Journal template's pattern and head are used. While the Dailies
 * location isn't set, [directory] is null and nothing reads or writes day files.
 */
data class DailiesConfig(
    /** Vault-relative Dailies folder; "" = vault root; null = the Dailies location isn't set. */
    val directory: String?,
    /** File name pattern with the `.org` suffix, e.g. `%<%Y-%m-%d>.org`. */
    val fileNamePattern: String,
    /** The template head (file drawer and `#+KEY:` lines) an empty day's new file starts from. */
    val headerTemplate: String,
) {
    companion object {
        private val BUILT_IN: CaptureTemplate =
            DefaultTemplates.all.first { it.kind == TemplateKind.DAILY }

        /** The config for [dailiesDirectory] (vault-relative, null = not set) and the first [TemplateKind.DAILY] template in [templates]. */
        fun of(dailiesDirectory: String?, templates: List<CaptureTemplate>): DailiesConfig {
            val driver = templates.firstOrNull { it.kind == TemplateKind.DAILY } ?: BUILT_IN
            return DailiesConfig(
                directory = dailiesDirectory?.trim('/'),
                fileNamePattern = "${driver.filenamePattern}.org",
                headerTemplate = RoamHead.split(driver.newFileTemplate).first,
            )
        }

        fun flow(
            settings: Flow<GroveSettings>,
            templates: Flow<List<CaptureTemplate>>,
            scope: Flow<LinkedNotesScope>,
        ): Flow<DailiesConfig> =
            combine(settings, templates, scope) { s, list, sc -> of(s.orgRoamDailiesDirectory?.let(sc::resolve), list) }
                .distinctUntilChanged()
    }
}

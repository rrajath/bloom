package com.rrajath.grove.capture

import android.content.Context
import com.rrajath.grove.R
import com.rrajath.grove.linkednotes.LinkedNotesFeatures
import com.rrajath.grove.org.StatisticsCookies
import com.rrajath.grove.ui.util.UiText
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/** Where a capture template inserts its entry (PRD §7.4). */
@Serializable
sealed class TargetLocation {
    @Serializable
    @SerialName("top")
    data object TopOfFile : TargetLocation()

    @Serializable
    @SerialName("bottom")
    data object BottomOfFile : TargetLocation()

    /**
     * Insert as child of a heading, found by [id] first (robust to renames),
     * then by outline [path] (titles, outermost first, like org's `file+olp`),
     * then by exact [title]. [id] matches a heading's `:ID:` first, then its
     * `:CUSTOM_ID:`. [customId] is the legacy field older templates saved;
     * it's still honored (via [headingKey]) but the editor now writes [id].
     * [title] is likewise only written by older editors; the heading picker
     * writes [path] (plus [id] when the heading has one).
     * [appendLast] = insert after the last existing child.
     */
    @Serializable
    @SerialName("under_heading")
    data class UnderHeading(
        val title: String? = null,
        val customId: String? = null,
        val appendLast: Boolean = true,
        val id: String? = null,
        val path: List<String> = emptyList(),
    ) : TargetLocation() {
        /** The id to resolve the heading by: [id], else the legacy [customId]. */
        val headingKey: String? get() = id ?: customId

        /** The heading's name for labels: its title, else `#id`; null when nothing is set. */
        val headingLabel: String? get() =
            (path.lastOrNull() ?: title)?.let(StatisticsCookies::strip) ?: headingKey?.let { "#$it" }
    }

    /**
     * A date tree (Year → Month → Day by default; see [DatetreeType]), with the
     * entry under its last node. The tree sits at the file's top level, or
     * inside the heading found by [id] then [path] (org's `file+olp+datetree`).
     * Keeps the serial name of the old "Datetree (datetime)" location so
     * existing templates and older builds read it unchanged; the retired
     * "datetree_date" location is migrated in [TemplateSerializer.decode].
     */
    @Serializable
    @SerialName("datetree_datetime")
    data class Datetree(
        val id: String? = null,
        val path: List<String> = emptyList(),
        val treeType: DatetreeType = DatetreeType.DAY,
    ) : TargetLocation() {
        /** True when the tree goes inside a heading rather than at the top level. */
        val hasHeading: Boolean get() = id != null || path.isNotEmpty()
    }

    val isDatetree: Boolean get() = this is Datetree

    /** Short "where it goes" label for template lists, e.g. "under Projects". */
    fun describe(): UiText = when (this) {
        is TopOfFile -> UiText.res(R.string.capture_location_top)
        is BottomOfFile -> UiText.res(R.string.capture_location_bottom)
        is UnderHeading -> headingLabel?.let { UiText.res(R.string.capture_location_under, it) }
            ?: UiText.res(R.string.capture_location_under_heading)
        is Datetree -> path.lastOrNull()?.let { UiText.res(R.string.capture_location_datetree_in, StatisticsCookies.strip(it)) }
            ?: UiText.res(R.string.capture_location_datetree)
    }
}

/** How a [TargetLocation.Datetree] groups entries: org's `:tree-type`. */
@Serializable
enum class DatetreeType {
    /** Year → Month → Day (org's default). */
    @SerialName("day") DAY,
    /** Year → ISO week → Day. */
    @SerialName("week") WEEK,
    /** Year → Month. */
    @SerialName("month") MONTH,
}

/** Dash-separated form of a template name for its bloom://capture/{slug} deep link. */
fun templateSlug(name: String): String =
    name.trim().lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')

/**
 * What a capture template produces: an insert into an existing file ([PLAIN]), a Roam
 * node file named from its title ([ROAM_NODE]), or a day file in the Dailies folder
 * ([DAILY]). Each kind is one section of Settings > Capture Templates, in this order.
 */
@Serializable
enum class TemplateKind(
    /**
     * What must be set before templates of this kind are offered ([isShown]); a new
     * linked-notes kind picks its gate here with no change at the surfaces.
     */
    val gate: TemplateGate,
) {
    PLAIN(TemplateGate.NONE),
    ROAM_NODE(TemplateGate.LINKED_NOTES_FOLDER),
    DAILY(TemplateGate.DAILIES_LOCATION),
}

/** What a [TemplateKind] needs before its templates are offered. */
enum class TemplateGate {
    /** Always offered. */
    NONE,

    /** The linked notes folder is picked ([LinkedNotesFeatures.nodes]). */
    LINKED_NOTES_FOLDER,

    /** The folder is picked and the Dailies location is set ([LinkedNotesFeatures.dailies]). */
    DAILIES_LOCATION,
}

/**
 * Whether templates of this kind are shown while [features] are on. The one rule behind
 * Settings > Capture Templates sections, the capture picker and the share sheet, so the
 * three never disagree. Hidden templates are kept, not deleted.
 */
fun TemplateKind.isShown(features: LinkedNotesFeatures): Boolean = when (gate) {
    TemplateGate.NONE -> true
    TemplateGate.LINKED_NOTES_FOLDER -> features.nodes
    TemplateGate.DAILIES_LOCATION -> features.dailies
}

@Serializable
data class CaptureTemplate(
    val id: String,
    val name: String,
    /**
     * Monogram palette key ("green", "blue", …) for the template's icon tile; null
     * derives one from the id. The glyph itself is the first letter of [name].
     */
    val color: String? = null,
    val targetFile: String,
    val location: TargetLocation,
    val template: String,
    val kind: TemplateKind = TemplateKind.PLAIN,
    /** Vault-relative directory for a Roam node's computed filename; "" = vault root. */
    val roamDirectory: String = "",
    /** Stem-only pattern (no `.org`) for a Roam node's computed filename. */
    val filenamePattern: String = "%<%Y%m%d%H%M%S>-%(slug)",
    /**
     * Expanded as a new file's contents on the first capture to a resolved filename.
     * The file-level `:ID:` drawer is added automatically ([RoamFileId]), not written here.
     */
    val newFileTemplate: String = "#+title: %?",
    /**
     * Empty lines kept above / below a plain capture's entry, like Emacs's
     * `:empty-lines-before` / `:empty-lines-after`: the blank run on that side
     * becomes exactly this many. 0 leaves the file's spacing as it is.
     */
    val emptyLinesBefore: Int = 0,
    val emptyLinesAfter: Int = 0,
) {
    /**
     * True for the kinds that capture into a file computed from [filenamePattern] and
     * expand [newFileTemplate] (a Roam node or a Dailies day file), rather than
     * inserting [template] into [targetFile]. Only target-folder resolution and
     * validation tell [TemplateKind.ROAM_NODE] and [TemplateKind.DAILY] apart.
     */
    val isFilePerTarget: Boolean
        get() = kind == TemplateKind.ROAM_NODE || kind == TemplateKind.DAILY

    companion object
}

/**
 * [templates] grouped in Settings > Capture Templates section order (Org capture, Roam
 * nodes, Dailies). The sort is stable, so each section keeps its configured order.
 */
fun List<CaptureTemplate>.inSectionOrder(): List<CaptureTemplate> = sortedBy { it.kind.ordinal }

/** The section header text for this kind, shared by Settings > Capture Templates and the capture picker. */
val TemplateKind.sectionLabel: Int
    get() = when (this) {
        TemplateKind.PLAIN -> R.string.settings_templates_section_org
        TemplateKind.ROAM_NODE -> R.string.settings_templates_section_roam
        TemplateKind.DAILY -> R.string.settings_templates_section_dailies
    }

/**
 * The capture picker's sections: one per kind that has at least one template, in
 * section order, each keeping its configured order.
 */
fun List<CaptureTemplate>.pickerSections(): List<Pair<TemplateKind, List<CaptureTemplate>>> =
    groupBy { it.kind }.toList().sortedBy { it.first.ordinal }

/**
 * The templates the capture picker offers: those whose kind [TemplateKind.isShown] for
 * [features], in section order.
 */
fun List<CaptureTemplate>.forPicker(features: LinkedNotesFeatures): List<CaptureTemplate> =
    filter { it.kind.isShown(features) }.inSectionOrder()

/**
 * A blank template of [kind], as "+ Add" in that section of Settings > Capture Templates
 * opens it: an org template targets `inbox.org`; a Roam node is named from its title; a
 * Dailies template starts from the built-in Journal's pattern and header.
 */
fun CaptureTemplate.Companion.blank(id: String, kind: TemplateKind): CaptureTemplate = when (kind) {
    TemplateKind.PLAIN -> CaptureTemplate(
        id = id, name = "", targetFile = "inbox.org", location = TargetLocation.BottomOfFile,
        template = "* %^{Title}\n%cursor", // i18n: template syntax
    )
    TemplateKind.ROAM_NODE -> DefaultTemplates.all.first { it.kind == TemplateKind.ROAM_NODE }.copy(id = id, name = "")
    TemplateKind.DAILY -> DefaultTemplates.all.first { it.kind == TemplateKind.DAILY }.copy(id = id, name = "")
}

/**
 * How many vault-unique org IDs one capture with this template needs: one per
 * `%id` / `%(id)` in the body it expands, and always at least one for a Roam node or
 * Dailies file (its file `:ID:`). Zero means the capture editor can open without querying the
 * index for IDs.
 */
fun CaptureTemplate.captureIdCount(): Int =
    if (isFilePerTarget) maxOf(1, PlaceholderExpander.idCount(newFileTemplate))
    else PlaceholderExpander.idCount(template)

object TemplateSerializer {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = false }

    fun encode(templates: List<CaptureTemplate>): String =
        json.encodeToString(TemplateListSurrogate(templates))

    fun decode(text: String): List<CaptureTemplate> =
        runCatching {
            json.decodeFromJsonElement<TemplateListSurrogate>(migrate(json.parseToJsonElement(text))).templates
        }.getOrDefault(emptyList())

    /** The bare template array, for the settings backup file (see [com.rrajath.grove.settings.SettingsExport]). */
    fun toJsonArray(templates: List<CaptureTemplate>): JsonArray =
        json.encodeToJsonElement(TemplateListSurrogate(templates)).jsonObject.getValue("templates").jsonArray

    /**
     * Inverse of [toJsonArray], running the same legacy migrations as [decode]. Unlike
     * [decode] it throws on a malformed array, so a bad backup is rejected instead of
     * silently importing as no templates.
     */
    fun fromJsonArray(array: JsonArray): List<CaptureTemplate> =
        json.decodeFromJsonElement<TemplateListSurrogate>(migrate(JsonObject(mapOf("templates" to array)))).templates

    /**
     * Rewrites templates saved with the retired "Datetree (date)" location
     * (`datetree_date`) to [TargetLocation.Datetree]. That location expanded
     * `%T`/`%U` without a time, so their bodies swap to `%t`/`%u` to keep
     * every capture identical. Must run before decoding: an unknown location
     * type would fail the whole list, and decode falls back to no templates.
     */
    private fun migrate(root: JsonElement): JsonElement {
        val obj = root as? JsonObject ?: return root
        val templates = obj["templates"] as? JsonArray ?: return root
        val migrated = templates.map { t ->
            val template = t as? JsonObject ?: return@map t
            val location = template["location"] as? JsonObject ?: return@map t
            if ((location["type"] as? JsonPrimitive)?.contentOrNull != LEGACY_DATETREE_DATE) return@map t
            JsonObject(
                template.mapValues { (key, value) ->
                    when (key) {
                        "location" -> JsonObject(location + ("type" to JsonPrimitive(DATETREE_SERIAL_NAME)))
                        "template", "newFileTemplate" ->
                            (value as? JsonPrimitive)?.contentOrNull
                                ?.let { JsonPrimitive(PlaceholderExpander.dateOnlyStamps(it)) }
                                ?: value
                        else -> value
                    }
                }
            )
        }
        return JsonObject(obj + ("templates" to JsonArray(migrated)))
    }

    private const val LEGACY_DATETREE_DATE = "datetree_date"
    private const val DATETREE_SERIAL_NAME = "datetree_datetime"

    @Serializable
    private data class TemplateListSurrogate(val templates: List<CaptureTemplate>)
}

/**
 * Built-in defaults (PRD §7.5); editable/deletable like any other template.
 * [all] carries the English names; the app shows [localized], which names them in the
 * UI language until the first save writes the list (with those names) to disk.
 */
object DefaultTemplates {
    // i18n-begin: English fallback names; localized() is what users see
    val all: List<CaptureTemplate> = listOf(
        CaptureTemplate(
            id = "builtin-journal",
            name = "Journal Entry",
            targetFile = "journal.org",
            location = TargetLocation.Datetree(),
            // First line of the entry is its heading; the cursor lands right
            // after the stamp, on the heading, ready for input.
            template = "%U %cursor",
        ),
        CaptureTemplate(
            id = "builtin-quick-note",
            name = "Quick Note",
            targetFile = "inbox.org",
            location = TargetLocation.BottomOfFile,
            // Bare heading marker; the cursor lands right after it so the
            // heading text is the first thing typed.
            template = "* %cursor",
        ),
        CaptureTemplate(
            id = "builtin-todo",
            name = "TODO",
            targetFile = "tasks.org",
            location = TargetLocation.BottomOfFile,
            template = "* TODO %^{Title}\n%cursor",
        ),
        // A Roam node file named from its #+title:, as org-roam's default template.
        CaptureTemplate(
            id = "builtin-roam-node",
            name = "Roam node",
            targetFile = "",
            location = TargetLocation.BottomOfFile,
            template = "",
            kind = TemplateKind.ROAM_NODE,
            filenamePattern = "%<%Y%m%d%H%M%S>-%(slug)",
            newFileTemplate = "#+title: %?",
        ),
        // Today's daily note: a new day gets the title and an empty first heading.
        // First in the Dailies section, so it also names the Dailies screen's files.
        CaptureTemplate(
            id = "builtin-daily-journal",
            name = "Journal",
            targetFile = "",
            location = TargetLocation.BottomOfFile,
            template = "",
            kind = TemplateKind.DAILY,
            filenamePattern = DAILY_PATTERN,
            newFileTemplate = "#+title: %date\n\n* %?",
        ),
    )
    // i18n-end

    /** A new Dailies template's file name pattern, and the Dailies screen's when there is no Dailies template. */
    const val DAILY_PATTERN = "%<%Y-%m-%d>" // i18n: pattern syntax

    private val NAME_RES = mapOf(
        "builtin-journal" to R.string.capture_default_journal,
        "builtin-quick-note" to R.string.capture_default_quick_note,
        "builtin-roam-node" to R.string.capture_default_roam_node,
        "builtin-daily-journal" to R.string.capture_default_daily_journal,
    )

    /** [all] with names in [context]'s language. The TODO template keeps its keyword name. */
    fun localized(context: Context): List<CaptureTemplate> =
        all.map { t -> NAME_RES[t.id]?.let { t.copy(name = context.getString(it)) } ?: t }
}

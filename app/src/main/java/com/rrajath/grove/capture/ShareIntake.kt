package com.rrajath.grove.capture

import android.content.Context
import com.rrajath.grove.GroveApplication
import com.rrajath.grove.R
import com.rrajath.grove.org.CookieRecount
import com.rrajath.grove.org.NotePlacement
import com.rrajath.grove.org.OrgDocument
import com.rrajath.grove.org.OrgMutations
import com.rrajath.grove.org.OrgParser
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.settings.SettingsSource
import com.rrajath.grove.sync.SyncTrigger
import com.rrajath.grove.ui.util.UiText
import com.rrajath.grove.ui.util.resolve
import com.rrajath.grove.ui.vault.IgnoredTarget
import com.rrajath.grove.vault.Vault
import com.rrajath.grove.vault.VaultProvider
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.time.LocalDateTime

/**
 * Decides how content shared into Grove becomes an org note (PRD §10), by its [ShareShape]:
 * - a page → a heading linking the page title to the URL,
 * - a highlighted passage → that heading plus the passage in a quote block,
 * - text with no URL → a heading from the subject, the first line, the whole short
 *   line, or the first few words, with any remaining text as plain body lines.
 * Pure so the rules are unit-testable; the network title lookup happens elsewhere.
 */
object ShareIntake {
    /** A single line of text at or below this length is the heading itself; a longer one is cut. */
    const val TEXT_HEADING_LIMIT = 80

    /** How many words of a long single line make its heading. */
    private const val TEXT_HEADING_WORDS = 8

    // i18n: org syntax written to the file, never translate
    private const val BEGIN_QUOTE = "#+begin_quote"

    // i18n: org syntax written to the file, never translate
    private const val END_QUOTE = "#+end_quote"

    private val WHITESPACE = Regex("""\s+""")

    // Lines org would read as a heading or a block/keyword line; see [escapeBodyLine].
    private val HEADING_LINE = Regex("""^\*+\s""")
    private val KEYWORD_LINE = Regex("""^([ \t]*)#\+""")

    data class Note(val heading: String, val body: String?)

    /**
     * The link description the sharing app already gave [shape], or null when it
     * is blank, only the site's brand, or a bot-check placeholder, in which case
     * the page title is worth fetching.
     */
    fun usableTitle(shape: ShareShape.Link): String? =
        shape.title?.trim()?.takeUnless { it.isEmpty() || PageTitleFetcher.isPlaceholderTitle(it, shape.url) }

    /**
     * Build the note for [shape]. [fetchedTitle] is the page title fetched for a
     * link (null when none was fetched or the fetch failed).
     */
    fun composeNote(shape: ShareShape, fetchedTitle: String?): Note = when (shape) {
        is ShareShape.Link -> {
            val description = (fetchedTitle?.takeIf { it.isNotBlank() } ?: usableTitle(shape) ?: shape.url)
                .oneLine()
                // Square brackets would break the [[url][desc]] link syntax.
                .replace('[', '(').replace(']', ')')
            val body = shape.passage?.let { passage ->
                (listOf(BEGIN_QUOTE) + passage.lines().map(::escapeBodyLine) + END_QUOTE).joinToString("\n")
            }
            Note(heading = "[[${shape.url}][$description]]", body = body)
        }
        is ShareShape.Text -> textNote(shape)
    }

    /** The spec's heading order for text with no URL: subject, first line, whole short line, first words. */
    private fun textNote(shape: ShareShape.Text): Note {
        val text = shape.text
        val lines = text.lines()
        return when {
            shape.subject != null -> Note(shape.subject.oneLine(), bodyOf(lines))
            lines.size > 1 -> Note(lines.first().trim(), bodyOf(lines.drop(1)))
            text.length <= TEXT_HEADING_LIMIT -> Note(text, body = null)
            else -> {
                val words = WHITESPACE.split(text, limit = TEXT_HEADING_WORDS + 1).take(TEXT_HEADING_WORDS).joinToString(" ")
                // i18n: ellipsis marking a cut heading, part of the org text written to the file
                Note(words.take(TEXT_HEADING_LIMIT).trimEnd() + "...", bodyOf(lines))
            }
        }
    }

    /** [lines] as escaped body text, without leading or trailing blank lines; null when nothing is left. */
    private fun bodyOf(lines: List<String>): String? = lines
        .dropWhile { it.isBlank() }
        .dropLastWhile { it.isBlank() }
        .takeIf { it.isNotEmpty() }
        ?.joinToString("\n", transform = ::escapeBodyLine)

    /**
     * [line] with a leading comma when org would otherwise read it as a heading
     * (`* `, `** `, ...) or a `#+` line that could end the surrounding block.
     * This is org's own escape (`org-escape-code-in-region`), which export undoes;
     * for a `#+` line the comma goes after any indentation, as org puts it.
     */
    internal fun escapeBodyLine(line: String): String = when {
        HEADING_LINE.containsMatchIn(line) -> ",$line"
        else -> KEYWORD_LINE.replaceFirst(line, "$1,#+")
    }

    /** Headings are one line: any line breaks become single spaces. */
    private fun String.oneLine(): String = lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ")

    /**
     * Everything [consumeShare] needs from the app, so tests can pass fakes.
     * [context] is only for string resources; [notify] shows the result to the
     * user (a toast in production).
     */
    class Deps(
        val settings: SettingsSource,
        val vault: Flow<Vault?>,
        val sync: SyncTrigger,
        val context: Context,
        val newOrgId: suspend () -> String,
        val fetchTitle: suspend (url: String) -> String?,
        val notify: suspend (message: String) -> Unit,
        val now: () -> LocalDateTime = LocalDateTime::now,
        /** The clipboard's text; only called for a template that uses `%clipboard` (reading it shows a system toast). */
        val readClipboard: suspend () -> String = { "" },
        /** Where whole-document parsing and splicing run. */
        val cpu: CoroutineDispatcher = Dispatchers.Default,
    ) {
        companion object {
            fun forApp(app: GroveApplication) = Deps(
                settings = app.settingsRepository,
                vault = app.vault,
                sync = app.syncManager,
                context = app,
                newOrgId = { app.orgIdAllocator.next() },
                fetchTitle = { url -> PageTitleFetcher.fetch(url, app) },
                notify = toaster(app),
                readClipboard = { clipboardText(app) },
            )
        }
    }

    /** The primary clip's text, read on the main thread; empty when there is none. */
    private suspend fun clipboardText(context: Context): String = withContext(Dispatchers.Main) {
        val manager = context.getSystemService(android.content.ClipboardManager::class.java)
        manager?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
    }

    /**
     * Where a one-tap template save put its entry, so "Open in Editor" can find
     * it again, and the [entryText] it wrote, for the confirmation's preview.
     */
    data class SavedEntry(
        val fileName: String,
        val lineIndex: Int,
        val title: String,
        val id: String?,
        val entryText: String = "",
        /** The ignore rules hide [fileName]: the sheet says so and offers no "Open in Editor". */
        val ignored: Boolean = false,
    )

    /**
     * The share sheet's one-tap save: expands [template] (one that
     * [ShareTemplateRules.needsInput] says needs no input) with [payload] and
     * inserts it into the template's target through [CaptureWriter], the
     * Capture Editor's own insert step. No page title is fetched. The
     * clipboard is read only when the template uses `%clipboard`. Returns
     * where the entry landed, or null when it couldn't be saved (the user is
     * told why through [Deps.notify]).
     */
    suspend fun saveToTemplate(deps: Deps, template: CaptureTemplate, payload: SharedPayload): SavedEntry? {
        val context = deps.context
        val settings = deps.settings.current()
        if (!VaultProvider.isVaultConfigured(settings)) {
            deps.notify(context.getString(R.string.share_no_vault, context.getString(R.string.app_name)))
            return null
        }
        val vault = deps.vault.filterNotNull().first()
        val ids = List(template.captureIdCount()) { deps.newOrgId() }
        val captureContext = CaptureContext(
            now = deps.now(),
            clipboard = if (template.template.contains("%clipboard")) deps.readClipboard() else "",
            sharedText = payload.text,
            sharedUrl = payload.url,
            id = ids.firstOrNull().orEmpty(),
            extraIds = ids.drop(1),
        )
        val expanded = CaptureInserter.withHeadingStars(
            PlaceholderExpander.expand(template.template, captureContext),
            template.location,
        )
        val bodyOnly = CaptureInserter.isBodyOnly(expanded.text, template.location)
        val insertion = try {
            CaptureWriter.upsert(
                vault, template, expanded.text, captureContext.now.toLocalDate(), bodyOnly, previous = null, deps.cpu,
            )
        } catch (e: CaptureInserter.CaptureTargetNotFound) {
            deps.notify(e.text.resolve(context))
            return null
        }
        deps.sync.requestReindex(template.targetFile, insertion.newText, "shared note")
        // The entry's own heading, or for a body-only capture the heading it went into.
        val doc = OrgParser.parse(insertion.newText)
        val heading = doc.headlines.lastOrNull { it.lineIndex <= insertion.insertedAtLine }
        return SavedEntry(
            fileName = template.targetFile,
            lineIndex = heading?.lineIndex ?: insertion.insertedAtLine,
            title = heading?.title.orEmpty(),
            id = heading?.id,
            entryText = expanded.text,
            ignored = IgnoredTarget.isIgnored(vault, template.targetFile),
        )
    }

    /** Production wiring: [consumeShare] against the live [GroveApplication]. */
    suspend fun consumeShare(app: GroveApplication, payload: SharedPayload) =
        consumeShare(Deps.forApp(app), payload)

    /**
     * Routes [payload] straight to the configured file or heading (PRD §10):
     * fetches a link's page title when the sharing app gave none, composes the
     * note, inserts it at the top or bottom of the target (Settings § Sharing),
     * syncs, and reports the result. [ShareReceiverActivity]'s sheet runs it on [GroveApplication.appScope]
     * whenever the user leaves the sheet, so finishing the activity can't cancel it.
     */
    suspend fun consumeShare(deps: Deps, payload: SharedPayload) {
        val context = deps.context
        val settings = deps.settings.current()
        if (!VaultProvider.isVaultConfigured(settings)) {
            deps.notify(context.getString(R.string.share_no_vault, context.getString(R.string.app_name)))
            return
        }
        // On a cold start the vault may still be initializing; await it.
        val vault = deps.vault.filterNotNull().first()
        // The sharing app's subject (or a title carried in the text) needs no network. Fetch
        // only when that is missing or brand-only, and never with "Fetch link titles" off;
        // composeNote then falls back to the URL.
        val shape = payload.shape()
        val fetchedTitle = if (shape is ShareShape.Link && usableTitle(shape) == null && settings.fetchSharedLinkTitles) {
            deps.fetchTitle(shape.url)
        } else null
        val note = composeNote(shape, fetchedTitle)
        val target = settings.shareTargetFile.trim().ifBlank { GroveSettings.DEFAULT_SHARE_TARGET }
        val fileName = if (target.endsWith(".org")) target else "$target.org"
        val headingPath = settings.shareTargetHeadingPath.split('/').filter { it.isNotEmpty() }
        val placed = vault.withWriteLock {
            if (vault.open(fileName) == null) vault.createNotebook(fileName)
            val doc = vault.open(fileName)
            if (doc == null) {
                deps.notify(context.getString(R.string.location_open_failed, fileName))
                return
            }
            place(
                doc,
                headingPath,
                settings.shareInsertPlacement,
                note,
                OrgMutations.NewNoteOptions(
                    id = if (settings.addIdToNewNotes) deps.newOrgId() else null,
                    createdAt = if (settings.addCreatedToNewNotes) deps.now() else null,
                    body = note.body,
                ),
            ).let { it.copy(text = CookieRecount.recount(doc, it.text)) }
                .also { vault.save(fileName, it.text) }
        }
        deps.sync.requestReindex(fileName, placed.text, "shared note")
        val fileLabel = fileName.removeSuffix(".org")
        val message = when {
            headingPath.isEmpty() -> UiText.res(R.string.share_saved_to, fileLabel)
            placed.headingFound ->
                UiText.res(R.string.share_saved_to, (listOf(fileLabel) + headingPath).joinToString(" › "))
            else -> UiText.res(R.string.share_heading_not_found, headingPath.last(), fileLabel)
        }
        deps.notify(IgnoredTarget.savedMessage(vault, fileName, message).resolve(context))
    }

    /** [text] is the new document; [headingFound] is false when the target heading was missing. */
    data class Placed(val text: String, val headingFound: Boolean)

    /**
     * Inserts [note] as the first or last child ([placement]) of the heading at
     * [headingPath] (exact titles, outermost first), or of the file when the path
     * is empty. A heading that no longer exists falls back to the file itself,
     * so a renamed or deleted heading never drops a share.
     */
    fun place(
        doc: OrgDocument,
        headingPath: List<String>,
        placement: NotePlacement,
        note: Note,
        options: OrgMutations.NewNoteOptions,
    ): Placed {
        val parent = if (headingPath.isEmpty()) null else CaptureInserter.findByPath(doc, headingPath)
        val (text, _) = OrgMutations.newNoteIn(doc, parent, placement, note.heading, options)
        return Placed(text, headingFound = headingPath.isEmpty() || parent != null)
    }

    /** A [Deps.notify] that shows a short toast on the main thread. */
    fun toaster(context: Context): suspend (String) -> Unit = { message ->
        withContext(Dispatchers.Main) {
            android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_SHORT).show()
        }
    }
}

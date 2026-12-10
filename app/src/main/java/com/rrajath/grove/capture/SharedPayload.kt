package com.rrajath.grove.capture

import android.content.Intent
import android.os.Bundle

/**
 * Content received via the Android share sheet, mapped onto the
 * `%shared_text` / `%shared_url` template placeholders (PRD §10).
 */
data class SharedPayload(
    val text: String = "",
    val url: String = "",
    /** The sharing app's subject (often the page title); already part of [text]. Display only. */
    val subject: String = "",
    /** The shared text minus [url] and [subject] (often a selected quote); already part of [text]. Display only. */
    val body: String = "",
) {
    val isEmpty: Boolean get() = text.isEmpty() && url.isEmpty()

    /**
     * Classifies this payload (see [ShareShape]). Derived from the stored fields
     * only, so a payload restored with [fromBundle] needs nothing new. For a URL
     * share, the text other than the URL is a highlighted passage unless it
     * repeats the subject, or there is no subject, the URL has no `#:~:text=`
     * fragment, and the text is one line: then it is the page title.
     * A subject that contains a web address counts as no subject.
     */
    fun shape(): ShareShape {
        val subjectText = subject.normalizeLineEndings().trim().ifEmpty { null }
        // [text] is [body] alone when there is no subject; covers payloads built without a body.
        val rest = body.ifEmpty { if (subjectText == null) text else "" }.normalizeLineEndings().trim()
        if (url.isEmpty()) return ShareShape.Text(subject = subjectText, text = rest)
        // A subject with a web address is the sharing app's preview line (Chrome's
        // "Including link: https://...", in any language), not a title: treat it as none.
        val title = subjectText?.takeUnless { WEB_ADDRESS.containsMatchIn(it) }
        return when {
            rest.isEmpty() || rest == title -> ShareShape.Link(url, title = title, passage = null)
            title == null && TEXT_FRAGMENT !in url && '\n' !in rest ->
                ShareShape.Link(url, title = rest, passage = null)
            else -> ShareShape.Link(url, title = title, passage = rest.unquoted())
        }
    }

    /**
     * This payload as a [Bundle], so it can live in a `SavedStateHandle` and
     * survive process death instead of sitting in application memory. The
     * shared text is stored once: [body] is normally the tail of [text], so
     * only where it starts is kept. Saved state goes to the system in one
     * binder transaction, and a long share copied twice can overflow it.
     */
    fun toBundle(): Bundle = Bundle().apply {
        putString(KEY_TEXT, text)
        putString(KEY_URL, url)
        putString(KEY_SUBJECT, subject)
        if (text.endsWith(body)) putInt(KEY_BODY_START, text.length - body.length) else putString(KEY_BODY, body)
    }

    companion object {
        /** Saved-state key holding a [toBundle] payload. */
        const val EXTRA = "com.rrajath.grove.extra.SHARED_PAYLOAD"

        private const val KEY_TEXT = "text"
        private const val KEY_URL = "url"
        private const val KEY_SUBJECT = "subject"
        private const val KEY_BODY = "body"
        private const val KEY_BODY_START = "body_start"

        private val URL = Regex("""https?://\S+""")

        /** A URL text fragment: browsers add it to a highlight share so the link scrolls to the passage. */
        private const val TEXT_FRAGMENT = "#:~:text="
        private val WEB_ADDRESS = Regex("https?://", RegexOption.IGNORE_CASE)

        /** Opening and closing marks a browser may wrap a highlighted passage in. */
        private val QUOTE_PAIRS = listOf('"' to '"', '“' to '”', '‘' to '’')

        private fun String.normalizeLineEndings(): String = replace("\r\n", "\n").replace('\r', '\n')

        /** This text without one pair of wrapping quote marks, when it has them. */
        private fun String.unquoted(): String {
            if (length < 2) return this
            val wrapped = QUOTE_PAIRS.any { (open, close) -> first() == open && last() == close }
            return if (wrapped) substring(1, length - 1).trim() else this
        }

        /** The payload [toBundle] wrote, or null when [bundle] is null. */
        fun fromBundle(bundle: Bundle?): SharedPayload? = bundle?.let {
            val text = it.getString(KEY_TEXT).orEmpty()
            SharedPayload(
                text = text,
                url = it.getString(KEY_URL).orEmpty(),
                subject = it.getString(KEY_SUBJECT).orEmpty(),
                body = it.getString(KEY_BODY)
                    ?: text.substring(it.getInt(KEY_BODY_START, text.length).coerceIn(0, text.length)),
            )
        }

        /**
         * The payload of a text `ACTION_SEND` [intent], or null for any other
         * intent or an empty share.
         */
        fun fromSendIntent(intent: Intent?): SharedPayload? = intent
            ?.takeIf { it.action == Intent.ACTION_SEND && it.type?.startsWith("text/") == true }
            ?.let { from(subject = it.getStringExtra(Intent.EXTRA_SUBJECT), sharedText = it.getStringExtra(Intent.EXTRA_TEXT)) }
            ?.takeUnless { it.isEmpty }

        /**
         * Split an ACTION_SEND payload: the first URL becomes `%shared_url`;
         * everything else (plus the subject, e.g. a page title) is `%shared_text`.
         */
        fun from(subject: String?, sharedText: String?): SharedPayload {
            val raw = sharedText.orEmpty().trim()
            val url = URL.find(raw)?.value.orEmpty()
            val remaining = raw.replace(url, "").trim()
            val subjectText = subject?.trim().orEmpty()
            val text = listOfNotNull(subjectText.takeIf { it.isNotEmpty() }, remaining.takeIf { it.isNotEmpty() })
                .joinToString(": ")
            return SharedPayload(text = text, url = url, subject = subjectText, body = remaining)
        }
    }
}

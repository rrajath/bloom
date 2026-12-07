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
     * This payload as a [Bundle], so it can travel as an intent extra ([EXTRA])
     * and live in a `SavedStateHandle`, surviving process death instead of
     * sitting in application memory.
     */
    fun toBundle(): Bundle = Bundle().apply {
        putString(KEY_TEXT, text)
        putString(KEY_URL, url)
        putString(KEY_SUBJECT, subject)
        putString(KEY_BODY, body)
    }

    companion object {
        /** Intent extra (and saved-state key) holding a [toBundle] payload. */
        const val EXTRA = "com.rrajath.grove.extra.SHARED_PAYLOAD"

        private const val KEY_TEXT = "text"
        private const val KEY_URL = "url"
        private const val KEY_SUBJECT = "subject"
        private const val KEY_BODY = "body"

        private val URL = Regex("""https?://\S+""")

        /** The payload [toBundle] wrote, or null when [bundle] is null. */
        fun fromBundle(bundle: Bundle?): SharedPayload? = bundle?.let {
            SharedPayload(
                text = it.getString(KEY_TEXT).orEmpty(),
                url = it.getString(KEY_URL).orEmpty(),
                subject = it.getString(KEY_SUBJECT).orEmpty(),
                body = it.getString(KEY_BODY).orEmpty(),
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

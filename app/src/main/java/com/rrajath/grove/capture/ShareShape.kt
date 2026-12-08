package com.rrajath.grove.capture

/**
 * What a share is, derived from a [SharedPayload] by [SharedPayload.shape]: a link
 * (a whole page, or a highlighted passage on it) or text with no URL. The
 * default-destination writer and the share sheet preview both read this, so the
 * two can't disagree about which part is the title and which the passage.
 */
sealed interface ShareShape {
    /**
     * A share with a URL. [title] is the sharing app's subject, or a single line
     * of text that stands in for the page title; [passage] is the highlighted
     * text, with one pair of wrapping quote marks removed. Either can be null.
     */
    data class Link(val url: String, val title: String?, val passage: String?) : ShareShape

    /** A share with no URL: the sharing app's [subject] (if any) and the shared [text], line endings normalized to `\n`. */
    data class Text(val subject: String?, val text: String) : ShareShape
}

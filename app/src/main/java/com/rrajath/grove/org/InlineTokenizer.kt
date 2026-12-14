package com.rrajath.grove.org

enum class InlineType {
    TEXT, BOLD, ITALIC, UNDERLINE, STRIKETHROUGH, CODE, VERBATIM, LINK, TIMESTAMP,
}

/**
 * One inline span of a tokenized line.
 *
 * @param range char range in the source string (includes markers/brackets)
 * @param text display text (markers stripped; link label or target)
 * @param target link target (for [InlineType.LINK])
 */
data class InlineToken(
    val range: IntRange,
    val type: InlineType,
    val text: String,
    val target: String? = null,
)

/**
 * One-way tokenizer for org inline markup: used for syntax highlighting and
 * read-mode rendering only; never serialized back (the raw text is retained).
 */
object InlineTokenizer {

    // [[target][label]] or [[target]]: brackets escaped for Android's stricter ICU engine
    private val LINK = Regex("""\[\[([^\[\]]+)\](?:\[([^\[\]]+)\])?\]""")

    // Bare URLs and other schemes org recognizes unbracketed
    private val BARE_URL = Regex("""(?:https?://|mailto:|tel:|sms:|geo:|file:)[^\s\[\]<>]+""")

    // NANP phone numbers written in prose, e.g. "833-806-1627", "(833) 806-1627",
    // "+1 833-806-1627". Requires a separator between groups (never a bare digit
    // run) so dates, IDs, and other incidental numbers aren't mistaken for one.
    private val PHONE = Regex(
        """(?<![\w.])(?:\+?1[\s.-])?(?:\(\d{3}\)[\s.-]?|\d{3}[\s.-])\d{3}[\s.-]\d{4}(?!\w)"""
    )

    private val TIMESTAMP = Regex("""[<\[]\d{4}-\d{2}-\d{2}[^>\]\n]*[>\]]""")

    private fun emphasis(marker: Char): Regex {
        val m = Regex.escape(marker.toString())
        // org emphasis: marker at a boundary, content not starting/ending with whitespace
        return Regex("""(?<=^|[\s('"{>])$m([^\s$m](?:[^$m\n]*[^\s$m])?)$m(?=$|[\s.,:!?;)'"}\]<])""")
    }

    private val BOLD = emphasis('*')
    private val ITALIC = emphasis('/')
    private val UNDERLINE = emphasis('_')
    private val CODE_TILDE = emphasis('~')
    private val CODE_BACKTICK = emphasis('`')
    private val VERBATIM = emphasis('=')
    private val STRIKETHROUGH = emphasis('+')

    /** Tokenize [line] into non-overlapping spans covering the whole string. */
    fun tokenize(line: String): List<InlineToken> = tokenize(line, skipImpossiblePasses = true)

    /**
     * [skipImpossiblePasses] skips a regex pass when the characters still
     * unclaimed can't hold a match: a match may not overlap a claimed char,
     * so it needs its required character (a marker, `:`, a bracket, ten
     * digits) among the unclaimed ones. The output is the same either way
     * (`InlineTokenizerTest` checks); false exists only for that check.
     */
    internal fun tokenize(line: String, skipImpossiblePasses: Boolean): List<InlineToken> {
        val found = mutableListOf<InlineToken>()
        // Chars already claimed by an earlier (higher-priority) token: O(1)
        // overlap test instead of scanning the accumulated token list per match.
        val claimed = BooleanArray(line.length)

        // How many unclaimed chars satisfy [test], counting no further than [enough].
        fun unclaimed(enough: Int, test: (Char) -> Boolean): Boolean {
            var n = 0
            for (i in line.indices) {
                if (!claimed[i] && test(line[i]) && ++n >= enough) return true
            }
            return false
        }

        fun addAll(regex: Regex, possible: () -> Boolean, build: (MatchResult) -> InlineToken?) {
            if (skipImpossiblePasses && !possible()) return
            matches@ for (m in regex.findAll(line)) {
                for (i in m.range) if (claimed[i]) continue@matches
                build(m)?.let { token ->
                    found.add(token)
                    for (i in m.range) claimed[i] = true
                }
            }
        }

        addAll(LINK, { "[[" in line }) { m -> // i18n: org syntax
            val target = m.groupValues[1]
            val label = m.groupValues[2].takeIf { it.isNotEmpty() }
            InlineToken(m.range, InlineType.LINK, label ?: target, target)
        }
        addAll(TIMESTAMP, { unclaimed(1) { it == '<' || it == '[' } }) { m ->
            OrgTimestamp.parse(m.value)?.let {
                InlineToken(m.range, InlineType.TIMESTAMP, m.value)
            }
        }
        addAll(BARE_URL, { unclaimed(1) { it == ':' } }) { m ->
            InlineToken(m.range, InlineType.LINK, m.value, m.value)
        }
        addAll(PHONE, { unclaimed(10) { it in '0'..'9' } }) { m ->
            val (display, target) = formatPhone(m.value)
            InlineToken(m.range, InlineType.LINK, display, target)
        }
        addAll(BOLD, { unclaimed(2) { it == '*' } }) { m -> InlineToken(m.range, InlineType.BOLD, m.groupValues[1]) }
        addAll(ITALIC, { unclaimed(2) { it == '/' } }) { m -> InlineToken(m.range, InlineType.ITALIC, m.groupValues[1]) }
        addAll(UNDERLINE, { unclaimed(2) { it == '_' } }) { m -> InlineToken(m.range, InlineType.UNDERLINE, m.groupValues[1]) }
        addAll(STRIKETHROUGH, { unclaimed(2) { it == '+' } }) { m -> InlineToken(m.range, InlineType.STRIKETHROUGH, m.groupValues[1]) }
        addAll(CODE_TILDE, { unclaimed(2) { it == '~' } }) { m -> InlineToken(m.range, InlineType.CODE, m.groupValues[1]) }
        addAll(CODE_BACKTICK, { unclaimed(2) { it == '`' } }) { m -> InlineToken(m.range, InlineType.CODE, m.groupValues[1]) }
        addAll(VERBATIM, { unclaimed(2) { it == '=' } }) { m -> InlineToken(m.range, InlineType.VERBATIM, m.groupValues[1]) }

        found.sortBy { it.range.first }

        // Fill gaps with plain text tokens
        val result = mutableListOf<InlineToken>()
        var pos = 0
        for (token in found) {
            if (token.range.first > pos) {
                result.add(
                    InlineToken(pos until token.range.first, InlineType.TEXT, line.substring(pos, token.range.first))
                )
            }
            result.add(token)
            pos = token.range.last + 1
        }
        if (pos < line.length) {
            result.add(InlineToken(pos until line.length, InlineType.TEXT, line.substring(pos)))
        }
        return result
    }

    /** "833-806-1627" (or any [PHONE]-matched variant) -> ("(833) 806-1627", "tel:+18338061627"). */
    private fun formatPhone(raw: String): Pair<String, String> {
        val national = raw.filter(Char::isDigit).takeLast(10)
        val display = "(${national.substring(0, 3)}) ${national.substring(3, 6)}-${national.substring(6)}"
        return display to "tel:+1$national"
    }
}

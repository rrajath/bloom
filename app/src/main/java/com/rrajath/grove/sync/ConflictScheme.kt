package com.rrajath.grove.sync

/**
 * One sync tool's way of naming a conflict copy: the file it writes next to the original when
 * both sides changed it. Names are vault-relative paths, and a copy sits in its base's folder.
 *
 * Patterns run under Android's ICU regex engine, which rejects an unescaped literal `}` or `]`
 * that the JVM accepts; JVM tests won't catch that.
 */
interface ConflictScheme {
    /** Who made the copies this scheme recognizes. */
    val source: ConflictSource

    /** [name] as one of this tool's conflict copies, or null if it isn't one. */
    fun parse(name: String): ConflictCopy?
}

/** What raised a conflict. [label] is the tool's product name, the same in every language. */
enum class ConflictSource(val label: String) {
    SYNCTHING("Syncthing"), // i18n: product name
}

/**
 * A recognized conflict copy of [baseName]. [stamp] is `yyyy-MM-dd HH:mm:ss`, so copies of one
 * base sort oldest to newest as strings, whichever scheme matched them.
 */
data class ConflictCopy(
    val source: ConflictSource,
    val baseName: String,
    val stamp: String,
) {
    /** Human-readable "when" of the copy: `2025-06-11 14:32`. */
    val label: String get() = stamp.substringBeforeLast(':')
}

/**
 * Syncthing keeps the newer content in place and writes the loser as
 * `name.sync-conflict-YYYYMMDD-HHMMSS-DEVICEID.org` in the same directory. The `(.+)` head
 * spans the directory prefix too, so `projects/acme.sync-conflict-….org` maps back to
 * `projects/acme.org` in its own directory.
 */
object SyncthingScheme : ConflictScheme {
    override val source = ConflictSource.SYNCTHING

    private val PATTERN =
        Regex("""^(.+)\.sync-conflict-(\d{4})(\d{2})(\d{2})-(\d{2})(\d{2})(\d{2})-([A-Za-z0-9]+)(\.[^./]+)?$""")

    override fun parse(name: String): ConflictCopy? {
        val g = PATTERN.matchEntire(name)?.groupValues ?: return null
        return ConflictCopy(
            source = source,
            baseName = g[1] + g[9],
            stamp = "${g[2]}-${g[3]}-${g[4]} ${g[5]}:${g[6]}:${g[7]}",
        )
    }
}

/** The schemes a kind of vault recognizes, run together over each listing. */
open class ConflictSchemes(private val schemes: List<ConflictScheme>) {

    /** [name] as a conflict copy of any of these tools, or null. */
    fun parse(name: String): ConflictCopy? = schemes.firstNotNullOfOrNull { it.parse(name) }

    fun isConflictFile(name: String): Boolean = parse(name) != null

    /** Base notebook file name a conflict copy belongs to, or null. */
    fun baseName(conflictFileName: String): String? = parse(conflictFileName)?.baseName

    /** Human-readable "when" of a conflict copy, or its name when no scheme matches. */
    fun label(conflictFileName: String): String = parse(conflictFileName)?.label ?: conflictFileName

    /** What made [conflictFileName], or null when no scheme matches. */
    fun source(conflictFileName: String): ConflictSource? = parse(conflictFileName)?.source

    /**
     * Map of base file → conflict copy for every base that has one, in name order.
     * If several copies exist, the newest wins (the later name on a tie).
     */
    fun detect(names: List<String>): Map<String, String> {
        val newest = LinkedHashMap<String, Pair<String, String>>() // base -> (stamp, copy)
        for (name in names.sorted()) {
            val copy = parse(name) ?: continue
            val best = newest[copy.baseName]
            if (best == null || copy.stamp >= best.first) newest[copy.baseName] = copy.stamp to name
        }
        return newest.mapValues { it.value.second }
    }
}

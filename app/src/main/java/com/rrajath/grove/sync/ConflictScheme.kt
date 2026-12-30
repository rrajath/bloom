package com.rrajath.grove.sync

import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * One sync tool's way of naming a conflict copy: the file it writes next to the original when
 * both sides changed it. Names are vault-relative paths, and a copy sits in its base's folder.
 *
 * Patterns run under Android's ICU regex engine, which rejects an unescaped literal `}` or `]`
 * that the JVM accepts; JVM tests won't catch that.
 *
 * Every name in a listing goes through every scheme, and almost none is a copy, so each looks for its
 * marker text before it runs a pattern.
 */
interface ConflictScheme {
    /** Who made the copies this scheme recognizes. */
    val source: ConflictSource

    /** [name] as one of this tool's conflict copies, or null if it isn't one. */
    fun parse(name: String): ConflictCopy?
}

/**
 * What raised a conflict. [label] is the tool's product name, the same in every language, or null
 * for one this app found itself while syncing with a server.
 */
enum class ConflictSource(val label: String?) {
    SYNCTHING("Syncthing"), // i18n: product name
    NEXTCLOUD("Nextcloud"), // i18n: product name
    SEAFILE("Seafile"), // i18n: product name
    SERVER_SYNC(null),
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
        if (".sync-conflict-" !in name) return null
        val g = PATTERN.matchEntire(name)?.groupValues ?: return null
        return ConflictCopy(
            source = source,
            baseName = g[1] + g[9],
            stamp = "${g[2]}-${g[3]}-${g[4]} ${g[5]}:${g[6]}:${g[7]}",
        )
    }
}

/**
 * Nextcloud's desktop client: `name (conflicted copy [<user> ]YYYY-MM-DD HHMMSS).org`, where the
 * user name may contain spaces, and its older `name_conflict-YYYYMMDD-HHMMSS.org`.
 */
object NextcloudScheme : ConflictScheme {
    override val source = ConflictSource.NEXTCLOUD

    private val CURRENT = Regex(
        """^(.+) \(conflicted copy (?:[^/]+? )?(\d{4})-(\d{2})-(\d{2}) (\d{2})(\d{2})(\d{2})\)(\.[^./]+)?$""", // i18n: Nextcloud's file name
    )
    private val LEGACY = Regex("""^(.+)_conflict-(\d{4})(\d{2})(\d{2})-(\d{2})(\d{2})(\d{2})(\.[^./]+)?$""")

    override fun parse(name: String): ConflictCopy? {
        val match = when {
            " (conflicted copy " in name -> CURRENT.matchEntire(name) ?: LEGACY.matchEntire(name) // i18n: Nextcloud's file name
            "_conflict-" in name -> LEGACY.matchEntire(name)
            else -> null
        }
        val g = match?.groupValues ?: return null
        return ConflictCopy(source, g[1] + g[8], "${g[2]}-${g[3]}-${g[4]} ${g[5]}:${g[6]}:${g[7]}")
    }
}

/**
 * Seafile's desktop client: `name (SFConflict <user> YYYY-MM-DD-HH-MM-SS).org`, without the user
 * when the server didn't say who made the change.
 */
object SeafileScheme : ConflictScheme {
    override val source = ConflictSource.SEAFILE

    private val PATTERN = Regex(
        """^(.+) \(SFConflict (?:[^\s/]+ )?(\d{4})-(\d{2})-(\d{2})-(\d{2})-(\d{2})-(\d{2})\)(\.[^./]+)?$""", // i18n: Seafile's file name
    )

    override fun parse(name: String): ConflictCopy? {
        if (" (SFConflict " !in name) return null
        val g = PATTERN.matchEntire(name)?.groupValues ?: return null
        return ConflictCopy(source, g[1] + g[8], "${g[2]}-${g[3]}-${g[4]} ${g[5]}:${g[6]}:${g[7]}")
    }
}

/**
 * This app's own copies: `name.bloom-conflict-YYYYMMDD-HHMMSS.org`, the server's version beside a
 * file that changed on both sides. They exist only in a remote vault's working copy: sync never sends
 * one to the server or fetches one from it.
 */
object ServerSyncScheme : ConflictScheme {
    override val source = ConflictSource.SERVER_SYNC

    private val PATTERN =
        Regex("""^(.+)\.bloom-conflict-(\d{4})(\d{2})(\d{2})-(\d{2})(\d{2})(\d{2})(\.[^./]+)?$""")
    private val STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT)

    override fun parse(name: String): ConflictCopy? {
        if (".bloom-conflict-" !in name) return null
        val g = PATTERN.matchEntire(name)?.groupValues ?: return null
        return ConflictCopy(source, g[1] + g[8], "${g[2]}-${g[3]}-${g[4]} ${g[5]}:${g[6]}:${g[7]}")
    }

    /** The name of a copy of [baseName] made at [time]. */
    fun copyName(baseName: String, time: LocalDateTime): String {
        val leaf = baseName.substringAfterLast('/')
        val extension = leaf.lastIndexOf('.').takeIf { it in 1 until leaf.lastIndex }?.let(leaf::substring).orEmpty()
        return "${baseName.removeSuffix(extension)}.bloom-conflict-${STAMP.format(time)}$extension"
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

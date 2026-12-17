package com.rrajath.grove.linkednotes

import com.rrajath.grove.org.OrgDocument
import com.rrajath.grove.org.OrgHeadline

/** Org-roam's exclusion property. */
private const val ROAM_EXCLUDE = "ROAM_EXCLUDE" // i18n: org property name, never translated

/**
 * Whether a `ROAM_EXCLUDE` value excludes: org-roam treats any non-nil value
 * as set, and org reads a blank value or the literal `nil` as unset.
 */
internal fun isRoamExcludeValue(value: String?): Boolean =
    value != null && value.isNotBlank() && value.trim() != "nil"

/** The heading's own `ROAM_EXCLUDE` is set (not inherited; the index folds in the file's). */
fun OrgHeadline.roamExcluded(): Boolean =
    isRoamExcludeValue(properties.entries.firstOrNull { it.key.equals(ROAM_EXCLUDE, ignoreCase = true) }?.value)

/** The file-level `ROAM_EXCLUDE` (in the leading property drawer) is set; it excludes the whole file. */
fun OrgDocument.fileRoamExcluded(): Boolean =
    isRoamExcludeValue(filePropertyDrawer.firstOrNull { it.first.equals(":$ROAM_EXCLUDE:", ignoreCase = true) }?.second)

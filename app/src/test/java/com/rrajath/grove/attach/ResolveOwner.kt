package com.rrajath.grove.attach

import com.rrajath.grove.org.OrgDocument

/**
 * The owner for a cursor at character [offset] in this document's text; see
 * [resolveOwnerAtLine].
 */
internal fun resolveOwner(doc: OrgDocument, offset: Int): AttachOwner =
    resolveOwnerAtLine(doc, lineOfOffset(doc.text, offset))

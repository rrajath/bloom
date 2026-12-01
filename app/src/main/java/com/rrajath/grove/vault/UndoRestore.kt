package com.rrajath.grove.vault

/** One file an undoable action rewrote: undo writes [before] back only while the file still reads [after]. */
data class UndoFile(val fileName: String, val before: String, val after: String?)

/**
 * Puts every [files]' `before` back, but only when each file still holds the
 * `after` the action left: a sync or another edit since then would otherwise
 * be silently lost. All or nothing; false when any file changed (nothing is
 * written). Call under [Vault.withWriteLock], so nothing lands between the
 * check and the writes.
 */
suspend fun Vault.restoreUnchanged(files: List<UndoFile>): Boolean {
    if (files.any { open(it.fileName)?.text != it.after }) return false
    files.forEach { save(it.fileName, it.before) }
    return true
}

/** [UndoFile]s for [before] texts, stamped with what each file holds now. Call under the write lock, right after the action's writes. */
suspend fun Vault.undoFilesNow(before: List<Pair<String, String>>): List<UndoFile> =
    before.map { (name, text) -> UndoFile(name, text, open(name)?.text) }

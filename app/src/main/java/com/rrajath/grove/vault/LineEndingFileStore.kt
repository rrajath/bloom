package com.rrajath.grove.vault

import java.util.concurrent.ConcurrentHashMap

/**
 * Normalizes line endings at the vault boundary. Everything above the store
 * (parser, editor, index, mutations) assumes `\n`; a file saved with Windows
 * CRLF endings would otherwise leave a `\r` on every line, which defeats the
 * parser's `matchEntire` regexes (no headlines, empty property drawers) and
 * shifts the editor's syntax highlighting one character per line.
 *
 * [read] returns `\n`-only text and remembers which files were CRLF; [write]
 * converts back for those files, so editing a CRLF file in the app doesn't
 * rewrite every line of it on the desktop side. A file is CRLF when its first
 * line ends in `\r\n` (the same first-terminator rule Emacs uses). Writes to
 * any other file are normalized to `\n`, so pasted or shared CRLF text can't
 * leave mixed endings behind.
 *
 * A UTF-8 byte-order mark gets the same treatment: [read] drops it (it would
 * otherwise sit in front of line 0 and hide a first `* heading` or `#+TITLE:`
 * from the parser) and [write] puts it back for the files that had one.
 */
class LineEndingFileStore(private val delegate: FileStore) : FileStore by delegate {

    private val crlf: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val bom: MutableSet<String> = ConcurrentHashMap.newKeySet()

    override suspend fun read(name: String): String {
        val raw = delegate.read(name)
        if (isCrlf(raw)) crlf.add(name) else crlf.remove(name)
        val hasBom = raw.startsWith(BOM)
        if (hasBom) bom.add(name) else bom.remove(name)
        return normalizeLineEndings(if (hasBom) raw.substring(1) else raw)
    }

    override suspend fun write(name: String, content: String) {
        val lf = normalizeLineEndings(content.removePrefix(BOM))
        val ended = if (name in crlf) lf.replace("\n", "\r\n") else lf
        delegate.write(name, if (name in bom) BOM + ended else ended)
    }

    override suspend fun rename(oldName: String, newName: String): Boolean {
        val renamed = delegate.rename(oldName, newName)
        if (renamed && crlf.remove(oldName)) crlf.add(newName)
        if (renamed && bom.remove(oldName)) bom.add(newName)
        return renamed
    }

    override suspend fun delete(name: String): Boolean {
        crlf.remove(name)
        bom.remove(name)
        return delegate.delete(name)
    }

    private companion object {
        const val BOM = "\uFEFF"
    }

    private fun isCrlf(text: String): Boolean {
        val nl = text.indexOf('\n')
        return nl > 0 && text[nl - 1] == '\r'
    }
}

/** [text] with every `\r\n` turned into `\n`. */
internal fun normalizeLineEndings(text: String): String =
    if ('\r' in text) text.replace("\r\n", "\n") else text

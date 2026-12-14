package com.rrajath.grove.docs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DocRefsTest {

    private fun tokens(md: String) = DocRefExtractor.extract(md).map { it.token }

    @Test
    fun `org syntax and values are not references`() {
        val md = """
            Use `#+TITLE:` and `SCHEDULED: <2026-01-01>` and `:PROPERTIES:` drawers.
            Keywords `TODO`, `DONE`, `IO`, values `true`, `10 s`, `[[file:a.org]]`.
        """.trimIndent()
        assertEquals(emptyList<String>(), tokens(md))
    }

    @Test
    fun `shell commands inline and in fences are not references`() {
        val md = """
            Run `./gradlew testDebugUnitTest --tests "*Foo"` or `npm run dev`.
            ```bash
            ./gradlew :app:verifyRoborazziDebug `sync/Gone.kt`
            scripts/release.sh
            ```
            See `scripts/release-smoke.sh`.
        """.trimIndent()
        assertEquals(listOf("scripts/release-smoke.sh"), tokens(md))
    }

    @Test
    fun `device paths, urls and placeholders are not references`() {
        val md = "`/sdcard/Download/Bloom/`, `grove://note/x`, `~/seafile-test/`, `res/values/strings_<area>.xml`, `docs/**/*.md`"
        assertEquals(emptyList<String>(), tokens(md))
    }

    @Test
    fun `paths and symbols are classified`() {
        val refs = DocRefExtractor.extract("`sync/SyncEngine.kt` in `ui/nav/` calls `Vault.withWriteLock` and `SyncEngine` via `Routes.NOTE()`.")
        assertEquals(
            listOf(
                DocRef(1, "sync/SyncEngine.kt", DocRef.Kind.PATH),
                DocRef(1, "ui/nav/", DocRef.Kind.PATH),
                DocRef(1, "Vault.withWriteLock", DocRef.Kind.SYMBOL),
                DocRef(1, "SyncEngine", DocRef.Kind.SYMBOL),
                DocRef(1, "Routes.NOTE()", DocRef.Kind.SYMBOL),
            ),
            refs,
        )
        assertEquals("Routes" to "NOTE", DocRefExtractor.symbolParts("Routes.NOTE()"))
    }

    @Test
    fun `bare file names and format codes`() {
        val refs = DocRefExtractor.extract("`Vault.kt`, `AndroidManifest.xml`, `Mo`, `Nh`, `EEEMMMd`, `Routes.kt`")
        assertEquals(
            listOf(
                DocRef(1, "Vault.kt", DocRef.Kind.FILE),
                DocRef(1, "AndroidManifest.xml", DocRef.Kind.FILE),
                DocRef(1, "Routes.kt", DocRef.Kind.FILE),
            ),
            refs,
        )
    }

    @Test
    fun `extension members resolve from any file`() {
        val index = DeclarationIndex.ofSources(
            mapOf(
                "Vault.kt" to "class Vault",
                "UndoRestore.kt" to "suspend fun Vault.restoreUnchanged(files: List<String>): Boolean = true",
                "Clock.kt" to "val OrgDocument.clockSummary: ClockSummary get() = TODO()",
                "OrgDocument.kt" to "data class OrgDocument(val text: String)",
            ),
        )
        assertTrue(index.resolves("Vault", "restoreUnchanged"))
        assertTrue(index.resolves("OrgDocument", "clockSummary"))
        assertFalse(index.resolves("OrgDocument", "restoreUnchanged"))
    }

    @Test
    fun `opt-out marker skips the whole line`() {
        val md = """
            `old/Removed.kt` was deleted. ${DocRefExtractor.OPT_OUT}
            `kept/Here.kt`
        """.trimIndent()
        assertEquals(listOf(DocRef(2, "kept/Here.kt", DocRef.Kind.PATH)), DocRefExtractor.extract(md))
    }

    @Test
    fun `double-backtick spans are skipped`() {
        assertEquals(emptyList<String>(), tokens("A cell like `` `icon/`, `whatsnew/` `` stays literal."))
    }

    @Test
    fun `Type member resolves only when declared in the same file`() {
        val index = DeclarationIndex.ofSources(
            mapOf(
                "Vault.kt" to "class Vault {\n    suspend fun <T> withWriteLock(block: () -> T): T = block()\n}",
                "Other.kt" to "fun unrelated() = Unit",
            ),
        )
        assertTrue(index.resolves("Vault", "withWriteLock"))
        assertTrue(index.resolves("Vault", null))
        assertFalse(index.resolves("Vault", "unrelated"))
        assertFalse(index.resolves("Gone", null))
    }

    @Test
    fun `extension and top-level functions are found`() {
        val names = DeclarationIndex.declaredNames(
            """
            fun SettingSpec.labelString(res: Resources): String = ""
            fun <T> Flow<List<T>>.firstPage(): Flow<T> = TODO()
            internal fun String?.orBlank() = this ?: ""
            fun topLevel() = 1
            val WHOLE_FILE_LINE_LIMIT = 1000
            typealias NoteId = String
            fun interface Handler { fun handle() }
            object Routes { const val NOTE = "note" }
            """.trimIndent(),
        )
        assertTrue(
            names.containsAll(
                listOf("labelString", "firstPage", "orBlank", "topLevel", "WHOLE_FILE_LINE_LIMIT", "NoteId", "Handler", "handle", "Routes", "NOTE"),
            ),
        )
        assertFalse("receiver types are not declarations", "SettingSpec" in names || "Flow" in names)
    }

    @Test
    fun `enum entries are declared`() {
        val index = DeclarationIndex.ofSources(
            mapOf("SyncState.kt" to "enum class SyncState {\n    Idle,\n    Checking(1),\n    Done;\n}"),
        )
        assertTrue(index.resolves("SyncState", "Idle"))
        assertTrue(index.resolves("SyncState", "Checking"))
        assertTrue(index.resolves("SyncState", "Done"))
    }
}

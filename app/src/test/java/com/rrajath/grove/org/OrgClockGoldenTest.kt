package com.rrajath.grove.org

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Bloom's clock edits against Org's own, byte for byte. Each case in
 * `golden/clock/` names its edits in `# ops:` / `# options:` header comments;
 * `scripts/clock-goldens.el` ran them through Org 9.8.10 (in [ZONE], C locale)
 * to write `NAME.expected.org`, and this test runs them through [OrgMutations].
 */
class OrgClockGoldenTest {

    private val keywords = OrgKeywords.parse("TODO NEXT | DONE")

    private fun resource(name: String): String =
        javaClass.getResourceAsStream("/golden/clock/$name")!!.readBytes().toString(Charsets.UTF_8)

    private fun header(text: String, key: String): String? =
        Regex("^# $key: (.*)$", RegexOption.MULTILINE).find(text)?.groupValues?.get(1)

    private fun time(s: String) = LocalDateTime.parse(s)

    /** The case's ops, with `in` closing whatever runs first, as `org-clock-in` does. */
    private fun run(text: String): String {
        val options = header(text, "options")?.split(' ').orEmpty()
        val removeZero = "remove-zero" in options
        var doc = OrgParser.parse(text, keywords)
        fun running() = doc.headlines.first { doc.runningClock(it) != null }
        fun apply(newText: String?) {
            doc = OrgParser.parse(newText!!, keywords)
        }
        for (op in header(text, "ops")!!.split('|').map { it.trim() }) {
            val parts = op.split(' ')
            when (parts[0]) {
                "in" -> {
                    val at = time(parts[2])
                    doc.headlines.firstOrNull { doc.runningClock(it) != null }
                        ?.let { apply(OrgMutations.clockOut(doc, it, at, removeZero, zone = ZONE)) }
                    apply(OrgMutations.clockIn(doc, doc.headlines.first { it.title == parts[1] }, at)?.text)
                }
                "out" -> apply(OrgMutations.clockOut(doc, running(), time(parts[1]), removeZero, zone = ZONE))
                "cancel" -> apply(OrgMutations.cancelClock(doc, running()))
                else -> error("bad op $op")
            }
        }
        return doc.text
    }

    @Test
    fun `clock edits match what Org writes`() {
        for (name in CASES) {
            val input = resource("$name.org")
            assertEquals("golden case $name", resource("$name.expected.org"), run(input))
        }
    }

    @Test
    fun `every golden case still round-trips through the parser`() {
        for (name in CASES) {
            val expected = resource("$name.expected.org")
            assertEquals(name, expected, OrgParser.parse(expected, keywords).serialize())
        }
    }

    /**
     * Deviation E2, documented rather than matched: clocking in on a heading
     * whose clock is still open. Org with `org-clock-in-resume nil` (its
     * default) writes a second open CLOCK line above the first; Bloom resumes
     * the open line and changes nothing, so the file never holds two open
     * clocks on one heading.
     */
    @Test
    fun `clocking in on an open clock resumes it where Org writes a second line (E2)`() {
        val input = resource("resume-open-clock.org")
        val org = resource("resume-open-clock.expected.org")
        assertEquals("Org's golden has two open CLOCK lines", 2, Regex("^CLOCK: \\[[^\\]]*\\]$", RegexOption.MULTILINE).findAll(org).count())

        val doc = OrgParser.parse(input, keywords)
        val result = OrgMutations.clockIn(doc, doc.headlines.single { it.title == "Task" }, time("2026-10-30T10:00"))
        assertNull("Bloom resumes the open clock: nothing to write", result)
        assertNotEquals(org, input)
    }

    /**
     * A documented deviation: clock in then cancel on the last heading of a file
     * with no trailing newline. Org's clock-in adds a newline at EOF that the
     * cancel leaves behind; Bloom gives back the file byte for byte.
     */
    @Test
    fun `cancel at the end of a file without a newline restores it, where Org adds one`() {
        val input = resource("cancel-eof-no-newline.org")
        assertEquals(input + "\n", resource("cancel-eof-no-newline.expected.org"))
        assertEquals(input, run(input))
    }

    private companion object {
        val ZONE: ZoneId = ZoneId.of("America/New_York")

        val CASES = listOf(
            "adapt-indentation",
            "cancel-blank-line-drawer",
            "cancel-child-heading",
            "cancel-drops-drawer",
            "cancel-indented-drawer",
            "cancel-keeps-drawer",
            "dst-spring-forward",
            "existing-logbook",
            "long-clock",
            "no-drawer",
            "planning-only",
            "properties",
            "switch-task",
            "zero-kept",
            "zero-removed",
            "zero-removed-drawer-stays",
        )
    }
}

package com.rrajath.grove.org

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CookieRecountTest {

    /** The text after an action that replaced [old] with [new] in [before]. */
    private fun act(before: String, old: String, new: String): String {
        check(old in before)
        return CookieRecount.recount(OrgParser.parse(before), before.replaceFirst(old, new))
    }

    private fun recounted(before: String, after: String) =
        CookieRecount.recount(OrgParser.parse(before), after)

    private fun firstLine(text: String) = text.substringBefore('\n')

    @Test
    fun `direct TODO children are counted, not plain or deeper headings`() {
        val before = "* Example [/]\n** TODO One\n*** TODO Deep\n** TODO Two\n** Plain\n"
        assertEquals("* Example [1/2]", firstLine(act(before, "** TODO One", "** DONE One")))
    }

    @Test
    fun `any done-type keyword counts as done`() {
        val before = "* Example [/]\n** TODO One\n"
        assertEquals("* Example [1/1]", firstLine(act(before, "TODO", "CANCELLED")))
    }

    @Test
    fun `the parent keeps its own keyword`() {
        val before = "* TODO Example [1/2]\n** DONE One\n** TODO Two\n"
        assertEquals("* TODO Example [2/2]", firstLine(act(before, "** TODO Two", "** DONE Two")))
    }

    @Test
    fun `body checkboxes are counted when there are no TODO children`() {
        val before = "* Shopping [/]\n- [ ] milk\n  - [ ] nested\n- [ ] eggs\n\n- [-] bread\n** Plain child\n- [ ] not mine\n"
        assertEquals("* Shopping [1/3]", firstLine(act(before, "- [ ] milk", "- [X] milk")))
    }

    @Test
    fun `source blocks are skipped, drawers and quote blocks are counted`() {
        val before = "* S [/]\n:NOTES:\n- [ ] in drawer\n:END:\n#+begin_quote\n- [ ] quoted\n#+end_quote\n" +
            "#+begin_src org\n- [ ] code\n#+end_src\n1. [@3] [ ] numbered\n"
        assertEquals("* S [1/3]", firstLine(act(before, "- [ ] quoted", "- [X] quoted")))
    }

    @Test
    fun `a lowercase x is not a checkbox to Org`() {
        val before = "* S [/]\n- [ ] one\n- [x] two\n"
        assertEquals("* S [1/1]", firstLine(act(before, "- [ ] one", "- [X] one")))
    }

    @Test
    fun `TODO children win over checkboxes`() {
        val before = "* E [/]\n- [ ] box\n** TODO One\n"
        assertEquals("* E [1/1]", firstLine(act(before, "TODO", "DONE")))
        assertEquals("* E [/]", firstLine(act(before, "[ ]", "[X]")))
    }

    @Test
    fun `COOKIE_DATA selects checkboxes or subtasks`() {
        val boxes = "* E [/]\n:PROPERTIES:\n:COOKIE_DATA: checkbox\n:END:\n- [ ] box\n** TODO One\n"
        assertEquals("* E [1/1]", firstLine(act(boxes, "[ ]", "[X]")))
        assertEquals("* E [/]", firstLine(act(boxes, "** TODO", "** DONE")))

        val todo = "* E [/]\n:PROPERTIES:\n:cookie_data: todo\n:END:\n- [ ] box\n** TODO One\n"
        assertEquals("* E [/]", firstLine(act(todo, "[ ]", "[X]")))
        assertEquals("* E [1/1]", firstLine(act(todo, "** TODO", "** DONE")))
    }

    @Test
    fun `recursive, own or inherited, is left alone`() {
        val own = "* E [0/1]\n:PROPERTIES:\n:COOKIE_DATA: todo recursive\n:END:\n** TODO One\n"
        assertEquals("* E [0/1]", firstLine(act(own, "** TODO", "** DONE")))

        val inherited = "* Top\n:PROPERTIES:\n:COOKIE_DATA: recursive\n:END:\n** E [0/1]\n*** TODO One\n"
        val after = inherited.replace("*** TODO", "*** DONE")
        assertEquals(after, recounted(inherited, after))
    }

    @Test
    fun `removing the last counted item leaves zero`() {
        val before = "* A [1/1]\n** DONE One\n* B [100%]\n- [X] box\n"
        assertEquals("* A [0/0]\n* B [0%]\n", recounted(before, "* A [1/1]\n* B [100%]\n"))
    }

    @Test
    fun `percentages round down and every cookie is rewritten, none added`() {
        val before = "* A [%] [/]\n** DONE 1\n** TODO 2\n** TODO 3\n"
        assertEquals("* A [66%] [2/3]", firstLine(act(before, "** TODO 2", "** DONE 2")))

        val bare = "* A\n** TODO 1\n"
        assertEquals("* A\n** DONE 1\n", act(bare, "TODO", "DONE"))
    }

    @Test
    fun `an unrelated stale cookie stays`() {
        val before = "* Stale [5/9]\n** TODO x\n* Live [/]\n** TODO y\n"
        assertEquals("* Stale [5/9]\n** TODO x\n* Live [1/1]\n** DONE y\n", act(before, "TODO y", "DONE y"))
    }

    @Test
    fun `refiling updates the old and the new parent`() {
        val before = "* From [0/2]\n** TODO a\n** TODO b\n* To [0/0]\n"
        val after = "* From [0/2]\n** TODO b\n* To [0/0]\n** TODO a\n"
        assertEquals("* From [0/1]\n** TODO b\n* To [0/1]\n** TODO a\n", recounted(before, after))
    }

    @Test
    fun `a moved, promoted or renamed heading keeps its stale cookie`() {
        val before = "* P\n** Sub [5/9]\n*** TODO x\n* Q\n"
        for (after in listOf(
            "* P\n* Q\n** Sub [5/9]\n*** TODO x\n",
            "* P\n* Sub [5/9]\n** TODO x\n* Q\n",
            "* P\n** Renamed [5/9]\n*** TODO x\n* Q\n",
            "* Renamed\n** Sub [5/9]\n*** TODO x\n* Q\n",
        )) assertEquals(after, recounted(before, after))
    }

    @Test
    fun `a moved heading whose items changed is recounted`() {
        val before = "* P\n** Sub [0/1]\n*** TODO x\n* Q\n"
        val after = "* P\n* Q\n** Sub [0/1]\n*** DONE x\n"
        assertEquals("* P\n* Q\n** Sub [1/1]\n*** DONE x\n", recounted(before, after))
    }

    @Test
    fun `a captured heading is filled only when it has something to count`() {
        assertEquals("* New [/]\n", recounted("", "* New [/]\n"))
        assertEquals("* New [0/1]\n** TODO a\n", recounted("", "* New [/]\n** TODO a\n"))
    }

    @Test
    fun `duplicate titles are matched in order`() {
        val before = "* M [0/1]\n** TODO a\n* M [0/1]\n** TODO b\n"
        assertEquals(
            "* M [0/1]\n** TODO a\n* M [1/1]\n** DONE b\n",
            act(before, "TODO b", "DONE b"),
        )
    }

    @Test
    fun `cookies in links and code are prose`() {
        val before = "* See [[id:x][1/2]] =[/]= [/]\n** TODO a\n"
        assertEquals("* See [[id:x][1/2]] =[/]= [1/1]", firstLine(act(before, "TODO", "DONE")))
    }

    @Test
    fun `only cookie text in heading lines changes`() {
        val before = "#+title: t [/]\n* TODO [#A] One [/] two [%]   :tag:\nSCHEDULED: <2027-01-01 Fri>\n" +
            "body [1/9]\n- [ ] box\n** TODO c\n"
        val after = before.replace("** TODO c", "** DONE c")
        val result = recounted(before, after)

        val cookie = Regex("""\[(\d*%|\d*/\d*)]""")
        val was = after.split('\n')
        val now = result.split('\n')
        assertEquals(was.size, now.size)
        was.indices.forEach { i ->
            if (was[i].startsWith("*")) {
                assertEquals(was[i].replace(cookie, "#"), now[i].replace(cookie, "#"))
            } else {
                assertEquals(was[i], now[i])
            }
        }
        assertEquals("* TODO [#A] One [1/1] two [100%]   :tag:", now[1])
    }

    @Test
    fun `the file's own keywords decide what is done`() {
        val keywords = OrgKeywords.parse("OPEN | SHIPPED")
        val before = "* E [/]\n** OPEN a\n"
        val after = before.replace("OPEN", "SHIPPED")
        assertEquals(
            "* E [1/1]\n** SHIPPED a\n",
            CookieRecount.recount(OrgParser.parse(before, keywords), after),
        )
    }

    @Test
    fun `two blank lines end a list, one does not`() {
        val before = "* S [/]\n- outer\n\n  - [ ] nested\n\n\n  - [ ] new list\n"
        assertEquals("* S [1/1]", firstLine(act(before, "- [ ] new", "- [X] new")))
    }

    @Test
    fun `renamed headings are told apart by the items under them`() {
        val before = "* A [9/9]\n- [ ] a\n* B [9/9]\n- [X] b\n"
        val after = "* B2 [9/9]\n- [X] b\n* A2 [9/9]\n- [ ] a\n"
        assertEquals(after, recounted(before, after))
    }

    @Test
    fun `of two moved headings with one title, each keeps its own counts`() {
        val before = "* P\n** M [9/9]\n*** TODO a\n* Q\n** M [9/9]\n*** DONE b\n"
        val after = "* R\n** M [9/9]\n*** DONE b\n** M [9/9]\n*** TODO a\n"
        assertEquals(after, recounted(before, after))
    }

    @Test
    fun `a cookie in any heading form is still recounted`() {
        val forms = listOf(
            "* [/] Example", "* TODO Example [/]", "* TODO [#A] Example [/] :tag:", "*** Example [%]",
            "* COMMENT Example [/]", "* Example [1/9][%]",
        )
        for (head in forms) {
            val child = "*".repeat(head.takeWhile { it == '*' }.length + 1)
            val before = "$head\n$child TODO One\n"
            assertNotEquals(head, head, firstLine(act(before, "$child TODO", "$child DONE")))
        }
    }

    /**
     * [CookieRecount.recount] skips files that [StatisticsCookies.mayBeInHeadings] rules out, so the
     * guard must never miss a cookie the parser finds in a title.
     */
    @Test
    fun `the heading guard never misses a cookie the parser finds in a title`() {
        val golden = File(javaClass.getResource("/golden")!!.toURI()).walk()
            .filter { it.isFile && it.name.endsWith(".org") }
            .map { it.path to it.readText() }
        val synthetic = listOf(
            "* A [/]", "* A\n** B [1/2]\n", "* A [%]\r\n** TODO b\r\n", "Intro [1/2]\n* A\n*** Deep [50%] :t:\n",
            "* =code [1/2]= [/]\n", "* [[file:x.org][Link [1/2]]] [%]\n", "\n\n* A [3/3]",
        ).map { it to it }
        for ((name, text) in golden + synthetic) {
            val inTitles = OrgParser.parse(text).headlines.any { StatisticsCookies.ranges(it.title).isNotEmpty() }
            if (inTitles) assertTrue(name, StatisticsCookies.mayBeInHeadings(text))
        }
    }

    @Test
    fun `cookie text only in the body doesn't pass the heading guard`() {
        val text = "#+TITLE: Plan [1/2]\n* Notes\nSee [1/2] and [50%].\n - * [1/2]\n| a | [%] |\n"
        assertFalse(StatisticsCookies.mayBeInHeadings(text))
        assertEquals(text.replace("Notes", "Notes!"), recounted(text, text.replace("Notes", "Notes!")))
    }
}

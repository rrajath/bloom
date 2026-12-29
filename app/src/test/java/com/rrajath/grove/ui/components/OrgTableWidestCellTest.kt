package com.rrajath.grove.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.random.Random

/** [widestCell] skips cells by their raw length. The invariant: it picks what reading every cell would. */
class OrgTableWidestCellTest {

    @Test
    fun `skipping cells never changes the pick`() {
        val parts = listOf(
            "a", "Revenue", " ", "833-806-1627", "(833)806-1627", "+1 833-806-1627", "[[id:x][label]]", "[[target]]",
            "*bold*", "/it/", "=v=", "[2026-12-29 Tue]", "https://a.b/c", "_", "12",
        )
        val random = Random(7)
        repeat(20_000) {
            val rows = List(random.nextInt(1, 8)) {
                listOf("other", List(random.nextInt(0, 5)) { parts[random.nextInt(parts.size)] }.joinToString(random.nextInt(2).let { if (it == 0) " " else "" }))
            }
            assertEquals(rows.toString(), rows.maxBy { orgInlinePlainText(it[1]).length }[1], widestCell(rows, 1))
        }
    }

    @Test
    fun `a table without such rows has no widest cell`() = assertNull(widestCell(emptyList(), 0))
}

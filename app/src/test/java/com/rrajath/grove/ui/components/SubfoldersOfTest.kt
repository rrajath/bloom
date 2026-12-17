package com.rrajath.grove.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

/** [subfoldersOf]: the folder list a [DirectoryField] with a root offers. */
class SubfoldersOfTest {

    private val dirs = listOf("journal", "org-roam", "org-roam/daily", "org-roam/refs/books", "org-roam2", "org-roam2/x")

    @Test
    fun `an empty root keeps every folder`() {
        assertEquals(dirs, subfoldersOf("", dirs))
    }

    @Test
    fun `a root keeps only folders under it, relative to it, matching whole segments`() {
        assertEquals(listOf("daily", "refs/books"), subfoldersOf("org-roam", dirs))
        assertEquals(listOf("daily", "refs/books"), subfoldersOf("/org-roam/", dirs))
    }

    @Test
    fun `a root with no folders under it, or not in the vault yet, offers nothing`() {
        assertEquals(emptyList<String>(), subfoldersOf("journal", dirs))
        assertEquals(emptyList<String>(), subfoldersOf("custom", dirs))
    }
}

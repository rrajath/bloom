package com.rrajath.grove.widget

import androidx.glance.action.ActionParameters
import com.rrajath.grove.ui.agenda.calendar.CalendarProjection
import androidx.glance.appwidget.AppWidgetId
import androidx.test.core.app.ApplicationProvider
import com.rrajath.grove.search.NoteMeta
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.testing.TestGroveApplication
import com.rrajath.grove.vault.TestVaultHook
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate

/**
 * A calendar day-list checkbox drives the same [MarkDoneAction] the Agenda widget
 * does (task 5.2). Asserts the vault file's bytes: the source of truth.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestGroveApplication::class, sdk = [34])
class CalendarWidgetMarkDoneTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val today = LocalDate.of(2026, 11, 29)
    private val day = LocalDate.of(2026, 12, 3)
    private lateinit var file: File

    private val original = listOf(
        "#+TITLE: Work",
        "* TODO Morning park run",
        "SCHEDULED: <2026-11-29 Sun 07:00>",
        "* TODO Dentist appointment",
        "SCHEDULED: <2026-12-03 Thu 13:30-14:30>",
        "Bring the insurance card.",
        "* TODO Strength session",
        "SCHEDULED: <2026-12-03 Thu 18:00>",
    )

    @Before
    fun setUp() {
        file = File(tmp.root, "work.org").apply { writeText(original.joinToString("\n", postfix = "\n")) }
        TestVaultHook.useDirectory(tmp.root)
    }

    @After
    fun tearDown() = TestVaultHook.reset()

    /** The W2 list row for the dentist heading, as the widget built it when it last drew. */
    private fun dentistParams(): ActionParameters {
        val notes = listOf(
            NoteMeta(
                "work.org", 3, "Dentist appointment", "TODO", false, null, emptyList(), emptyList(),
                "<2026-12-03 Thu 13:30-14:30>", null, null, null, null, 0L, "Dentist appointment",
            ),
        )
        return calendarWidgetListItems(
            notes = notes,
            day = day,
            today = today,
            settings = GroveSettings(),
            is24Hour = true,
            dayEntries = CalendarProjection.entries(notes, listOf(day), today, showDone = false)[day].orEmpty(),
        ).single().row.let(::markDoneParameters)
    }

    private fun tap(params: androidx.glance.action.ActionParameters) = runBlocking {
        MarkDoneAction().onAction(ApplicationProvider.getApplicationContext(), AppWidgetId(1), params)
    }

    /** The file's lines with the dentist heading's own lines (heading and planning) taken out. */
    private fun outsideDentist(lines: List<String>): List<String> {
        val start = lines.indexOfFirst { it.endsWith(" Dentist appointment") }
        val end = (start + 1 until lines.size).firstOrNull { lines[it].startsWith("* ") } ?: lines.size
        return lines.subList(0, start) + lines.subList(end, lines.size)
    }

    @Test
    fun `ticking a calendar list row marks only that heading done in the file`() {
        val params = dentistParams()
        tap(params)

        val after = file.readText().lines().dropLastWhile { it.isEmpty() }
        assertEquals("* DONE Dentist appointment", after[3])
        // Everything outside the heading is byte-identical; its body text survives too.
        assertEquals(outsideDentist(original), outsideDentist(after))
        assert("Bring the insurance card." in after)
    }

    @Test
    fun `a line inserted above the heading after the widget drew still marks the right heading`() {
        val params = dentistParams()
        // An external edit (Syncthing, Emacs) lands between the draw and the tap.
        val shifted = listOf(original[0], "* TODO Inserted elsewhere") + original.drop(1)
        file.writeText(shifted.joinToString("\n", postfix = "\n"))

        tap(params)

        val after = file.readText().lines().dropLastWhile { it.isEmpty() }
        assertEquals("* DONE Dentist appointment", after[4])
        assertEquals(outsideDentist(shifted), outsideDentist(after))
    }
}

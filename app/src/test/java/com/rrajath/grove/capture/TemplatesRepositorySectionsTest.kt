package com.rrajath.grove.capture

import androidx.datastore.preferences.core.stringPreferencesKey
import com.rrajath.grove.testing.support.IsolatedPreferencesDataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * [TemplatesRepository]'s section rules, asserted on the stored JSON (the source of
 * truth): moves stay inside a kind's section, and the Roam node / Dailies starter
 * templates are seeded once per install.
 */
class TemplatesRepositorySectionsTest {

    private val stores = mutableListOf<IsolatedPreferencesDataStore>()

    @After
    fun tearDown() = stores.forEach { it.close() }

    private fun newStore() = IsolatedPreferencesDataStore().also { stores += it }

    private fun repo(store: IsolatedPreferencesDataStore) = TemplatesRepository(store.store) { DefaultTemplates.all }

    private suspend fun storedJson(store: IsolatedPreferencesDataStore): String? =
        store.store.data.first()[stringPreferencesKey("templates_json")]

    /** Each stored template as its own JSON text, in stored order. */
    private fun entries(json: String): List<String> =
        Json.parseToJsonElement(json).jsonObject.getValue("templates").jsonArray.map { it.toString() }

    private fun t(id: String, kind: TemplateKind) = CaptureTemplate(
        id = id, name = id, targetFile = "$id.org", location = TargetLocation.BottomOfFile, template = "* %?", kind = kind,
    )

    private val mixed = listOf(
        t("o1", TemplateKind.PLAIN),
        t("r1", TemplateKind.ROAM_NODE),
        t("o2", TemplateKind.PLAIN),
        t("d1", TemplateKind.DAILY),
        t("r2", TemplateKind.ROAM_NODE),
        t("o3", TemplateKind.PLAIN),
        t("d2", TemplateKind.DAILY),
    )

    @Test
    fun `a move swaps only with the nearest same-kind neighbour and leaves other bytes alone`() = runBlocking {
        for (moved in mixed) for (delta in listOf(-1, 1)) {
            val store = newStore()
            val repo = repo(store)
            repo.save(mixed)
            val before = entries(storedJson(store)!!)

            repo.move(moved.id, delta)

            val after = entries(storedJson(store)!!)
            val from = mixed.indexOf(moved)
            val sameKind = mixed.indices.filter { mixed[it].kind == moved.kind }
            val neighbour = sameKind.getOrNull(sameKind.indexOf(from) + delta)
            val changed = before.indices.filter { before[it] != after[it] }
            if (neighbour == null) {
                assertEquals("${moved.id} $delta at the section edge is a no-op", emptyList<Int>(), changed)
            } else {
                assertEquals("${moved.id} $delta", listOf(from, neighbour).sorted(), changed)
                assertEquals(before[from], after[neighbour])
                assertEquals(before[neighbour], after[from])
            }
            // Every other kind keeps its stored index.
            val decoded = TemplateSerializer.decode(storedJson(store)!!)
            mixed.forEachIndexed { i, template ->
                if (template.kind != moved.kind) assertEquals(template.id, decoded[i].id)
            }
        }
    }

    @Test
    fun `moving within Dailies puts Standup above Journal and nothing else moves`() = runBlocking {
        val store = newStore()
        val repo = repo(store)
        val list = listOf(t("Journal", TemplateKind.DAILY), t("Todo", TemplateKind.PLAIN), t("Standup", TemplateKind.DAILY))
        repo.save(list)

        repo.move("Standup", -1)

        assertEquals(listOf("Standup", "Todo", "Journal"), TemplateSerializer.decode(storedJson(store)!!).map { it.id })
    }

    @Test
    fun `an org-only saved list gains both starter templates once`() = runBlocking {
        val store = newStore()
        val orgOnly = DefaultTemplates.all.filter { it.kind == TemplateKind.PLAIN }
        // Written as an older build would have: the list, no seeded flags.
        store.store.updateData { prefs ->
            prefs.toMutablePreferences().apply { set(stringPreferencesKey("templates_json"), TemplateSerializer.encode(orgOnly)) }
        }

        val seeded = repo(store).templates.first()

        val stored = TemplateSerializer.decode(storedJson(store)!!)
        assertEquals(seeded, stored)
        assertEquals(orgOnly, stored.take(orgOnly.size))
        assertEquals(
            listOf("builtin-roam-node" to TemplateKind.ROAM_NODE, "builtin-daily-journal" to TemplateKind.DAILY),
            stored.drop(orgOnly.size).map { it.id to it.kind },
        )
        // The org entries' stored bytes are untouched.
        assertEquals(entries(TemplateSerializer.encode(orgOnly)), entries(storedJson(store)!!).take(orgOnly.size))
    }

    @Test
    fun `a deleted Journal is not seeded again after a restart`() = runBlocking {
        val store = newStore()
        repo(store).run {
            templates.first()
            delete("builtin-daily-journal")
        }
        val afterDelete = storedJson(store)

        // A new process: a fresh repository over the same store.
        val restarted = repo(store).templates.first()

        assertEquals(afterDelete, storedJson(store))
        assertEquals(emptyList<String>(), restarted.filter { it.kind == TemplateKind.DAILY }.map { it.id })
    }

    @Test
    fun `a list that already has each kind gets no seeds`() = runBlocking {
        val store = newStore()
        val own = listOf(t("o", TemplateKind.PLAIN), t("r", TemplateKind.ROAM_NODE), t("d", TemplateKind.DAILY))
        store.store.updateData { prefs ->
            prefs.toMutablePreferences().apply { set(stringPreferencesKey("templates_json"), TemplateSerializer.encode(own)) }
        }
        val json = storedJson(store)

        assertEquals(own, repo(store).templates.first())
        assertEquals(json, storedJson(store))
    }

    @Test
    fun `a fresh install shows defaults that include both starters, without writing the list`() = runBlocking {
        val store = newStore()

        val shown = repo(store).templates.first()

        assertNull(storedJson(store))
        assertEquals(DefaultTemplates.all, shown)
        assertEquals(1, shown.count { it.kind == TemplateKind.ROAM_NODE && it.name == "Roam node" })
        assertEquals(1, shown.count { it.kind == TemplateKind.DAILY && it.name == "Journal" })
        // Deleting the fresh install's Journal sticks too.
        repo(store).delete("builtin-daily-journal")
        assertEquals(0, repo(store).templates.first().count { it.kind == TemplateKind.DAILY })
    }
}

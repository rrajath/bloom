package com.rrajath.grove.ui.vault

import androidx.lifecycle.viewModelScope
import com.rrajath.grove.AppDispatchers
import com.rrajath.grove.attach.AttachConfig
import com.rrajath.grove.data.GroveDatabase
import com.rrajath.grove.linkednotes.LinkedNotesLookupStore
import com.rrajath.grove.linkednotes.LinkedNotesScope
import com.rrajath.grove.linkednotes.LinkedNotesState
import com.rrajath.grove.settings.GroveSettings
import com.rrajath.grove.testing.FakeFileStore
import com.rrajath.grove.testing.FakeSettingsRepository
import com.rrajath.grove.testing.InMemoryGroveDatabase
import com.rrajath.grove.testing.TestVaultSeeder
import com.rrajath.grove.vault.Vault
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow

/** A linked notes vault (`roam/`, Dailies in `roam/daily`) for Linked Notes Lookup ViewModel tests. */
class LookupTestRig(dispatcher: CoroutineDispatcher, appDispatchers: AppDispatchers, openWholeFile: Boolean = true) {

    val store = FakeFileStore(
        mapOf(
            BAYES to bayes(),
            "roam/daily/2026-12-18.org" to ":PROPERTIES:\n:ID: f-daily\n:END:\n#+title: 2026-12-18\n",
            "roam/other.org" to ":PROPERTIES:\n:ID: f-other\n:END:\n#+title: Other\n",
            "inbox.org" to "* Not a node\n",
        ),
    )
    val db: GroveDatabase = InMemoryGroveDatabase.create(queryCoroutineContext = dispatcher)
    val settings = FakeSettingsRepository(
        GroveSettings(orgRoamFolder = "roam", orgRoamDailiesDirectory = "daily", linkedNotesOpenWholeFile = openWholeFile),
    )
    val scope = MutableStateFlow(LinkedNotesScope(LinkedNotesState.Active("roam"), AttachConfig.Default))
    val vault = MutableStateFlow<Vault?>(Vault(store, parseDispatcher = dispatcher))
    private val appDispatchers = appDispatchers
    private val vms = mutableListOf<LinkedNotesLookupViewModel>()

    suspend fun index() = TestVaultSeeder.index(db, store)

    fun vm(lookupStore: LinkedNotesLookupStore) =
        LinkedNotesLookupViewModel(vault, db, settings, scope, lookupStore, appDispatchers).also { vms += it }

    fun close() {
        vms.forEach { it.viewModelScope.cancel() }
        db.close()
    }

    companion object {
        const val BAYES = "roam/bayes.org"

        /** `roam/bayes.org`, with [above] extra lines before its first heading. */
        fun bayes(above: Int = 0, withPriors: Boolean = true) = buildString {
            append(":PROPERTIES:\n:ID: f-bayes\n:END:\n#+title: Bayesian stats\n")
            repeat(above) { append("intro line $it\n") }
            append("* Likelihood\n")
            if (withPriors) append("* Priors\n:PROPERTIES:\n:ID: h-priors\n:END:\nbody\n")
            append("* No id heading\n")
        }
    }
}

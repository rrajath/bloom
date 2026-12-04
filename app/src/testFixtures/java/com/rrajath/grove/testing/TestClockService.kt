package com.rrajath.grove.testing

import android.annotation.SuppressLint
import com.rrajath.grove.clock.ClockService
import com.rrajath.grove.clock.ClockStartSeconds
import com.rrajath.grove.data.GroveDatabase
import com.rrajath.grove.data.RoomNoteIndex
import com.rrajath.grove.org.OrgKeywords
import com.rrajath.grove.settings.SettingsSource
import com.rrajath.grove.vault.FileStore
import com.rrajath.grove.vault.Vault
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.shareIn
import java.time.LocalDateTime

/**
 * A [ClockService] over test fakes: its writes are reindexed straight into
 * [db] from [store], as `GroveApplication.reindexNow` does in the app, so the
 * running-clock flow follows every clock edit. [onReindex] sees each call.
 */
object TestClockService {
    // Core library desugaring provides java.time in every APK these fixtures go
    // into; lint doesn't apply desugaring to the testFixtures source set.
    @SuppressLint("NewApi")
    fun create(
        vault: StateFlow<Vault?>,
        db: GroveDatabase,
        store: FileStore,
        settings: SettingsSource,
        scope: CoroutineScope,
        keywords: OrgKeywords = OrgKeywords.DEFAULT,
        now: () -> LocalDateTime = { LocalDateTime.now() },
        onReindex: (fileName: String) -> Unit = {},
        startSeconds: ClockStartSeconds = ClockStartSeconds(),
    ): ClockService = ClockService(
        vault = vault,
        // Wired as GroveApplication does: one shared observer, fresh reads for decisions.
        runningRows = db.indexDao().runningClocks().shareIn(scope, SharingStarted.WhileSubscribed(), replay = 1),
        readRunningRows = { db.indexDao().runningClocks().first() },
        settings = settings,
        reindex = reindex@{ fileName, text, doc, written ->
            onReindex(fileName)
            val stat = written ?: store.stat(fileName) ?: return@reindex
            RoomNoteIndex(db, { keywords }).indexNotebook(
                fileName = fileName,
                revision = "${stat.lastModified}:${stat.size}",
                text = text,
                lastModified = stat.lastModified,
                conflictFileName = null,
                parsed = doc,
            )
        },
        scope = scope,
        now = now,
        startSeconds = startSeconds,
    )
}

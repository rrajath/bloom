package com.rrajath.grove.settings

import com.rrajath.grove.vault.FileStore
import com.rrajath.grove.vault.OrgzlyIgnoreFile

/**
 * One-time step for installs where an older Bloom copied `.orgzlyignore` lines into the
 * Settings ignore list. The file is now read on every sync and its lines come first, so the
 * copies are redundant, and an old import that dropped `!` lines left a bare `*` that would
 * hide the whole vault. Removes from Bloom's list every line equal (after trimming) to a
 * line of the file. The removed rules still apply from the file, and Settings › Notebooks
 * shows the file's lines read-only, so the step needs no announcement.
 */
object IgnoreListLiveMigration {

    /** [ignoreList] without the lines that also appear in [fileText] (compared trimmed). */
    fun strip(ignoreList: String, fileText: String): String {
        val fileLines = fileText.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        return ignoreList.lineSequence().filter { it.trim() !in fileLines }.joinToString("\n")
    }

    /**
     * Runs the step unless it already ran. [store] is only asked for when the old import
     * added lines; null (no vault yet) or a failed read leaves the step pending for the
     * next launch, so a provider hiccup can't make the copies permanent.
     */
    suspend fun run(settings: SettingsRepository, store: suspend () -> FileStore?) {
        val s = settings.current()
        if (s.ignoreListLiveMigrationDone) return
        if (!s.ignoreListImportedFromFile) {
            settings.completeIgnoreListLiveMigration(ignoreList = null)
            return
        }
        val vault = store() ?: return
        when (val r = OrgzlyIgnoreFile.read(vault)) {
            is OrgzlyIgnoreFile.ReadResult.Present ->
                settings.completeIgnoreListLiveMigration(strip(s.ignoreList, r.text))
            // The file is gone: its rules no longer apply from there, so the copies stay as
            // the user's own lines.
            OrgzlyIgnoreFile.ReadResult.NotFound ->
                if (OrgzlyIgnoreFile.rootReachable(vault)) {
                    settings.completeIgnoreListLiveMigration(ignoreList = null)
                }
            is OrgzlyIgnoreFile.ReadResult.Failed -> Unit
        }
    }
}

package com.rrajath.grove.settings

import com.rrajath.grove.org.NotePlacement
import com.rrajath.grove.testing.localVaults
import com.rrajath.grove.vault.VaultBackend
import com.rrajath.grove.vault.VaultConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsSerializationTest {

    private val sample = GroveSettings(
        themeSelection = ThemeSelection(ThemeMode.SYSTEM, ThemePreference.ROSEPINEDAWN, ThemePreference.TOKYONIGHT),
        syncAppIconWithTheme = true,
        appFontSize = FontSizePreference.LARGE,
        readModeFontSize = FontSizePreference.LARGE,
        editModeFontSize = FontSizePreference.SMALL,
        defaultNoteOpenMode = NoteOpenMode.EDIT,
        syncMode = SyncMode.PERIODIC,
        periodicSyncMinutes = 60,
        todoKeywords = "TODO NEXT | DONE",
        ignoreList = "archive\n*.bak",
        defaultPriority = 'B',
        addIdToNewNotes = true,
        addCreatedToNewNotes = false,
        newNoteCursor = NewNoteCursor.HEADING,
        capitalizeHeadings = false,
        highlightCurrentLine = false,
        showLineNumbers = true,
        // Nested vault paths are valid keys now the vault is a tree.
        notebookModes = mapOf("work.org" to "edit", "projects/clients/acme.org" to "read"),
        notebookColors = mapOf("work.org" to "green", "projects/clients/acme.org" to "amber"),
        folderColors = mapOf("projects" to "cobalt", "projects/clients" to "rose"),
        captureNotification = true,
        shareTargetFile = "capture.org",
        fetchSharedLinkTitles = false,
        showTagsInOutline = false,
        showTimestampsInOutline = false,
        showKeywordsInOutline = true,
        // Interleaved file/folder pins to prove chronological order round-trips.
        pinnedItems = listOf(
            PinnedItem(PinKind.FILE, "pinned-first.org"),
            PinnedItem(PinKind.FOLDER, "projects"),
            PinnedItem(PinKind.FILE, "pinned-second.org"),
            PinnedItem(PinKind.FOLDER, "projects/clients"),
            PinnedItem(PinKind.FILE, "area/sub/deep.org"),
        ),
        showPreface = false,
        showPropertyDrawers = false,
        showNotebookFileIcons = false,
        flattenNotebookFolders = true,
        notebookSortKey = NotebookSortKey.LAST_MODIFIED,
        notebookSortAscending = false,
        remindersEnabled = false,
        morningBriefEnabled = false,
        notifyUntimedTasks = true,
        defaultReminderTime = java.time.LocalTime.of(7, 45),
        reminderLeadTime = ReminderLeadTime.MIN_15,
        agendaSwipeLeftAction = AgendaSwipeAction.MARK_DONE,
        agendaSwipeRightAction = AgendaSwipeAction.SET_DEADLINE,
        agendaGroupingToday = AgendaGrouping.PRIORITY,
        agendaGroupingUpcoming = AgendaGrouping.TAG,
        agendaStateFilterToday = AgendaStateFilter.Keyword("NEXT"),
        agendaStateFilterUpcoming = AgendaStateFilter.All,
        agendaWidgetTransparency = 0.35f,
        weekStart = WeekStart.MONDAY,
        orgDateLocale = DateLocalePreference.ENGLISH,
        uiDateLocale = DateLocalePreference.ENGLISH,
        agendaWidgetDaysAhead = 21,
        agendaWidgetShowFileName = true,
        agendaWidgetShowTags = false,
        agendaWidgetShowPriority = false,
        agendaWidgetFontSize = FontSizePreference.LARGE,
        autoArchiveDoneItems = true,
        autoArchiveFile = "archive.org",
        autoArchiveHeadingPath = "Done/2026",
        clockOutWhenDone = false,
        discardZeroClocks = false,
        clockNotification = false,
        clockInState = "NEXT",
        clockOutState = "DONE",
        clockCardPlacement = ClockCardPlacement.SIDEBAR,
        quickAddTargetFile = "tasks.org",
        quickAddHeadingPath = "Work/Inbox",
        shareTargetHeadingPath = "Projects/Reading",
        shareInsertPlacement = NotePlacement.TOP,
        lastRefileFile = "projects.org",
        lastRefileHeadingPath = "Active/Grove",
        orgRoamFolder = "org-roam",
        orgRoamDailiesDirectory = "daily",
        linkedNotesShowBacklinks = true,
        linkedNotesShowSuggestions = true,
        // Off is not the default, so the round trip proves it travels.
        linkedNotesOpenWholeFile = false,
        // Device-specific fields that must NOT travel with an export.
        vaults = localVaults("content://com.android.externalstorage/tree/primary%3Aorg"),
        onboardingDone = true,
    )

    @Test
    fun `portable preferences survive an export then import`() {
        val json = SettingsSerialization.export(sample)
        // Re-import onto fresh defaults so we can prove every portable field carried.
        val restored = SettingsSerialization.import(json, GroveSettings())

        assertEquals(sample.themeSelection, restored.themeSelection)
        assertEquals(sample.syncAppIconWithTheme, restored.syncAppIconWithTheme)
        assertEquals(sample.appFontSize, restored.appFontSize)
        assertEquals(sample.readModeFontSize, restored.readModeFontSize)
        assertEquals(sample.editModeFontSize, restored.editModeFontSize)
        assertEquals(sample.defaultNoteOpenMode, restored.defaultNoteOpenMode)
        assertEquals(sample.syncMode, restored.syncMode)
        assertEquals(sample.periodicSyncMinutes, restored.periodicSyncMinutes)
        assertEquals(sample.todoKeywords, restored.todoKeywords)
        assertEquals(sample.weekStart, restored.weekStart)
        assertEquals(sample.orgDateLocale, restored.orgDateLocale)
        assertEquals(sample.uiDateLocale, restored.uiDateLocale)
        assertEquals(sample.ignoreList, restored.ignoreList)
        assertEquals(sample.defaultPriority, restored.defaultPriority)
        assertEquals(sample.addIdToNewNotes, restored.addIdToNewNotes)
        assertEquals(sample.addCreatedToNewNotes, restored.addCreatedToNewNotes)
        assertEquals(sample.newNoteCursor, restored.newNoteCursor)
        assertEquals(sample.capitalizeHeadings, restored.capitalizeHeadings)
        assertEquals(sample.highlightCurrentLine, restored.highlightCurrentLine)
        assertEquals(sample.showLineNumbers, restored.showLineNumbers)
        assertEquals(sample.notebookModes, restored.notebookModes)
        assertEquals(sample.notebookColors, restored.notebookColors)
        assertEquals(sample.folderColors, restored.folderColors)
        assertEquals(sample.captureNotification, restored.captureNotification)
        assertEquals(sample.shareTargetFile, restored.shareTargetFile)
        assertEquals(sample.fetchSharedLinkTitles, restored.fetchSharedLinkTitles)
        assertEquals(sample.showTagsInOutline, restored.showTagsInOutline)
        assertEquals(sample.showTimestampsInOutline, restored.showTimestampsInOutline)
        assertEquals(sample.showKeywordsInOutline, restored.showKeywordsInOutline)
        assertEquals(sample.pinnedItems, restored.pinnedItems)
        assertEquals(sample.pinnedNotebooks, restored.pinnedNotebooks)
        assertEquals(sample.pinnedFolders, restored.pinnedFolders)
        assertEquals(sample.showPreface, restored.showPreface)
        assertEquals(sample.showPropertyDrawers, restored.showPropertyDrawers)
        assertEquals(sample.showNotebookFileIcons, restored.showNotebookFileIcons)
        assertEquals(sample.flattenNotebookFolders, restored.flattenNotebookFolders)
        assertEquals(sample.notebookSortKey, restored.notebookSortKey)
        assertEquals(sample.notebookSortAscending, restored.notebookSortAscending)
        assertEquals(sample.remindersEnabled, restored.remindersEnabled)
        assertEquals(sample.morningBriefEnabled, restored.morningBriefEnabled)
        assertEquals(sample.notifyUntimedTasks, restored.notifyUntimedTasks)
        assertEquals(sample.defaultReminderTime, restored.defaultReminderTime)
        assertEquals(sample.reminderLeadTime, restored.reminderLeadTime)
        assertEquals(sample.agendaSwipeLeftAction, restored.agendaSwipeLeftAction)
        assertEquals(sample.agendaSwipeRightAction, restored.agendaSwipeRightAction)
        assertEquals(sample.agendaGroupingToday, restored.agendaGroupingToday)
        assertEquals(sample.agendaGroupingUpcoming, restored.agendaGroupingUpcoming)
        assertEquals(sample.agendaStateFilterToday, restored.agendaStateFilterToday)
        assertEquals(sample.agendaStateFilterUpcoming, restored.agendaStateFilterUpcoming)
        assertEquals(sample.agendaWidgetTransparency, restored.agendaWidgetTransparency)
        assertEquals(sample.agendaWidgetDaysAhead, restored.agendaWidgetDaysAhead)
        assertEquals(sample.agendaWidgetShowFileName, restored.agendaWidgetShowFileName)
        assertEquals(sample.agendaWidgetShowTags, restored.agendaWidgetShowTags)
        assertEquals(sample.agendaWidgetShowPriority, restored.agendaWidgetShowPriority)
        assertEquals(sample.agendaWidgetFontSize, restored.agendaWidgetFontSize)
        assertEquals(sample.autoArchiveDoneItems, restored.autoArchiveDoneItems)
        assertEquals(sample.autoArchiveFile, restored.autoArchiveFile)
        assertEquals(sample.autoArchiveHeadingPath, restored.autoArchiveHeadingPath)
        assertEquals(sample.clockOutWhenDone, restored.clockOutWhenDone)
        assertEquals(sample.discardZeroClocks, restored.discardZeroClocks)
        assertEquals(sample.clockNotification, restored.clockNotification)
        assertEquals(sample.clockInState, restored.clockInState)
        assertEquals(sample.clockOutState, restored.clockOutState)
        assertEquals(sample.clockCardPlacement, restored.clockCardPlacement)
        assertEquals(sample.quickAddTargetFile, restored.quickAddTargetFile)
        assertEquals(sample.quickAddHeadingPath, restored.quickAddHeadingPath)
        assertEquals(sample.shareTargetHeadingPath, restored.shareTargetHeadingPath)
        assertEquals(sample.shareInsertPlacement, restored.shareInsertPlacement)
        assertEquals(sample.lastRefileFile, restored.lastRefileFile)
        assertEquals(sample.lastRefileHeadingPath, restored.lastRefileHeadingPath)
        assertEquals(sample.orgRoamFolder, restored.orgRoamFolder)
        assertEquals(sample.orgRoamDailiesDirectory, restored.orgRoamDailiesDirectory)
        assertEquals(sample.linkedNotesShowBacklinks, restored.linkedNotesShowBacklinks)
        assertEquals(sample.linkedNotesShowSuggestions, restored.linkedNotesShowSuggestions)
        assertEquals(sample.linkedNotesOpenWholeFile, restored.linkedNotesOpenWholeFile)
    }

    @Test
    fun `attachment settings survive an export then import`() {
        val custom = GroveSettings(
            attachPhotoSize = AttachPhotoSize.MEDIUM,
            attachImageWidth = AttachImageWidth.FIXED,
            attachImageWidthPx = 480,
        )
        val restored = SettingsSerialization.import(SettingsSerialization.export(custom), GroveSettings())
        assertEquals(AttachPhotoSize.MEDIUM, restored.attachPhotoSize)
        assertEquals(AttachImageWidth.FIXED, restored.attachImageWidth)
        assertEquals(480, restored.attachImageWidthPx)
    }

    @Test
    fun `unknown attachment enums fall back to defaults and the width is clamped`() {
        val base = SettingsSerialization.export(GroveSettings())
        val bad = base
            .replace("\"attachPhotoSize\": \"ORIGINAL\"", "\"attachPhotoSize\": \"HUGE\"")
            .replace("\"attachImageWidth\": \"FIT\"", "\"attachImageWidth\": \"STRETCH\"")
            .replace("\"attachImageWidthPx\": 320", "\"attachImageWidthPx\": 9000")
        assertTrue(bad.contains("HUGE") && bad.contains("STRETCH") && bad.contains("9000"))
        val restored = SettingsSerialization.import(
            bad,
            GroveSettings(attachPhotoSize = AttachPhotoSize.SMALL, attachImageWidth = AttachImageWidth.FIXED),
        )
        assertEquals(AttachPhotoSize.ORIGINAL, restored.attachPhotoSize)
        assertEquals(AttachImageWidth.FIT, restored.attachImageWidth)
        assertEquals(AttachImageWidth.MAX_PX, restored.attachImageWidthPx)
    }

    @Test
    fun `an export without attachment keys imports the defaults`() {
        val json = SettingsSerialization.export(GroveSettings())
            .lines().filterNot { it.contains("\"attach") }.joinToString("\n")
            .replace(Regex(",(\\s*})"), "$1")
        val restored = SettingsSerialization.import(json, GroveSettings())
        assertEquals(AttachPhotoSize.ORIGINAL, restored.attachPhotoSize)
        assertEquals(AttachImageWidth.FIT, restored.attachImageWidth)
        assertEquals(AttachImageWidth.DEFAULT_PX, restored.attachImageWidthPx)
        assertEquals("data/", restored.attachFolder)
    }

    @Test
    fun `the attachment folder survives an export then import`() {
        val json = SettingsSerialization.export(GroveSettings(attachFolder = "media/files/"))
        assertTrue(json.contains("\"version\": ${SettingsExport.CURRENT_VERSION}"))
        val restored = SettingsSerialization.import(json, GroveSettings())
        assertEquals("media/files/", restored.attachFolder)
    }

    @Test
    fun `a vault root attachment folder survives an export then import`() {
        val json = SettingsSerialization.export(GroveSettings(attachFolder = "/attach/"))
        assertEquals("/attach/", SettingsSerialization.import(json, GroveSettings()).attachFolder)
    }

    @Test
    fun `an invalid attachment folder imports as data`() {
        for (bad in listOf("../attach", "/../attach", "/", "~/attach", "")) {
            val json = SettingsSerialization.export(GroveSettings(attachFolder = "x/"))
                .replace("\"attachFolder\": \"x/\"", "\"attachFolder\": \"$bad\"")
            assertTrue(bad, json.contains("\"attachFolder\": \"$bad\""))
            val restored = SettingsSerialization.import(json, GroveSettings(attachFolder = "attach/"))
            assertEquals(bad, "data/", restored.attachFolder)
        }
    }

    @Test
    fun `a v12 export without the folder imports as data`() {
        val v12 = SettingsSerialization.export(GroveSettings(attachPhotoSize = AttachPhotoSize.SMALL))
            .replace("\"version\": 14", "\"version\": 12")
            .lines().filterNot { it.contains("\"attachFolder\"") || it.contains("\"attachAutoTag\"") }.joinToString("\n")
            .replace(Regex(",(\\s*})"), "$1")
        val restored = SettingsSerialization.import(v12, GroveSettings(attachFolder = "attach/"))
        assertEquals(AttachPhotoSize.SMALL, restored.attachPhotoSize)
        assertEquals("data/", restored.attachFolder)
    }

    @Test
    fun `the attachment tag survives an export then import, empty included`() {
        for (tag in listOf("receipt", "")) {
            val restored = SettingsSerialization.import(
                SettingsSerialization.export(GroveSettings(attachAutoTag = tag)), GroveSettings(),
            )
            assertEquals(tag, restored.attachAutoTag)
        }
    }

    @Test
    fun `a v13 export without the tag, or an invalid tag, imports as ATTACH`() {
        val v13 = SettingsSerialization.export(GroveSettings(attachAutoTag = "receipt"))
            .replace("\"version\": 14", "\"version\": 13")
            .lines().filterNot { it.contains("\"attachAutoTag\"") }.joinToString("\n")
            .replace(Regex(",(\\s*})"), "$1")
        assertEquals("ATTACH", SettingsSerialization.import(v13, GroveSettings(attachAutoTag = "x")).attachAutoTag)
        val bad = SettingsSerialization.export(GroveSettings(attachAutoTag = "receipt"))
            .replace("\"attachAutoTag\": \"receipt\"", "\"attachAutoTag\": \"a b\"")
        assertEquals("ATTACH", SettingsSerialization.import(bad, GroveSettings()).attachAutoTag)
    }

    @Test
    fun `an old-format export with only pinnedNotebooks and pinnedFolders imports into the unified list`() {
        // A pre-unification export: no "pinnedItems" key, just the two legacy arrays.
        val json = """
            {
              "pinnedNotebooks": ["inbox.org", "area/sub/deep.org"],
              "pinnedFolders": ["projects", "projects/clients"]
            }
        """.trimIndent()
        val restored = SettingsSerialization.import(json, GroveSettings())

        // Legacy lists carry no cross-order, so folders come first then files.
        assertEquals(
            listOf(
                PinnedItem(PinKind.FOLDER, "projects"),
                PinnedItem(PinKind.FOLDER, "projects/clients"),
                PinnedItem(PinKind.FILE, "inbox.org"),
                PinnedItem(PinKind.FILE, "area/sub/deep.org"),
            ),
            restored.pinnedItems,
        )
        assertEquals(listOf("inbox.org", "area/sub/deep.org"), restored.pinnedNotebooks)
        assertEquals(listOf("projects", "projects/clients"), restored.pinnedFolders)
    }

    @Test
    fun `a v14 export without the share heading and placement imports as file bottom`() {
        val restored = SettingsSerialization.import(
            "{}",
            GroveSettings(shareTargetHeadingPath = "Old/Path", shareInsertPlacement = NotePlacement.TOP),
        )
        assertEquals("", restored.shareTargetHeadingPath)
        assertEquals(NotePlacement.BOTTOM, restored.shareInsertPlacement)
    }

    @Test
    fun `a v17 export without weekStart, or an unknown one, imports as system default`() {
        assertEquals(WeekStart.SYSTEM, SettingsSerialization.import("{}", GroveSettings(weekStart = WeekStart.SUNDAY)).weekStart)
        assertEquals(WeekStart.SYSTEM, SettingsSerialization.import("""{"weekStart":"friday"}""", GroveSettings()).weekStart)
    }

    @Test
    fun `an unknown share placement imports as bottom`() {
        val restored = SettingsSerialization.import("""{"shareInsertPlacement":"middle"}""", GroveSettings())
        assertEquals(NotePlacement.BOTTOM, restored.shareInsertPlacement)
    }

    @Test
    fun `an export without fetchSharedLinkTitles imports with link-title fetching on`() {
        val restored = SettingsSerialization.import("{}", GroveSettings(fetchSharedLinkTitles = false))
        assertTrue(restored.fetchSharedLinkTitles)
    }

    @Test
    fun `a pinned path containing a colon survives the round trip`() {
        val weird = GroveSettings(
            pinnedItems = listOf(PinnedItem(PinKind.FILE, "odd:name.org"), PinnedItem(PinKind.FOLDER, "a:b")),
        )
        val restored = SettingsSerialization.import(SettingsSerialization.export(weird), GroveSettings())
        assertEquals(weird.pinnedItems, restored.pinnedItems)
    }

    @Test
    fun `import preserves the existing vault and onboarding state`() {
        val json = SettingsSerialization.export(sample)
        val base = GroveSettings(vaults = localVaults("content://existing/tree"), onboardingDone = false)
        val restored = SettingsSerialization.import(json, base)

        // The export never carried these, so the base install's values win.
        assertEquals("content://existing/tree", restored.vaultTreeUri)
        assertEquals(false, restored.onboardingDone)
        assertNotEquals(sample.vaultTreeUri, restored.vaultTreeUri)
    }

    @Test
    fun `a remote vault is left out of the export and an import keeps the current vault`() {
        val remote = VaultConfig("vault-id-1", "cloud-notes", VaultBackend.Remote("webdav"))
        val json = SettingsSerialization.export(sample.copy(vaults = listOf(remote)))

        listOf("vaults", "vault-id-1", "cloud-notes", "webdav").forEach {
            assertTrue("$it must not be exported", !json.contains(it, ignoreCase = true))
        }
        assertEquals(json, SettingsSerialization.export(sample))
        assertEquals(sample.vaults, SettingsSerialization.import(json, sample).vaults)
        assertEquals(emptyList<VaultConfig>(), SettingsSerialization.import(json).vaults)
    }

    @Test
    fun `provider warning answers are device-local, never exported or overwritten on import`() {
        val uri = "content://com.seafile.seadroid2.documents/tree/x"
        val source = sample.copy(providerWarningAckedUri = uri, providerBannerDismissedUri = uri)
        val json = SettingsSerialization.export(source)
        assertTrue("device-local flags must not be exported", !json.contains("providerWarning") && !json.contains("providerBanner"))

        val restored = SettingsSerialization.import(json, GroveSettings())
        assertEquals(null, restored.providerWarningAckedUri)
        assertEquals(null, restored.providerBannerDismissedUri)
    }

    @Test
    fun `exact-alarm device flags are never exported or overwritten on import`() {
        val source = sample.copy(exactAlarmAccessLastKnown = true, exactAlarmPromptHandled = true)
        val json = SettingsSerialization.export(source)
        assertTrue("device-local flags must not be exported", !json.contains("exactAlarm"))

        val base = GroveSettings(exactAlarmAccessLastKnown = false, exactAlarmPromptHandled = false)
        val restored = SettingsSerialization.import(json, base)
        // Device-specific: exact-alarm access and whether this device was asked are per install.
        assertEquals(false, restored.exactAlarmAccessLastKnown)
        assertEquals(false, restored.exactAlarmPromptHandled)
    }

    @Test
    fun `automatic backup fields are device-local, never exported or overwritten on import`() {
        val source = sample.copy(
            autoBackupEnabled = true,
            autoBackupTreeUri = "content://tree/backup",
            autoBackupLastSuccessAt = 42L,
            autoBackupLastError = true,
            autoBackupLastHash = "deadbeef",
        )
        val json = SettingsSerialization.export(source)
        assertTrue("device-local flags must not be exported", !json.contains("autoBackup"))
        assertTrue(!json.contains("content://tree/backup") && !json.contains("deadbeef"))

        val base = GroveSettings(
            autoBackupEnabled = false,
            autoBackupTreeUri = "content://tree/other",
            autoBackupLastSuccessAt = 7L,
            autoBackupLastError = false,
            autoBackupLastHash = "cafe",
        )
        val restored = SettingsSerialization.import(json, base)
        assertEquals(false, restored.autoBackupEnabled)
        assertEquals("content://tree/other", restored.autoBackupTreeUri)
        assertEquals(7L, restored.autoBackupLastSuccessAt)
        assertEquals(false, restored.autoBackupLastError)
        assertEquals("cafe", restored.autoBackupLastHash)
    }

    @Test
    fun `exported document is human-readable json`() {
        val json = SettingsSerialization.export(sample)
        assertTrue(json.contains("\"themeMode\": \"system\""))
        assertTrue(json.contains("\"darkTheme\": \"tokyonight\""))
        assertTrue(json.contains("\"version\": ${SettingsExport.CURRENT_VERSION}"))
        // Pretty-printed across multiple lines.
        assertTrue(json.contains("\n"))
    }

    @Test
    fun `unknown enum values fall back to defaults on import`() {
        val json = """{ "theme": "sepia", "readModeFontSize": "huge", "editModeFontSize": "tiny",
            "syncMode": "warp", "checklistStates": "four",
            "agendaSwipeLeftAction": "cartwheel", "agendaSwipeRightAction": "backflip", "reminderLeadTime": "next week" }"""
        val restored = SettingsSerialization.import(json, GroveSettings())

        assertEquals(ThemeSelection.fromLegacy(ThemePreference.LIGHT), restored.themeSelection)
        assertEquals(FontSizePreference.MEDIUM, restored.readModeFontSize)
        assertEquals(FontSizePreference.MEDIUM, restored.editModeFontSize)
        assertEquals(SyncMode.ON_OPEN_CLOSE, restored.syncMode)
        // "checklistStates" is a now-removed key; it must be ignored, not throw.
        assertEquals(AgendaSwipeAction.MARK_DONE, restored.agendaSwipeLeftAction)
        assertEquals(AgendaSwipeAction.SET_SCHEDULED, restored.agendaSwipeRightAction)
        assertEquals(ReminderLeadTime.AT_TIME, restored.reminderLeadTime)
    }

    @Test
    fun `a pre-v3 export without appFontSize imports as MEDIUM`() {
        val json = """{ "readModeFontSize": "large" }"""
        val restored = SettingsSerialization.import(json, GroveSettings())
        assertEquals(FontSizePreference.MEDIUM, restored.appFontSize)
    }

    @Test
    fun `a pre-split export seeds both read and edit font size from the old fontSize`() {
        // v1 exports carried a single "fontSize"; it must migrate into both new fields.
        val json = """{ "fontSize": "large" }"""
        val restored = SettingsSerialization.import(json, GroveSettings())
        assertEquals(FontSizePreference.LARGE, restored.readModeFontSize)
        assertEquals(FontSizePreference.LARGE, restored.editModeFontSize)
    }

    @Test
    fun `a new export no longer writes the retired fontSize key`() {
        val json = SettingsSerialization.export(sample)
        assertTrue(json.contains("\"readModeFontSize\""))
        assertTrue(!json.contains("\"fontSize\""))
    }

    @Test
    fun `agenda widget transparency and days-ahead are clamped on import`() {
        val json = """{ "agendaWidgetTransparency": 1.5, "agendaWidgetDaysAhead": 1 }"""
        val restored = SettingsSerialization.import(json, GroveSettings())
        assertEquals(1f, restored.agendaWidgetTransparency)
        assertEquals(2, restored.agendaWidgetDaysAhead)
    }

    @Test
    fun `a pre-v4 export without the widget-only levers imports at today's defaults`() {
        val json = """{ "theme": "dark" }"""
        val restored = SettingsSerialization.import(json, GroveSettings())
        assertEquals(false, restored.agendaWidgetShowFileName)
        assertEquals(true, restored.agendaWidgetShowTags)
        assertEquals(true, restored.agendaWidgetShowPriority)
        assertEquals(FontSizePreference.MEDIUM, restored.agendaWidgetFontSize)
    }

    @Test
    fun `a pre-v8 export without ignoreList imports as an empty list`() {
        val json = """{ "theme": "dark" }"""
        val restored = SettingsSerialization.import(json, GroveSettings())
        assertEquals("", restored.ignoreList)
    }

    @Test
    fun `a pre-v20 export without clocking fields imports at their defaults`() {
        val restored = SettingsSerialization.import("""{"version": 19}""")
        assertEquals(GroveSettings().clockOutPolicy, restored.clockOutPolicy)
        assertTrue(restored.clockNotification)
        assertNull(restored.clockInState)
        assertNull(restored.clockOutState)
        assertEquals(ClockCardPlacement.BOTH, restored.clockCardPlacement)
    }

    @Test
    fun `a v20 export's Notebooks toggle imports as a placement`() {
        assertEquals(
            ClockCardPlacement.SIDEBAR,
            SettingsSerialization.import("""{"version": 20, "showClockOnNotebooks": false}""").clockCardPlacement,
        )
        assertEquals(
            ClockCardPlacement.BOTH,
            SettingsSerialization.import("""{"version": 20, "showClockOnNotebooks": true}""").clockCardPlacement,
        )
    }

    @Test
    fun `an unknown placement imports as Both, and an export no longer writes the old toggle`() {
        assertEquals(
            ClockCardPlacement.BOTH,
            SettingsSerialization.import("""{"version": 21, "clockCardPlacement": "ceiling"}""").clockCardPlacement,
        )
        val json = SettingsSerialization.export(GroveSettings(clockCardPlacement = ClockCardPlacement.NONE))
        assertTrue(json.contains("\"clockCardPlacement\": \"none\"") || json.contains("\"clockCardPlacement\":\"none\""))
        assertFalse(json.contains("showClockOnNotebooks\": true") || json.contains("showClockOnNotebooks\": false"))
    }

    @Test
    fun `a pre-v9 export without dailies fields imports at their defaults`() {
        val legacy = """{"version": 8, "roamOpenWholeFile": true}"""
        val restored = SettingsSerialization.import(legacy)
        assertNull(restored.orgRoamDailiesDirectory)
    }

    @Test
    fun `an export carrying the removed dailies pattern and header still imports`() {
        // Exports made before the first Dailies capture template took over these two
        // fields still carry them. They are ignored, and the rest of the file imports.
        val legacy = """{"version": 9, "dailiesDirectory": "journal",
            "dailiesFilenamePattern": "%<%Y%m%d>.org",
            "dailiesHeaderTemplate": "#+title: %date\n%?", "highlightCurrentLine": false}"""
        val restored = SettingsSerialization.import(legacy)
        assertEquals(false, restored.highlightCurrentLine)
        val reExported = SettingsSerialization.export(restored)
        assertFalse(reExported.contains("dailiesFilenamePattern"))
        assertFalse(reExported.contains("dailiesHeaderTemplate"))
    }

    @Test
    fun `the Dailies location round-trips as not set, the folder root and a subfolder`() {
        for (dailies in listOf(null, "", "journals")) {
            val json = SettingsSerialization.export(GroveSettings(orgRoamFolder = "custom", orgRoamDailiesDirectory = dailies))
            assertEquals(
                "not set is an absent key, never \"\" or null",
                dailies != null,
                json.contains("\"orgRoamDailiesDirectory\""),
            )
            assertEquals(dailies, SettingsSerialization.import(json).orgRoamDailiesDirectory)
        }
    }

    @Test
    fun `an export from before Linked Notes imports with Linked Notes off and no folder`() {
        // The roam* and dailiesDirectory keys never shipped in a release, so they are not
        // migrated: Roam Features on in an old export means nothing to this version.
        val legacy = """{"version": 23, "roamFeaturesEnabled": true, "roamShowBacklinks": true,
            "roamShowSuggestions": true, "dailiesDirectory": "journal"}"""
        val restored = SettingsSerialization.import(legacy)
        assertEquals(null, restored.orgRoamFolder)
        assertNull(restored.orgRoamDailiesDirectory)
        assertFalse(restored.linkedNotesEnabled)
        val reExported = SettingsSerialization.export(restored)
        assertFalse(reExported.contains("roamFeaturesEnabled"))
        assertFalse(reExported.contains("\"dailiesDirectory\""))
    }

    @Test
    fun `export carries no system choice`() {
        val json = SettingsSerialization.export(GroveSettings(orgRoamFolder = "org-roam", orgRoamDailiesDirectory = "daily"))
        assertFalse(json.contains("linkedNotesSystem"))
    }

    @Test
    fun `a v24 export with the system Off and a folder imports with Linked Notes active`() {
        val v24 = """{"version": 24, "linkedNotesSystem": "off", "orgRoamFolder": "org-roam",
            "orgRoamDailiesDirectory": "daily", "linkedNotesShowBacklinks": true}"""
        val restored = SettingsSerialization.import(v24)
        assertEquals("org-roam", restored.orgRoamFolder)
        assertEquals("daily", restored.orgRoamDailiesDirectory)
        assertTrue(restored.linkedNotesShowBacklinks)
        assertTrue(restored.linkedNotesEnabled)
    }

    @Test
    fun `Whole vault and no folder stay distinct through export and import`() {
        val wholeVault = GroveSettings(orgRoamFolder = "")
        assertEquals("", SettingsSerialization.import(SettingsSerialization.export(wholeVault)).orgRoamFolder)
        val notPicked = GroveSettings(orgRoamFolder = null)
        assertEquals(null, SettingsSerialization.import(SettingsSerialization.export(notPicked)).orgRoamFolder)
    }

    @Test
    fun `malformed default reminder time falls back to 9am`() {
        val json = """{ "defaultReminderTime": "not a time" }"""
        val restored = SettingsSerialization.import(json, GroveSettings())
        assertEquals(java.time.LocalTime.of(9, 0), restored.defaultReminderTime)
    }

    @Test
    fun `unknown keys are ignored so newer exports stay importable`() {
        val json = """{ "theme": "light", "futureField": 42 }"""
        val restored = SettingsSerialization.import(json, GroveSettings())
        assertEquals(ThemeSelection.fromLegacy(ThemePreference.LIGHT), restored.themeSelection)
    }

    @Test
    fun `an export from before line numbers imports them off`() {
        val restored = SettingsSerialization.import("""{ "version": 18 }""", GroveSettings(showLineNumbers = true))
        assertEquals(false, restored.showLineNumbers)
    }

    @Test
    fun `a pre-mode export maps its single theme onto the matching mode and slot`() {
        val restored = SettingsSerialization.import("""{ "version": 10, "theme": "lantern" }""", GroveSettings())
        assertEquals(
            ThemeSelection(ThemeMode.DARK, ThemePreference.BLOOMLIGHT, ThemePreference.LANTERN),
            restored.themeSelection,
        )
    }

    @Test
    fun `export still writes the legacy theme so older versions import a sensible one`() {
        fun legacyTheme(selection: ThemeSelection) =
            Regex("\"theme\": \"(\\w+)\"").find(SettingsSerialization.export(GroveSettings(themeSelection = selection)))!!.groupValues[1]
        val s = ThemeSelection(ThemeMode.SYSTEM, ThemePreference.SAGE, ThemePreference.MOSS)
        assertEquals("sage", legacyTheme(s))
        assertEquals("sage", legacyTheme(s.copy(mode = ThemeMode.LIGHT)))
        assertEquals("moss", legacyTheme(s.copy(mode = ThemeMode.DARK)))
    }

    @Test
    fun `malformed json throws`() {
        assertThrows(Exception::class.java) {
            SettingsSerialization.import("not json at all", GroveSettings())
        }
    }

    @Test
    fun `backup lists round-trip and absent sections parse as null`() {
        val templates = listOf(
            com.rrajath.grove.capture.CaptureTemplate(
                id = "t1", name = "Inbox", targetFile = "inbox.org",
                location = com.rrajath.grove.capture.TargetLocation.BottomOfFile, template = "* TODO %?",
            ),
        )
        val favorites = listOf(com.rrajath.grove.data.FavoriteNote("work.org", 4, "Plan", "abc"))
        val searches = listOf(
            com.rrajath.grove.search.SavedSearch("s1", "Todo", "i.todo"),
            com.rrajath.grove.search.SavedSearch(com.rrajath.grove.search.QuickStartOverrides.TODAY_ID, "Today", "s.eq.today"),
        )
        val text = SettingsSerialization.export(GroveSettings(), templates, favorites, searches)
        val backup = SettingsSerialization.parse(text)
        assertEquals(templates, backup.captureTemplates)
        assertEquals(favorites, backup.favorites)
        assertEquals(searches, backup.savedSearches)
        assertEquals(BackupSection.entries, backup.sections())

        val old = SettingsSerialization.parse(SettingsSerialization.export(GroveSettings()))
        assertEquals(null, old.captureTemplates)
        assertEquals(null, old.favorites)
        assertEquals(null, old.savedSearches)
        assertEquals(listOf(BackupSection.SETTINGS), old.sections())
    }

    @Test
    fun `backup templates run legacy migrations and a malformed list is rejected`() {
        val legacy = """{"captureTemplates": [{"id": "d", "name": "Log", "targetFile": "log.org",
            "location": {"type": "datetree_date"}, "template": "* %T"}]}"""
        val migrated = SettingsSerialization.parse(legacy).captureTemplates!!.single()
        assertTrue(migrated.location is com.rrajath.grove.capture.TargetLocation.Datetree)
        assertEquals("* %t", migrated.template)

        assertThrows(Exception::class.java) {
            SettingsSerialization.parse("""{"favorites": [{"nope": 1}]}""")
        }
    }

    @Test
    fun `older exports without date locale fields default to phone locale and unknown values fall back`() {
        val absent = SettingsSerialization.import("""{"version": 21}""", GroveSettings())
        assertEquals(DateLocalePreference.SYSTEM, absent.orgDateLocale)
        assertEquals(DateLocalePreference.SYSTEM, absent.uiDateLocale)

        val unknown = SettingsSerialization.import(
            """{"version": 22, "orgDateLocale": "klingon", "uiDateLocale": "elvish"}""",
            GroveSettings(),
        )
        assertEquals(DateLocalePreference.SYSTEM, unknown.orgDateLocale)
        assertEquals(DateLocalePreference.SYSTEM, unknown.uiDateLocale)
    }

    @Test
    fun `the calendar view, week columns and done toggle survive an export then import`() {
        val custom = GroveSettings(
            agendaCalendarView = AgendaCalendarView.WEEK,
            agendaCalendarWeekColumns = AgendaCalendarWeekColumns.SEVEN,
            agendaCalendarShowDone = true,
        )
        val json = SettingsSerialization.export(custom)
        assertTrue(json.contains("\"version\": ${SettingsExport.CURRENT_VERSION}"))
        val restored = SettingsSerialization.import(json, GroveSettings())
        assertEquals(AgendaCalendarView.WEEK, restored.agendaCalendarView)
        assertEquals(AgendaCalendarWeekColumns.SEVEN, restored.agendaCalendarWeekColumns)
        assertEquals(true, restored.agendaCalendarShowDone)
    }

    @Test
    fun `a v22 backup without the calendar fields imports them at their defaults`() {
        // A v22 export as 1.16 wrote it: no agendaCalendar* keys at all.
        val v22 = """{"version": 22, "themeMode": "dark", "agendaShowTags": false, "weekStart": "monday"}"""
        val base = GroveSettings(
            agendaCalendarView = AgendaCalendarView.TWO_WEEKS,
            agendaCalendarWeekColumns = AgendaCalendarWeekColumns.SEVEN,
            agendaCalendarShowDone = true,
        )
        val restored = SettingsSerialization.import(v22, base)
        assertEquals(AgendaCalendarView.MONTH, restored.agendaCalendarView)
        assertEquals(AgendaCalendarWeekColumns.FIVE, restored.agendaCalendarWeekColumns)
        assertEquals(false, restored.agendaCalendarShowDone)
        // The rest of the backup still applied.
        assertEquals(false, restored.agendaShowTags)
        assertEquals(WeekStart.MONDAY, restored.weekStart)
    }

    @Test
    fun `unknown calendar enum values import as their defaults`() {
        val restored = SettingsSerialization.import(
            """{"agendaCalendarView":"year","agendaCalendarWeekColumns":"nine"}""",
            GroveSettings(agendaCalendarView = AgendaCalendarView.WEEK),
        )
        assertEquals(AgendaCalendarView.MONTH, restored.agendaCalendarView)
        assertEquals(AgendaCalendarWeekColumns.FIVE, restored.agendaCalendarWeekColumns)
    }

    @Test
    fun `the dock slots survive an export then import`() {
        val json = SettingsSerialization.export(
            GroveSettings(notebooksDockLeft = DockAction.AGENDA, notebooksDockRight = DockAction.LINKED_NOTES_LOOKUP),
        )
        assertTrue(json.contains("\"notebooksDockLeft\": \"agenda\""))
        val restored = SettingsSerialization.import(json, GroveSettings())
        assertEquals(DockAction.AGENDA, restored.notebooksDockLeft)
        assertEquals(DockAction.LINKED_NOTES_LOOKUP, restored.notebooksDockRight)
    }

    @Test
    fun `an unknown dock slot imports as that slot's default and the rest still applies`() {
        val restored = SettingsSerialization.import(
            """{"notebooksDockLeft":"agenda","notebooksDockRight":"hologram","showLineNumbers":true}""",
            GroveSettings(notebooksDockRight = DockAction.DAILIES),
        )
        assertEquals(DockAction.AGENDA, restored.notebooksDockLeft)
        assertEquals(DockAction.NEW_NOTEBOOK, restored.notebooksDockRight)
        assertEquals(true, restored.showLineNumbers)
    }

    @Test
    fun `a v25 export without dock slots imports the defaults`() {
        val restored = SettingsSerialization.import(
            """{"version":25,"showLineNumbers":true}""",
            GroveSettings(notebooksDockLeft = DockAction.AGENDA, notebooksDockRight = DockAction.DAILIES),
        )
        assertEquals(DockAction.SEARCH, restored.notebooksDockLeft)
        assertEquals(DockAction.NEW_NOTEBOOK, restored.notebooksDockRight)
        assertEquals(true, restored.showLineNumbers)
    }
}

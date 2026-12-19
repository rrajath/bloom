package com.rrajath.grove.settings

import androidx.annotation.StringRes
import com.rrajath.grove.R
import com.rrajath.grove.linkednotes.LinkedNotesFeatures

/**
 * What one side button of the Notebooks dock does. Capture always sits in the
 * middle and is not a [DockAction]. Settings § Notebooks picks one for each side
 * ([GroveSettings.notebooksDockLeft] / [GroveSettings.notebooksDockRight]); the
 * dock shows what [resolveDock] returns, never the saved values directly.
 *
 * [storageKey]s are persisted and exported: never rename one.
 */
enum class DockAction(val storageKey: String, @StringRes val labelRes: Int) {
    SEARCH("search", R.string.settings_dock_action_search),
    NEW_NOTEBOOK("new_notebook", R.string.settings_dock_action_new_notebook),
    AGENDA("agenda", R.string.settings_dock_action_agenda),
    DAILIES("dailies", R.string.settings_dock_action_dailies),
    LINKED_NOTES_LOOKUP("linked_notes_lookup", R.string.settings_dock_action_linked_notes_lookup);

    companion object {
        val DEFAULT_LEFT = SEARCH
        val DEFAULT_RIGHT = NEW_NOTEBOOK

        fun fromStorageOrNull(value: String?): DockAction? = entries.firstOrNull { it.storageKey == value }

        fun fromStorage(value: String?, default: DockAction): DockAction = fromStorageOrNull(value) ?: default
    }
}

/** Why a [DockAction] can't be picked (or shown) right now. */
enum class DockUnavailableReason {
    /** The other side button already has it. */
    OTHER_SLOT,

    /** Linked Notes Lookup needs a linked notes folder. */
    NEEDS_LINKED_NOTES_FOLDER,

    /** Dailies needs the Dailies location (the same gate as the drawer's Dailies row). */
    NEEDS_DAILIES_LOCATION,
}

/** The feature-level reason [action] can't be shown, or null when it can. Ignores the other slot. */
fun dockFeatureUnavailableReason(action: DockAction, features: LinkedNotesFeatures): DockUnavailableReason? =
    when (action) {
        DockAction.LINKED_NOTES_LOOKUP -> DockUnavailableReason.NEEDS_LINKED_NOTES_FOLDER.takeUnless { features.nodes }
        DockAction.DAILIES -> DockUnavailableReason.NEEDS_DAILIES_LOCATION.takeUnless { features.dailies }
        DockAction.SEARCH, DockAction.NEW_NOTEBOOK, DockAction.AGENDA -> null
    }

/**
 * For each [DockAction], why it can't be picked for a slot, or null when it can.
 * [otherSlot] is the other button's saved choice; it is disabled here so both
 * buttons never hold the same action. A feature reason wins over [DockUnavailableReason.OTHER_SLOT].
 */
fun dockActionAvailability(
    features: LinkedNotesFeatures,
    otherSlot: DockAction? = null,
): Map<DockAction, DockUnavailableReason?> = DockAction.entries.associateWith { action ->
    dockFeatureUnavailableReason(action, features)
        ?: DockUnavailableReason.OTHER_SLOT.takeIf { action == otherSlot }
}

/**
 * The two actions the dock shows, start to end, for the saved [left] / [right]
 * choices. A saved choice that is unavailable shows its slot's default; if that
 * default is already on the other slot, it shows the other slot's default, so
 * the two never match. The saved values themselves are never rewritten: a
 * choice comes back as soon as its feature does.
 */
fun resolveDock(left: DockAction, right: DockAction, features: LinkedNotesFeatures): Pair<DockAction, DockAction> {
    val leftAvailable = dockFeatureUnavailableReason(left, features) == null
    val rightAvailable = dockFeatureUnavailableReason(right, features) == null
    var shownLeft = if (leftAvailable) left else DockAction.DEFAULT_LEFT
    var shownRight = if (rightAvailable) right else DockAction.DEFAULT_RIGHT
    if (shownLeft == shownRight) {
        // Only one side keeps it: the side whose own saved choice it is, or the left when both saved it.
        if (!leftAvailable) {
            shownLeft = otherDefault(shownLeft)
        } else {
            shownRight = otherDefault(shownRight)
        }
    }
    return shownLeft to shownRight
}

private fun otherDefault(clashing: DockAction): DockAction =
    if (clashing == DockAction.DEFAULT_RIGHT) DockAction.DEFAULT_LEFT else DockAction.DEFAULT_RIGHT

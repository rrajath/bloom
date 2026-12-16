package com.rrajath.grove.ui.editor

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.rrajath.grove.org.OrgTimestamp
import com.rrajath.grove.ui.components.InsertTimestampScreen
import java.time.LocalDateTime

/**
 * The toolbar clock long-press, shared by every editor that shows [EditorToolbar]
 * (note editor, Dailies, capture and the [EditRegionScreen] editors): hosts the
 * [InsertTimestampScreen] and inserts the picked stamp at [textState]'s cursor.
 * Returns the long-press callback to hand to [EditorToolbar]'s
 * `onTimestampLongPress`. [title] is read only while the picker is open.
 */
@Composable
internal fun toolbarTimestampPicker(
    textState: TextFieldState,
    title: () -> String,
): () -> Unit {
    var open by remember { mutableStateOf(false) }
    if (open) {
        InsertTimestampScreen(
            title = remember { title() },
            initial = remember {
                val now = LocalDateTime.now()
                OrgTimestamp(now.toLocalDate(), time = now.toLocalTime().withSecond(0).withNano(0), active = false)
            },
            onDismiss = { open = false },
            onConfirm = { ts ->
                textState.applyEdit { insertAtCursor(it, ts.format()) }
                open = false
            },
        )
    }
    return { open = true }
}

package com.rrajath.grove.ui.components

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import com.rrajath.grove.ui.theme.PlexSans
import com.rrajath.grove.ui.theme.grove

/**
 * A plain UI prompt with one tappable in-app link: [prompt] holds `%1$s` where
 * [linkText] goes. The link is `accent`, underlined, PlexSans SemiBold (the in-app
 * action color, so it reads as UI rather than note content). Placing the link through
 * the string's placeholder keeps word order per locale; the text's own direction
 * handles RTL.
 *
 * Not a `LinkAnnotation`: its link scope never settles inside an `AlertDialog`'s
 * intrinsic measurement (the Dailies capture prompt). A tap is hit-tested against the
 * link's glyphs instead, and accessibility gets the link as the text's click action.
 */
@Composable
fun PromptLinkText(
    prompt: String,
    linkText: String,
    onLink: () -> Unit,
    modifier: Modifier = Modifier,
    fontSize: TextUnit = TextUnit.Unspecified,
    textAlign: TextAlign? = null,
) {
    val c = MaterialTheme.grove
    val currentOnLink by rememberUpdatedState(onLink)
    val at = prompt.indexOf(PLACEHOLDER)
    val linkRange = if (at < 0) IntRange.EMPTY else at until at + linkText.length
    val text = remember(prompt, linkText, c.accent) {
        buildAnnotatedString {
            if (at < 0) {
                append(prompt)
                return@buildAnnotatedString
            }
            append(prompt.substring(0, at))
            withStyle(SpanStyle(color = c.accent, fontWeight = FontWeight.SemiBold, textDecoration = TextDecoration.Underline)) {
                append(linkText)
            }
            append(prompt.substring(at + PLACEHOLDER.length))
        }
    }
    val layout = remember { mutableStateOf<TextLayoutResult?>(null) }
    Text(
        text,
        modifier = modifier
            .semantics { if (at >= 0) onClick(label = linkText) { currentOnLink(); true } }
            .pointerInput(linkRange) {
                if (linkRange.isEmpty()) return@pointerInput
                detectTapGestures { pos ->
                    val l = layout.value ?: return@detectTapGestures
                    // A tap past a line's text misses (as linkAt): getOffsetForPosition alone
                    // would snap it to the line's nearest character.
                    val line = l.getLineForVerticalPosition(pos.y)
                    if (pos.x < l.getLineLeft(line) || pos.x > l.getLineRight(line)) return@detectTapGestures
                    if (l.getOffsetForPosition(pos) in linkRange) currentOnLink()
                }
            },
        fontFamily = PlexSans,
        fontSize = fontSize,
        color = c.ink2,
        textAlign = textAlign,
        onTextLayout = { layout.value = it },
    )
}

private const val PLACEHOLDER = "%1\$s" // i18n: string-resource placeholder, never shown

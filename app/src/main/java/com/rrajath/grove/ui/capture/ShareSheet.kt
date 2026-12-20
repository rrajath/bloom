package com.rrajath.grove.ui.capture

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.rrajath.grove.R
import com.rrajath.grove.capture.CaptureTemplate
import com.rrajath.grove.capture.ShareShape
import com.rrajath.grove.capture.ShareTemplateRules
import com.rrajath.grove.capture.SharedPayload
import com.rrajath.grove.capture.TargetLocation
import com.rrajath.grove.ui.components.BrandMark
import com.rrajath.grove.ui.components.MonogramTile
import com.rrajath.grove.ui.components.dashedBorder
import com.rrajath.grove.ui.components.monogramLetter
import com.rrajath.grove.ui.components.nameHashPaletteKey
import com.rrajath.grove.ui.theme.PlexMono
import com.rrajath.grove.ui.theme.PlexSans
import com.rrajath.grove.ui.theme.PlexSerif
import com.rrajath.grove.ui.theme.grove
import java.net.URI

/**
 * What the share sheet draws (mockup `internal/share-sheet/index.html`, "Reader
 * Echo"): [payload] is the share, [state] the [ShareSheetViewModel] state,
 * [defaultTarget] the Settings › Sharing destination as `file › heading`, and
 * [templates] the share-capable templates, in configured order.
 */
@Immutable
data class ShareSheetModel(
    val payload: SharedPayload,
    val state: ShareSheetState,
    val defaultTarget: String,
    val templates: List<CaptureTemplate>,
)

/** Everything the sheet can ask its host to do. */
class ShareSheetActions(
    val onDontSave: () -> Unit,
    /** Tap on any of the open sheet's blank space: leave it, as dismissing does. */
    val onLeave: () -> Unit,
    val onTemplate: (CaptureTemplate) -> Unit,
    val onNoTemplates: () -> Unit,
    val onOpenInEditor: () -> Unit,
    val onDone: () -> Unit,
)

private val EaseOut = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

/** The sheet's drag handle: a 38 × 4dp `line2` pill, 12dp above and 4dp below. */
@Composable
fun ShareSheetDragHandle() {
    Box(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .size(width = 38.dp, height = 4.dp)
                .clip(CircleShape)
                .background(MaterialTheme.grove.line2),
        )
    }
}

/** The sheet's content below the drag handle, for [ShareSheetState.Open] and [ShareSheetState.SavedTemplate]. */
@Composable
fun ShareSheetContent(model: ShareSheetModel, actions: ShareSheetActions, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(bottom = 24.dp).testTag("share_sheet")) {
        when (val state = model.state) {
            is ShareSheetState.SavedTemplate -> SavedConfirmation(state, model.templates, actions)
            else -> OpenSheet(model, actions)
        }
    }
}

@Composable
private fun OpenSheet(model: ShareSheetModel, actions: ShareSheetActions) {
    val c = MaterialTheme.grove
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 550.dp)
            // "Tap anywhere": a tap on any blank part of the sheet leaves it, as dismissing does.
            // Controls (Don't Save, template tiles) consume their own taps first.
            .pointerInput(actions.onLeave) { detectTapGestures(onTap = { actions.onLeave() }) },
        // Top bar, hero, dock: equal gaps around the hero centre it in the space left over.
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp), horizontalArrangement = Arrangement.End) {
            Text(
                stringResource(R.string.share_sheet_dont_save),
                fontFamily = PlexSans,
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp,
                color = c.ink2,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(c.surface2)
                    .border(1.dp, c.line, CircleShape)
                    .clickable(onClick = actions.onDontSave)
                    .testTag("share_dont_save")
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
        Hero(model, actions)
        Column(Modifier.fillMaxWidth()) {
            Text(
                stringResource(R.string.share_sheet_hint, model.defaultTarget),
                fontFamily = PlexSans,
                fontSize = 12.sp,
                lineHeight = 1.4.em,
                color = c.ink3,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 18.dp),
            )
            if (model.templates.isEmpty()) NoTemplatesCard(actions.onNoTemplates) else TemplateDock(model.templates, actions)
        }
    }
}

@Composable
private fun Hero(model: ShareSheetModel, actions: ShareSheetActions) {
    val c = MaterialTheme.grove
    val payload = model.payload
    // The same split the default-destination entry uses: a link's highlighted passage, or a
    // text share's text, is a quote; a title carried in the text is the link's title, not a quote.
    val shape = remember(payload) { payload.shape() }
    val title = (shape as? ShareShape.Link)?.title.orEmpty()
    val quote = when (shape) {
        is ShareShape.Link -> shape.passage.orEmpty()
        is ShareShape.Text -> shape.text
    }
    val markSize = if (quote.isNotEmpty()) 62.dp else 66.dp
    val markRadius = if (quote.isNotEmpty()) 17f else 18f
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = actions.onLeave)
            .padding(start = 26.dp, end = 26.dp, top = 16.dp, bottom = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        BrandMark(tileSize = markSize, cornerFraction = markRadius / markSize.value)
        Spacer(Modifier.height(18.dp))
        Text(
            stringResource(R.string.share_sheet_title, stringResource(R.string.app_name)),
            fontFamily = PlexSans,
            fontWeight = FontWeight.SemiBold,
            fontSize = 20.sp,
            color = c.ink,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(7.dp))
        Text(
            model.defaultTarget,
            fontFamily = PlexMono,
            fontSize = 12.5.sp,
            color = c.accent,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .clip(CircleShape)
                .background(c.accentSoft)
                .padding(horizontal = 11.dp, vertical = 4.dp),
        )
        Spacer(Modifier.height(16.dp))
        val domain = domainOf(payload.url)
        if (quote.isNotEmpty()) {
            // Some apps (Firefox's text-selection Share) send no link at all, which leaves
            // %shared_url empty: say so when a listed template expects one.
            val noLink = payload.url.isEmpty() && model.templates.any(ShareTemplateRules::usesSharedUrl)
            QuoteCard(
                quote,
                source = if (payload.url.isEmpty()) emptyList() else listOf(title, domain).filter { it.isNotEmpty() },
                noLink = noLink,
            )
        } else {
            Text(
                title.ifEmpty { payload.subject.ifEmpty { payload.url } },
                fontFamily = PlexSans,
                fontSize = 13.5.sp,
                lineHeight = 1.4.em,
                color = c.ink2,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 290.dp),
            )
            if (domain.isNotEmpty()) {
                Spacer(Modifier.height(5.dp))
                Text(domain, fontFamily = PlexMono, fontSize = 11.sp, color = c.ink3, maxLines = 1)
            }
        }
    }
}

private const val QUOTE_PREVIEW_CHARS = 600

/**
 * The shared passage: serif italic on `surface2`, a 3dp accent bar on the start edge, and its
 * source below. With no source and [noLink], the source row says no link was shared instead.
 */
@Composable
private fun QuoteCard(quote: String, source: List<String>, noLink: Boolean = false) {
    val c = MaterialTheme.grove
    val shape = RoundedCornerShape(12.dp)
    Column(
        Modifier
            .widthIn(max = 316.dp)
            .fillMaxWidth()
            .padding(top = 2.dp)
            .clip(shape)
            .background(c.surface2)
            .border(1.dp, c.line, shape)
            .drawBehind {
                val bar = 3.dp.toPx()
                val x = if (layoutDirection == LayoutDirection.Rtl) size.width - bar else 0f
                drawRect(c.accent, topLeft = Offset(x, 0f), size = Size(bar, size.height))
            }
            .padding(horizontal = 13.dp, vertical = 11.dp),
    ) {
        Text(
            // Three lines never need more; a huge share shouldn't lay out a paragraph for all of it.
            quote.take(QUOTE_PREVIEW_CHARS),
            fontFamily = PlexSerif,
            fontStyle = FontStyle.Italic,
            fontSize = 13.5.sp,
            lineHeight = 1.48.em,
            color = c.ink,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
        if (source.isNotEmpty() || noLink) {
            Spacer(Modifier.height(8.dp))
            Box(Modifier.fillMaxWidth().height(1.dp).background(c.line))
            Spacer(Modifier.height(7.dp))
            // Top-aligned so a wrapped no-link note keeps the icon beside its first line.
            Row(verticalAlignment = if (noLink && source.isEmpty()) Alignment.Top else Alignment.CenterVertically) {
                Icon(
                    painterResource(R.drawable.ic_attach_insert_link),
                    contentDescription = null,
                    // ink3, not blue: a missing link, not one to follow.
                    tint = if (source.isEmpty()) c.ink3 else c.blue,
                    modifier = Modifier.padding(top = if (source.isEmpty()) 1.dp else 0.dp).size(13.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    when {
                        source.isEmpty() -> stringResource(R.string.share_sheet_no_link)
                        source.size == 2 -> stringResource(R.string.share_sheet_quote_source, source[0], source[1])
                        else -> source[0]
                    },
                    fontFamily = PlexMono,
                    fontSize = 11.sp,
                    color = c.ink3,
                    maxLines = if (source.isEmpty()) 2 else 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TemplateDock(templates: List<CaptureTemplate>, actions: ShareSheetActions) {
    val c = MaterialTheme.grove
    Text(
        stringResource(R.string.share_sheet_templates_label).uppercase(),
        fontFamily = PlexSans,
        fontWeight = FontWeight.SemiBold,
        fontSize = 11.sp,
        letterSpacing = 0.06.em,
        color = c.ink3,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
    )
    FlowRow(
        Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 8.dp)
            // A near miss between tiles does nothing rather than leaving (and saving) the sheet.
            .pointerInput(Unit) { detectTapGestures { } },
        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        itemVerticalAlignment = Alignment.Top,
        maxItemsInEachRow = 4,
    ) {
        templates.forEach { template ->
            Column(
                Modifier
                    .width(68.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { actions.onTemplate(template) }
                    .testTag("share_template_${template.id}")
                    .padding(4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                MonogramTile(
                    letter = monogramLetter(template.name),
                    colorKey = template.color ?: nameHashPaletteKey(template.id),
                    size = 48.dp,
                    cornerRadius = 14.dp,
                    dashedBorder = true,
                    addBadge = true,
                )
                Text(
                    template.name,
                    fontFamily = PlexSans,
                    fontWeight = FontWeight.Medium,
                    fontSize = 11.5.sp,
                    lineHeight = 1.2.em,
                    color = c.ink2,
                    textAlign = TextAlign.Center,
                    maxLines = TEMPLATE_NAME_MAX_LINES,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Long template names wrap onto up to this many lines before ellipsizing (spec: share-intake). */
internal const val TEMPLATE_NAME_MAX_LINES = 3

@Composable
private fun NoTemplatesCard(onClick: () -> Unit) {
    val c = MaterialTheme.grove
    val shape = RoundedCornerShape(14.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 20.dp, bottom = 8.dp)
            .clip(shape)
            .background(c.surface2)
            .border(1.dp, c.line, shape)
            .clickable(onClick = onClick)
            .testTag("share_no_templates")
            .padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(c.surface)
                .dashedBorder(c.line2, 12.dp, strokeWidth = 1.dp),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Default.Add, contentDescription = null, tint = c.ink3, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(R.string.share_sheet_no_templates_title),
                fontFamily = PlexSans,
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp,
                color = c.ink,
            )
            Spacer(Modifier.height(2.dp))
            val body = stringResource(R.string.share_sheet_no_templates_body)
            // i18n: %shared_url is org-capture syntax, never translated
            val placeholder = "%shared_url"
            Text(
                buildAnnotatedString {
                    val at = body.indexOf(ARG)
                    if (at < 0) {
                        append(body)
                    } else {
                        append(body.substring(0, at))
                        withStyle(SpanStyle(fontFamily = PlexMono, fontSize = 11.sp, color = c.accent)) { append(placeholder) }
                        append(body.substring(at + ARG.length))
                    }
                },
                fontFamily = PlexSans,
                fontSize = 11.5.sp,
                lineHeight = 1.38.em,
                color = c.ink2,
            )
        }
        Spacer(Modifier.width(12.dp))
        Icon(
            Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = c.ink3,
            modifier = Modifier.size(16.dp),
        )
    }
}

// i18n: a string-resource argument marker, not UI text
private const val ARG = "%1\$s"

@Composable
private fun SavedConfirmation(
    state: ShareSheetState.SavedTemplate,
    templates: List<CaptureTemplate>,
    actions: ShareSheetActions,
) {
    val c = MaterialTheme.grove
    val template = templates.firstOrNull { it.id == state.templateId }
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = actions.onDone)
            .padding(start = 24.dp, end = 24.dp, top = 26.dp, bottom = 16.dp)
            .testTag("share_saved"),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val pop = remember { Animatable(0f) }
        LaunchedEffect(Unit) { pop.animateTo(1f, tween(240, easing = EaseOut)) }
        Box(
            Modifier
                .graphicsLayer {
                    val scale = 0.75f + 0.25f * pop.value
                    scaleX = scale
                    scaleY = scale
                    alpha = pop.value
                }
                .size(60.dp)
                .clip(CircleShape)
                .background(c.greenSoft),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Default.Check, contentDescription = null, tint = c.green, modifier = Modifier.size(28.dp))
        }
        Spacer(Modifier.height(14.dp))
        Text(
            stringResource(R.string.share_sheet_saved_title, state.templateName),
            fontFamily = PlexSans,
            fontWeight = FontWeight.SemiBold,
            fontSize = 19.sp,
            color = c.ink,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(6.dp))
        val dest = template?.let(::templateTargetLabel) ?: state.saved?.fileName.orEmpty()
        if (dest.isNotEmpty()) {
            Text(
                dest,
                fontFamily = PlexMono,
                fontSize = 12.sp,
                color = c.green,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(c.greenSoft)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }
        // The ignore rules hide the file: it was written, but won't show in the app.
        val ignored = state.saved?.ignored == true
        if (ignored) {
            Spacer(Modifier.height(8.dp))
            Text(
                stringResource(R.string.share_sheet_saved_ignored, stringResource(R.string.app_name)),
                fontFamily = PlexSans,
                fontSize = 12.sp,
                color = c.ink3,
                textAlign = TextAlign.Center,
                modifier = Modifier.testTag("share_saved_ignored"),
            )
        }
        Spacer(Modifier.height(16.dp))
        val entry = state.saved?.entryText.orEmpty()
        if (entry.isNotEmpty()) {
            val shape = RoundedCornerShape(12.dp)
            Text(
                entry,
                fontFamily = PlexMono,
                fontSize = 11.5.sp,
                lineHeight = 1.5.em,
                color = c.ink2,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(c.surface2)
                    .border(1.dp, c.line, shape)
                    .padding(horizontal = 13.dp, vertical = 11.dp),
            )
            Spacer(Modifier.height(18.dp))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val shape = RoundedCornerShape(12.dp)
            // Enabled once the write has finished and its location is known. Not offered
            // for an ignored file, which the app doesn't list.
            val canOpen = state.saved != null
            if (!ignored) Box(
                Modifier
                    .weight(1f)
                    .clip(shape)
                    .background(c.surface2)
                    .border(1.dp, c.line, shape)
                    .clickable(enabled = canOpen, onClick = actions.onOpenInEditor)
                    .testTag("share_open_in_editor")
                    .padding(horizontal = 12.dp, vertical = 11.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(R.string.share_sheet_open_in_editor),
                    fontFamily = PlexSans,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.5.sp,
                    color = if (canOpen) c.ink else c.ink3,
                )
            }
            Box(
                Modifier
                    .weight(1f)
                    .clip(shape)
                    .background(c.accent)
                    .clickable(onClick = actions.onDone)
                    .testTag("share_done")
                    .padding(horizontal = 12.dp, vertical = 11.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(R.string.share_sheet_done),
                    fontFamily = PlexSans,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.5.sp,
                    color = c.accentInk,
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        Text(
            stringResource(R.string.share_sheet_saved_hint),
            fontFamily = PlexSans,
            fontSize = 12.sp,
            lineHeight = 1.4.em,
            color = c.ink3,
            textAlign = TextAlign.Center,
        )
    }
}

/** `bookmarks.org › Web`: a template's target file, plus its heading path when it captures under one. */
internal fun templateTargetLabel(template: CaptureTemplate): String {
    val location = template.location as? TargetLocation.UnderHeading
    val path = location?.path?.takeIf { it.isNotEmpty() } ?: listOfNotNull(location?.title?.takeIf { it.isNotBlank() })
    return (listOf(template.targetFile) + path).joinToString(" › ")
}

/** The Settings › Sharing destination as the sheet names it: `inbox › Links`. */
internal fun shareTargetLabel(file: String, headingPath: String): String {
    val stem = file.trim().removeSuffix(".org")
    return (listOf(stem) + headingPath.split('/').filter { it.isNotEmpty() }).joinToString(" › ")
}

/** The host of [url] without a leading `www.`; empty when there's no URL or it doesn't parse. */
internal fun domainOf(url: String): String =
    runCatching { URI(url).host }.getOrNull().orEmpty().removePrefix("www.")

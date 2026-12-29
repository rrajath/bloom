package com.rrajath.grove.ui.screens.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.rrajath.grove.R
import com.rrajath.grove.sync.remote.webdav.ConnectionFailure
import com.rrajath.grove.ui.components.Pill
import com.rrajath.grove.ui.components.SyncedCheckIcon
import com.rrajath.grove.ui.theme.PlexMono
import com.rrajath.grove.ui.theme.PlexSans
import com.rrajath.grove.ui.theme.grove

internal const val WEBDAV_NAME_TAG = "webdav_name"
internal const val WEBDAV_SAVE_TAG = "webdav_save"
internal const val WEBDAV_ADDRESS_TAG = "webdav_address"
internal const val WEBDAV_USERNAME_TAG = "webdav_username"
internal const val WEBDAV_PASSWORD_TAG = "webdav_password"
internal const val WEBDAV_TEST_TAG = "webdav_test"
internal const val WEBDAV_CONNECT_TAG = "webdav_connect"

/** Settings › Sync › WebDAV. Closes itself once the vault is connected. */
@Composable
fun SettingsWebDavScreen(
    onBack: () -> Unit,
    viewModel: WebDavSetupViewModel = viewModel(factory = WebDavSetupViewModel.Factory),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val prompt by viewModel.prompt.state.collectAsStateWithLifecycle()
    LaunchedEffect(state.connected) { if (state.connected) onBack() }
    prompt?.let { PendingChangesDialog(it, viewModel.prompt) }
    WebDavSetupContent(
        state = state,
        onBack = onBack,
        onName = viewModel::setName,
        onRename = viewModel::rename,
        onAddress = viewModel::setAddress,
        onUsername = viewModel::setUsername,
        onPassword = viewModel::setPassword,
        onTest = viewModel::testConnection,
        onConnect = viewModel::connect,
        onConfirmHttp = viewModel::confirmUnencrypted,
        onCancelHttp = viewModel::cancelUnencrypted,
        onConfirmSwitch = viewModel::confirmSwitch,
        onCancelSwitch = viewModel::cancelSwitch,
    )
}

@Composable
internal fun WebDavSetupContent(
    state: WebDavSetupState,
    onBack: () -> Unit,
    onName: (String) -> Unit,
    onRename: () -> Unit,
    onAddress: (String) -> Unit,
    onUsername: (String) -> Unit,
    onPassword: (String) -> Unit,
    onTest: () -> Unit,
    onConnect: () -> Unit,
    onConfirmHttp: () -> Unit,
    onCancelHttp: () -> Unit,
    onConfirmSwitch: () -> Unit,
    onCancelSwitch: () -> Unit,
) {
    val c = MaterialTheme.grove
    SettingsPageScaffold(
        title = stringResource(R.string.remote_storage_webdav),
        onBack = onBack,
        titleBadge = { ExperimentalPill() },
    ) {
        SetupField(
            label = stringResource(R.string.remote_name),
            value = state.name,
            onChange = onName,
            placeholder = stringResource(R.string.remote_name_placeholder),
            tag = WEBDAV_NAME_TAG,
            isProse = true,
        )
        SetupField(
            label = stringResource(R.string.remote_address),
            value = state.address,
            onChange = onAddress,
            placeholder = stringResource(R.string.remote_address_placeholder),
            tag = WEBDAV_ADDRESS_TAG,
            keyboardType = KeyboardType.Uri,
            error = when (state.addressError) {
                AddressError.INVALID -> stringResource(R.string.remote_error_address)
                AddressError.PUBLIC_HTTP -> stringResource(R.string.remote_error_public_http)
                null -> null
            },
        )
        SetupField(
            label = stringResource(R.string.remote_username),
            value = state.username,
            onChange = onUsername,
            placeholder = stringResource(R.string.remote_username),
            tag = WEBDAV_USERNAME_TAG,
        )
        SetupField(
            label = stringResource(R.string.remote_password),
            value = state.password,
            onChange = onPassword,
            placeholder = stringResource(R.string.remote_password),
            tag = WEBDAV_PASSWORD_TAG,
            keyboardType = KeyboardType.Password,
            isLast = true,
        )
        state.notice?.let { SetupNoticeCard(it) }
        SetupButton(
            label = stringResource(if (state.testing) R.string.remote_testing else R.string.remote_test),
            enabled = state.canTest,
            primary = false,
            tag = WEBDAV_TEST_TAG,
            onClick = onTest,
        )
        // A new name alone needs no test, so Save stands where Connect would be.
        val isRename = state.canRename && !state.canConnect
        SetupButton(
            label = stringResource(if (isRename) R.string.action_save else R.string.remote_connect),
            enabled = isRename || state.canConnect,
            primary = true,
            tag = if (isRename) WEBDAV_SAVE_TAG else WEBDAV_CONNECT_TAG,
            onClick = if (isRename) onRename else onConnect,
        )
        Text(
            stringResource(R.string.remote_backup_note) + " " + stringResource(R.string.remote_password_note),
            fontFamily = PlexSans, fontSize = 12.sp, lineHeight = 1.5.em, color = c.ink2,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
    }
    if (state.confirmHttp) {
        SetupDialog(
            title = stringResource(R.string.remote_http_title),
            body = stringResource(R.string.remote_http_body),
            confirm = stringResource(R.string.remote_http_confirm),
            isDanger = true,
            onConfirm = onConfirmHttp, onCancel = onCancelHttp,
        )
    }
    state.confirmSwitch?.let { files ->
        val app = stringResource(R.string.app_name)
        SetupDialog(
            title = stringResource(if (files == 0) R.string.remote_switch_empty_title else R.string.remote_switch_title),
            body = if (files == 0) {
                stringResource(R.string.remote_switch_empty_body, app)
            } else {
                pluralStringResource(R.plurals.remote_switch_body, files, files, app)
            },
            confirm = stringResource(R.string.remote_connect),
            isDanger = false,
            onConfirm = onConfirmSwitch, onCancel = onCancelSwitch,
        )
    }
}

@Composable
internal fun ExperimentalPill() {
    val c = MaterialTheme.grove
    Pill(text = stringResource(R.string.remote_badge_experimental), fg = c.amber, bg = c.amberSoft)
}

@Composable
internal fun SetupField(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    tag: String,
    keyboardType: KeyboardType = KeyboardType.Text,
    error: String? = null,
    isLast: Boolean = false,
    /** Words in the user's own language, rather than an address or a login. */
    isProse: Boolean = false,
) {
    val c = MaterialTheme.grove
    val shape = RoundedCornerShape(13.dp)
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Column(Modifier.padding(bottom = 12.dp)) {
        Text(
            label,
            fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, color = c.ink2,
            modifier = Modifier.padding(start = 4.dp, end = 4.dp, bottom = 4.dp),
        )
        val textStyle = TextStyle(
            // Addresses and logins read left to right in every language, from the field's start edge.
            fontFamily = if (isProse) PlexSans else PlexMono, fontSize = 13.5.sp, color = c.ink,
            textDirection = if (isProse) TextDirection.Content else TextDirection.Ltr,
            textAlign = when {
                isProse -> TextAlign.Start
                isRtl -> TextAlign.Right
                else -> TextAlign.Left
            },
        )
        val keyboardOptions = KeyboardOptions(
            capitalization = if (isProse) KeyboardCapitalization.Sentences else KeyboardCapitalization.None,
            autoCorrectEnabled = isProse,
            keyboardType = keyboardType,
            imeAction = if (isLast) ImeAction.Done else ImeAction.Next,
        )
        val modifier = Modifier
            .fillMaxWidth()
            .testTag(tag)
            .semantics {
                contentDescription = label
                if (error != null) error(error)
            }
        val box: @Composable (field: @Composable () -> Unit, trailing: (@Composable () -> Unit)?) -> Unit =
            { field, trailing ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(shape)
                        .background(c.surface)
                        .border(1.dp, if (error != null) c.red else c.line2, shape)
                        .padding(start = 14.dp, end = if (trailing == null) 14.dp else 0.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                        if (value.isEmpty()) {
                            Text(placeholder, fontFamily = PlexSans, fontSize = 13.5.sp, color = c.ink3)
                        }
                        field()
                    }
                    trailing?.invoke()
                }
            }
        if (keyboardType == KeyboardType.Password) {
            PasswordInput(value, onChange, textStyle, keyboardOptions, modifier, box)
        } else {
            BasicTextField(
                value = value,
                onValueChange = onChange,
                singleLine = true,
                textStyle = textStyle,
                cursorBrush = SolidColor(c.accent),
                keyboardOptions = keyboardOptions,
                decorationBox = { field -> box(field, null) },
                modifier = modifier,
            )
        }
        if (error != null) {
            Text(
                error,
                fontFamily = PlexSans, fontSize = 12.sp, color = c.red,
                modifier = Modifier
                    .padding(start = 4.dp, end = 4.dp, top = 4.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}

/**
 * A password: dots, except for the last typed character, which shows for a moment unless
 * Android's "Show passwords" setting is off. The eye button shows all of it until it is tapped
 * again or the field leaves the screen.
 */
@Composable
private fun PasswordInput(
    value: String,
    onChange: (String) -> Unit,
    textStyle: TextStyle,
    keyboardOptions: KeyboardOptions,
    modifier: Modifier,
    box: @Composable (field: @Composable () -> Unit, trailing: (@Composable () -> Unit)?) -> Unit,
) {
    val c = MaterialTheme.grove
    // Not saveable, either of them: a password doesn't belong in the saved instance state.
    val state = remember { TextFieldState(value) }
    var visible by remember { mutableStateOf(false) }
    // For a value set from outside, such as a saved password that loads after the field shows.
    LaunchedEffect(value) {
        if (state.text.toString() != value) state.setTextAndPlaceCursorAtEnd(value)
    }
    BasicSecureTextField(
        state = state,
        modifier = modifier,
        // Reports the edit as it happens, so [value] never trails what was typed.
        inputTransformation = InputTransformation { onChange(asCharSequence().toString()) },
        textStyle = textStyle,
        cursorBrush = SolidColor(c.accent),
        keyboardOptions = keyboardOptions,
        textObfuscationMode =
            if (visible) TextObfuscationMode.Visible else TextObfuscationMode.RevealLastTyped,
        decorator = { field ->
            box(field) {
                IconButton(onClick = { visible = !visible }) {
                    Icon(
                        if (visible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                        contentDescription = stringResource(
                            if (visible) R.string.remote_hide_password else R.string.remote_show_password,
                        ),
                        tint = c.ink2,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        },
    )
}

@Composable
private fun SetupNoticeCard(notice: SetupNotice) {
    val c = MaterialTheme.grove
    val works = notice is SetupNotice.Works
    val shape = RoundedCornerShape(13.dp)
    val (title, body) = when (notice) {
        is SetupNotice.Works -> stringResource(R.string.remote_ok_title) to
            pluralStringResource(R.plurals.remote_ok_body, notice.files, notice.files)
        is SetupNotice.Failed -> notice.failure.texts().let { (t, b) -> stringResource(t) to stringResource(b) }
        SetupNotice.NotSaved ->
            stringResource(R.string.remote_fail_save_title) to stringResource(R.string.remote_fail_save_body)
    }
    Row(
        Modifier
            .padding(bottom = 12.dp)
            .fillMaxWidth()
            .clip(shape)
            .background(if (works) c.greenSoft else c.redSoft)
            .border(1.dp, if (works) c.green else c.red, shape)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }
            .padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier.size(20.dp).clip(CircleShape).background(if (works) c.green else c.red),
            contentAlignment = Alignment.Center,
        ) {
            if (works) {
                SyncedCheckIcon(contentDescription = null, modifier = Modifier.size(14.dp), tint = c.bg)
            } else {
                Text(
                    "!",
                    fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, lineHeight = 12.sp,
                    color = c.bg,
                )
            }
        }
        Column(Modifier.weight(1f)) {
            Text(
                title,
                fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, lineHeight = 1.5.em,
                color = c.ink,
            )
            Text(body, fontFamily = PlexSans, fontSize = 13.sp, lineHeight = 1.5.em, color = c.ink)
        }
    }
}

/** Title and body. [ConnectionFailure.PUBLIC_HTTP] is shown under the address field instead. */
private fun ConnectionFailure.texts(): Pair<Int, Int> = when (this) {
    ConnectionFailure.SIGN_IN_REJECTED -> R.string.remote_fail_sign_in_title to R.string.remote_fail_sign_in_body
    ConnectionFailure.FOLDER_MISSING -> R.string.remote_fail_folder_title to R.string.remote_fail_folder_body
    ConnectionFailure.UNREACHABLE, ConnectionFailure.PUBLIC_HTTP ->
        R.string.remote_fail_unreachable_title to R.string.remote_fail_unreachable_body
    ConnectionFailure.CERTIFICATE_NOT_TRUSTED ->
        R.string.remote_fail_certificate_title to R.string.remote_fail_certificate_body
    ConnectionFailure.NOT_WEBDAV -> R.string.remote_fail_not_webdav_title to R.string.remote_fail_not_webdav_body
}

@Composable
internal fun SetupButton(
    label: String,
    enabled: Boolean,
    primary: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    val c = MaterialTheme.grove
    val shape = RoundedCornerShape(14.dp)
    val outlined = enabled && !primary
    Box(
        Modifier
            .padding(bottom = 8.dp)
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(shape)
            .background(if (!enabled) c.surface3 else if (primary) c.accent else c.surface)
            .then(if (outlined) Modifier.border(1.dp, c.line, shape) else Modifier)
            .testTag(tag)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 15.sp,
            color = if (!enabled) c.ink3 else if (primary) c.accentInk else c.ink,
        )
    }
}

@Composable
private fun SetupDialog(
    title: String, body: String, confirm: String, isDanger: Boolean, onConfirm: () -> Unit, onCancel: () -> Unit,
) {
    val c = MaterialTheme.grove
    AlertDialog(
        onDismissRequest = onCancel,
        containerColor = c.surface,
        shape = RoundedCornerShape(18.dp),
        title = {
            Text(
                title,
                fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, color = c.ink,
            )
        },
        text = {
            Text(
                body,
                fontFamily = PlexSans, fontSize = 13.5.sp, lineHeight = 1.5.em, color = c.ink2,
            )
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(
                    confirm,
                    fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 13.sp,
                    color = if (isDanger) c.red else c.accent,
                )
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel) {
                Text(
                    stringResource(R.string.action_cancel),
                    fontFamily = PlexSans, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = c.accent,
                )
            }
        },
    )
}

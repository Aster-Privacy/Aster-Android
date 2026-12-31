//
// Aster Communications Inc.
//
// Copyright (c) 2026 Aster Communications Inc.
//
// This file is part of this project.
//
// This program is free software: you can redistribute it and/or modify
// it under the terms of the GNU Affero General Public License as published by
// the Free Software Foundation, either version 3 of the License, or
// (at your option) any later version.
//
// This program is distributed in the hope that it will be useful,
// but WITHOUT ANY WARRANTY; without even the implied warranty of
// MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
// GNU Affero General Public License for more details.
//
// You should have received a copy of the GNU Affero General Public License
// along with this program. If not, see <https://www.gnu.org/licenses/>.
//

package org.astermail.android.ui.auth

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Inbox
import androidx.compose.material.icons.filled.Mail
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import compose.icons.TablerIcons
import compose.icons.tablericons.Eye
import compose.icons.tablericons.EyeOff
import java.text.NumberFormat
import kotlinx.coroutines.launch
import org.astermail.android.R
import org.astermail.android.api.external_accounts.TestConnectionRequest
import org.astermail.android.auth.mail_provider
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterSpacing
import org.astermail.android.design.components.AsterButton
import org.astermail.android.design.components.AsterIconButton
import org.astermail.android.design.components.AsterSecondaryButton
import org.astermail.android.design.components.AsterTextField
import org.astermail.android.design.components.aster_spinner
import org.astermail.android.imports.ExternalAccountsError
import org.astermail.android.imports.ExternalAccountsViewModel
import org.astermail.android.imports.SetupImportError
import org.astermail.android.imports.SetupImportViewModel
import org.astermail.android.imports.is_expected_authorize_url
import org.astermail.android.imports.oauth_return_store
import org.astermail.android.ui.common.start_external_intent
import org.astermail.android.ui.settings.detail.IMPORT_FILE_TOO_LARGE
import org.astermail.android.ui.settings.detail.ImportViewModel
import org.astermail.android.ui.settings.detail.detail_row
import org.astermail.android.ui.settings.detail.external_provider_preset
import org.astermail.android.ui.settings.detail.normalize_app_password
import org.astermail.android.ui.settings.detail.settings_group
import org.astermail.android.ui.settings.detail.settings_row_gap
import org.astermail.android.ui.settings.detail.start_uri_import

private val password_domains = mapOf(
    mail_provider.gmail to "@gmail.com",
    mail_provider.yahoo to "@yahoo.com",
    mail_provider.icloud to "@icloud.com",
)

private val address_shape = Regex("^[^\\s@]+@[^\\s@.]+(\\.[^\\s@.]+)+$")

internal data class bring_mail_progress(
    val label: String,
    val fraction: Float?,
    val is_done: Boolean = false,
    val is_upload: Boolean = false,
)

internal fun as_field_hint(message: String): String = message.trimEnd('.', '\u3002', '\u0964')

@Composable
fun RegisterBringMailStep(
    provider: mail_provider,
    on_change_provider: () -> Unit,
    on_done: () -> Unit,
    start_email: String = "",
    is_resumed: Boolean = false,
    accounts_vm: ExternalAccountsViewModel = hiltViewModel(),
    setup_vm: SetupImportViewModel = hiltViewModel(),
    import_vm: ImportViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val accounts by accounts_vm.state.collectAsStateWithLifecycle()
    val setup by setup_vm.state.collectAsStateWithLifecycle()
    val upload by import_vm.upload.collectAsStateWithLifecycle()
    var email by rememberSaveable { mutableStateOf(start_email) }
    var password by remember { mutableStateOf("") }
    var field_error by remember { mutableStateOf<Int?>(null) }
    var only_new by rememberSaveable(provider) { mutableStateOf<Boolean?>(null) }
    val preset = password_domains[provider]?.let { external_provider_preset(it) }
    val account = accounts.accounts.maxByOrNull { it.created_at }
    val has_failed = setup.progress?.status == "error"

    val pick_file = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) scope.launch { start_uri_import(import_vm, context.contentResolver, uri) }
    }

    val oauth_callback by oauth_return_store.pending.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        accounts_vm.load()
        accounts_vm.drop_finished_oauth()
    }
    DisposableEffect(Unit) {
        oauth_return_store.open_screens++
        onDispose { oauth_return_store.open_screens-- }
    }
    LaunchedEffect(oauth_callback) {
        val callback = oauth_callback ?: return@LaunchedEffect
        if (oauth_return_store.pending.compareAndSet(callback, null)) accounts_vm.finish_oauth(callback)
    }
    LaunchedEffect(account?.account_token, accounts.connecting_provider) {
        if (account != null && accounts.connecting_provider == null) setup_vm.watch(account.account_token)
    }
    LaunchedEffect(accounts.authorize_url) {
        val url = accounts.authorize_url ?: return@LaunchedEffect
        val has_opened = is_expected_authorize_url("microsoft", url) && start_external_intent(
            context,
            Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        if (has_opened) accounts_vm.consume_authorize_url() else accounts_vm.cancel_oauth()
    }

    val connect: () -> Unit = {
        val address = email.trim()
        field_error = when {
            preset == null -> null
            !address_shape.matches(address) -> R.string.setup_bring_email_invalid
            password.isBlank() -> R.string.setup_bring_password_missing
            else -> null
        }
        val new_only = only_new == true
        val unfinished = accounts.accounts.firstOrNull { it.protocol == "oauth_imap" && it.last_sync_at == null }
        if (preset == null && unfinished != null) {
            setup_vm.reset()
            accounts_vm.start_import(unfinished, new_only) { setup_vm.watch(unfinished.account_token) }
        } else if (preset == null) {
            accounts_vm.start_oauth("microsoft", new_only)
        } else if (field_error == null) {
            val secret = normalize_app_password(preset.host, password)
            setup_vm.test(TestConnectionRequest(preset.host, preset.port, address, secret, use_tls = preset.use_tls)) {
                val saved = accounts.accounts.firstOrNull {
                    accounts.decrypted[it.account_token]?.email.equals(address, ignoreCase = true)
                }
                if (saved != null) {
                    setup_vm.reset()
                    accounts_vm.start_import(saved, new_only) { setup_vm.watch(saved.account_token) }
                } else {
                    accounts_vm.submit_manual_imap(
                        email = address,
                        host = preset.host,
                        port = preset.port,
                        username = address,
                        password = secret,
                        use_tls = preset.use_tls,
                        smtp_host = preset.smtp_host,
                        smtp_port = preset.smtp_port,
                        smtp_username = address,
                        smtp_password = secret,
                        only_new = new_only,
                    )
                }
            }
        }
    }

    val sync = setup.progress
    val progress = when {
        upload.is_uploading -> bring_mail_progress(
            label = stringResource(R.string.setup_import_uploading),
            fraction = upload.current_chunk.toFloat() / upload.total_chunks.coerceAtLeast(1),
            is_upload = true,
        )
        upload.job_created -> bring_mail_progress(
            stringResource(R.string.setup_import_uploaded),
            1f,
            is_done = true,
            is_upload = true,
        )
        account == null || has_failed || accounts.connecting_provider != null || accounts.manual_submitting -> null
        accounts.error == ExternalAccountsError.UPDATE_FAILED || accounts.error == ExternalAccountsError.SYNC_FAILED -> null
        sync?.status == "complete" && only_new == true -> bring_mail_progress(
            stringResource(R.string.setup_mode_done, provider_rows.first { it.provider == provider }.name),
            1f,
            true,
        )
        sync?.status == "complete" -> bring_mail_progress(stringResource(R.string.setup_import_done), 1f, true)
        sync == null || sync.total_messages <= 0 ->
            bring_mail_progress(stringResource(R.string.setup_import_starting), null)
        else -> bring_mail_progress(
            label = stringResource(
                R.string.setup_import_progress,
                NumberFormat.getInstance().format(sync.processed_messages),
                NumberFormat.getInstance().format(sync.total_messages),
            ),
            fraction = sync.processed_messages.toFloat() / sync.total_messages,
        )
    }
    val error = when {
        field_error != null -> field_error
        upload.error == IMPORT_FILE_TOO_LARGE -> R.string.import_file_too_large
        upload.error != null -> R.string.setup_import_upload_failed
        setup.error == SetupImportError.PASSWORD -> R.string.setup_bring_password_refused
        setup.error == SetupImportError.CONNECTION -> R.string.setup_bring_failed
        accounts.error == ExternalAccountsError.OAUTH_FAILED -> R.string.ext_error_oauth_failed
        accounts.error == ExternalAccountsError.MANUAL_LIMIT -> R.string.setup_bring_limit
        accounts.error == ExternalAccountsError.OAUTH_LIMIT -> R.string.setup_bring_limit
        accounts.error == ExternalAccountsError.OAUTH_DENIED -> R.string.ext_error_oauth_denied
        accounts.error == ExternalAccountsError.OAUTH_EXPIRED -> R.string.ext_error_oauth_expired
        accounts.error == ExternalAccountsError.OAUTH_NOT_CONNECTED -> R.string.ext_error_oauth_not_connected
        accounts.error == ExternalAccountsError.OAUTH_WRONG_ACCOUNT -> R.string.ext_error_oauth_wrong_account
        accounts.error == ExternalAccountsError.LOAD_FAILED -> null
        accounts.error != null && provider == mail_provider.outlook -> R.string.ext_error_oauth_failed
        accounts.error != null -> R.string.setup_bring_failed
        has_failed -> R.string.setup_import_failed
        else -> null
    }
    val email_error = error.takeIf { it == R.string.setup_bring_email_invalid }
    val password_error = error.takeIf {
        it == R.string.setup_bring_password_missing || it == R.string.setup_bring_password_refused
    }
    val page_error = error.takeIf { email_error == null && password_error == null }
    val is_waiting_for_account = accounts.manual_success && account == null && accounts.error == null

    val leave: () -> Unit = {
        accounts_vm.cancel_oauth()
        setup_vm.cancel_test()
        import_vm.clear_upload_message()
        on_change_provider()
    }
    BackHandler { leave() }

    if (is_resumed && !accounts.accounts_loaded) {
        onboarding_column {
            aster_spinner(
                color = AsterMaterial.colors.accent_blue,
                stroke_width = 3.dp,
                modifier = Modifier.size(36.dp).align(Alignment.CenterHorizontally),
            )
        }
        return
    }

    bring_mail_content(
        provider = provider,
        email = email,
        password = password,
        is_busy = setup.testing || accounts.manual_submitting || accounts.connecting_provider != null ||
            is_waiting_for_account,
        error = page_error?.let { stringResource(it) },
        progress = progress,
        on_email = {
            email = it
            field_error = null
            setup_vm.clear_error()
        },
        on_password = {
            password = it
            field_error = null
            setup_vm.clear_error()
        },
        on_create_password = {
            preset?.app_password_url?.let {
                start_external_intent(context, Intent(Intent.ACTION_VIEW, Uri.parse(it)))
            }
        },
        on_open = { start_external_intent(context, Intent(Intent.ACTION_VIEW, Uri.parse(it))) },
        on_connect = connect,
        on_cancel = if (accounts.connecting_provider != null) accounts_vm::cancel_oauth else null,
        on_file = {
            import_vm.clear_upload_message()
            pick_file.launch("*/*")
        },
        on_change_provider = leave,
        on_done = on_done,
        only_new = only_new,
        on_mode = { only_new = it },
        email_error = email_error?.let { as_field_hint(stringResource(it)) },
        password_error = password_error?.let { as_field_hint(stringResource(it)) },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun bring_mail_content(
    provider: mail_provider,
    email: String,
    password: String,
    is_busy: Boolean,
    error: String?,
    progress: bring_mail_progress?,
    on_email: (String) -> Unit,
    on_password: (String) -> Unit,
    on_create_password: () -> Unit,
    on_connect: () -> Unit,
    on_cancel: (() -> Unit)?,
    on_file: () -> Unit,
    on_change_provider: () -> Unit,
    on_done: () -> Unit,
    show_password: Boolean = false,
    on_open: (String) -> Unit = {},
    initial_page: Int? = null,
    only_new: Boolean? = false,
    on_mode: (Boolean?) -> Unit = {},
    email_error: String? = null,
    password_error: String? = null,
) {
    val colors = AsterMaterial.colors
    val row = provider_rows.first { it.provider == provider }
    val name = row.name.ifEmpty { stringResource(R.string.setup_bring_old_provider) }
    val is_file_only = provider == mail_provider.proton || provider == mail_provider.other
    var password_visible by remember { mutableStateOf(show_password) }
    val guide = remember(provider) { import_guide_pages(provider) }
    var guide_page by rememberSaveable(provider) { mutableStateOf(initial_page) }
    val has_error = error != null || email_error != null || password_error != null
    val page = guide_page ?: if (has_error) guide.size else 0
    LaunchedEffect(has_error, guide_page) {
        if (has_error && guide_page == null) guide_page = guide.size
    }
    val copies_nothing = only_new == true && progress?.is_upload != true
    val asks_mode = progress == null && !is_file_only && only_new == null
    val leave_guide: () -> Unit = {
        if (is_file_only) {
            on_change_provider()
        } else {
            guide_page = null
            on_mode(null)
        }
    }
    BackHandler(enabled = progress == null && !asks_mode && !is_busy && (page > 0 || !is_file_only)) {
        if (page > 0) guide_page = page - 1 else leave_guide()
    }

    onboarding_column(
        scroll_state = key(page, asks_mode, progress != null) { rememberScrollState() },
    ) {
        if (progress != null && progress.is_done) {
            onboarding_title(title = progress.label, is_success = true)
            AsterButton(label = stringResource(R.string.continue_action), onClick = on_done)
            return@onboarding_column
        }
        if (progress != null) {
            onboarding_title(
                title = if (copies_nothing) {
                    stringResource(R.string.setup_bring_connect, name)
                } else {
                    stringResource(R.string.setup_bring_title)
                },
                subtitle = progress.label.takeUnless { copies_nothing },
            )
            aster_spinner(
                color = colors.accent_blue,
                stroke_width = 3.dp,
                modifier = Modifier.size(36.dp).align(Alignment.CenterHorizontally),
            )
            Spacer(Modifier.height(AsterSpacing.xl))
            val bar = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape)
            val track = colors.text_primary.copy(alpha = 0.10f)
            if (progress.fraction == null) {
                LinearProgressIndicator(modifier = bar, color = colors.accent_blue, trackColor = track, gapSize = 0.dp)
            } else {
                LinearProgressIndicator(
                    progress = { progress.fraction.coerceIn(0f, 1f) },
                    modifier = bar,
                    color = colors.accent_blue,
                    trackColor = track,
                    gapSize = 0.dp,
                    drawStopIndicator = {},
                )
            }
            if (!copies_nothing) {
                Spacer(Modifier.height(AsterSpacing.lg))
                Text(
                    text = stringResource(R.string.setup_bring_started),
                    color = colors.text_secondary,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.height(AsterSpacing.xl))
            AsterButton(label = stringResource(R.string.continue_action), onClick = on_done)
            return@onboarding_column
        }
        if (asks_mode) {
            onboarding_title(title = stringResource(R.string.setup_mode_title, name))
            settings_group {
                detail_row(
                    title = stringResource(R.string.setup_mode_all),
                    subtitle = stringResource(R.string.setup_mode_all_tip),
                    icon = Icons.Filled.Inbox,
                    on_click = { on_mode(false) },
                )
                settings_row_gap()
                detail_row(
                    title = stringResource(R.string.setup_mode_new),
                    subtitle = stringResource(R.string.setup_mode_new_tip),
                    icon = Icons.Filled.Mail,
                    on_click = { on_mode(true) },
                )
            }
            Spacer(Modifier.height(AsterSpacing.sm))
            onboarding_text_link(label = stringResource(R.string.setup_bring_change), on_click = on_change_provider)
            onboarding_text_link(label = stringResource(R.string.skip_for_now), on_click = on_done)
            return@onboarding_column
        }
        if (page < guide.size) {
            import_guide_content(
                pages = guide,
                page = page,
                name = import_guide_brands[provider] ?: name,
                logo = provider_rows.firstOrNull { it.provider == provider }?.icon,
                on_page = { guide_page = it },
                on_open = on_open,
                on_leave = leave_guide,
                on_done = on_done,
            )
            return@onboarding_column
        }

        val step = if (guide.isEmpty()) "" else {
            stringResource(R.string.setup_guide_step, guide.size + 1, guide.size + 1) + "\n"
        }
        if (copies_nothing) {
            onboarding_title(title = stringResource(R.string.setup_bring_connect, name), subtitle = step.trim())
        } else {
            onboarding_title(
                title = stringResource(R.string.setup_bring_title),
                subtitle = step + stringResource(
                    when {
                        is_file_only -> R.string.setup_bring_file_body
                        provider == mail_provider.outlook -> R.string.setup_guide_outlook_body
                        else -> R.string.setup_bring_body
                    },
                    name,
                ),
            )
        }
        if (provider in password_domains) {
            AsterTextField(
                value = email,
                onValueChange = on_email,
                label = stringResource(R.string.setup_bring_email, name),
                placeholder = stringResource(R.string.setup_source_old_placeholder).substringBefore('@') +
                    password_domains.getValue(provider),
                error_text = email_error,
                enabled = !is_busy,
                keyboard_options = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
                content_type = ContentType.EmailAddress,
            )
            Spacer(Modifier.height(AsterSpacing.md))
            AsterTextField(
                value = password,
                onValueChange = on_password,
                label = stringResource(R.string.setup_bring_app_password),
                placeholder = stringResource(R.string.setup_bring_app_password),
                error_text = password_error,
                enabled = !is_busy,
                visual_transformation =
                    if (password_visible) VisualTransformation.None else PasswordVisualTransformation(),
                keyboard_options = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                keyboard_actions = KeyboardActions(onDone = { on_connect() }),
                trailing_icon = {
                    AsterIconButton(
                        icon = if (password_visible) TablerIcons.EyeOff else TablerIcons.Eye,
                        content_description = stringResource(
                            if (password_visible) R.string.hide_password else R.string.show_password,
                        ),
                        onClick = { password_visible = !password_visible },
                        tint = colors.text_muted,
                    )
                },
            )
            Spacer(Modifier.height(AsterSpacing.sm))
            Text(
                text = stringResource(R.string.setup_bring_password_hint),
                color = colors.text_tertiary,
                fontSize = 13.sp,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(AsterSpacing.lg)) {
                listOf<Pair<Int, () -> Unit>>(
                    R.string.setup_guide_show to { guide_page = 0 },
                    R.string.ext_app_password_create to on_create_password,
                ).forEach { (label, action) ->
                    Text(
                        text = stringResource(label),
                        color = colors.text_secondary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        textDecoration = TextDecoration.Underline,
                        modifier = Modifier
                            .clickable(enabled = !is_busy, onClick = action)
                            .padding(vertical = AsterSpacing.sm),
                    )
                }
            }
            Spacer(Modifier.height(if (error == null) AsterSpacing.md else AsterSpacing.xs))
        }
        if (error != null) {
            Text(
                text = error,
                color = colors.danger,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            Spacer(Modifier.height(AsterSpacing.lg))
        }
        if (is_file_only) {
            AsterButton(label = stringResource(R.string.setup_bring_file), onClick = on_file)
        } else {
            AsterButton(
                label = stringResource(
                    if (provider == mail_provider.outlook) R.string.setup_bring_sign_in else R.string.setup_bring_connect,
                    name,
                ),
                onClick = on_connect,
                is_loading = is_busy,
            )
            Spacer(Modifier.height(AsterSpacing.md))
            AsterSecondaryButton(
                label = stringResource(R.string.setup_bring_file),
                onClick = on_file,
                enabled = !is_busy,
            )
        }
        Spacer(Modifier.height(AsterSpacing.sm))
        if (is_file_only) {
            onboarding_text_link(
                label = stringResource(R.string.setup_guide_show),
                on_click = { guide_page = 0 },
            )
        }
        if (on_cancel != null) {
            onboarding_text_link(label = stringResource(R.string.cancel), on_click = on_cancel)
        } else {
            onboarding_text_link(
                label = stringResource(R.string.setup_bring_change),
                on_click = on_change_provider,
                enabled = !is_busy,
            )
        }
        onboarding_text_link(label = stringResource(R.string.skip_for_now), on_click = on_done)
    }
}

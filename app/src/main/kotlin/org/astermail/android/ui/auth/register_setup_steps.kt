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

import android.widget.Toast
import androidx.compose.material.icons.filled.Mail
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddCircle
import androidx.compose.material.icons.filled.AlternateEmail
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Undo
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import compose.icons.TablerIcons
import compose.icons.tablericons.ChevronDown
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.astermail.android.R
import org.astermail.android.auth.alias_candidates
import org.astermail.android.auth.mail_provider
import org.astermail.android.auth.recognize_provider
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterSpacing
import org.astermail.android.design.components.AsterButton
import org.astermail.android.design.components.AsterSecondaryButton
import org.astermail.android.design.components.AsterTextField
import org.astermail.android.design.components.aster_menu
import org.astermail.android.design.components.aster_menu_item
import org.astermail.android.design.components.aster_spinner
import org.astermail.android.settings.SettingsViewModel
import org.astermail.android.settings.shared_settings_view_model
import org.astermail.android.ui.settings.detail.detail_row
import org.astermail.android.ui.settings.detail.settings_group
import org.astermail.android.ui.settings.detail.settings_row_gap
import org.astermail.android.ui.settings.detail.settings_toggle_row

private const val free_alias_limit = 5
private const val alias_check_delay_ms = 500L
private const val preferences_wait_ms = 20_000L
private val alias_loading_height = 156.dp
private val undo_options = listOf(5, 10, 20, 30)

internal data class provider_row(val provider: mail_provider, val name: String, val icon: Int?)

internal val provider_rows = listOf(
    provider_row(mail_provider.gmail, "Gmail", R.drawable.ic_brand_gmail),
    provider_row(mail_provider.outlook, "Outlook", R.drawable.ic_brand_outlook),
    provider_row(mail_provider.yahoo, "Yahoo", R.drawable.ic_brand_yahoo),
    provider_row(mail_provider.icloud, "iCloud", R.drawable.ic_brand_icloud),
    provider_row(mail_provider.proton, "Proton", R.drawable.ic_brand_proton),
    provider_row(mail_provider.other, "", null),
)

@Composable
fun RegisterSourceStep(
    on_pick: (mail_provider) -> Unit,
    on_new: () -> Unit,
    on_address: (String) -> Unit = {},
) {
    val colors = AsterMaterial.colors
    var other_open by rememberSaveable { mutableStateOf(false) }
    var old_address by rememberSaveable { mutableStateOf("") }
    val match = recognize_provider(old_address)
    val address_focus = remember { FocusRequester() }
    val pick_address: () -> Unit = {
        match?.let {
            on_address(old_address.trim())
            on_pick(it)
        }
    }

    LaunchedEffect(other_open) {
        if (other_open) {
            withFrameNanos { }
            runCatching { address_focus.requestFocus() }
        }
    }

    onboarding_column {
        onboarding_title(
            title = stringResource(R.string.setup_source_title),
            subtitle = stringResource(R.string.setup_source_question),
        )
        settings_group {
            provider_rows.forEachIndexed { index, row ->
                if (index > 0) settings_row_gap()
                detail_row(
                    title = row.name.ifEmpty { stringResource(R.string.setup_source_other) },
                    leading = {
                        if (row.icon != null) {
                            Image(painterResource(row.icon), null, Modifier.size(22.dp))
                        } else {
                            Icon(Icons.Filled.Mail, null, Modifier.size(22.dp), colors.text_secondary)
                        }
                    },
                    on_click = {
                        if (row.provider == mail_provider.other) {
                            other_open = true
                        } else {
                            on_address("")
                            on_pick(row.provider)
                        }
                    },
                )
            }
        }
        if (other_open) {
            Spacer(Modifier.height(AsterSpacing.lg))
            AsterTextField(
                value = old_address,
                onValueChange = { old_address = it },
                modifier = Modifier.focusRequester(address_focus),
                label = stringResource(R.string.setup_source_old_address),
                placeholder = stringResource(R.string.setup_source_old_placeholder),
                keyboard_options = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    keyboardType = KeyboardType.Email,
                    imeAction = ImeAction.Done,
                ),
                keyboard_actions = KeyboardActions(onDone = { pick_address() }),
                content_type = ContentType.EmailAddress,
            )
            Spacer(Modifier.height(AsterSpacing.md))
            AsterButton(
                label = stringResource(R.string.continue_action),
                onClick = pick_address,
                enabled = match != null,
            )
        }
        Spacer(Modifier.height(AsterSpacing.md))
        AsterSecondaryButton(
            label = stringResource(R.string.setup_source_new),
            onClick = on_new,
        )
    }
}

@Composable
fun RegisterSetupMailStep(
    state: RegisterFlowState,
    domain_options: List<String>,
    on_done: () -> Unit,
    view_model: SettingsViewModel = shared_settings_view_model(),
) {
    val colors = AsterMaterial.colors
    val settings by view_model.state.collectAsStateWithLifecycle()
    var block_images by rememberSaveable { mutableStateOf(true) }
    var conversation by rememberSaveable { mutableStateOf(true) }
    var undo_seconds by rememberSaveable { mutableStateOf(10) }
    var chosen by rememberSaveable { mutableStateOf(listOf<String>()) }
    var own by rememberSaveable { mutableStateOf(listOf<String>()) }
    var suggested by rememberSaveable { mutableStateOf<List<String>?>(null) }
    val name = remember(state.username.value) { display_name_from_address(state.username.value) }
    var display_name by rememberSaveable(name) { mutableStateOf(name) }
    val domain = state.email_domain.value
    val alias_failed = stringResource(R.string.address_create_failed)
    val save_failed = stringResource(R.string.setup_save_failed)
    val context = LocalContext.current.applicationContext

    LaunchedEffect(Unit) { view_model.load_preferences() }
    LaunchedEffect(name, domain) {
        if (suggested != null) return@LaunchedEffect
        suggested = coroutineScope {
            alias_candidates(name.ifEmpty { state.username.value }).map { options ->
                async {
                    options.firstOrNull {
                        view_model.check_alias_availability(it, domain) ==
                            SettingsViewModel.AliasAvailability.Available
                    }
                }
            }.awaitAll().filterNotNull().map { "$it@$domain" }
        }
    }

    val save: () -> Unit = {
        val typed_name = display_name.trim()
        if (typed_name.isNotEmpty() && typed_name != name) view_model.update_display_name(typed_name)
        view_model.viewModelScope.launch {
            if (!view_model.create_aliases_now(chosen)) {
                Toast.makeText(context, alias_failed, Toast.LENGTH_LONG).show()
            }
        }
        view_model.viewModelScope.launch {
            val prefs = settings.preferences ?: withTimeoutOrNull(preferences_wait_ms) {
                view_model.state.mapNotNull { it.preferences }.first()
            }
            if (prefs == null) {
                Toast.makeText(context, save_failed, Toast.LENGTH_LONG).show()
                return@launch
            }
            view_model.save_preferences(
                prefs.copy(
                    block_external_images = block_images,
                    conversation_grouping = conversation,
                    undo_send_enabled = true,
                    undo_send_seconds = undo_seconds,
                ),
            )
        }
        on_done()
    }

    setup_mail_content(
        display_name = display_name,
        on_display_name = { display_name = it },
        choices = setup_mail_choices(block_images, conversation, undo_seconds),
        on_change = {
            block_images = it.block_images
            conversation = it.conversation
            undo_seconds = it.undo_seconds
        },
        aliases = suggested?.let { (it + own).distinct() },
        chosen = chosen,
        on_toggle_alias = { chosen = if (it in chosen) chosen - it else chosen + it },
        on_add_alias = {
            own = (own + it).distinct()
            chosen = (chosen + it).distinct()
        },
        check_alias = { local_part, own_domain -> view_model.check_alias_availability(local_part, own_domain) },
        domains = domain_options,
        start_domain = domain,
        on_save = save,
        on_skip = on_done,
    )
}

data class setup_mail_choices(
    val block_images: Boolean = true,
    val conversation: Boolean = true,
    val undo_seconds: Int = 10,
)

@Composable
internal fun setup_mail_content(
    display_name: String,
    on_display_name: (String) -> Unit,
    choices: setup_mail_choices,
    on_change: (setup_mail_choices) -> Unit,
    aliases: List<String>?,
    chosen: List<String>,
    on_toggle_alias: (String) -> Unit,
    on_add_alias: (String) -> Unit,
    check_alias: suspend (String, String) -> SettingsViewModel.AliasAvailability,
    domains: List<String>,
    start_domain: String,
    on_save: () -> Unit,
    on_skip: () -> Unit,
) {
    val colors = AsterMaterial.colors
    var own_open by rememberSaveable { mutableStateOf(false) }
    val own_submit = remember { arrayOfNulls<() -> Unit>(1) }
    onboarding_column {
        onboarding_title(
            title = stringResource(R.string.setup_mail_title),
            subtitle = stringResource(R.string.setup_mail_subtitle),
        )
        setup_display_name_field(display_name, on_display_name)
        settings_group {
            settings_toggle_row(
                title = stringResource(R.string.setup_mail_images),
                icon = Icons.Filled.Image,
                subtitle = stringResource(R.string.setup_mail_images_tip),
                checked = choices.block_images,
            ) { on_change(choices.copy(block_images = it)) }
            settings_row_gap()
            settings_toggle_row(
                title = stringResource(R.string.setup_mail_conversation),
                icon = Icons.Filled.Forum,
                subtitle = stringResource(R.string.setup_mail_conversation_tip),
                checked = choices.conversation,
            ) { on_change(choices.copy(conversation = it)) }
            settings_row_gap()
            choice_row(
                title = stringResource(R.string.setup_mail_undo),
                subtitle = stringResource(R.string.setup_mail_undo_tip),
                icon = Icons.Filled.Undo,
                options = undo_options.map { it to stringResource(R.string.setup_mail_seconds, it) },
                selected = choices.undo_seconds,
                on_select = { on_change(choices.copy(undo_seconds = it)) },
            )
        }

        Column {
            Spacer(Modifier.height(AsterSpacing.lg))
            Text(
                text = stringResource(R.string.setup_alias_title),
                color = colors.text_primary,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .padding(start = AsterSpacing.xs, bottom = AsterSpacing.xs)
                    .semantics { heading() },
            )
            Text(
                text = stringResource(R.string.setup_alias_help),
                color = colors.text_tertiary,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                modifier = Modifier.fillMaxWidth().padding(horizontal = AsterSpacing.xs).padding(bottom = AsterSpacing.sm),
            )
            settings_group {
                if (aliases == null) {
                    Box(
                        modifier = Modifier.fillMaxWidth().height(alias_loading_height),
                        contentAlignment = Alignment.Center,
                    ) {
                        aster_spinner(
                            color = colors.text_tertiary,
                            modifier = Modifier.size(24.dp),
                            stroke_width = 2.dp,
                        )
                    }
                    settings_row_gap()
                }
                aliases.orEmpty().forEach { address ->
                    val is_chosen = address in chosen
                    settings_toggle_row(
                        title = address,
                        icon = Icons.Filled.AlternateEmail,
                        checked = is_chosen,
                        enabled = is_chosen || chosen.size < free_alias_limit,
                    ) { on_toggle_alias(address) }
                    settings_row_gap()
                }
                if (own_open) {
                    custom_alias_form(
                        domains = domains,
                        start_domain = start_domain,
                        taken = aliases.orEmpty(),
                        check_alias = check_alias,
                        on_cancel = { own_open = false },
                        on_add = {
                            on_add_alias(it)
                            own_open = false
                        },
                        submit_holder = own_submit,
                    )
                } else {
                    detail_row(
                        title = stringResource(R.string.setup_alias_own),
                        subtitle = stringResource(R.string.setup_alias_count, chosen.size, free_alias_limit),
                        icon = Icons.Filled.AddCircle,
                        on_click = if (chosen.size < free_alias_limit) ({ own_open = true }) else null,
                    )
                }
            }
        }

        Spacer(Modifier.height(AsterSpacing.md))
        Text(
            text = stringResource(R.string.setup_mail_later),
            color = colors.text_muted,
            fontSize = 13.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(AsterSpacing.md))
        AsterButton(
            label = stringResource(R.string.setup_mail_continue),
            onClick = {
                val add_typed_alias = own_submit[0]
                if (add_typed_alias != null) add_typed_alias() else on_save()
            },
        )
        onboarding_text_link(
            label = stringResource(R.string.skip_for_now),
            on_click = on_skip,
        )
    }
}

@Composable
private fun <T> choice_row(
    title: String,
    subtitle: String,
    icon: ImageVector,
    options: List<Pair<T, String>>,
    selected: T,
    on_select: (T) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box(modifier = Modifier.fillMaxWidth()) {
        detail_row(
            title = title,
            subtitle = subtitle,
            icon = icon,
            value = options.first { it.first == selected }.second,
            on_click = { open = true },
            trailing = {
                Icon(TablerIcons.ChevronDown, null, Modifier.size(20.dp), AsterMaterial.colors.text_tertiary)
            },
        )
        Box(modifier = Modifier.align(Alignment.BottomEnd)) {
            aster_menu(expanded = open, on_dismiss = { open = false }) {
                options.forEach { (value, label) ->
                    aster_menu_item(
                        label = label,
                        selected = value == selected,
                        on_click = {
                            open = false
                            on_select(value)
                        },
                    )
                }
            }
        }
    }
}

private enum class alias_status { idle, checking, available, taken }

@Composable
internal fun custom_alias_form(
    domains: List<String>,
    start_domain: String,
    taken: List<String>,
    check_alias: suspend (String, String) -> SettingsViewModel.AliasAvailability,
    on_cancel: () -> Unit,
    on_add: (String) -> Unit,
    submit_holder: Array<(() -> Unit)?>? = null,
) {
    var name by rememberSaveable { mutableStateOf("") }
    var typed by rememberSaveable { mutableStateOf("") }
    val name_focus = remember { FocusRequester() }
    var domain by rememberSaveable { mutableStateOf(start_domain) }
    var status by remember { mutableStateOf(alias_status.idle) }
    var is_adding by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Int?>(null) }
    val local_part = name.trim('.')
    val is_long_enough = local_part.replace(".", "").length in 3..40

    LaunchedEffect(local_part, domain) {
        status = alias_status.idle
        if (!is_long_enough) return@LaunchedEffect
        if ("$local_part@$domain" in taken) {
            status = alias_status.taken
            return@LaunchedEffect
        }
        status = alias_status.checking
        delay(alias_check_delay_ms)
        status = when (check_alias(local_part, domain)) {
            SettingsViewModel.AliasAvailability.Available -> alias_status.available
            SettingsViewModel.AliasAvailability.Taken -> alias_status.taken
            is SettingsViewModel.AliasAvailability.CheckFailed -> alias_status.idle
        }
    }
    LaunchedEffect(is_adding, status) {
        if (!is_adding || status == alias_status.checking) return@LaunchedEffect
        is_adding = false
        when (status) {
            alias_status.available -> on_add("$local_part@$domain")
            alias_status.idle -> error = R.string.address_create_failed
            else -> Unit
        }
    }
    val submit: () -> Unit = {
        typed = name
        when {
            local_part.isEmpty() || is_adding -> Unit
            !is_long_enough -> {
                error = R.string.create_alias_too_short
                runCatching { name_focus.requestFocus() }
            }
            status == alias_status.taken -> runCatching { name_focus.requestFocus() }
            else -> is_adding = true
        }
    }
    SideEffect { submit_holder?.set(0, if (name.isNotEmpty()) submit else null) }
    DisposableEffect(Unit) { onDispose { submit_holder?.set(0, null) } }
    Column(
        modifier = Modifier.fillMaxWidth().padding(AsterSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(AsterSpacing.sm),
    ) {
        AsterTextField(
            value = typed,
            onValueChange = {
                error = null
                val read = read_typed_address(it)
                name = read.name
                if (read.domain != null && read.domain in domains) {
                    domain = read.domain
                    typed = read.name
                } else {
                    typed = read.text
                }
            },
            modifier = Modifier
                .focusRequester(name_focus)
                .onFocusChanged { if (!it.hasFocus) typed = name },
            label = stringResource(R.string.setup_alias_own),
            placeholder = stringResource(R.string.username_placeholder),
            error_text = (error ?: R.string.setup_alias_taken.takeIf { status == alias_status.taken })
                ?.let { as_field_hint(stringResource(it)) },
            enabled = !is_adding,
            keyboard_options = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Done),
            keyboard_actions = KeyboardActions(onDone = { submit() }),
            trailing_icon = {
                domain_picker(
                    selected = domain,
                    options = domains,
                    on_select = {
                        if (!is_adding) {
                            error = null
                            domain = it
                            typed = name
                        }
                    },
                )
            },
        )
        if (error == null && is_name_too_short(name)) name_too_short_line() else alias_status_line(status)
        Row(horizontalArrangement = Arrangement.spacedBy(AsterSpacing.sm)) {
            Box(Modifier.weight(1f)) {
                AsterSecondaryButton(label = stringResource(R.string.cancel), onClick = on_cancel, enabled = !is_adding)
            }
            Box(Modifier.weight(1f)) {
                AsterButton(
                    label = stringResource(R.string.add),
                    onClick = submit,
                    enabled = name.isNotEmpty() && status != alias_status.taken && !is_adding,
                    is_loading = is_adding,
                )
            }
        }
    }
}

@Composable
private fun alias_status_line(status: alias_status) {
    val colors = AsterMaterial.colors
    val message = when (status) {
        alias_status.idle, alias_status.taken -> null
        alias_status.checking -> R.string.address_change_checking
        alias_status.available -> R.string.setup_alias_available
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 20.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (message == null) return@Row
        val tint = if (status == alias_status.available) colors.success else colors.text_tertiary
        if (status == alias_status.checking) {
            aster_spinner(color = tint, modifier = Modifier.size(16.dp), stroke_width = 2.dp)
        } else {
            Icon(
                imageVector = Icons.Filled.CheckCircle,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(16.dp),
            )
        }
        Text(text = stringResource(message), color = tint, fontSize = 13.sp, lineHeight = 18.sp)
    }
}

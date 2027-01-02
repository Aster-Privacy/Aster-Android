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

package org.astermail.android.ui.compose

import org.astermail.android.ui.common.no_autofill
import org.astermail.android.ui.mail.with_account_week_start
import org.astermail.android.ui.common.aster_modal_sheet
import org.astermail.android.ui.common.vertical_scroll_with_indicator
import androidx.compose.ui.graphics.RectangleShape
import compose.icons.TablerIcons
import kotlinx.coroutines.CancellationException
import org.astermail.android.design.auto_mirrored
import org.astermail.android.ui.common.sheet_container_color
import org.astermail.android.ui.common.app_toast
import org.astermail.android.ui.common.show_copy_result_toast
import org.astermail.android.ui.common.write_to_clipboard
import compose.icons.tablericons.*

import org.astermail.android.design.acrylic
import org.astermail.android.design.components.aster_menu_item
import org.astermail.android.design.components.aster_show
import org.astermail.android.design.components.aster_menu_surface_color
import org.astermail.android.design.components.aster_menu
import org.astermail.android.BuildConfig
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.content.consume
import androidx.compose.foundation.content.contentReceiver
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.SheetState
import org.astermail.android.ui.common.remember_sheet_dismiss
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import org.astermail.android.ui.icons.pin_icon
import org.astermail.android.ui.icons.pin_icon_filled
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.window.PopupProperties
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.core.view.inputmethod.EditorInfoCompat
import androidx.core.view.inputmethod.InputConnectionCompat
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.hilt.navigation.compose.hiltViewModel
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import org.astermail.android.R
import org.astermail.android.crypto.RecipientEncryptionRules
import org.astermail.android.crypto.RecipientLockStatus
import org.astermail.android.design.SquircleShape
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterDuration
import org.astermail.android.design.AsterEasing
import org.astermail.android.design.AsterMotionSpec
import org.astermail.android.design.AsterSpring
import org.astermail.android.design.AsterExpandVisibility
import org.astermail.android.design.aster_animate_color
import org.astermail.android.design.aster_expand_in
import org.astermail.android.design.aster_collapse_out
import org.astermail.android.design.aster_fade_in
import org.astermail.android.design.aster_fade_out
import org.astermail.android.design.AsterScale
import org.astermail.android.design.AsterSlide
import org.astermail.android.design.aster_reduce_motion
import org.astermail.android.design.AsterRadius
import org.astermail.android.design.AsterShapes
import org.astermail.android.design.AsterSpacing
import org.astermail.android.design.island_surface_color
import org.astermail.android.design.field_surface_color
import org.astermail.android.design.tonal_surface_color
import org.astermail.android.design.components.AsterDivider
import org.astermail.android.design.components.AsterDragHandle
import org.astermail.android.design.components.AsterIconButton
import org.astermail.android.billing.AttachmentLimits
import org.astermail.android.util.meets_min_search_length
import org.astermail.android.billing.PlanLimitsViewModel
import org.astermail.android.mail.is_sendable_address
import org.astermail.android.mail.MailViewModel
import org.astermail.android.mail.html_to_plain_text
import org.astermail.android.mail.is_sendable_address
import org.astermail.android.settings.DecryptedSignature
import org.astermail.android.settings.signature_sender_key
import org.astermail.android.settings.SettingsViewModel
import org.astermail.android.ui.common.picker_theme_res
import org.astermail.android.ui.common.resolve_primary_sender_email
import org.astermail.android.ui.common.sender_id_for_email
import org.astermail.android.contacts.ContactsViewModel
import org.astermail.android.ui.contacts.Contact
import org.astermail.android.ui.mail.ComposePrefill
import org.astermail.android.ui.mail.priority_badge_label
import org.astermail.android.ui.mail.priority_option_label
import org.astermail.android.ui.mail.format_full_datetime
import org.astermail.android.ui.mail.subject_prefix
import org.astermail.android.ui.mail.thread_message_to_mock
import org.astermail.android.util.strip_metadata
import org.astermail.android.util.strip_status
import org.astermail.android.design.mirror_in_rtl
import org.astermail.android.ui.icons.alias_at_icon
import org.astermail.android.ui.icons.ghost_mask_icon

data class AttachmentItem(
    val uri: Uri,
    val name: String,
    val size: Long,
    val mime_type: String,
)

internal fun saved_attachment_fields(items: List<AttachmentItem>): List<String> =
    items.flatMap { listOf(it.uri.toString(), it.name, it.size.toString(), it.mime_type) }

internal fun attachments_from_saved_fields(
    fields: List<String>,
    parse: (String) -> Uri = Uri::parse,
): List<AttachmentItem> = fields.chunked(4).filter { it.size == 4 }.map { (uri, name, size, mime_type) ->
    AttachmentItem(parse(uri), name, size.toLongOrNull() ?: 0L, mime_type)
}

private val saved_attachments_saver =
    androidx.compose.runtime.saveable.Saver<androidx.compose.runtime.MutableState<List<AttachmentItem>>, ArrayList<String>>(
        save = { ArrayList(saved_attachment_fields(it.value)) },
        restore = { androidx.compose.runtime.mutableStateOf(attachments_from_saved_fields(it)) },
    )

private fun attachment_bytes(
    context: android.content.Context,
    uri: Uri,
    open_draft: (String?, ByteArray) -> ByteArray,
): ByteArray? = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
    ?.let { if (uri.scheme == "file") open_draft(uri.path, it) else it }

private fun can_strip_image(
    context: android.content.Context,
    uri: Uri,
    open_draft: (String?, ByteArray) -> ByteArray,
): Boolean {
    val bytes = runCatching { attachment_bytes(context, uri, open_draft) }.getOrNull()
    return bytes == null || strip_metadata(bytes).status == strip_status.stripped
}

private class AttachmentEncodeException(val filename: String, cause: Throwable?) : Exception(cause)

private class DraftAttachmentCache {
    var items: List<AttachmentItem> = emptyList()
    var payloads: List<org.astermail.android.api.send.ExternalAttachmentPayload> = emptyList()
}

private suspend fun draft_attachment_payloads(
    context: android.content.Context,
    items: List<AttachmentItem>,
    cache: DraftAttachmentCache,
    open_draft: (String?, ByteArray) -> ByteArray,
): org.astermail.android.mail.DraftAttachmentLoad = withContext(Dispatchers.IO) {
    synchronized(cache) {
        if (cache.items == items) return@withContext org.astermail.android.mail.DraftAttachmentLoad(cache.payloads)
    }
    val loaded = load_draft_attachments(items) { item ->
        attachment_bytes(context, item.uri, open_draft)
    }
    if (loaded.problem == null) {
        synchronized(cache) {
            cache.items = items
            cache.payloads = loaded.payloads
        }
    }
    loaded
}

private fun draft_attachment_problem_message(
    context: android.content.Context,
    problem: org.astermail.android.mail.DraftAttachmentProblem,
): String = when (problem) {
    is org.astermail.android.mail.DraftAttachmentProblem.Unreadable ->
        context.getString(R.string.attachment_read_failed, problem.name)
    org.astermail.android.mail.DraftAttachmentProblem.TooLarge ->
        context.getString(
            R.string.attachment_total_too_large,
            format_file_size(org.astermail.android.mail.DRAFT_MAX_ATTACHMENT_BYTES),
        )
    org.astermail.android.mail.DraftAttachmentProblem.TooMany ->
        context.getString(R.string.attachment_too_many, org.astermail.android.mail.DRAFT_MAX_ATTACHMENT_COUNT)
}

@Composable
fun ComposeScreen(
    on_back: () -> Unit,
    on_sent: () -> Unit,
    reply_to: String? = null,
    mode: String? = null,
    draft_id: String? = null,
    prefill_to: String? = null,
    thread_ghost_email: String? = null,
    shared_mail_vm: MailViewModel? = null,
    shared_settings_vm: SettingsViewModel? = null,
    share_payload: org.astermail.android.share.SharePayload? = null,
    selected_alias: String? = null,
) {
    org.astermail.android.ui.common.solid_surface_scope {
        compose_screen_content(
            on_back = on_back,
            on_sent = on_sent,
            reply_to = reply_to,
            mode = mode,
            draft_id = draft_id,
            prefill_to = prefill_to,
            thread_ghost_email = thread_ghost_email,
            shared_mail_vm = shared_mail_vm,
            shared_settings_vm = shared_settings_vm,
            share_payload = share_payload,
            selected_alias = selected_alias,
        )
    }
}

@OptIn(
    ExperimentalFoundationApi::class,
    ExperimentalMaterial3Api::class,
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class,
)
@Composable
private fun compose_screen_content(
    on_back: () -> Unit,
    on_sent: () -> Unit,
    reply_to: String? = null,
    mode: String? = null,
    draft_id: String? = null,
    prefill_to: String? = null,
    thread_ghost_email: String? = null,
    shared_mail_vm: MailViewModel? = null,
    shared_settings_vm: SettingsViewModel? = null,
    share_payload: org.astermail.android.share.SharePayload? = null,
    selected_alias: String? = null,
) {
    val colors = AsterMaterial.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val mail_vm: MailViewModel = shared_mail_vm ?: hiltViewModel()
    val settings_vm: SettingsViewModel = shared_settings_vm ?: hiltViewModel()
    val contacts_vm: ContactsViewModel = hiltViewModel()
    val plan_vm: PlanLimitsViewModel = hiltViewModel()
    val templates_vm: org.astermail.android.templates.TemplatesViewModel = hiltViewModel()
    val external_accounts_vm: org.astermail.android.imports.ExternalAccountsViewModel = hiltViewModel()
    val templates_state by templates_vm.state.collectAsStateWithLifecycle()
    val external_accounts_state by external_accounts_vm.state.collectAsStateWithLifecycle()
    val plan_state by plan_vm.state.collectAsStateWithLifecycle()
    val thread_state by mail_vm.thread_state.collectAsStateWithLifecycle()
    val current_user_email = remember { mail_vm.get_user_email().orEmpty() }
    val settings_state by settings_vm.state.collectAsStateWithLifecycle()
    val contacts_state by contacts_vm.state.collectAsStateWithLifecycle()
    val all_contacts = contacts_state.contacts
    val compose_context = androidx.compose.ui.platform.LocalContext.current
    val device_contacts by androidx.compose.runtime.produceState(emptyList<Contact>()) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            org.astermail.android.contacts.load_device_email_contacts(compose_context)
        }
    }
    val suggestion_pool = remember(all_contacts, device_contacts) {
        org.astermail.android.contacts.recipient_suggestion_pool(all_contacts, device_contacts)
    }
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val focus_manager = androidx.compose.ui.platform.LocalFocusManager.current
    val dismiss_keyboard = {
        focus_manager.clearFocus(force = true)
        keyboard?.hide()
    }
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { keyboard?.hide() }
    }
    val copy_from_address = { address: String ->
        haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
        val copied = write_to_clipboard(
            context,
            android.content.ClipData.newPlainText("email_address", address),
        )
        show_copy_result_toast(context, address, copied)
    }

    val seed_args = remember(reply_to, mode, draft_id, prefill_to, thread_ghost_email, share_payload) {
        compose_screen_args(
            reply_to = reply_to,
            mode = mode,
            draft_id = draft_id,
            prefill_to = prefill_to,
            thread_ghost_email = thread_ghost_email,
            share_to = share_payload?.to.orEmpty(),
            share_cc = share_payload?.cc.orEmpty(),
            share_bcc = share_payload?.bcc.orEmpty(),
            share_subject = share_payload?.subject.orEmpty(),
        )
    }
    val seed_identity = remember { compose_seed_store.read_identity(context, current_user_email) }
    val seed_thread = remember(reply_to, draft_id) {
        compose_seed_store.read_thread(reply_to?.takeIf { it.isNotBlank() } ?: draft_id)
    }

    LaunchedEffect(Unit) {
        settings_vm.load_profile()
        settings_vm.load_default_sender()
        settings_vm.load_display_address()
        settings_vm.load_aliases()
        settings_vm.load_sending_blocks()
        settings_vm.load_custom_domain_addresses()
        settings_vm.load_domains(prefetch_dns = false)
        settings_vm.load_ghost_aliases()
        settings_vm.load_preferences()
        settings_vm.load_signature()
        contacts_vm.load_contacts()
        external_accounts_vm.load()
    }
    LaunchedEffect(settings_state.default_sender_loaded) {
        if (settings_state.default_sender_loaded) return@LaunchedEffect
        for (attempt in 1..default_sender_retry_attempts) {
            delay(default_sender_retry_delay_ms(attempt))
            if (settings_vm.state.value.default_sender_loaded) return@LaunchedEffect
            settings_vm.load_default_sender()
        }
    }
    LaunchedEffect(draft_id, reply_to, mode) {
        if (!draft_id.isNullOrBlank() && mode == "draft") {
            mail_vm.load_draft(draft_id)
        } else if (!draft_id.isNullOrBlank()) {
            mail_vm.load_thread(draft_id)
        } else if (!reply_to.isNullOrBlank()) {
            val already_loaded = mail_vm.thread_state.value.messages.any { it.id == reply_to }
            if (!already_loaded) {
                mail_vm.load_thread(reply_to)
            }
        }
    }

    val user_email = settings_state.user?.email?.takeIf { it.isNotBlank() } ?: current_user_email
    val gated_selected_alias = remember(
        settings_state.preferences?.compose_from_selected_alias,
        selected_alias,
        reply_to,
        mode,
        draft_id,
        user_email,
        settings_state.aliases,
        settings_state.custom_domain_addresses,
    ) {
        selected_alias_for_new_compose(
            enabled = settings_state.preferences?.compose_from_selected_alias == true,
            selected_alias = selected_alias,
            reply_to = reply_to,
            mode = mode,
            draft_id = draft_id,
            owned_senders = owned_sender_addresses(
                user_email,
                settings_state.aliases,
                settings_state.custom_domain_addresses,
            ),
        )
    }
    val thread_ghost_match = remember(thread_ghost_email, settings_state.ghost_aliases) {
        val target = thread_ghost_email?.lowercase()?.takeIf { it.isNotBlank() }
        if (target != null) {
            settings_state.ghost_aliases.firstOrNull { it.address.lowercase() == target }?.address
                ?: target
        } else null
    }
    val external_sender_tokens = remember(external_accounts_state) {
        org.astermail.android.imports.external_sender_map(external_accounts_state)
    }
    val base_alias_options = remember(user_email, settings_state.aliases, settings_state.custom_domain_addresses, settings_state.ghost_aliases, thread_ghost_match, external_sender_tokens) {
        val options = mutableListOf<String>()
        if (user_email.isNotBlank()) options.add(user_email)
        settings_state.aliases
            .filter { it.can_send && !it.decryption_failed && is_sendable_address(it.address) }
            .forEach { alias ->
                val addr = alias.address
                if (addr !in options) options.add(addr)
            }
        settings_state.custom_domain_addresses
            .filter { it.can_send && !it.decryption_failed && is_sendable_address(it.address) }
            .forEach { addr_info ->
                val addr = addr_info.address
                if (addr !in options) options.add(addr)
            }
        settings_state.ghost_aliases
            .filter { it.can_send && !it.decryption_failed && is_sendable_address(it.address) }
            .forEach { ghost ->
                val addr = ghost.address
                if (addr !in options) options.add(addr)
            }
        if (thread_ghost_match != null && is_sendable_address(thread_ghost_match) && thread_ghost_match !in options) {
            options.add(thread_ghost_match)
        }
        external_sender_tokens.keys.forEach { addr ->
            if (is_sendable_address(addr) && addr !in options) options.add(addr)
        }
        if (options.isEmpty()) {
            seed_identity.alias_options.forEach { cached ->
                if (is_sendable_address(cached) && cached !in options) options.add(cached)
            }
        }
        options.toList()
    }
    val catch_all_unlocked = is_catch_all_unlocked(plan_state.limits)
    var typed_sender by rememberSaveable { mutableStateOf("") }
    val turned_off_senders = remember(
        settings_state.aliases,
        settings_state.custom_domain_addresses,
        settings_state.ghost_aliases,
    ) {
        settings_state.aliases.filterNot { it.can_send }.map { it.address } +
            settings_state.custom_domain_addresses.filterNot { it.can_send }.map { it.address } +
            settings_state.ghost_aliases.filterNot { it.can_send }.map { it.address }
    }
    val alias_options = remember(
        base_alias_options,
        catch_all_unlocked,
        settings_state.domains,
        settings_state.aliases,
        settings_state.custom_domain_addresses,
        settings_state.ghost_aliases,
        thread_state.messages,
        thread_state.item,
        reply_to,
        mode,
        typed_sender,
    ) {
        val target = if (is_thread_compose(reply_to, mode)) {
            thread_snapshot_from(thread_state).messages.firstOrNull { it.id == reply_to }
        } else {
            null
        }
        base_alias_options + catch_all_sender_options(
            unlocked = catch_all_unlocked,
            domains = settings_state.domains,
            candidates = catch_all_reply_candidates(target, base_alias_options) +
                catch_all_draft_candidates(mode, thread_state.messages.firstOrNull()?.sender_email) +
                typed_sender,
            existing = base_alias_options,
            disabled = turned_off_senders,
        )
    }

    val alias_hash_map = remember(
        settings_state.aliases,
        settings_state.custom_domain_addresses,
        settings_state.ghost_aliases,
    ) {
        val map = mutableMapOf<String, String>()
        settings_state.aliases.forEach { map[it.address] = it.alias_address_hash }
        settings_state.custom_domain_addresses.forEach { map[it.address] = it.local_part_hash }
        settings_state.ghost_aliases.forEach { ghost ->
            if (ghost.address.isNotBlank() && ghost.alias_address_hash.isNotBlank()) {
                map[ghost.address] = ghost.alias_address_hash
            }
        }
        map.toMap()
    }

    val alias_display_name_map = remember(
        settings_state.aliases,
        settings_state.custom_domain_addresses,
    ) {
        val map = mutableMapOf<String, String>()
        settings_state.aliases.forEach { alias ->
            val name = alias.encrypted_display_name?.trim().orEmpty()
            if (alias.address.isNotBlank() && name.isNotBlank()) {
                map[alias.address] = name
            }
        }
        settings_state.custom_domain_addresses.forEach { addr ->
            val name = addr.encrypted_display_name?.trim().orEmpty()
            if (addr.address.isNotBlank() && name.isNotBlank()) {
                map[addr.address] = name
            }
        }
        map.toMap()
    }

    val resolve_sender_display_name: (String) -> String? = { from ->
        sender_display_name(
            from = from,
            user_email = user_email,
            account_name = settings_state.user?.display_name,
            account_loaded = settings_state.user != null,
            aliases = settings_state.aliases,
            domain_addresses = settings_state.custom_domain_addresses,
            saved = seed_identity,
        )
    }

    val alias_picture_map = remember(
        settings_state.aliases,
        settings_state.custom_domain_addresses,
    ) {
        val map = mutableMapOf<String, String>()
        settings_state.aliases.forEach { alias ->
            val picture = alias.profile_picture?.trim().orEmpty()
            if (alias.address.isNotBlank() && picture.isNotBlank()) {
                map[alias.address] = picture
            }
        }
        settings_state.custom_domain_addresses.forEach { addr ->
            val picture = addr.profile_picture?.trim().orEmpty()
            if (addr.address.isNotBlank() && picture.isNotBlank()) {
                map[addr.address] = picture
            }
        }
        map.toMap()
    }

    val resolve_sender_picture: (String) -> String? = { from ->
        if (from == user_email) {
            settings_state.user?.profile_picture?.trim()?.takeIf { it.isNotBlank() }
        } else {
            alias_picture_map[from]
        }
    }

    val external_sender_ids = remember(external_accounts_state) {
        org.astermail.android.imports.external_sender_ids(external_accounts_state)
    }
    val primary_sender_email = remember(
        settings_state.default_sender_id,
        settings_state.default_sender_loaded,
        user_email,
        settings_state.aliases,
        settings_state.ghost_aliases,
        settings_state.custom_domain_addresses,
        external_sender_ids,
    ) {
        if (!settings_state.default_sender_loaded &&
            seed_identity.primary_sender_email.isNotBlank()
        ) {
            seed_identity.primary_sender_email
        } else {
            resolve_primary_sender_email(
                settings_state.default_sender_id,
                user_email,
                settings_state.aliases,
                settings_state.ghost_aliases,
                settings_state.custom_domain_addresses,
                external_sender_ids,
            )
        }
    }

    val default_sender_set = if (settings_state.default_sender_loaded) {
        !settings_state.default_sender_id.isNullOrBlank()
    } else {
        seed_identity.is_ready && seed_identity.default_sender_set && seed_identity.primary_sender_email.isNotBlank()
    }
    val pinned_sender = pinned_sender_email(default_sender_set, primary_sender_email)
    val display_settled = compose_display_settled(settings_state)
    val display_sender = remember(
        display_settled,
        settings_state.display_sender_id,
        settings_state.display_address_entitled,
        settings_state.aliases,
        settings_state.ghost_aliases,
        settings_state.custom_domain_addresses,
        settings_state.domains,
        settings_state.sending_blocked_primary,
        settings_state.sending_blocked_alias_ids,
        settings_state.sending_blocked_domain_address_ids,
        alias_options,
        user_email,
    ) {
        if (display_settled) {
            compose_display_sender_email(settings_state, user_email, alias_options)
        } else {
            seeded_display_sender(seed_identity, settings_state, user_email, alias_options)
        }
    }

    val live_identity = remember(
        user_email,
        settings_state.user,
        base_alias_options,
        primary_sender_email,
        alias_display_name_map,
        settings_state.ghost_aliases,
        settings_state.aliases,
        settings_state.custom_domain_addresses,
        default_sender_set,
        display_sender,
    ) {
        compose_identity_snapshot(
            user_email = user_email,
            display_name = settings_state.user?.display_name.orEmpty(),
            alias_options = base_alias_options,
            primary_sender_email = primary_sender_email,
            alias_display_names = alias_display_name_map,
            ghost_addresses = settings_state.ghost_aliases.map { it.address },
            alias_ids = alias_id_map(settings_state),
            routing_tokens = own_routing_tokens(settings_state),
            default_sender_set = default_sender_set,
            display_sender_email = display_sender.orEmpty(),
        )
    }
    LaunchedEffect(live_identity) {
        if (settings_state.user != null) {
            compose_seed_store.publish_identity(context, live_identity)
        }
    }
    LaunchedEffect(thread_state.messages, thread_state.item) {
        if (!thread_state.is_loading && thread_state.messages.isNotEmpty()) {
            publish_compose_thread_seed(thread_state)
        }
    }

    val routing_tokens = remember(
        settings_state.aliases,
        settings_state.custom_domain_addresses,
        settings_state.ghost_aliases,
        seed_identity,
    ) {
        seed_identity.routing_tokens + own_routing_tokens(settings_state)
    }
    val received_on_alias = remember(reply_to, thread_state.messages, thread_state.item, alias_options, mode, user_email, routing_tokens) {
        resolve_live_received_on_alias(
            reply_to = reply_to,
            mode = mode,
            thread = thread_snapshot_from(thread_state),
            alias_options = alias_options,
            user_email = user_email,
            routing_tokens = routing_tokens,
        )
    }

    val initial_state = remember {
        val seeded_identity = if (seed_identity.is_ready) {
            seed_identity
        } else {
            compose_identity_snapshot(
                user_email = user_email,
                display_name = settings_state.user?.display_name.orEmpty(),
                alias_options = alias_options,
                primary_sender_email = primary_sender_email,
                alias_display_names = alias_display_name_map,
                ghost_addresses = settings_state.ghost_aliases.map { it.address },
                routing_tokens = own_routing_tokens(settings_state),
                default_sender_set = default_sender_set,
                display_sender_email = display_sender.orEmpty(),
            )
        }
        build_compose_initial_state(
            args = seed_args.copy(selected_alias = gated_selected_alias),
            identity = seeded_identity,
            thread = seed_thread,
            effective_mode = if (
                mode == "reply" &&
                settings_state.preferences?.default_reply_behavior == "reply_all"
            ) {
                "reply_all"
            } else {
                mode
            },
            prefix_reply_subject = settings_state.preferences?.reply_prefix_subject != false,
        )
    }

    val initial_from = remember {
        if (initial_state.from_address.isNotBlank()) {
            resolved_from_alias(initial_state.from_address, initial_state.from_source_tier)
        } else {
            resolve_from_alias_tiered(
                received_on_alias,
                thread_ghost_match,
                pinned_sender,
                alias_options,
                gated_selected_alias,
                display_sender,
            )
        }
    }
    var from_alias by rememberSaveable { mutableStateOf(initial_from.address) }
    var from_alias_tier by rememberSaveable { mutableStateOf(initial_from.tier) }
    var from_manually_selected by rememberSaveable { mutableStateOf(false) }
    var pending_draft_from by rememberSaveable { mutableStateOf("") }

    LaunchedEffect(alias_options, received_on_alias, thread_ghost_match, pinned_sender, gated_selected_alias, display_sender) {
        val next = next_from_alias(
            current = from_alias,
            current_tier = from_alias_tier,
            resolved = resolve_from_alias_tiered(
                received_on_alias,
                thread_ghost_match,
                pinned_sender,
                alias_options,
                gated_selected_alias,
                display_sender,
            ),
            alias_options = alias_options,
            manually_selected = from_manually_selected,
        ) ?: return@LaunchedEffect
        if (next.address != from_alias) {
            from_alias = next.address
        }
        from_alias_tier = next.tier
    }

    var mode_override by rememberSaveable { mutableStateOf<String?>(null) }
    var mode_menu_open by remember { mutableStateOf(false) }
    val effective_mode = mode_override
        ?: if (mode == "reply" && settings_state.preferences?.default_reply_behavior == "reply_all") "reply_all" else mode

    val prefill = remember(reply_to, effective_mode, thread_state, alias_options, current_user_email) {
        if (reply_to.isNullOrBlank() || effective_mode.isNullOrBlank()) {
            ComposePrefill(emptyList(), "", "", emptyList())
        } else {
            val msg = thread_state.messages.firstOrNull { it.id == reply_to }
                ?: thread_state.messages.lastOrNull()
            if (msg != null) {
                val item = thread_state.item
                val original_subject = sequenceOf(
                    msg.subject,
                    item?.subject.orEmpty(),
                    thread_state.messages.firstNotNullOfOrNull { m ->
                        m.subject.takeIf { it.isNotBlank() }
                    }.orEmpty(),
                ).firstOrNull { it.isNotBlank() }.orEmpty()
                val own_addresses = (listOf(current_user_email) + alias_options).filter { it.isNotBlank() }
                val reply_target = build_reply_recipient(
                    sender_email = msg.sender_email,
                    first_to = msg.to_addresses.firstOrNull(),
                    reply_to = extract_reply_to(msg.raw_headers),
                    display_sender_email = msg.display_sender_email,
                    own_addresses = own_addresses,
                    is_own_message = msg.raw_item.item_type == "sent",
                )
                val reply_all = if (effective_mode == "reply_all") {
                    build_reply_all_recipients(reply_target, msg.to_addresses, msg.cc_addresses, own_addresses)
                } else {
                    null
                }
                val to_chips = when {
                    effective_mode == "forward" -> emptyList()
                    reply_all != null -> reply_all.to
                    else -> listOf(reply_target)
                }.filter { it.isNotBlank() }
                val cc = reply_all?.cc ?: emptyList()
                val seed_body = ""
                ComposePrefill(to_chips, subject_prefix(original_subject, effective_mode), seed_body, cc)
            } else {
                val item = thread_state.item
                if (item != null) {
                    val subject = subject_prefix(item.subject, effective_mode)
                    val to = if (effective_mode != "forward") listOf(item.sender_email).filter { it.isNotBlank() } else emptyList()
                    ComposePrefill(to, subject, "", emptyList())
                } else {
                    ComposePrefill(emptyList(), "", "", emptyList())
                }
            }
        }
    }

    var show_attach_sheet by remember { mutableStateOf(false) }
    var show_from_sheet by remember { mutableStateOf(false) }
    var show_overflow_sheet by remember { mutableStateOf(false) }
    val ime_insets = WindowInsets.ime
    val insets_density = LocalDensity.current
    val from_sheet_pending = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    val open_from_sheet = {
        if (!show_from_sheet && from_sheet_pending.compareAndSet(false, true)) {
            dismiss_keyboard()
            scope.launch {
                try {
                    wait_for_ime_hidden(ime_insets, insets_density)
                    show_from_sheet = true
                } finally {
                    from_sheet_pending.set(false)
                }
            }
        }
        Unit
    }
    var show_ghost_alias_sheet by remember { mutableStateOf(false) }
    var show_template_sheet by remember { mutableStateOf(false) }
    var show_signature_sheet by remember { mutableStateOf(false) }
    var manual_signature_id by rememberSaveable { mutableStateOf<String?>("auto") }
    var sender_picked by rememberSaveable { mutableStateOf(false) }
    var signature_removed by rememberSaveable { mutableStateOf(false) }
    var draft_signature_checked by rememberSaveable { mutableStateOf(false) }
    var scheduled_send by remember { mutableStateOf(false) }
    var show_schedule_picker by remember { mutableStateOf(false) }
    var show_schedule_sheet by remember { mutableStateOf(false) }
    var scheduled_at_iso by remember { mutableStateOf<String?>(null) }
    var expiring by remember { mutableStateOf(false) }
    var expires_at_iso by remember { mutableStateOf<String?>(null) }
    var expiry_password by remember { mutableStateOf<String?>(null) }
    var stored_send_options by remember { mutableStateOf(org.astermail.android.mail.DraftSendOptions()) }
    var send_options_review by remember { mutableStateOf(false) }
    var pgp_override by remember { mutableStateOf<Boolean?>(null) }
    var confirm_encryption_off by remember { mutableStateOf(false) }
    var initial_send_options by remember { mutableStateOf(Triple<String?, String?, Boolean>(null, null, false)) }
    var show_expiring_sheet by remember { mutableStateOf(false) }
    var priority by remember { mutableStateOf(org.astermail.android.mail.MailPriority.NORMAL) }
    var show_priority_sheet by remember { mutableStateOf(false) }
    val attach_sheet_state = rememberModalBottomSheetState()
    val from_sheet_state = rememberModalBottomSheetState()
    val overflow_sheet_state = rememberModalBottomSheetState()
    val template_sheet_state = rememberModalBottomSheetState()
    val signature_sheet_state = rememberModalBottomSheetState()
    val ghost_alias_sheet_state = rememberModalBottomSheetState()
    val expiring_sheet_state = rememberModalBottomSheetState()
    val schedule_sheet_state = rememberModalBottomSheetState()
    val priority_sheet_state = rememberModalBottomSheetState()
    val close_attach_sheet = remember_sheet_dismiss(attach_sheet_state) { show_attach_sheet = false }
    val close_from_sheet = remember_sheet_dismiss(from_sheet_state) { show_from_sheet = false }
    val close_overflow_sheet = remember_sheet_dismiss(overflow_sheet_state) { show_overflow_sheet = false }
    val close_template_sheet = remember_sheet_dismiss(template_sheet_state) { show_template_sheet = false }
    val close_signature_sheet = remember_sheet_dismiss(signature_sheet_state) { show_signature_sheet = false }
    val close_ghost_alias_sheet = remember_sheet_dismiss(ghost_alias_sheet_state) { show_ghost_alias_sheet = false }
    val close_expiring_sheet = remember_sheet_dismiss(expiring_sheet_state) { show_expiring_sheet = false }
    val close_schedule_sheet = remember_sheet_dismiss(schedule_sheet_state) { show_schedule_sheet = false }
    val close_priority_sheet = remember_sheet_dismiss(priority_sheet_state) { show_priority_sheet = false }
    val compose_reduce_motion = aster_reduce_motion()
    var to_chips_set by rememberSaveable {
        mutableStateOf(!initial_state.thread_is_skeleton && initial_state.to_chips.isNotEmpty())
    }
    var subject_set by rememberSaveable {
        mutableStateOf(
            !initial_state.thread_is_skeleton &&
                initial_state.subject.isNotBlank() &&
                initial_state.subject.trim().lowercase() !in setOf("re:", "fwd:"),
        )
    }
    var body_set by rememberSaveable { mutableStateOf(false) }
    var to_chips by rememberSaveable {
        val initial = when {
            !share_payload?.to.isNullOrEmpty() -> share_payload!!.to
            !prefill_to.isNullOrBlank() -> split_address_list(prefill_to)
            prefill.to_chips.isNotEmpty() -> prefill.to_chips
            else -> initial_state.to_chips
        }
        mutableStateOf(initial)
    }
    var to_input by rememberSaveable { mutableStateOf("") }
    val to_focus_requester = remember { androidx.compose.ui.focus.FocusRequester() }
    val is_blank_new_message = remember {
        reply_to.isNullOrBlank() && mode.isNullOrBlank() && draft_id.isNullOrBlank() &&
            prefill_to.isNullOrBlank() && to_chips.isEmpty()
    }
    val initial_focus = remember { compose_initial_focus(mode, is_blank_new_message, to_chips.isNotEmpty()) }
    LaunchedEffect(Unit) {
        if (initial_focus == compose_focus_target.recipients) {
            kotlinx.coroutines.delay(COMPOSE_FOCUS_DELAY_MS)
            runCatching { to_focus_requester.requestFocus() }
        }
    }
    var cc_expanded by rememberSaveable {
        mutableStateOf(
            !share_payload?.cc.isNullOrEmpty() ||
                !share_payload?.bcc.isNullOrEmpty() ||
                initial_state.cc_chips.isNotEmpty(),
        )
    }
    var cc_chips by rememberSaveable {
        mutableStateOf(share_payload?.cc.orEmpty().ifEmpty { initial_state.cc_chips })
    }
    var cc_input by rememberSaveable { mutableStateOf("") }
    var bcc_chips by rememberSaveable { mutableStateOf(share_payload?.bcc.orEmpty()) }
    var bcc_input by rememberSaveable { mutableStateOf("") }
    var subject by rememberSaveable {
        mutableStateOf(
            share_payload?.subject?.takeIf { it.isNotBlank() }
                ?: prefill.subject.ifBlank { initial_state.subject },
        )
    }
    val share_body_prefix = remember(share_payload) {
        share_payload?.body?.takeIf { it.isNotBlank() }?.let { it + "\n\n" }.orEmpty()
    }
    val initial_watermark = remember {
        if (mode != "draft" && prefill.body.isBlank() &&
            settings_state.preferences?.show_aster_branding == true
        ) {
            "\n\n${context.getString(R.string.compose_footer_secured_by_plain)}"
        } else {
            ""
        }
    }
    val auto_signature_enabled =
        (settings_state.preferences?.signature_mode ?: "auto") == "auto"
    val preload_scope_allowed = when (mode) {
        "reply", "reply_all" -> settings_state.preferences?.signature_in_replies != false
        "forward" -> settings_state.preferences?.signature_in_forwards != false
        else -> true
    }
    val preloaded_signature_obj = remember {
        if (mode == "draft" || prefill.body.isNotBlank() ||
            !auto_signature_enabled || !preload_scope_allowed
        ) {
            null
        } else {
            settings_vm.ensure_signatures_hydrated()
            val preload_ghost = settings_state.ghost_aliases
                .firstOrNull { it.decrypted_address.equals(from_alias, ignoreCase = true) }
            val preload_key = signature_sender_key(
                from = from_alias,
                primary_email = user_email,
                external_addresses = external_sender_tokens.keys,
                ghost_id = preload_ghost?.id,
                alias_id = settings_state.aliases
                    .firstOrNull { it.address.equals(from_alias, ignoreCase = true) }?.id,
                domain_address_id = settings_state.custom_domain_addresses
                    .firstOrNull { it.address.equals(from_alias, ignoreCase = true) }?.id,
                cached_id = seed_identity.alias_ids[from_alias],
            )
            settings_vm.signature_for(
                preload_key,
                preload_ghost != null || seed_identity.is_ghost_address(from_alias),
            )
        }
    }
    val signature_separator_enabled = settings_state.preferences?.show_signature_separator
    val preloaded_signature = remember {
        plain_signature_with_separator(
            preloaded_signature_obj?.takeIf { !it.is_html }?.content.orEmpty(),
            signature_separator_enabled,
        )
    }
    var signature_html by rememberSaveable(saver = bounded_text_saver) {
        mutableStateOf(
            html_signature_with_separator(
                preloaded_signature_obj?.takeIf { it.is_html }?.content.orEmpty(),
                signature_separator_enabled,
            ),
        )
    }
    var active_signature_placement by remember { mutableStateOf(preloaded_signature_obj?.placement) }
    var active_signature_id by remember { mutableStateOf(preloaded_signature_obj?.id) }
    var body by rememberSaveable(saver = bounded_text_saver) {
        mutableStateOf(
            when {
                prefill.body.isNotBlank() -> prefill.body
                else -> seeded_body_with_signature(share_body_prefix, preloaded_signature, initial_watermark)
            },
        )
    }
    val body_editor_ref = remember { androidx.compose.runtime.mutableStateOf<RichBodyEditText?>(null) }
    var body_focus_given by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(body_editor_ref.value) {
        val editor = body_editor_ref.value ?: return@LaunchedEffect
        if (initial_focus != compose_focus_target.body || body_focus_given) return@LaunchedEffect
        kotlinx.coroutines.delay(COMPOSE_FOCUS_DELAY_MS)
        body_focus_given = true
        if (editor.requestFocus()) {
            val input = editor.context.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
            input?.showSoftInput(editor, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
        }
    }
    fun body_editor_copy(): android.text.SpannableStringBuilder? {
        val live = body_editor_ref.value?.text ?: return null
        val editable = android.text.SpannableStringBuilder(live)
        android.view.inputmethod.BaseInputConnection.removeComposingSpans(editable)
        return editable
    }
    fun get_body_with_formatting(): String = formatted_body_from(body_editor_copy(), body)
    var initial_to_chips by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    var initial_subject by rememberSaveable { mutableStateOf("") }
    var initial_body by rememberSaveable(saver = bounded_text_saver) { mutableStateOf(if (prefill.body.isNotBlank()) "" else body) }
    var initial_cc_chips by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    var initial_bcc_chips by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    val signature_loaded by settings_vm.signature_loaded.collectAsStateWithLifecycle()
    val signatures_list by settings_vm.signatures.collectAsStateWithLifecycle()
    var signature_applied by rememberSaveable { mutableStateOf(false) }
    var draft_loaded by rememberSaveable { mutableStateOf(false) }
    var applied_signature by rememberSaveable { mutableStateOf(preloaded_signature) }
    val current_ghost = remember(from_alias, settings_state.ghost_aliases) {
        settings_state.ghost_aliases.firstOrNull { it.decrypted_address.equals(from_alias, ignoreCase = true) }
    }
    val from_is_ghost = current_ghost != null || seed_identity.is_ghost_address(from_alias)
    fun signature_key_for(address: String): String? = signature_sender_key(
        from = address,
        primary_email = user_email,
        external_addresses = external_sender_tokens.keys,
        ghost_id = settings_state.ghost_aliases
            .firstOrNull { it.decrypted_address.equals(address, ignoreCase = true) }?.id,
        alias_id = settings_state.aliases.firstOrNull { it.address.equals(address, ignoreCase = true) }?.id,
        domain_address_id = settings_state.custom_domain_addresses
            .firstOrNull { it.address.equals(address, ignoreCase = true) }?.id,
        cached_id = seed_identity.alias_ids[address],
    )
    val signature_key = signature_key_for(from_alias)
    val signature_scope_allowed = when (mode) {
        "reply", "reply_all" -> settings_state.preferences?.signature_in_replies != false
        "forward" -> settings_state.preferences?.signature_in_forwards != false
        else -> true
    }
    val signature_auto_enabled =
        (settings_state.preferences?.signature_mode ?: "auto") == "auto" && signature_scope_allowed
    LaunchedEffect(signature_loaded, mode, prefill) {
        if (!signature_loaded || signature_applied) return@LaunchedEffect
        if (mode == "draft") { signature_applied = true; return@LaunchedEffect }
        if (prefill.body.isNotBlank()) { signature_applied = true; return@LaunchedEffect }
        val resolved_sig = if (signature_auto_enabled) settings_vm.signature_for(signature_key, from_is_ghost) else null
        val resolved = plain_signature_with_separator(
            resolved_sig?.takeIf { !it.is_html }?.content.orEmpty(),
            signature_separator_enabled,
        )
        val show_branding = settings_state.preferences?.show_aster_branding == true
        val watermark = if (show_branding) "\n\n${context.getString(R.string.compose_footer_secured_by_plain)}" else ""
        val new_body = seeded_body_with_signature(share_body_prefix, resolved, watermark)
        val seeded_body = seeded_body_with_signature(share_body_prefix, preloaded_signature, initial_watermark)
        val untouched = body == seeded_body || body == share_body_prefix + initial_watermark || body.isBlank()
        if (!untouched) {
            signature_applied = true
            return@LaunchedEffect
        }
        body = new_body
        initial_body = new_body
        signature_html = html_signature_with_separator(
            resolved_sig?.takeIf { it.is_html }?.content.orEmpty(),
            signature_separator_enabled,
        )
        active_signature_placement = resolved_sig?.placement
        active_signature_id = resolved_sig?.id
        applied_signature = resolved
        signature_applied = true
    }
    LaunchedEffect(mode, draft_loaded, signature_loaded, settings_state.aliases_settled, settings_state.custom_domain_addresses_settled, settings_state.ghost_aliases_settled) {
        if (mode != "draft" || draft_signature_checked || !draft_loaded || !signature_loaded) return@LaunchedEffect
        if (!settings_state.aliases_settled || !settings_state.custom_domain_addresses_settled ||
            !settings_state.ghost_aliases_settled
        ) {
            return@LaunchedEffect
        }
        val message = thread_state.messages.firstOrNull() ?: return@LaunchedEffect
        val saved_from = message.sender_email.trim()
        val saved_from_is_ghost = settings_state.ghost_aliases
            .any { it.decrypted_address.equals(saved_from, ignoreCase = true) } ||
            seed_identity.is_ghost_address(saved_from)
        val expected = if (signature_auto_enabled) {
            settings_vm.signature_for(signature_key_for(saved_from), saved_from_is_ghost)
        } else {
            null
        }
        val stored = message.body_html ?: message.body_text
        val known = listOfNotNull(expected) + signatures_list
        val (found, gone) = withContext(Dispatchers.Default) {
            val candidates = listOfNotNull(marked_draft_signature(stored)) + known.flatMap { signature ->
                if (signature.is_html) {
                    listOf(true, false).map { separator ->
                        editable_draft_text(html_signature_with_separator(signature.content, separator))
                    }
                } else {
                    listOf(true, false).map { separator ->
                        plain_signature_with_separator(signature.content, separator)
                    }
                }
            }
            adopt_draft_signature(body, candidates, expected != null)
        }
        applied_signature = found
        signature_removed = gone
        draft_signature_checked = true
    }
    LaunchedEffect(signature_key, from_is_ghost, signature_applied, signature_auto_enabled, signatures_list, sender_picked, draft_signature_checked) {
        if (!signature_applied) return@LaunchedEffect
        if (mode == "draft" && (!sender_picked || !draft_signature_checked || !signature_auto_enabled)) return@LaunchedEffect
        if (manual_signature_id != "auto") return@LaunchedEffect
        val resolved_sig = if (signature_auto_enabled) settings_vm.signature_for(signature_key, from_is_ghost) else null
        val resolved = plain_signature_with_separator(
            resolved_sig?.takeIf { !it.is_html }?.content.orEmpty(),
            signature_separator_enabled,
        )
        val resolved_html = html_signature_with_separator(
            resolved_sig?.takeIf { it.is_html }?.content.orEmpty(),
            signature_separator_enabled,
        )
        if (!signature_removed) {
            active_signature_placement = resolved_sig?.placement
            active_signature_id = resolved_sig?.id
        }
        if (resolved == applied_signature && resolved_html == signature_html) return@LaunchedEffect
        val swap = swap_signature(
            body = body,
            watermark_suffix = "\n\n" + context.getString(R.string.compose_footer_secured_by_plain),
            applied = applied_signature,
            next_plain = resolved,
            next_html = resolved_html,
            removed = signature_removed,
        )
        if (initial_body == body) initial_body = swap.body
        body = swap.body
        signature_html = swap.html
        applied_signature = swap.applied
        signature_removed = swap.removed
    }
    LaunchedEffect(settings_state.preferences?.show_aster_branding, signature_applied) {
        if (!signature_applied) return@LaunchedEffect
        val show_branding = settings_state.preferences?.show_aster_branding ?: return@LaunchedEffect
        if (show_branding && mode == "draft") return@LaunchedEffect
        val watermark = context.getString(R.string.compose_footer_secured_by_plain)
        val watermark_suffix = "\n\n${watermark}"
        if (!show_branding) {
            if (body.endsWith(watermark_suffix)) {
                val trimmed = body.substring(0, body.length - watermark_suffix.length)
                if (initial_body == body) initial_body = trimmed
                body = trimmed
            }
        } else if (prefill.body.isBlank() && body == initial_body && !body.contains(watermark)) {
            val restored = body + watermark_suffix
            initial_body = restored
            body = restored
        }
    }
    var show_discard_dialog by remember { mutableStateOf(false) }
    var mismatch_acknowledged by rememberSaveable { mutableStateOf(false) }
    var show_mismatch_confirm by remember { mutableStateOf(false) }
    var send_queued_at by remember { mutableStateOf<Long?>(null) }
    var post_quantum_missing by remember { mutableStateOf<List<String>>(emptyList()) }
    var post_quantum_downgraded by remember { mutableStateOf<List<String>>(emptyList()) }
    var post_quantum_shown by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var post_quantum_unverified by remember { mutableStateOf<List<String>>(emptyList()) }
    fun prompt_post_quantum_again(t: Throwable): Boolean {
        val refusal = generateSequence(t) { it.cause }.take(8)
            .filterIsInstance<org.astermail.android.mail.ratchet.PostQuantumUnavailableException>()
            .firstOrNull() ?: return false
        val coverage = refusal.coverage()
        post_quantum_downgraded = coverage.downgraded
        post_quantum_unverified = coverage.unverified
        post_quantum_shown = coverage.consent()
        post_quantum_missing = coverage.missing
        return true
    }
    var route_unconfirmed by remember { mutableStateOf<List<String>>(emptyList()) }
    fun prompt_route_unconfirmed(t: Throwable): Boolean {
        val refusal = generateSequence(t) { it.cause }.take(8)
            .filterIsInstance<org.astermail.android.mail.ratchet.RecipientRouteUnconfirmedException>()
            .firstOrNull() ?: return false
        route_unconfirmed = refusal.recipients
        return true
    }
    var key_review by remember {
        mutableStateOf<org.astermail.android.mail.ratchet.AccountKeyReviewException?>(null)
    }
    fun prompt_key_review(t: Throwable): Boolean {
        key_review = org.astermail.android.mail.key_review_of(t)?.takeIf { it.fingerprint.isNotBlank() } ?: return false
        return true
    }
    var compare_contact by remember { mutableStateOf<String?>(null) }
    var key_trust_changes by remember {
        mutableStateOf<List<org.astermail.android.mail.RecipientKeyChange>>(emptyList())
    }
    val seeded_quoted_source = remember {
        initial_state.quoted_html?.let { html ->
            html to Triple(
                initial_state.quoted_sender,
                initial_state.quoted_timestamp,
                initial_state.quoted_subject,
            )
        }
    }
    val quotes_replies = settings_state.preferences?.reply_include_quoted != false
    val original_message = if (reply_to.isNullOrBlank() || mode.isNullOrBlank()) {
        null
    } else {
        thread_state.messages.firstOrNull { it.id == reply_to } ?: thread_state.messages.lastOrNull()
    }
    var original_confirmed_for by rememberSaveable(reply_to) { mutableStateOf<ArrayList<String>?>(null) }
    val original_withheld = original_message != null && !original_included(
        pgp_encrypted = original_message.pgp_encrypted,
        signature_valid = original_message.pgp_signature == org.astermail.android.crypto.PgpSignatureStatus.VALID,
        is_forward = effective_mode == "forward",
        sender_email = original_message.sender_email,
        recipients = to_chips + cc_chips + bcc_chips,
        own_addresses = alias_options + user_email,
        confirmed_for = original_confirmed_for,
    )
    fun original_withheld_now(): Boolean = original_message != null && !original_included(
        pgp_encrypted = original_message.pgp_encrypted,
        signature_valid = original_message.pgp_signature == org.astermail.android.crypto.PgpSignatureStatus.VALID,
        is_forward = effective_mode == "forward",
        sender_email = original_message.sender_email,
        recipients = to_chips + cc_chips + bcc_chips,
        own_addresses = alias_options + user_email,
        confirmed_for = original_confirmed_for,
    )
    val quoted_source = remember(reply_to, mode, thread_state, seeded_quoted_source, quotes_replies, original_withheld) {
        if (reply_to.isNullOrBlank() || mode.isNullOrBlank() || original_withheld) {
            null
        } else if (!quotes_replies && (mode == "reply" || mode == "reply_all")) {
            null
        } else {
            val msg = thread_state.messages.firstOrNull { it.id == reply_to }
                ?: thread_state.messages.lastOrNull()
            if (msg == null) {
                seeded_quoted_source
            } else {
                val item = thread_state.item
                val original_html = org.astermail.android.mail.quotable_html(msg.body_html, msg.body_text)
                original_html to Triple(
                    msg.display_sender_email ?: msg.sender_email,
                    msg.timestamp,
                    item?.subject.orEmpty(),
                )
            }
        }
    }
    val quoted_html = quoted_source?.first?.takeIf { it.isNotBlank() }
    val quoted_meta = quoted_source?.second
    val draft_quote = remember(mode, thread_state.messages) {
        if (mode != "draft") {
            null
        } else {
            thread_state.messages.firstOrNull()
                ?.let { it.body_html ?: it.body_text }
                ?.let { split_draft_quote(it) }
        }
    }
    val has_quote = quoted_html != null || draft_quote != null
    val quoted_to = remember(reply_to, thread_state) {
        (thread_state.messages.firstOrNull { it.id == reply_to } ?: thread_state.messages.lastOrNull())
            ?.to_addresses.orEmpty()
    }
    val is_forward_quote = effective_mode == "forward" && quoted_html != null
    var quoted_expanded by remember(is_forward_quote) { mutableStateOf(is_forward_quote) }
    var forward_edited_html by remember(effective_mode, quoted_html) { mutableStateOf<String?>(null) }
    val forward_labels = forward_header_labels(
        forwarded_message = stringResource(R.string.compose_quote_forwarded_message),
        from = stringResource(R.string.compose_quote_header_from),
        date = stringResource(R.string.compose_quote_header_date),
        subject = stringResource(R.string.compose_quote_header_subject),
        to = stringResource(R.string.compose_quote_header_to),
    )
    val quoted_original_cache by produceState<Pair<String, String>?>(initialValue = null, quoted_html) {
        val raw = quoted_html
        value = if (raw == null) null else raw to withContext(Dispatchers.Default) { sanitize_quoted_original(raw) }
    }
    val ready_quoted_html = quoted_original_cache?.takeIf { it.first == quoted_html }?.second

    fun displayed_quoted_html(): String? =
        ready_quoted_html ?: quoted_html?.let { sanitize_quoted_original(it) }

    fun forward_seed_for(original_html: String): String {
        val (forward_from, forward_ts, forward_subject) = quoted_meta ?: Triple("", "", "")
        return build_forward_inner_html(
            build_forward_header_html(
                forward_labels,
                forward_header_values(
                    from = forward_from,
                    date = format_quote_timestamp(forward_ts),
                    subject = forward_subject,
                    to = quoted_to,
                ),
            ),
            original_html,
        )
    }

    val forward_seed_html = remember(is_forward_quote, ready_quoted_html, quoted_meta, quoted_to, forward_labels) {
        if (!is_forward_quote) null else ready_quoted_html?.let { forward_seed_for(it) }
    }

    val frozen_forward_seed = remember(effective_mode, quoted_html) { mutableStateOf<String?>(null) }
    val editor_forward_seed = if (forward_edited_html != null) {
        frozen_forward_seed.value ?: forward_seed_html
    } else {
        forward_seed_html
    }
    SideEffect {
        if (forward_edited_html == null) frozen_forward_seed.value = forward_seed_html
    }

    fun forward_block_for_send(): String? {
        if (!is_forward_quote) return null
        val inner = forward_edited_html
            ?: forward_seed_html
            ?: displayed_quoted_html()?.let { forward_seed_for(it) }
            ?: return null
        return wrap_forward_block(inner)
    }

    val reply_labels = reply_quote_labels(
        from = stringResource(R.string.compose_quote_header_from),
        date = stringResource(R.string.compose_quote_header_date),
        subject = stringResource(R.string.compose_quote_header_subject),
    )

    fun reply_seed_for(original_html: String): String {
        val (from_addr, ts, subj) = quoted_meta ?: Triple("", "", "")
        return build_reply_quote_html(reply_labels, from_addr, format_quote_timestamp(ts), subj, remove_unsendable_quote_images(original_html))
    }

    val reply_seed_html = remember(is_forward_quote, ready_quoted_html, quoted_meta, reply_labels) {
        if (is_forward_quote) null else ready_quoted_html?.let { reply_seed_for(it) }
    }
    var reply_edited_html by remember(effective_mode, quoted_html) { mutableStateOf<String?>(null) }

    fun reply_quote_block(): String? {
        if (is_forward_quote) return null
        val seed = reply_seed_html ?: displayed_quoted_html()?.let { reply_seed_for(it) } ?: return null
        val inner = reply_edited_html ?: seed
        if (html_to_plain_text(inner).isBlank()) return null
        return wrap_forward_block(inner)
    }

    fun quote_block_for_send(): String? =
        forward_block_for_send() ?: reply_quote_block() ?: draft_quote?.quote_block

    fun assemble_draft_body(editable: android.text.SpannableStringBuilder?, plain_body: String, signature: String): String {
        val raw_formatted = formatted_body_from(editable, plain_body)
        val formatted = raw_formatted.replace(IMG_MARKER.toString(), "")
        val is_rich = raw_formatted != plain_body
        val with_signature = draft_html_with_signature(formatted, is_rich, signature)
        val quote_block = quote_block_for_send() ?: return with_signature
        return draft_html_with_forward(with_signature, is_rich || signature.isNotBlank(), quote_block)
    }

    suspend fun draft_body_for_save_off_main(): String {
        val editable = body_editor_copy()
        val state_snapshot = androidx.compose.runtime.snapshots.Snapshot.takeSnapshot()
        return try {
            withContext(Dispatchers.Default) {
                state_snapshot.enter { assemble_draft_body(editable, body, signature_html) }
            }
        } finally {
            state_snapshot.dispose()
        }
    }
    var is_sending by remember { mutableStateOf(false) }
    var sent by remember { mutableStateOf(false) }
    var discarded by remember { mutableStateOf(false) }
    var send_error by remember { mutableStateOf<String?>(null) }
    var send_error_upgrade by remember { mutableStateOf(false) }
    var attachments by rememberSaveable(saver = saved_attachments_saver) { mutableStateOf(listOf<AttachmentItem>()) }
    var initial_attachments by rememberSaveable(saver = saved_attachments_saver) {
        mutableStateOf(listOf<AttachmentItem>())
    }
    var observed_attachments by remember { mutableStateOf<List<AttachmentItem>?>(null) }
    val draft_attachment_cache = remember { DraftAttachmentCache() }
    var inline_images by remember { mutableStateOf(listOf<AttachmentItem>()) }
    var pending_styled_body by remember { mutableStateOf<android.text.Spanned?>(null) }
    val format_bold = remember { mutableStateOf(false) }
    val format_italic = remember { mutableStateOf(false) }
    val format_underline = remember { mutableStateOf(false) }
    val format_strike = remember { mutableStateOf(false) }
    val format_quote = remember { mutableStateOf(false) }
    val show_format_bar = remember { mutableStateOf(false) }
    var link_dialog_text by remember { mutableStateOf<String?>(null) }

    val compose_default_size_label = org.astermail.android.api.preferences
        .effective_compose_font_size(settings_state.preferences)
    val compose_default_size_px = org.astermail.android.api.preferences
        .compose_font_size_px(compose_default_size_label)
        .takeIf { compose_default_size_label != org.astermail.android.api.preferences.compose_font_size_default }
    val compose_default_color_argb = org.astermail.android.api.preferences
        .compose_font_color_argb(
            org.astermail.android.api.preferences.effective_compose_font_color(settings_state.preferences),
        )
    val compose_display_color_argb = compose_default_color_argb?.let {
        compose_display_text_color(it, colors.bg_primary.toArgb(), colors.text_primary.toArgb())
    }
    val apply_compose_defaults: (android.text.Editable) -> Unit = apply_defaults@{ editable ->
        editable.getSpans(0, editable.length, android.text.style.AbsoluteSizeSpan::class.java)
            .forEach { editable.removeSpan(it) }
        editable.getSpans(0, editable.length, android.text.style.ForegroundColorSpan::class.java)
            .forEach { editable.removeSpan(it) }
        compose_default_size_px?.let {
            editable.setSpan(
                android.text.style.AbsoluteSizeSpan(it, true),
                0,
                editable.length,
                android.text.Spanned.SPAN_INCLUSIVE_INCLUSIVE,
            )
        }
        compose_default_color_argb?.let {
            editable.setSpan(
                compose_default_color_span(it, compose_display_color_argb ?: it),
                0,
                editable.length,
                android.text.Spanned.SPAN_INCLUSIVE_INCLUSIVE,
            )
        }
    }

    LaunchedEffect(compose_default_size_px, compose_default_color_argb, compose_display_color_argb, body_editor_ref.value) {
        val editable = body_editor_ref.value?.text ?: return@LaunchedEffect
        apply_compose_defaults(editable)
    }

    LaunchedEffect(pending_styled_body, body_editor_ref.value) {
        val styled = pending_styled_body ?: return@LaunchedEffect
        val et = body_editor_ref.value ?: return@LaunchedEffect
        val caret = et.selectionStart
        et.suspend_text_watcher = true
        et.setText(styled, android.widget.TextView.BufferType.EDITABLE)
        et.text?.let { editable ->
            if (!body.contentEquals(editable)) replace_changed_text(editable, body)
            apply_compose_defaults(editable)
        }
        et.suspend_text_watcher = false
        et.setSelection(caret.coerceIn(0, et.text?.length ?: 0))
        pending_styled_body = null
    }

    val insert_image_inline: (Uri, AttachmentItem?) -> Boolean = insert@{ uri, img ->
        if (img == null) {
            send_error = context.getString(R.string.image_insert_failed)
            return@insert false
        }
        val rejection = inline_image_rejection(
            existing_count = attachments.size + inline_images.size,
            existing_bytes = attachments.sumOf { it.size } + inline_images.sumOf { it.size },
            new_bytes = img.size,
            max_count = max_attachments_per_send,
            max_single_bytes = AttachmentLimits.max_bytes(),
            max_total_bytes = AttachmentLimits.total_max_bytes(),
        )
        if (rejection != null) {
            send_error = when (rejection) {
                InlineImageRejection.TOO_MANY ->
                    context.getString(R.string.attachment_too_many, max_attachments_per_send)
                InlineImageRejection.TOO_LARGE ->
                    oversized_attachment_message(context, img.name, img.size)
                InlineImageRejection.TOTAL_TOO_LARGE ->
                    context.getString(
                        R.string.attachment_total_too_large,
                        format_file_size(AttachmentLimits.total_max_bytes()),
                    )
            }
            if (rejection != InlineImageRejection.TOO_MANY && AttachmentLimits.can_upgrade()) {
                org.astermail.android.ui.upgrade.UpgradeStore.show_plan_limit("attachments", null)
            }
            return@insert false
        }
        val et = body_editor_ref.value
        if (et == null) {
            send_error = context.getString(R.string.image_insert_failed)
            return@insert false
        }
        val editable = et.text
        if (editable == null) {
            send_error = context.getString(R.string.image_insert_failed)
            return@insert false
        }
        val raw_pos = et.selectionStart.coerceIn(0, editable.length)
        val needs_leading_newline = raw_pos > 0 && editable[raw_pos - 1] != '\n'
        val prefix = if (needs_leading_newline) "\n" else ""
        val to_insert = "$prefix$IMG_MARKER\n"
        val k = (0 until raw_pos).count { editable[it] == IMG_MARKER }
        et.suspend_text_watcher = true
        editable.insert(raw_pos, to_insert)
        et.suspend_text_watcher = false
        val marker_pos = raw_pos + prefix.length
        inline_images = inline_images.toMutableList().apply { add(k.coerceAtMost(size), img) }
        et.setSelection((marker_pos + 2).coerceAtMost(editable.length))
        body = editable.toString()
        apply_image_span_placeholder(et, marker_pos, uri)
        load_image_span_async(et, uri)
        true
    }

    val clipboard_image_uris: () -> List<Uri> = paste@{
        val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager ?: return@paste emptyList()
        val clip = cm.primaryClip ?: return@paste emptyList()
        val uris = (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }
        image_clip_uris(uris, clip.description?.hasMimeType("image/*") == true) { uri ->
            runCatching { context.contentResolver.getType(uri) }.getOrNull()
        }
    }
    var draft_status by remember { mutableStateOf(draft_save_status.idle) }
    var draft_save_job by remember { mutableStateOf<Job?>(null) }
    val pending_images = remember { PendingImageInserts() }
    val pending_forward_files = remember { PendingImageInserts() }
    var forward_files_loading by remember { mutableStateOf(false) }
    var send_awaits_list by remember { mutableStateOf(false) }
    var send_awaits_files by remember { mutableStateOf(false) }
    var preparing_draft_exit by remember { mutableStateOf(false) }
    var current_draft_id by rememberSaveable { mutableStateOf(if (mode == "draft") draft_id.orEmpty() else "") }
    val draft_session_id = rememberSaveable { java.util.UUID.randomUUID().toString() }
    val prefs = settings_state.preferences
    val undo_send_seconds = org.astermail.android.mail.resolve_undo_send_seconds(
        prefs?.undo_send_enabled,
        prefs?.undo_send_seconds,
    )
    val undo_send_enabled = undo_send_seconds > 0

    LaunchedEffect(mode, draft_id, thread_state) {
        if (mode == "draft" && !draft_id.isNullOrBlank() && !draft_loaded) {
            val msg = thread_state.messages.firstOrNull()
            val item = thread_state.item
            if (msg != null && item != null) {
                if (subject.isBlank()) {
                    subject = item.subject
                    initial_subject = subject
                }
                val stored = msg.body_html ?: msg.body_text
                val rule_color = colors.border_secondary.toArgb()
                val draft_body = withContext(Dispatchers.Default) { editable_draft_body(stored, rule_color) }
                if (body.isBlank() || body == initial_body) {
                    body = draft_body.toString()
                    pending_styled_body = draft_body
                    initial_body = body
                }
                if (to_chips.isEmpty()) {
                    to_chips = msg.to_addresses.filter { it.isNotBlank() }
                    initial_to_chips = to_chips
                }
                if (cc_chips.isEmpty()) {
                    cc_chips = msg.cc_addresses.filter { it.isNotBlank() }
                    initial_cc_chips = cc_chips
                }
                if (bcc_chips.isEmpty()) {
                    bcc_chips = msg.bcc_addresses.filter { it.isNotBlank() }
                    initial_bcc_chips = bcc_chips
                }
                if (cc_chips.isNotEmpty() || bcc_chips.isNotEmpty()) cc_expanded = true
                if (attachments.isEmpty() && msg.draft_attachments.isNotEmpty()) {
                    attachments = msg.draft_attachments.map { file ->
                        AttachmentItem(
                            uri = Uri.fromFile(java.io.File(file.path)),
                            name = file.name,
                            size = file.size_bytes,
                            mime_type = file.mime_type,
                        )
                    }
                    initial_attachments = attachments
                    observed_attachments = attachments
                }
                val draft_from = find_sender_option(alias_options, msg.sender_email)
                if (draft_from != null) {
                    from_alias = draft_from
                    from_manually_selected = true
                } else {
                    pending_draft_from = msg.sender_email.trim()
                }
                draft_loaded = true
                mail_vm.note_draft_opened(draft_id)
            }
        }
    }

    val public_key_state = remember_public_key_state(mail_vm, settings_state, from_alias)

    var send_options_restored by remember { mutableStateOf(false) }
    LaunchedEffect(mode, draft_id, thread_state) {
        if (mode != "draft" || draft_id.isNullOrBlank() || send_options_restored) return@LaunchedEffect
        val restored = thread_state.messages.firstOrNull()?.takeIf { it.id == draft_id }?.send_options
            ?: return@LaunchedEffect
        stored_send_options = restored
        send_options_review = restored.needs_review()
        expires_at_iso = restored.message_expires_at?.takeIf { restored.expires_epoch_ms() != null }
        expiry_password = restored.message_password
        expiring = send_options_review || expires_at_iso != null || expiry_password != null
        if (restored.forces_pgp()) pgp_override = true
        public_key_state.restore(restored)
        initial_send_options = Triple(expires_at_iso, expiry_password, pgp_override == true)
        send_options_restored = true
    }

    LaunchedEffect(alias_options, pending_draft_from) {
        if (pending_draft_from.isBlank()) return@LaunchedEffect
        if (from_manually_selected) {
            pending_draft_from = ""
            return@LaunchedEffect
        }
        val draft_from = find_sender_option(alias_options, pending_draft_from) ?: return@LaunchedEffect
        from_alias = draft_from
        from_manually_selected = true
        pending_draft_from = ""
    }

    LaunchedEffect(prefill) {
        if (mode in listOf("reply", "reply_all", "forward")) {
            if (!to_chips_set && prefill.to_chips.isNotEmpty()) {
                to_chips = prefill.to_chips
                to_chips_set = true
            }
            val bare_prefixes = setOf("re:", "fwd:")
            val subject_is_placeholder = subject.isBlank() ||
                subject.trim().lowercase() in bare_prefixes
            val prefill_is_placeholder = prefill.subject.trim().lowercase() in bare_prefixes
            if (!subject_set && prefill.subject.isNotBlank() && subject_is_placeholder) {
                subject = prefill.subject
                if (!prefill_is_placeholder) subject_set = true
            }
            if (!body_set && prefill.body.isNotBlank()) {
                body = prefill.body
                body_set = true
            }
            if (prefill.cc_chips.isNotEmpty() && cc_chips.isEmpty()) {
                cc_chips = prefill.cc_chips
                cc_expanded = true
            }
            initial_to_chips = to_chips
            initial_subject = subject
            initial_cc_chips = cc_chips
            initial_bcc_chips = bcc_chips
        }
    }

    suspend fun attach_uris(requested: List<Uri>): Boolean {
        val uris = requested.filterNot { uri -> attachments.any { it.uri == uri } }
        if (uris.isEmpty()) return true
        send_error = null
        val existing_names = attachments.map { it.name }.toMutableSet()
        var running_total = attachments.sumOf { it.size } + inline_images.sumOf { it.size }
        var running_count = attachments.size + inline_images.size
        val accepted = mutableListOf<AttachmentItem>()
        val rejected = mutableListOf<Uri>()
        var error: String? = null
        for (uri in uris) {
            val result = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                org.astermail.android.share.import_shared_attachment(context, uri)
            }
            when (result) {
                is org.astermail.android.share.AttachmentImport.TooLarge -> {
                    error = oversized_attachment_message(context, result.name, result.size)
                    if (AttachmentLimits.can_upgrade()) {
                        org.astermail.android.ui.upgrade.UpgradeStore.show_plan_limit("attachments", null)
                    }
                }
                is org.astermail.android.share.AttachmentImport.Failed ->
                    error = context.getString(R.string.attachment_read_failed, result.name)
                is org.astermail.android.share.AttachmentImport.Imported -> {
                    val item = result.attachment
                    when {
                        attachments.size + accepted.size >= AttachmentLimits.max_per_send ->
                            error = context.getString(
                                R.string.attachment_too_many,
                                AttachmentLimits.max_per_send,
                            )
                        existing_names.contains(item.name) ->
                            error = context.getString(R.string.attachment_already_attached, item.name)
                        running_count >= max_attachments_per_send ->
                            error = context.getString(
                                R.string.attachment_too_many,
                                max_attachments_per_send,
                            )
                        running_total + item.size > AttachmentLimits.total_max_bytes() ->
                            error = context.getString(
                                R.string.attachment_total_too_large,
                                format_file_size(AttachmentLimits.total_max_bytes()),
                            )
                        else -> {
                            existing_names.add(item.name)
                            running_total += item.size
                            running_count += 1
                            accepted.add(AttachmentItem(item.uri, item.name, item.size, item.mime_type))
                        }
                    }
                    if (accepted.lastOrNull()?.uri != item.uri) rejected.add(item.uri)
                }
            }
        }
        org.astermail.android.share.release_share_imports(rejected)
        if (accepted.isNotEmpty()) attachments = attachments + accepted
        if (error != null) send_error = error
        return error == null
    }

    val attachment_sources = remember_compose_attachment_sources(scope, pending_images, share_payload) { uris ->
        attach_uris(uris)
    }

    fun draft_held_now(): Boolean = mode == "draft" && draft_original_held(
        has_original_content = draft_quote != null || (thread_state.draft_source_forward && attachments.isNotEmpty()),
        source_known = thread_state.draft_source != null,
        source_unreadable = thread_state.draft_source_unreadable,
        pgp_encrypted = thread_state.draft_source?.pgp_encrypted == true,
        signature_valid = thread_state.draft_source?.pgp_signature == org.astermail.android.crypto.PgpSignatureStatus.VALID,
        is_forward = thread_state.draft_source_forward || draft_quote?.is_forward == true,
        sender_email = thread_state.draft_source?.sender_email.orEmpty(),
        recipients = to_chips + cc_chips + bcc_chips,
        own_addresses = alias_options + user_email,
        confirmed_for = original_confirmed_for,
    )

    val forward_source = remember(effective_mode, reply_to, thread_state.messages, original_withheld) {
        if (effective_mode != "forward" || original_withheld) {
            null
        } else {
            thread_state.messages.firstOrNull { it.id == reply_to } ?: thread_state.messages.lastOrNull()
        }
    }
    val forward_listed = forward_source?.let { thread_state.attachments[it.id] }.orEmpty()
    var forward_loaded_for by rememberSaveable { mutableStateOf<String?>(null) }
    var forwarded_uri_list by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    var forward_run by remember { mutableStateOf(0) }
    var forward_failure_shown by remember(forward_source?.id) { mutableStateOf(false) }
    val forward_state = if (effective_mode != "forward" || original_withheld) {
        forward_files_state.ready
    } else {
        forward_files_state_for(forward_source, thread_state)
    }
    LaunchedEffect(original_withheld) {
        if (original_withheld) {
            forward_run++
            forward_files_loading = false
            attachments = attachments.filterNot { it.uri.toString() in forwarded_uri_list }
            forwarded_uri_list = emptyList()
            forward_loaded_for = null
        }
    }
    LaunchedEffect(forward_source?.id, forward_listed.size) {
        val source = forward_source ?: return@LaunchedEffect
        if (forward_listed.isEmpty() || forward_loaded_for == source.id) return@LaunchedEffect
        val own_attachments = attachments.filterNot { it.uri.toString() in forwarded_uri_list }
        val already_forwarded = attachments.filter { it.uri.toString() in forwarded_uri_list }.map { it.name }
        val plan = plan_forward_attachments(
            listed = forward_listed,
            inline_references = org.astermail.android.ui.mail.inline_cid_references(quoted_html.orEmpty()),
            existing_count = own_attachments.size + inline_images.size,
            existing_bytes = own_attachments.sumOf { it.size } + inline_images.sumOf { it.size },
            max_count = max_attachments_per_send,
            max_file_bytes = AttachmentLimits.max_bytes(),
            max_total_bytes = AttachmentLimits.total_max_bytes(),
        )
        forward_run++
        val run = forward_run
        forward_files_loading = true
        pending_forward_files.start(scope) {
            val failed = carry_forward_files(not_yet_attached(plan.carried, already_forwarded) { it.filename }, still_wanted = { forward_run == run }) { listed ->
                val downloaded = kotlinx.coroutines.suspendCancellableCoroutine<Result<Pair<org.astermail.android.ui.mail.MessageAttachment, ByteArray>>> { continuation ->
                    mail_vm.download_attachment(listed, source.id) { result ->
                        if (continuation.isActive) continuation.resumeWith(Result.success(result))
                    }
                }
                val bytes = downloaded.getOrNull()?.second
                if (bytes != null && is_embedded_in_quote(listed.content_type, listed.content_id, bytes, quoted_html.orEmpty())) {
                    return@carry_forward_files true
                }
                val stored = bytes?.let {
                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        org.astermail.android.share.store_forwarded_attachment(
                            context,
                            listed.filename,
                            listed.content_type,
                            it,
                        )
                    }
                }
                if (stored != null) {
                    if (forward_run == run) {
                        forwarded_uri_list = forwarded_uri_list + stored.uri.toString()
                        attachments = attachments + AttachmentItem(stored.uri, stored.name, stored.size, stored.mime_type)
                    } else {
                        org.astermail.android.share.release_share_imports(listOf(stored.uri))
                    }
                }
                stored != null
            }
            if (forward_run != run) return@start true
            forward_loaded_for = source.id
            forward_files_loading = false
            if (failed != null) {
                send_awaits_files = false
                send_error = context.getString(R.string.attachment_read_failed, failed.filename)
            } else if (plan.dropped.isNotEmpty()) {
                send_awaits_files = false
                send_error = context.getString(
                    R.string.attachment_total_too_large,
                    format_file_size(AttachmentLimits.total_max_bytes()),
                )
            }
            failed == null && plan.dropped.isEmpty()
        }
    }

    fun send_options_for_save(): org.astermail.android.mail.DraftSendOptions =
        public_key_state.apply_to(
            if (send_options_review) {
                stored_send_options
            } else {
                stored_send_options.resolved_with(expires_at_iso, expiry_password, pgp_override == true)
            },
        )

    fun has_unsaved_changes(): Boolean = Triple(expires_at_iso, expiry_password, pgp_override == true) != initial_send_options ||
        public_key_state.changed || compose_has_unsaved_changes(
        to_chips = to_chips,
        initial_to_chips = initial_to_chips,
        cc_chips = cc_chips,
        initial_cc_chips = initial_cc_chips,
        bcc_chips = bcc_chips,
        initial_bcc_chips = initial_bcc_chips,
        subject = subject,
        initial_subject = initial_subject,
        body = body,
        initial_body = initial_body,
        to_input = to_input,
        cc_input = cc_input,
        bcc_input = bcc_input,
        attachments_changed = attachments != initial_attachments,
        has_inline_images = inline_images.isNotEmpty(),
    )

    val has_recipient = to_chips.isNotEmpty() || cc_chips.isNotEmpty() || bcc_chips.isNotEmpty() ||
        to_input.isNotBlank() || cc_input.isNotBlank() || bcc_input.isNotBlank()

    fun is_empty_new_draft(): Boolean {
        if (current_draft_id.isNotBlank()) return false
        if (subject.isNotBlank()) return false
        if (to_chips.isNotEmpty() || cc_chips.isNotEmpty() || bcc_chips.isNotEmpty()) return false
        if (attachments.isNotEmpty() || inline_images.isNotEmpty()) return false
        var stripped = body
        if (applied_signature.isNotBlank()) stripped = stripped.replace(applied_signature, "")
        return stripped.replace(context.getString(R.string.compose_footer_secured_by_plain), "").isBlank()
    }
    val can_send = has_recipient && !is_sending
    val sending_disabled_keys = remember(
        user_email,
        settings_state.sending_blocked_primary,
        settings_state.aliases,
        settings_state.ghost_aliases,
        settings_state.custom_domain_addresses,
        settings_state.sending_blocked_alias_ids,
        settings_state.sending_blocked_domain_address_ids,
    ) {
        sending_disabled_addresses(
            primary_address = user_email,
            primary_blocked = settings_state.sending_blocked_primary,
            aliases = settings_state.aliases,
            ghost_aliases = settings_state.ghost_aliases,
            domain_addresses = settings_state.custom_domain_addresses,
            blocked_alias_ids = settings_state.sending_blocked_alias_ids,
            blocked_domain_address_ids = settings_state.sending_blocked_domain_address_ids,
        )
    }
    val thread_compose = is_thread_compose(reply_to, mode)
    val sender_thread_settled = thread_snapshot_from(thread_state).covers(reply_to) ||
        (!thread_state.is_loading && thread_state.error != null)
    val sender_identities_settled = settings_state.aliases_settled &&
        settings_state.custom_domain_addresses_settled &&
        settings_state.ghost_aliases_settled
    val sender_has_pending_change = !from_manually_selected && next_from_alias(
        current = from_alias,
        current_tier = from_alias_tier,
        resolved = resolve_from_alias_tiered(
            received_on_alias,
            thread_ghost_match,
            pinned_sender,
            alias_options,
            gated_selected_alias,
            display_sender,
        ),
        alias_options = alias_options,
        manually_selected = from_manually_selected,
    )?.let { it.address != from_alias || it.tier != from_alias_tier } == true
    val sender_pending = sender_resolution_pending(
        sender_resolution_state(
            is_thread_compose = thread_compose,
            is_draft = mode == "draft" && !draft_id.isNullOrBlank(),
            manually_selected = from_manually_selected,
            from_address = from_alias,
            thread_settled = sender_thread_settled,
            identities_settled = sender_identities_settled,
            draft_settled = (draft_loaded || (!thread_state.is_loading && thread_state.error != null)) &&
                (pending_draft_from.isBlank() || sender_identities_settled),
            has_pending_change = sender_has_pending_change,
        ),
    )
    val sender_chosen = from_manually_selected ||
        (thread_ghost_match != null && from_alias.equals(thread_ghost_match, ignoreCase = true))
    val sender_uncertain = sender_mismatch(
        thread_compose,
        !sender_pending,
        received_on_alias,
        from_alias,
        mode,
        alias_options.count { !is_sending_disabled_sender(it, sending_disabled_keys) },
        sender_chosen,
        thread_compose && received_address_unmatched(
            target_thread_message(reply_to, thread_snapshot_from(thread_state)),
            alias_options,
            user_email,
            routing_tokens,
        ),
    )
    val show_sender_mismatch = !mismatch_acknowledged && sender_uncertain

    val draft_save_thread_token = if (mode == "draft") {
        thread_state.item?.raw_item?.thread_token?.takeIf { it.isNotBlank() }
    } else {
        thread_state.item?.thread_token?.takeIf { it.isNotBlank() }
    }
    val draft_save_reply_to = if (mode == "draft") null else reply_to?.takeIf { it.isNotBlank() }
    val draft_save_type = when {
        mode == "draft" -> if (draft_save_thread_token != null) "reply" else "new"
        mode == "reply" || mode == "reply_all" -> "reply"
        mode == "forward" -> "forward"
        else -> "new"
    }

    val compose_owner = remember { mail_vm.lane_account() }
    val opened_saved_draft = mode == "draft" && !draft_id.isNullOrBlank()
    val draft_save_mode = settings_state.preferences?.draft_save_mode

    var draft_problem_shown_for by remember { mutableStateOf<List<AttachmentItem>?>(null) }

    fun show_draft_attachment_problem(
        problem: org.astermail.android.mail.DraftAttachmentProblem,
        items: List<AttachmentItem>,
    ): Boolean {
        draft_status = draft_save_status.failed
        if (draft_problem_shown_for == items) return false
        draft_problem_shown_for = items
        send_error_upgrade = false
        send_error = draft_attachment_problem_message(context, problem)
        return true
    }

    fun start_draft_save(
        on_handed_off: () -> Unit = {},
        on_complete: (Boolean, org.astermail.android.mail.DraftAttachmentProblem?) -> Unit,
    ) {
        draft_save_job?.cancel()
        val save_subject = subject
        val save_sender = from_alias
        val save_to = to_chips
        val save_cc = cc_chips
        val save_bcc = bcc_chips
        val save_draft_id = current_draft_id.takeIf { it.isNotBlank() }
        val save_attachments = draft_files(attachments, inline_images)
        val save_send_options = send_options_for_save()
        launch_draft_handoff(scope, { draft_body_for_save_off_main() }) { draft_body_html ->
            on_handed_off()
            mail_vm.save_draft_and_finish(
                subject = save_subject,
                body_html = draft_body_html,
                sender_email = save_sender,
                to = save_to,
                cc = save_cc,
                bcc = save_bcc,
                existing_draft_id = save_draft_id,
                draft_type = draft_save_type,
                reply_to_id = draft_save_reply_to,
                thread_token = draft_save_thread_token,
                session_id = draft_session_id,
                attachments_loader = {
                    draft_attachment_payloads(context, save_attachments, draft_attachment_cache, mail_vm::open_draft_file)
                },
                send_owner = compose_owner,
                send_options = save_send_options,
                on_complete = on_complete,
            )
        }
    }

    fun save_draft_and_leave() {
        if (preparing_draft_exit) return
        preparing_draft_exit = true
        draft_status = draft_save_status.saving
        val exit_attachments = draft_files(attachments, inline_images)
        start_draft_save(on_handed_off = { preparing_draft_exit = false }) { ok, problem ->
            if (ok && problem != null) {
                if (!show_draft_attachment_problem(problem, exit_attachments)) {
                    app_toast.show(draft_attachment_problem_message(context, problem))
                    on_back()
                }
            } else if (ok) {
                app_toast.show(context.getString(R.string.draft_saved))
                on_back()
            } else {
                draft_status = draft_save_status.failed
                if (problem != null) show_draft_attachment_problem(problem, exit_attachments)
                app_toast.show(context.getString(R.string.save_failed))
            }
        }
    }

    fun leave_compose() {
        when (compose_back_action_for(draft_save_mode, has_unsaved_changes())) {
            compose_back_action.leave -> on_back()
            compose_back_action.ask -> show_discard_dialog = true
            compose_back_action.save_and_leave -> {
                if (is_sending || sent || discarded || is_empty_new_draft() ||
                    (opened_saved_draft && !draft_loaded)
                ) {
                    on_back()
                } else {
                    save_draft_and_leave()
                }
            }
        }
    }

    val try_back: () -> Unit = {
        dismiss_keyboard()
        send_awaits_list = false
        send_awaits_files = false
        pending_forward_files.stop_waiting()
        pending_images.then(scope, BACK_IMAGE_WAIT_MS) { leave_compose() }
    }

    fun draft_has_content(): Boolean =
        subject.isNotBlank() || body.isNotBlank() || to_chips.isNotEmpty() || attachments.isNotEmpty()

    fun autosave_allowed(): Boolean = draft_autosave_allowed(
        auto_save_enabled = draft_background_save_enabled(
            auto_save_enabled = settings_state.preferences?.auto_save_drafts != false,
            save_mode = draft_save_mode,
            opened_saved_draft = opened_saved_draft,
        ),
        is_sending = is_sending,
        sent = sent,
        discarded = discarded,
        has_content = draft_has_content(),
    )

    fun schedule_draft_save() {
        draft_save_job?.cancel()
        if (discarded || sent || is_sending) return
        if (!draft_background_save_enabled(
                settings_state.preferences?.auto_save_drafts != false,
                draft_save_mode,
                opened_saved_draft,
            )
        ) return
        if (mode == "draft" && !draft_id.isNullOrBlank() && !draft_loaded) return
        draft_save_job = scope.launch {
            delay(
                org.astermail.android.api.network.draft_autosave_delay_ms(
                    org.astermail.android.api.network.low_network_state.active(),
                ),
            )
            if (!autosave_allowed()) return@launch
            if (is_empty_new_draft()) return@launch
            draft_status = draft_save_status.saving
            val save_attachments = draft_files(attachments, inline_images)
            val loaded_attachments = draft_attachment_payloads(context, save_attachments, draft_attachment_cache, mail_vm::open_draft_file)
            var attachment_problem = loaded_attachments.problem
            if (!autosave_allowed()) return@launch
            val draft_body_html = draft_body_for_save_off_main()
            if (!autosave_allowed()) return@launch
            if (loaded_attachments.would_drop_saved_file(current_draft_id)) {
                draft_status = draft_save_status.failed
                attachment_problem?.let { show_draft_attachment_problem(it, save_attachments) }
                return@launch
            }
            val result = mail_vm.save_draft(
                subject = subject,
                body_html = draft_body_html,
                sender_email = from_alias,
                to = to_chips,
                cc = cc_chips,
                bcc = bcc_chips,
                existing_draft_id = current_draft_id.takeIf { it.isNotBlank() },
                draft_type = draft_save_type,
                reply_to_id = draft_save_reply_to,
                thread_token = draft_save_thread_token,
                session_id = draft_session_id,
                on_id_assigned = { assigned -> current_draft_id = assigned },
                attachments = loaded_attachments.payloads,
                send_owner = compose_owner,
                send_options = send_options_for_save(),
                on_attachments_left_out = {
                    attachment_problem = org.astermail.android.mail.DraftAttachmentProblem.TooLarge
                },
            )
            if (result.isSuccess) {
                current_draft_id = result.getOrNull().orEmpty()
                if (mail_vm.take_draft_copy_notice(current_draft_id)) {
                    app_toast.show(context.getString(R.string.draft_saved_as_copy))
                }
                val problem = attachment_problem
                if (problem == null) {
                    draft_status = draft_save_status.saved
                } else {
                    show_draft_attachment_problem(problem, save_attachments)
                }
            } else if (isActive) {
                draft_status = draft_save_status.failed
            }
        }
    }

    fun insert_images(uris: List<Uri>, skip_other_types: Boolean = false) {
        pending_images.start(scope) {
            var inserted = false
            var failed = false
            val type_of = { uri: Uri -> runCatching { context.contentResolver.getType(uri) }.getOrNull() }
            val images = load_image_attachments(uris, type_of.takeIf { skip_other_types }) {
                build_attachment_from_uri(context, it)
            }
            if (images.isEmpty()) send_error = context.getString(R.string.image_insert_failed)
            for ((uri, image) in images) {
                if (insert_image_inline(uri, image)) inserted = true else failed = true
            }
            if (inserted) schedule_draft_save()
            inserted && !failed
        }
    }

    LaunchedEffect(draft_status) {
        val clear_after = draft_save_status_clears_after_ms(draft_status)
        if (clear_after != null) {
            delay(clear_after)
            draft_status = draft_save_status.idle
        }
    }

    fun update_format_state() {
        val et = body_editor_ref.value ?: return
        val editable = et.text ?: return
        val s = et.selectionStart.coerceAtLeast(0)
        val e = et.selectionEnd.coerceAtLeast(s)
        val lo = if (s == e && s > 0) s - 1 else s
        val hi = if (s == e) (lo + 1).coerceAtMost(editable.length) else e
        format_bold.value = editable.getSpans(lo, hi, android.text.style.StyleSpan::class.java).any { it.style == android.graphics.Typeface.BOLD }
        format_italic.value = editable.getSpans(lo, hi, android.text.style.StyleSpan::class.java).any { it.style == android.graphics.Typeface.ITALIC }
        format_underline.value = editable.getSpans(lo, hi, android.text.style.UnderlineSpan::class.java).any {
            editable.getSpanFlags(it) and android.text.Spanned.SPAN_COMPOSING == 0
        }
        format_strike.value = editable.getSpans(lo, hi, android.text.style.StrikethroughSpan::class.java).isNotEmpty()
        format_quote.value = editable.getSpans(lo, hi, android.text.style.QuoteSpan::class.java).isNotEmpty()
    }

    fun apply_inline_span(make_span: () -> Any, is_active: Boolean) {
        val et = body_editor_ref.value ?: return
        val editable = et.text ?: return
        val s = minOf(et.selectionStart, et.selectionEnd).coerceAtLeast(0)
        val e = maxOf(et.selectionStart, et.selectionEnd).coerceAtMost(editable.length)
        if (s >= e) return
        if (is_active) {
            remove_inline_span(editable, s, e, make_span)
        } else {
            editable.setSpan(make_span(), s, e, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        update_format_state()
        schedule_draft_save()
    }

    fun apply_bullet_list() {
        val et = body_editor_ref.value ?: return
        val editable = et.text ?: return
        val s = et.selectionStart.coerceAtLeast(0)
        val line_start = editable.substring(0, s).lastIndexOf('\n').let { if (it < 0) 0 else it + 1 }
        val line_end = editable.indexOf('\n', s).let { if (it < 0) editable.length else it }
        val existing = editable.getSpans(line_start, line_end, android.text.style.BulletSpan::class.java)
        if (existing.isNotEmpty()) {
            existing.forEach { editable.removeSpan(it) }
        } else {
            editable.setSpan(android.text.style.BulletSpan(24), line_start, line_end, android.text.Spanned.SPAN_INCLUSIVE_INCLUSIVE)
        }
        schedule_draft_save()
    }

    fun apply_number_list() {
        val et = body_editor_ref.value ?: return
        val editable = et.text ?: return
        val s = et.selectionStart.coerceAtLeast(0)
        val line_start = editable.substring(0, s).lastIndexOf('\n').let { if (it < 0) 0 else it + 1 }
        val text_at_line = editable.substring(line_start, minOf(line_start + 4, editable.length))
        if (text_at_line.matches(numbered_list_line_regex)) {
            val dot = text_at_line.indexOf(". ")
            editable.delete(line_start, line_start + dot + 2)
        } else {
            val existing_numbers = editable.substring(0, line_start).split("\n").count { it.matches(numbered_list_line_regex) }
            editable.insert(line_start, "${existing_numbers + 1}. ")
        }
        schedule_draft_save()
    }

    fun apply_blockquote() {
        val et = body_editor_ref.value ?: return
        val editable = et.text ?: return
        val s = minOf(et.selectionStart, et.selectionEnd).coerceAtLeast(0)
        val e = maxOf(et.selectionStart, et.selectionEnd).coerceAtMost(editable.length)
        val line_start = editable.substring(0, s).lastIndexOf('\n').let { if (it < 0) 0 else it + 1 }
        val line_end = editable.indexOf('\n', e).let { if (it < 0) editable.length else it }
        val existing = editable.getSpans(line_start, line_end, android.text.style.QuoteSpan::class.java)
        if (existing.isNotEmpty()) {
            existing.forEach { editable.removeSpan(it) }
        } else {
            editable.setSpan(
                android.text.style.QuoteSpan(),
                line_start,
                line_end,
                android.text.Spanned.SPAN_INCLUSIVE_INCLUSIVE,
            )
        }
        update_format_state()
        schedule_draft_save()
    }

    val rule_line_color = colors.border_secondary.toArgb()

    fun apply_horizontal_rule() {
        val et = body_editor_ref.value ?: return
        val editable = et.text ?: return
        val at = et.selectionEnd.coerceIn(0, editable.length)
        val prefix = if (at > 0 && editable[at - 1] != '\n') "\n" else ""
        val inserted = "$prefix \n"
        editable.insert(at, inserted)
        val rule_start = at + prefix.length
        editable.setSpan(
            android.text.Annotation("aster", "hr"),
            rule_start,
            rule_start + 1,
            android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
        )
        editable.setSpan(
            horizontal_rule_span(rule_line_color),
            rule_start,
            rule_start + 1,
            android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
        )
        et.setSelection((rule_start + 2).coerceAtMost(editable.length))
        schedule_draft_save()
    }

    fun apply_link(url: String) {
        val et = body_editor_ref.value ?: return
        val editable = et.text ?: return
        val normalized = normalize_link_url(url) ?: return
        val s = minOf(et.selectionStart, et.selectionEnd).coerceAtLeast(0)
        val e = maxOf(et.selectionStart, et.selectionEnd).coerceAtMost(editable.length)
        if (s >= e) {
            editable.insert(s, normalized)
            editable.setSpan(
                android.text.style.URLSpan(normalized),
                s,
                s + normalized.length,
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
            et.setSelection((s + normalized.length).coerceAtMost(editable.length))
        } else {
            editable.getSpans(s, e, android.text.style.URLSpan::class.java).forEach { editable.removeSpan(it) }
            editable.setSpan(
                android.text.style.URLSpan(normalized),
                s,
                e,
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
        }
        schedule_draft_save()
    }

    LaunchedEffect(attachments) {
        val previous = observed_attachments
        observed_attachments = attachments
        if (previous != null && previous != attachments) schedule_draft_save()
    }

    LaunchedEffect(alias_options, external_sender_tokens) {
        mail_vm.set_own_addresses(alias_options.filter { it !in external_sender_tokens.keys })
    }

    LaunchedEffect(to_chips, cc_chips, bcc_chips) {
        kotlinx.coroutines.delay(KEY_TRUST_PREFETCH_DELAY_MS)
        mail_vm.prefetch_external_key_trust(to_chips + cc_chips + bcc_chips)
    }

    var recipient_lock_statuses by remember { mutableStateOf<Map<String, RecipientLockStatus>>(emptyMap()) }
    val outside_chip_addresses = remember(to_chips, cc_chips, bcc_chips) {
        (to_chips + cc_chips + bcc_chips)
            .map { RecipientEncryptionRules.normalize(it) }
            .filter { it.isNotEmpty() && !is_internal_email(it) }
            .distinct()
    }
    val checked_images = remember { mutableSetOf<Uri>() }
    val strip_images_on_send = settings_state.preferences?.strip_exif_on_compose != false
    LaunchedEffect(attachments, inline_images, strip_images_on_send) {
        if (!strip_images_on_send) return@LaunchedEffect
        val unchecked = (attachments + inline_images)
            .filter { it.mime_type.startsWith("image/") && it.uri !in checked_images }
        val uncleanable = withContext(Dispatchers.IO) {
            unchecked.filterNot { image -> can_strip_image(context, image.uri, mail_vm::open_draft_file) }
        }
        checked_images.addAll(unchecked.map { it.uri })
        if (uncleanable.isNotEmpty()) {
            app_toast.show(
                context.getString(
                    R.string.compose_metadata_strip_failed,
                    uncleanable.joinToString(", ") { it.name },
                ),
            )
        }
    }
    LaunchedEffect(outside_chip_addresses) {
        val known = recipient_lock_statuses
        recipient_lock_statuses = outside_chip_addresses.associateWith { known[it] ?: RecipientLockStatus.CHECKING }
        val pending = outside_chip_addresses.filter { recipient_lock_statuses[it] == RecipientLockStatus.CHECKING }
        if (pending.isEmpty()) return@LaunchedEffect
        kotlinx.coroutines.delay(KEY_TRUST_PREFETCH_DELAY_MS)
        val found = mail_vm.recipient_lock_statuses(pending)
        recipient_lock_statuses = recipient_lock_statuses.mapValues { (address, status) -> found[address] ?: status }
    }

    var unregistered_aster_chips by remember { mutableStateOf<Set<String>>(emptySet()) }
    val aster_chip_addresses = remember(to_chips, cc_chips, bcc_chips) {
        (to_chips + cc_chips + bcc_chips)
            .map { it.trim().lowercase() }
            .filter { org.astermail.android.mail.is_existence_checkable(it) }
            .distinct()
    }
    LaunchedEffect(aster_chip_addresses) {
        unregistered_aster_chips = unregistered_aster_chips.intersect(aster_chip_addresses.toSet())
        if (aster_chip_addresses.isEmpty()) return@LaunchedEffect
        kotlinx.coroutines.delay(KEY_TRUST_PREFETCH_DELAY_MS)
        val missing = runCatching {
            mail_vm.find_unregistered_aster_addresses(aster_chip_addresses, from_alias)
        }.getOrElse { if (it is kotlinx.coroutines.CancellationException) throw it else emptyList() }
        unregistered_aster_chips = missing.map { it.trim().lowercase() }.toSet()
    }

    val lifecycle_owner_for_draft = androidx.lifecycle.compose.LocalLifecycleOwner.current
    androidx.compose.runtime.DisposableEffect(lifecycle_owner_for_draft) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_PAUSE) {
                if (autosave_allowed() && !is_empty_new_draft()) {
                    val paused_attachments = draft_files(attachments, inline_images)
                    start_draft_save { ok, problem ->
                        if (ok && problem != null) show_draft_attachment_problem(problem, paused_attachments)
                    }
                }
            }
        }
        lifecycle_owner_for_draft.lifecycle.addObserver(observer)
        onDispose { lifecycle_owner_for_draft.lifecycle.removeObserver(observer) }
    }
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose {
            if ((context as? android.app.Activity)?.isChangingConfigurations != true) {
                org.astermail.android.share.release_share_imports(attachments.map { it.uri })
            }
        }
    }

    val footer_secured_by_plain = stringResource(R.string.compose_footer_secured_by_plain)
    val quote_forwarded_label = stringResource(R.string.compose_quote_forwarded_message)
    val quote_original_label = stringResource(R.string.compose_quote_original_message)
    val quote_show_template = stringResource(R.string.compose_quote_show_label)
    val quote_hide_template = stringResource(R.string.compose_quote_hide_label)


    suspend fun prepare_send_data(): Triple<String, List<org.astermail.android.api.send.ExternalAttachmentPayload>, Boolean> {
        val raw_formatted_body = get_body_with_formatting()
        val strip_branding = settings_state.preferences?.show_aster_branding == false
        val branding_footer_kept = !strip_branding && raw_formatted_body.contains(footer_secured_by_plain)
        val body_without_footer = trim_trailing_breaks(
            if (strip_branding) raw_formatted_body.replace(footer_secured_by_plain, "")
            else raw_formatted_body.removeSuffix(footer_secured_by_plain),
        )
        val body_is_rich = raw_formatted_body != body
        val place_signature_below = signature_below_quote(
            active_signature_placement,
            settings_state.preferences?.signature_placement,
        ) && has_quote
        val strip_metadata_enabled = settings_state.preferences?.strip_exif_on_compose != false
        val unstripped_names = mutableListOf<String>()
        val dropped_image_names = mutableListOf<String>()

        fun apply_metadata_strip(bytes: ByteArray, item: AttachmentItem): ByteArray {
            if (!strip_metadata_enabled) return bytes
            if (!item.mime_type.startsWith("image/")) return bytes
            val result = strip_metadata(bytes)
            if (result.status != strip_status.stripped) unstripped_names.add(item.name)
            return result.data
        }

        val inline_image_payloads = mutableListOf<org.astermail.android.api.send.ExternalAttachmentPayload>()
        val image_html_for = withContext(Dispatchers.IO) {
            val encoded = mutableMapOf<Int, String>()
            inline_images.forEachIndexed { idx, img ->
                val raw_bytes = try {
                    attachment_bytes(context, img.uri, mail_vm::open_draft_file)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    null
                } ?: run {
                    dropped_image_names.add(img.name)
                    return@forEachIndexed
                }
                val bytes = apply_metadata_strip(raw_bytes, img)
                val b64 = android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
                encoded[idx] = "<img src=\"data:${img.mime_type};base64,$b64\" alt=\"${img.name}\" style=\"max-width:100%;height:auto;\" />"
                inline_image_payloads.add(
                    org.astermail.android.api.send.ExternalAttachmentPayload(
                        data = b64,
                        filename = img.name,
                        content_type = img.mime_type,
                        size_bytes = bytes.size.toLong(),
                        content_id = org.astermail.android.mail.new_inline_image_content_id(),
                    ),
                )
            }
            encoded
        }
        val tokenized = StringBuilder()
        var marker_idx = 0
        for (ch in body_without_footer) {
            if (ch == IMG_MARKER) {
                tokenized.append("[[ASTER_IMG_${marker_idx}]]")
                marker_idx++
            } else {
                tokenized.append(ch)
            }
        }
        val raw_text = tokenized.toString()
        val attachment_payloads = withContext(Dispatchers.IO) {
            attachments.map { att ->
                val raw_bytes = try {
                    attachment_bytes(context, att.uri, mail_vm::open_draft_file)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (t: Throwable) {
                    throw AttachmentEncodeException(att.name, t)
                } ?: throw AttachmentEncodeException(att.name, null)
                val bytes = apply_metadata_strip(raw_bytes, att)
                val encoded = try {
                    android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)
                } catch (t: OutOfMemoryError) {
                    throw AttachmentEncodeException(att.name, t)
                }
                org.astermail.android.api.send.ExternalAttachmentPayload(
                    data = encoded,
                    filename = att.name,
                    content_type = att.mime_type,
                    size_bytes = bytes.size.toLong(),
                )
            }
        }

        if (unstripped_names.isNotEmpty()) {
            app_toast.show(
                context.getString(
                    R.string.compose_metadata_strip_failed,
                    unstripped_names.joinToString(", "),
                ),
            )
        }

        if (dropped_image_names.isNotEmpty()) {
            app_toast.show(
                context.getString(
                    R.string.compose_inline_image_failed,
                    dropped_image_names.joinToString(", "),
                ),
            )
        }

        val quote_block = quote_block_for_send().orEmpty()
        var body_html = assemble_body_with_signature(
            body = raw_text,
            is_rich = body_is_rich,
            plain_signature = applied_signature,
            html_signature = signature_html,
            signature_id = active_signature_id,
            quote_html = quote_block,
            place_below = place_signature_below,
        )
        image_html_for.forEach { (idx, html) ->
            body_html = body_html.replace("[[ASTER_IMG_${idx}]]", html)
        }
        body_html = strip_outgoing_markers(body_html.replace(Regex(IMG_TOKEN_PATTERN), ""))

        val embedded_image_payloads = inline_image_payloads.filter { body_html.contains(it.data) }
        return Triple(body_html, attachment_payloads + embedded_image_payloads, !branding_footer_kept)
    }

    val send_lock = remember { java.util.concurrent.atomic.AtomicBoolean(false) }
    val lane_viewer = remember { java.util.UUID.randomUUID().toString() }
    androidx.compose.runtime.DisposableEffect(lane_viewer) {
        onDispose { org.astermail.android.mail.ratchet.RecoveryLaneDrops.forget_viewer(lane_viewer) }
    }
    suspend fun claim_draft_for_send() {
        val claimed = mail_vm.claim_draft_session_for_send(draft_session_id, current_draft_id)
        if (!claimed.isNullOrBlank()) current_draft_id = claimed
    }
    fun reopen_draft_after_failed_send() {
        if (sent) return
        mail_vm.reopen_draft_session(draft_session_id, current_draft_id)
        schedule_draft_save()
    }
    fun show_send_failure(t: Throwable) {
        if (org.astermail.android.is_sending_limited(t)) {
            send_error = null
            send_error_upgrade = false
            return
        }
        send_error = org.astermail.android.localized_api_error(
            context,
            t,
            context.getString(R.string.send_problem_failed_message),
        )
        send_error_upgrade = org.astermail.android.billing.is_upgrade_error(t, plan_state.limits?.plan_code)
        compare_contact = org.astermail.android.mail.comparison_contact_of(t)
    }
    fun launch_send(block: suspend () -> Unit) {
        scope.launch {
            try {
                block()
            } catch (t: kotlinx.coroutines.CancellationException) {
                throw t
            } catch (t: Throwable) {
                is_sending = false
                send_lock.set(false)
                reopen_draft_after_failed_send()
                show_send_failure(t)
            }
        }
    }
    fun chip_lock_status(address: String): RecipientLockStatus {
        val normalized = RecipientEncryptionRules.normalize(address)
        if (is_internal_email(normalized)) {
            return RecipientEncryptionRules.displayed_internal_status(outside_chip_addresses.isNotEmpty())
        }
        return recipient_lock_statuses[normalized] ?: RecipientLockStatus.CHECKING
    }

    fun pgp_recipients_for(recipients: List<String>): List<String> {
        if (settings_state.preferences?.show_encryption_indicators == false) return emptyList()
        return RecipientEncryptionRules.collect_pgp_recipients(
            outside_recipients = recipients.filterNot { is_internal_email(it) },
            statuses = recipient_lock_statuses,
            pgp_override = pgp_override,
        )
    }

    fun execute_send(
        body_html: String,
        attachment_payloads: List<org.astermail.android.api.send.ExternalAttachmentPayload>,
        snapshot_to: List<String> = to_chips.toList(),
        snapshot_cc: List<String> = cc_chips.toList(),
        snapshot_bcc: List<String> = bcc_chips.toList(),
        snapshot_subject: String = subject,
        snapshot_from: String = from_alias,
        suppress_branding: Boolean = false,
        allow_non_post_quantum: Boolean = false,
        post_quantum_consent: Map<String, String> = emptyMap(),
        snapshot_force_pgp: Boolean? = pgp_override,
        snapshot_pgp_recipients: List<String> = pgp_recipients_for(snapshot_to + snapshot_cc + snapshot_bcc),
        snapshot_attach_public_key: Boolean = false,
    ) {
        if (snapshot_to.isEmpty() && snapshot_cc.isEmpty() && snapshot_bcc.isEmpty()) {
            is_sending = false
            send_lock.set(false)
            send_error = context.getString(R.string.recipients_required)
            return
        }
        launch_send {
            runCatching { draft_save_job?.cancelAndJoin() }
            val display_name = resolve_sender_display_name(snapshot_from)
            val resolved_thread_token = if (!reply_to.isNullOrBlank() && (mode == "reply" || mode == "reply_all")) {
                mail_vm.get_or_create_thread_token(reply_to, thread_state.item?.thread_token)
            } else if (mode == "draft") {
                draft_save_thread_token
            } else {
                null
            }
            claim_draft_for_send()
            val result = org.astermail.android.mail.ratchet.RecoveryLaneDrops.holding(compose_owner, lane_viewer, snapshot_to + snapshot_cc + snapshot_bcc) {
                mail_vm.send_email(
                    to = snapshot_to,
                    cc = snapshot_cc,
                    bcc = snapshot_bcc,
                    subject = snapshot_subject,
                    body_html = body_html,
                    sender_email = snapshot_from,
                    sender_display_name = display_name,
                    thread_token = resolved_thread_token,
                    expires_at = expires_at_iso,
                    expiry_password = expiry_password,
                    attachments = attachment_payloads,
                    sender_alias_hash = if (snapshot_from != user_email) alias_hash_map[snapshot_from]?.takeIf { it.isNotBlank() } else null,
                    suppress_branding = suppress_branding,
                    allow_non_post_quantum = allow_non_post_quantum,
                    force_pgp = snapshot_force_pgp,
                    pgp_recipients = snapshot_pgp_recipients,
                    ack_scope = draft_session_id,
                    priority = org.astermail.android.mail.MailPriorityRules.outgoing(priority),
                    reply_to_id = if (mode == "reply" || mode == "reply_all") reply_to?.takeIf { it.isNotBlank() } else null,
                    post_quantum_consent = post_quantum_consent,
                    send_owner = compose_owner,
                    attach_public_key = snapshot_attach_public_key,
                )
            }
            result.fold(
                onSuccess = { resp ->
                    is_sending = false
                    send_lock.set(false)
                    if (resp.success) {
                        if (resolved_thread_token != null) {
                            mail_vm.revalidate_open_thread()
                        }
                        sent = true
                        mail_vm.discard_sent_draft(current_draft_id, draft_session_id)
                        current_draft_id = ""
                        on_sent()
                    } else {
                        send_error = resp.message ?: context.getString(R.string.send_problem_failed_message)
                        send_error_upgrade = false
                        reopen_draft_after_failed_send()
                    }
                },
                onFailure = { t ->
                    is_sending = false
                    send_lock.set(false)
                    reopen_draft_after_failed_send()
                    if (prompt_route_unconfirmed(t) || prompt_key_review(t) || prompt_post_quantum_again(t)) return@fold
                    show_send_failure(t)
                },
            )
        }
    }

    fun send_prepared_message(
        skip_from_guard: Boolean,
        allow_non_post_quantum: Boolean,
        allow_key_change: Boolean,
        post_quantum_consent: Map<String, String>,
    ) {
        when (
            send_gate(
                sender_pending = sender_pending,
                skip_from_guard = skip_from_guard,
                from_blocked = is_sending_disabled_sender(from_alias, sending_disabled_keys),
                mismatch_unacknowledged = !mismatch_acknowledged && sender_uncertain,
            )
        ) {
            send_gate_action.queue -> {
                if (send_queued_at == null) send_queued_at = android.os.SystemClock.elapsedRealtime()
                return
            }
            send_gate_action.blocked -> {
                send_error = context.getString(R.string.error_alias_sending_disabled)
                return
            }
            send_gate_action.confirm_mismatch -> {
                show_mismatch_confirm = true
                return
            }
            send_gate_action.proceed -> Unit
        }
        if (org.astermail.android.api.SendingLimitBus.block_send()) return
        if (!send_lock.compareAndSet(false, true)) return
        commit_chips(to_input).let { if (it.new_chips.isNotEmpty()) { to_chips = to_chips + it.new_chips; to_input = it.remaining } }
        commit_chips(cc_input).let { if (it.new_chips.isNotEmpty()) { cc_chips = cc_chips + it.new_chips; cc_input = it.remaining } }
        commit_chips(bcc_input).let { if (it.new_chips.isNotEmpty()) { bcc_chips = bcc_chips + it.new_chips; bcc_input = it.remaining } }
        val uncommitted_recipient = listOf(to_input, cc_input, bcc_input)
            .map { it.trim() }
            .firstOrNull { it.isNotEmpty() }
        if (uncommitted_recipient != null) {
            send_lock.set(false)
            send_error = context.getString(R.string.invalid_recipient_address, uncommitted_recipient)
            return
        }
        if (to_chips.isEmpty() && cc_chips.isEmpty() && bcc_chips.isEmpty()) {
            send_lock.set(false)
            send_error = context.getString(R.string.recipients_required)
            return
        }
        if (!original_withheld && original_withheld_now() && (effective_mode == "forward" || quotes_replies)) {
            send_lock.set(false)
            return
        }
        if (draft_held_now()) {
            send_lock.set(false)
            send_error = context.getString(R.string.compose_include_original)
            return
        }
        val recipient_violation = org.astermail.android.mail.recipient_limit_violation(
            to_chips.toList(),
            cc_chips.toList(),
            bcc_chips.toList(),
        )
        if (recipient_violation != null) {
            send_lock.set(false)
            send_error = when (recipient_violation) {
                org.astermail.android.mail.RecipientLimitViolation.FIELD ->
                    context.getString(
                        R.string.too_many_recipients_in_field,
                        org.astermail.android.mail.MAX_RECIPIENTS_PER_FIELD,
                    )
                org.astermail.android.mail.RecipientLimitViolation.TOTAL ->
                    context.getString(
                        R.string.too_many_recipients_in_message,
                        org.astermail.android.mail.MAX_RECIPIENTS_PER_SEND,
                    )
            }
            return
        }
        if (send_options_review) {
            send_lock.set(false)
            send_error = context.getString(R.string.draft_send_options_review)
            return
        }
        val send_blocker = send_blocker_for(
            recipients = to_chips.toList() + cc_chips.toList() + bcc_chips.toList(),
            via_connected_account = external_sender_tokens[from_alias] != null,
            has_expiry = expires_at_iso != null,
            has_expiry_password = !expiry_password.isNullOrBlank(),
            expiration_locked = plan_vm.is_feature_locked("has_email_expiration") && !plan_state.is_loading,
            expiry_password_locked = plan_vm.is_feature_locked("has_password_protected_messages") && !plan_state.is_loading,
            require_encryption = settings_state.encryption_settings?.require_encryption
                ?: settings_state.preferences?.require_encryption
                ?: false,
            encryption_requested = pgp_override == true,
        )
        if (send_blocker != null) {
            send_lock.set(false)
            when (send_blocker) {
                SendBlocker.MIXED_RECIPIENTS_PASSWORD ->
                    send_error = context.getString(R.string.password_needs_outside_recipients_only)
                SendBlocker.EXPIRATION_LOCKED, SendBlocker.EXPIRY_PASSWORD_LOCKED ->
                    org.astermail.android.ui.upgrade.UpgradeStore.show_plan_limit(null, null)
                SendBlocker.EXPIRY_PASSWORD_INTERNAL -> {
                    expiry_password = null
                    send_options_review = stored_send_options.message_password != null
                    if (expires_at_iso == null) expiring = send_options_review
                    send_error = context.getString(R.string.expiry_password_internal_removed)
                }
                SendBlocker.EXPIRY_NEEDS_SECURE_MESSAGE ->
                    send_error = context.getString(R.string.expiring_requires_secure_message)
                SendBlocker.CONNECTED_ACCOUNT_PASSWORD ->
                    send_error = context.getString(R.string.connected_account_no_password)
                SendBlocker.CONNECTED_ACCOUNT_EXPIRATION ->
                    send_error = context.getString(R.string.connected_account_no_expiration)
                SendBlocker.CONNECTED_ACCOUNT_REQUIRE_ENCRYPTION ->
                    send_error = context.getString(R.string.connected_account_no_required_encryption)
                SendBlocker.CONNECTED_ACCOUNT_ENCRYPTION ->
                    confirm_encryption_off = true
            }
            return
        }
        if (scheduled_send && external_sender_tokens[from_alias] == null) {
            val scheduled_block_now_ms = System.currentTimeMillis()
            val scheduled_block = org.astermail.android.mail.scheduled_send_block(
                recipients = to_chips.toList() + cc_chips.toList() + bcc_chips.toList(),
                scheduled_at_ms = scheduled_at_iso
                    ?.let { runCatching { java.time.Instant.parse(it).toEpochMilli() }.getOrNull() }
                    ?: (scheduled_block_now_ms + DEFAULT_SCHEDULE_DELAY_MS),
                now_ms = scheduled_block_now_ms,
                require_encryption = settings_state.encryption_settings?.require_encryption
                    ?: settings_state.preferences?.require_encryption
                    ?: false,
                encryption_requested = pgp_override == true,
            )
            if (scheduled_block != null) {
                send_lock.set(false)
                send_error = context.getString(
                    when (scheduled_block) {
                        org.astermail.android.mail.ScheduledSendBlock.PASSED -> R.string.schedule_time_in_past
                        org.astermail.android.mail.ScheduledSendBlock.TOO_FAR_AHEAD -> R.string.scheduled_too_far_ahead
                        org.astermail.android.mail.ScheduledSendBlock.REQUIRES_ENCRYPTION -> R.string.send_requires_encryption
                        org.astermail.android.mail.ScheduledSendBlock.REQUESTED_ENCRYPTION -> R.string.send_scheduled_no_pgp
                    },
                )
                return
            }
        }
        val snap_pgp_recipients = if (external_sender_tokens[from_alias] == null) {
            pgp_recipients_for(to_chips.toList() + cc_chips.toList() + bcc_chips.toList())
        } else {
            emptyList()
        }
        if (snap_pgp_recipients.isNotEmpty() && scheduled_send) {
            send_lock.set(false)
            send_error = context.getString(R.string.send_scheduled_no_pgp)
            return
        }
        if (snap_pgp_recipients.isNotEmpty() && expires_at_iso != null) {
            send_lock.set(false)
            send_error = context.getString(R.string.send_expiry_no_pgp)
            return
        }
        if (is_sending) { send_lock.set(false); return }
        dismiss_keyboard()
        is_sending = true
        send_error = null

        val snap_to = to_chips.toList()
        val snap_cc = cc_chips.toList()
        val snap_bcc = bcc_chips.toList()
        val snap_subject = subject
        val snap_from = from_alias
        val snap_force_pgp = pgp_override
        val snap_public_key = public_key_state.snapshot()

        if (snap_to.size > max_recipients_per_field ||
            snap_cc.size > max_recipients_per_field ||
            snap_bcc.size > max_recipients_per_field
        ) {
            is_sending = false
            send_lock.set(false)
            send_error = context.getString(
                R.string.too_many_recipients_in_field,
                max_recipients_per_field,
            )
            return
        }

        if (snap_to.size + snap_cc.size + snap_bcc.size > max_recipients_per_send) {
            is_sending = false
            send_lock.set(false)
            send_error = context.getString(
                R.string.too_many_recipients_in_message,
                max_recipients_per_send,
            )
            return
        }

        val auto_save_contacts = org.astermail.android.contacts.should_auto_save_contacts(
            preferences = settings_state.preferences,
            preferences_authoritative = settings_state.preferences_authoritative,
            preferences_cached = settings_state.preferences_cached,
            preferences_locked = settings_state.preferences_locked,
        )
        if (auto_save_contacts) {
            contacts_vm.auto_save_recipients(
                recipients = snap_to + snap_cc + snap_bcc,
                own_addresses = buildSet {
                    if (user_email.isNotBlank()) add(user_email)
                    addAll(alias_hash_map.keys)
                },
                enabled = auto_save_contacts,
            )
        }

        launch_send launch@{
            runCatching { draft_save_job?.cancelAndJoin() }
            val prepared = try {
                prepare_send_data()
            } catch (e: AttachmentEncodeException) {
                is_sending = false
                send_lock.set(false)
                send_error = context.getString(R.string.compose_attachment_read_failed, e.filename)
                return@launch
            } catch (e: OutOfMemoryError) {
                is_sending = false
                send_lock.set(false)
                send_error = context.getString(
                    R.string.attachment_total_too_large,
                    format_file_size(AttachmentLimits.total_max_bytes()),
                )
                return@launch
            }
            val (body_html, attachment_payloads, suppress_branding) = prepared
            val send_key = snap_public_key.resolve(context, mail_vm, snap_from)

            val external_token = external_sender_tokens[snap_from]
            if (external_token != null) {
                if (scheduled_send) {
                    is_sending = false
                    send_lock.set(false)
                    send_error = context.getString(R.string.scheduled_send_connected_account)
                    return@launch
                }
                claim_draft_for_send()
                val external_payloads = org.astermail.android.mail.with_valid_content_ids(
                    org.astermail.android.mail.with_public_key_attachment(attachment_payloads, send_key.export),
                )
                val result = external_accounts_vm.send_via_account(
                    account_token = external_token,
                    to = snap_to,
                    cc = snap_cc,
                    bcc = snap_bcc,
                    subject = snap_subject,
                    body = org.astermail.android.mail.with_cid_image_references(
                        body_html,
                        external_payloads,
                    ),
                    attachments = external_payloads.map { payload ->
                        org.astermail.android.api.external_accounts.ExternalAccountSendAttachment(
                            data = payload.data,
                            filename = payload.filename,
                            content_type = payload.content_type,
                            size_bytes = payload.size_bytes,
                            content_id = payload.content_id,
                        )
                    },
                )
                is_sending = false
                send_lock.set(false)
                result.fold(
                    onSuccess = {
                        sent = true
                        mail_vm.discard_sent_draft(current_draft_id, draft_session_id)
                        current_draft_id = ""
                        on_sent()
                    },
                    onFailure = { t ->
                        reopen_draft_after_failed_send()
                        show_send_failure(t)
                    },
                )
                return@launch
            }

            val route_check = kotlinx.coroutines.withTimeoutOrNull(KEY_TRUST_LOOKUP_TIMEOUT_MS) {
                mail_vm.require_classified_recipients(snap_to + snap_cc + snap_bcc)
            }
            if (route_check == null) {
                is_sending = false
                send_lock.set(false)
                send_error = context.getString(R.string.send_key_check_failed)
                return@launch
            }
            route_check.exceptionOrNull()?.let { route_error ->
                is_sending = false
                send_lock.set(false)
                if (!prompt_route_unconfirmed(route_error)) show_send_failure(route_error)
                return@launch
            }

            if (!allow_key_change) {
                val changes = kotlinx.coroutines.withTimeoutOrNull(
                    KEY_TRUST_LOOKUP_TIMEOUT_MS,
                ) {
                    mail_vm.verified_external_key_fingerprint_changes(
                        snap_to + snap_cc + snap_bcc,
                        snap_force_pgp,
                        snap_pgp_recipients,
                        ack_scope = draft_session_id,
                    )
                }?.getOrNull()
                if (changes == null) {
                    is_sending = false
                    send_lock.set(false)
                    send_error = context.getString(R.string.send_key_check_failed)
                    return@launch
                }
                if (changes.isNotEmpty()) {
                    is_sending = false
                    send_lock.set(false)
                    key_trust_changes = changes
                    return@launch
                }
            }

            if (!allow_non_post_quantum && (!scheduled_send || all_recipients_internal(snap_to + snap_cc + snap_bcc))) {
                val coverage = kotlinx.coroutines.withTimeoutOrNull(
                    POST_QUANTUM_COVERAGE_TIMEOUT_MS,
                ) {
                    mail_vm.check_post_quantum_coverage(
                        recipients = snap_to + snap_cc + snap_bcc,
                        sender_email = snap_from,
                    )
                } ?: org.astermail.android.mail.ratchet.PostQuantumCoverage()
                val gate = org.astermail.android.mail.post_quantum_send_gate(coverage) { missing ->
                    kotlinx.coroutines.withTimeoutOrNull(POST_QUANTUM_COVERAGE_TIMEOUT_MS) {
                        mail_vm.find_unregistered_aster_addresses(missing, snap_from)
                    } ?: emptyList()
                }
                when (gate) {
                    is org.astermail.android.mail.PostQuantumSendGate.NotOnAster -> {
                        is_sending = false
                        send_lock.set(false)
                        unregistered_aster_chips = unregistered_aster_chips +
                            gate.recipients.map { it.trim().lowercase() }
                        send_error = context.getString(
                            R.string.recipient_not_on_aster,
                            gate.recipients.joinToString(", "),
                        )
                        return@launch
                    }
                    is org.astermail.android.mail.PostQuantumSendGate.Prompt -> {
                        is_sending = false
                        send_lock.set(false)
                        post_quantum_downgraded = gate.coverage.downgraded
                        post_quantum_shown = gate.coverage.consent()
                        post_quantum_unverified = gate.coverage.unverified
                        post_quantum_missing = gate.coverage.missing
                        return@launch
                    }
                    is org.astermail.android.mail.PostQuantumSendGate.Unavailable -> {
                        is_sending = false
                        send_lock.set(false)
                        send_error = context.getString(R.string.send_problem_failed_message)
                        return@launch
                    }
                    is org.astermail.android.mail.PostQuantumSendGate.Refused -> {
                        is_sending = false
                        send_lock.set(false)
                        send_error = context.getString(R.string.e2e_handshake_floor_refused)
                        return@launch
                    }
                    org.astermail.android.mail.PostQuantumSendGate.Proceed -> Unit
                }
            }

            if (scheduled_send) {
                if (org.astermail.android.mail.without_inline_images(attachment_payloads).isNotEmpty()) {
                    is_sending = false
                    send_lock.set(false)
                    send_error = context.getString(R.string.scheduled_send_no_attachments)
                    return@launch
                }
                if (blocks_scheduling(expires_at_iso, expiry_password)) {
                    is_sending = false
                    send_lock.set(false)
                    send_error = context.getString(R.string.expiring_not_with_schedule)
                    return@launch
                }
                val chosen_scheduled_at = scheduled_at_iso
                if (chosen_scheduled_at != null && is_scheduled_time_passed(chosen_scheduled_at)) {
                    is_sending = false
                    send_lock.set(false)
                    send_error = context.getString(R.string.schedule_time_in_past)
                    return@launch
                }
                val scheduled_at = chosen_scheduled_at ?: java.time.Instant.now().plus(java.time.Duration.ofMillis(DEFAULT_SCHEDULE_DELAY_MS)).toString()
                claim_draft_for_send()
                val result = org.astermail.android.mail.ratchet.RecoveryLaneDrops.holding(compose_owner, lane_viewer, snap_to + snap_cc + snap_bcc) {
                    mail_vm.schedule_email(
                        to = snap_to,
                        cc = snap_cc,
                        bcc = snap_bcc,
                        subject = snap_subject,
                        body_html = body_html,
                        sender_email = snap_from,
                        sender_display_name = resolve_sender_display_name(snap_from),
                        scheduled_at = scheduled_at,
                        sender_alias_hash = if (snap_from != user_email) alias_hash_map[snap_from]?.takeIf { it.isNotBlank() } else null,
                        allow_non_post_quantum = allow_non_post_quantum,
                        post_quantum_consent = post_quantum_consent,
                        send_owner = compose_owner,
                    )
                }
                is_sending = false
                send_lock.set(false)
                result.fold(
                    onSuccess = {
                        send_key.notify_scheduled(context)
                        sent = true
                        mail_vm.discard_sent_draft(current_draft_id, draft_session_id)
                        current_draft_id = ""
                        on_sent()
                    },
                    onFailure = { t ->
                        reopen_draft_after_failed_send()
                        if (prompt_route_unconfirmed(t) || prompt_key_review(t) || prompt_post_quantum_again(t)) return@fold
                        show_send_failure(t)
                    },
                )
                return@launch
            }

            if (undo_send_enabled) {
                val resolved_thread_token = if (!reply_to.isNullOrBlank() && (mode == "reply" || mode == "reply_all")) {
                    runCatching { mail_vm.get_or_create_thread_token(reply_to, thread_state.item?.thread_token) }.getOrNull()
                } else if (mode == "draft") {
                    draft_save_thread_token
                } else {
                    null
                }
                claim_draft_for_send()
                val result = org.astermail.android.mail.ratchet.RecoveryLaneDrops.holding(compose_owner, lane_viewer, snap_to + snap_cc + snap_bcc) {
                    mail_vm.schedule_send_with_undo(
                        to = snap_to,
                        cc = snap_cc,
                        bcc = snap_bcc,
                        subject = snap_subject,
                        body_html = body_html,
                        sender_email = snap_from,
                        sender_display_name = resolve_sender_display_name(snap_from),
                        thread_token = resolved_thread_token,
                        expires_at = expires_at_iso,
                        expiry_password = expiry_password,
                        attachments = attachment_payloads,
                        sender_alias_hash = if (snap_from != user_email) alias_hash_map[snap_from]?.takeIf { it.isNotBlank() } else null,
                        suppress_branding = suppress_branding,
                        undo_seconds = undo_send_seconds,
                        draft_id = current_draft_id.takeIf { it.isNotBlank() },
                        allow_non_post_quantum = allow_non_post_quantum,
                        reply_to_id = if (mode == "reply" || mode == "reply_all") reply_to?.takeIf { it.isNotBlank() } else null,
                        forward_source_id = if (effective_mode == "forward") reply_to?.takeIf { it.isNotBlank() } else null,
                        force_pgp = snap_force_pgp,
                        pgp_recipients = snap_pgp_recipients,
                        ack_scope = draft_session_id,
                        priority = org.astermail.android.mail.MailPriorityRules.outgoing(priority),
                        post_quantum_consent = post_quantum_consent,
                        send_owner = compose_owner,
                        attach_public_key = send_key.carried,
                    ).onSuccess { queued_id -> org.astermail.android.mail.ratchet.RecoveryLaneDrops.hand_off(lane_viewer, queued_id) }
                }
                is_sending = false
                send_lock.set(false)
                result.fold(
                    onSuccess = {
                        sent = true
                        mail_vm.end_draft_session(draft_session_id)
                        on_sent()
                    },
                    onFailure = { t ->
                        reopen_draft_after_failed_send()
                        if (prompt_route_unconfirmed(t) || prompt_key_review(t) || prompt_post_quantum_again(t)) return@fold
                        show_send_failure(t)
                    },
                )
            } else {
                execute_send(
                    body_html,
                    attachment_payloads,
                    snap_to,
                    snap_cc,
                    snap_bcc,
                    snap_subject,
                    snap_from,
                    suppress_branding,
                    allow_non_post_quantum,
                    post_quantum_consent,
                    snap_force_pgp,
                    snap_pgp_recipients,
                    send_key.export != null,
                )
            }
        }
    }

    fun do_send(
        skip_from_guard: Boolean = false,
        allow_non_post_quantum: Boolean = false,
        allow_key_change: Boolean = false,
        post_quantum_consent: Map<String, String> = emptyMap(),
    ) {
        if (forward_state == forward_files_state.listing) {
            send_awaits_list = true
            return
        }
        if (forward_state == forward_files_state.failed && !forward_failure_shown) {
            forward_failure_shown = true
            send_error = context.getString(R.string.compose_forward_files_failed)
            return
        }
        pending_images.then(scope) {
            send_awaits_files = forward_files_loading
            pending_forward_files.then(scope) {
                send_awaits_files = false
                send_prepared_message(
                    skip_from_guard = skip_from_guard,
                    allow_non_post_quantum = allow_non_post_quantum,
                    allow_key_change = allow_key_change,
                    post_quantum_consent = post_quantum_consent,
                )
            }
        }
    }

    LaunchedEffect(effective_mode) {
        send_awaits_list = false
        send_awaits_files = false
        pending_images.stop_waiting()
        pending_forward_files.stop_waiting()
        if (effective_mode != "forward" && forward_files_loading) {
            forward_run++
            forward_files_loading = false
            attachments = attachments.filterNot { it.uri.toString() in forwarded_uri_list }
            forwarded_uri_list = emptyList()
            forward_loaded_for = null
        }
    }
    LaunchedEffect(send_awaits_list, forward_state) {
        if (send_awaits_list && forward_state != forward_files_state.listing) {
            send_awaits_list = false
            do_send()
        }
    }

    LaunchedEffect(send_queued_at, sender_pending) {
        val queued = send_queued_at ?: return@LaunchedEffect
        while (true) {
            when (queued_send_step(queued, android.os.SystemClock.elapsedRealtime(), sender_pending)) {
                queued_send_action.fire -> {
                    send_queued_at = null
                    do_send()
                    return@LaunchedEffect
                }
                queued_send_action.drop -> {
                    send_queued_at = null
                    send_error = context.getString(R.string.compose_sender_unresolved)
                    return@LaunchedEffect
                }
                queued_send_action.idle -> return@LaunchedEffect
                queued_send_action.wait -> delay(250)
            }
        }
    }

    BackHandler { try_back() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.solid_bg)
            .systemBarsPadding()
            .imePadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .padding(horizontal = AsterSpacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AsterIconButton(
                icon = TablerIcons.ArrowLeft,
                auto_mirror = true,
                content_description = stringResource(R.string.back),
                onClick = try_back,
                tint = colors.text_primary,
                modifier = Modifier.testTag("back"),
            )
            Spacer(Modifier.width(AsterSpacing.sm))
            val mode_selectable = effective_mode in listOf("reply", "reply_all", "forward")
            Column(modifier = Modifier.weight(1f)) {
                Box {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(AsterRadius.field))
                            .then(
                                if (mode_selectable) {
                                    Modifier.clickable { mode_menu_open = true }
                                } else {
                                    Modifier
                                }
                            )
                            .padding(horizontal = if (mode_selectable) 6.dp else 0.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = when (effective_mode) {
                                "reply", "reply_all" -> stringResource(R.string.compose_reply)
                                "forward" -> stringResource(R.string.compose_forward)
                                "draft" -> when {
                                    draft_quote?.is_forward == true -> stringResource(R.string.compose_forward)
                                    draft_quote != null || draft_save_thread_token != null ->
                                        stringResource(R.string.compose_reply)
                                    else -> stringResource(R.string.new_message)
                                }
                                else -> stringResource(R.string.new_message)
                            },
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.text_primary,
                            fontWeight = FontWeight.SemiBold,
                        )
                        if (mode_selectable) {
                            Spacer(Modifier.width(2.dp))
                            Icon(
                                imageVector = TablerIcons.ChevronDown,
                                contentDescription = stringResource(R.string.more_options),
                                tint = colors.text_tertiary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                    aster_menu(
                        expanded = mode_menu_open,
                        on_dismiss = { mode_menu_open = false },
                    ) {
                        compose_mode_options.forEach { option ->
                            aster_menu_item(
                                label = stringResource(option.second.second),
                                icon = option.second.first,
                                selected = option.first == effective_mode,
                                on_click = {
                                    mode_menu_open = false
                                    if (option.first != effective_mode) {
                                        val keep_subject = keeps_subject_on_mode_switch(subject, prefill.subject)
                                        mode_override = option.first
                                        to_chips_set = false
                                        to_chips = emptyList()
                                        cc_chips = emptyList()
                                        cc_expanded = false
                                        if (!keep_subject) {
                                            subject_set = false
                                            subject = ""
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
                draft_status_indicator(
                    status = draft_status,
                    has_saved_draft = current_draft_id.isNotBlank(),
                    reduce_motion = compose_reduce_motion,
                    start_padding = mode_selectable,
                )
            }
            AsterIconButton(
                icon = TablerIcons.Paperclip,
                content_description = stringResource(R.string.attach),
                onClick = { show_attach_sheet = true },
                modifier = Modifier.testTag("attach"),
            )
            AsterIconButton(
                icon = TablerIcons.DotsVertical,
                content_description = stringResource(R.string.more_options),
                onClick = { show_overflow_sheet = true },
            )
            Spacer(Modifier.width(AsterSpacing.xs))
            androidx.compose.animation.Crossfade(
                targetState = is_sending || send_queued_at != null || send_awaits_list || send_awaits_files ||
                    pending_images.is_waiting,
                animationSpec = tween(AsterMotionSpec.color_ms, easing = AsterEasing.standard),
                label = "send_state",
            ) { sending ->
                if (sending) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(colors.accent_blue),
                        contentAlignment = Alignment.Center,
                    ) {
                        org.astermail.android.design.components.aster_spinner(
                            color = colors.on_accent,
                            modifier = Modifier.size(20.dp),
                            stroke_width = 2.dp,
                        )
                    }
                } else {
                    send_fab(active = can_send, enabled = !is_sending, on_click = { do_send() })
                }
            }
            Spacer(Modifier.width(AsterSpacing.sm))
        }

        AsterDivider()

        val last_send_error = remember { arrayOf<String?>(null) }
        if (send_error != null) last_send_error[0] = send_error
        AnimatedVisibility(
            visible = send_error != null,
            enter = aster_expand_in(compose_reduce_motion),
            exit = aster_collapse_out(compose_reduce_motion),
        ) {
            compose_send_error_bar(
                message = send_error ?: last_send_error[0].orEmpty(),
                show_upgrade = send_error_upgrade,
                on_upgrade = { org.astermail.android.billing.open_billing_in_app(context) },
                on_dismiss = { send_error = null },
            )
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .vertical_scroll_with_indicator(),
        ) {
            val scheduled_label = iso_to_epoch_ms(scheduled_at_iso)?.format_full_datetime()
            val last_scheduled_label = remember { arrayOf<String?>(null) }
            if (scheduled_label != null) last_scheduled_label[0] = scheduled_label
            AsterExpandVisibility(visible = scheduled_send && scheduled_label != null) {
                compose_status_banner(
                    icon = TablerIcons.Clock,
                    text = stringResource(R.string.scheduled_for, last_scheduled_label[0].orEmpty()),
                    change_label = stringResource(R.string.change),
                    on_change = { show_schedule_sheet = true },
                    on_cancel = {
                        scheduled_send = false
                        scheduled_at_iso = null
                    },
                    test_tag = "schedule_banner",
                )
            }
            val expires_label = iso_to_epoch_ms(expires_at_iso)?.format_full_datetime()
            val last_expires_label = remember { arrayOf<String?>(null) }
            if (expires_label != null) last_expires_label[0] = expires_label
            AsterExpandVisibility(visible = expiring && (expires_label != null || expiry_password != null || send_options_review)) {
                compose_status_banner(
                    icon = TablerIcons.Lock,
                    text = when {
                        send_options_review -> stringResource(R.string.draft_send_options_review)
                        expires_label == null && expiry_password != null -> stringResource(R.string.draft_password_protected)
                        else -> stringResource(R.string.expires_format, last_expires_label[0].orEmpty())
                    },
                    change_label = stringResource(R.string.change),
                    on_change = { show_expiring_sheet = true },
                    on_cancel = {
                        expiring = false
                        expires_at_iso = null
                        expiry_password = null
                        send_options_review = false
                        schedule_draft_save()
                    },
                    test_tag = "expiring_banner",
                )
            }
            if (priority != org.astermail.android.mail.MailPriority.NORMAL) {
                compose_status_banner(
                    icon = TablerIcons.Flag,
                    text = stringResource(priority_badge_label(priority)),
                    change_label = stringResource(R.string.change),
                    on_change = { show_priority_sheet = true },
                    on_cancel = { priority = org.astermail.android.mail.MailPriority.NORMAL },
                    test_tag = "priority_banner",
                )
            }
            compose_from_row(
                address = from_alias,
                on_open = { open_from_sheet() },
                on_long_press = { copy_from_address(from_alias) },
                avatar = {
                    org.astermail.android.ui.mail.SenderAvatar(
                        email = from_alias,
                        name = resolve_sender_display_name(from_alias).orEmpty(),
                        size = 24.dp,
                        profile_picture_url = resolve_sender_picture(from_alias),
                    )
                },
            )
            AsterDivider()
            AsterExpandVisibility(visible = show_sender_mismatch) {
                val received_address = received_on_alias.orEmpty()
                sender_mismatch_banner(
                    received = received_address,
                    from = from_alias,
                    can_switch = received_address.isNotBlank() &&
                        alias_options.any { it.equals(received_address, ignoreCase = true) } &&
                        !is_sending_disabled_sender(received_address, sending_disabled_keys),
                    on_switch = {
                        from_alias = alias_options.first { it.equals(received_address, ignoreCase = true) }
                        from_manually_selected = true
                        sender_picked = true
                        mismatch_acknowledged = true
                    },
                    on_dismiss = { mismatch_acknowledged = true },
                )
            }
            val lane_account = mail_vm.lane_account()
            val lane_drops by org.astermail.android.mail.ratchet.RecoveryLaneDrops.drops.collectAsStateWithLifecycle()
            val lane_dropped_recipients = org.astermail.android.mail.ratchet.RecoveryLaneDrops.dropped_among(
                lane_account,
                to_chips + cc_chips + bcc_chips,
                lane_drops,
            )
            val lane_lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
            var lane_has_sent by remember { mutableStateOf(false) }
            LaunchedEffect(is_sending, sent) {
                if (is_sending || sent) lane_has_sent = true
            }
            LaunchedEffect(lane_account, lane_dropped_recipients, is_sending, sent, lane_has_sent) {
                if (lane_dropped_recipients.isEmpty() || is_sending || sent || lane_has_sent) return@LaunchedEffect
                lane_lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
                    delay(org.astermail.android.mail.ratchet.RecoveryLaneDrops.SHOWN_AFTER_MS)
                    org.astermail.android.mail.ratchet.RecoveryLaneDrops.mark_shown(lane_account, lane_viewer, lane_dropped_recipients)
                }
            }
            lane_dropped_recipients.forEach { dropped ->
                recipient_lane_key_missing_banner(
                    email = dropped,
                    on_dismiss = { org.astermail.android.mail.ratchet.RecoveryLaneDrops.dismiss(lane_account, dropped) },
                )
            }

            val cc_open = cc_rows_visible(cc_expanded, cc_chips, bcc_chips, cc_input, bcc_input)
            val toggle_cc_rows: () -> Unit = {
                cc_expanded = cc_rows_after_toggle(cc_expanded, cc_chips, bcc_chips, cc_input, bcc_input)
            }
            compose_field_row(
                label = stringResource(R.string.to),
                on_label_click = toggle_cc_rows,
                label_click_description = stringResource(R.string.toggle_cc_bcc),
                label_test_tag = "to_label",
                trailing = {
                    compose_cc_caret(
                        expanded = cc_open,
                        on_toggle = toggle_cc_rows,
                    )
                },
            ) {
                chip_input(
                    chips = to_chips,
                    show_encryption_indicator = settings_state.preferences?.show_encryption_indicators != false &&
                        external_sender_tokens[from_alias] == null,
                    lock_status_for = ::chip_lock_status,
                    hide_lock_for = { it.trim().lowercase() in unregistered_aster_chips },
                    pgp_override = pgp_override,
                    on_toggle_pgp = {
                        pgp_override = RecipientEncryptionRules.toggle_override(pgp_override)
                        schedule_draft_save()
                    },
                    input = to_input,
                    focus_requester = to_focus_requester,
                    on_input_change = { value ->
                        val result = parse_chips(value, to_input)
                        to_chips = to_chips + result.new_chips
                        to_input = result.remaining
                        schedule_draft_save()
                    },
                    on_commit = {
                        val result = commit_chips(to_input)
                        if (result.new_chips.isNotEmpty()) {
                            to_chips = to_chips + result.new_chips
                            to_input = result.remaining
                            schedule_draft_save()
                        }
                    },
                    on_remove = { idx ->
                        to_chips = to_chips.filterIndexed { i, _ -> i != idx }
                        schedule_draft_save()
                    },
                    suggestions = suggestion_pool,
                    on_suggestion_pick = { email ->
                        to_chips = to_chips + email
                        to_input = ""
                        schedule_draft_save()
                    },
                )
            }

            AnimatedVisibility(
                visible = cc_open,
                enter = aster_expand_in(compose_reduce_motion),
                exit = aster_collapse_out(compose_reduce_motion),
            ) {
            Column {
            compose_field_row(label = stringResource(R.string.cc)) {
                    chip_input(
                        chips = cc_chips,
                        show_encryption_indicator = settings_state.preferences?.show_encryption_indicators != false &&
                            external_sender_tokens[from_alias] == null,
                        lock_status_for = ::chip_lock_status,
                        hide_lock_for = { it.trim().lowercase() in unregistered_aster_chips },
                        pgp_override = pgp_override,
                        on_toggle_pgp = {
                            pgp_override = RecipientEncryptionRules.toggle_override(pgp_override)
                            schedule_draft_save()
                        },
                        input = cc_input,
                        on_input_change = { value ->
                            val result = parse_chips(value, cc_input)
                            cc_chips = cc_chips + result.new_chips
                            cc_input = result.remaining
                            if (result.new_chips.isNotEmpty()) schedule_draft_save()
                        },
                        on_commit = {
                            val result = commit_chips(cc_input)
                            if (result.new_chips.isNotEmpty()) {
                                cc_chips = cc_chips + result.new_chips
                                cc_input = result.remaining
                                schedule_draft_save()
                            }
                        },
                        on_remove = { idx ->
                            cc_chips = cc_chips.filterIndexed { i, _ -> i != idx }
                            schedule_draft_save()
                        },
                        suggestions = suggestion_pool,
                        on_suggestion_pick = { email ->
                            cc_chips = cc_chips + email
                            cc_input = ""
                            schedule_draft_save()
                        },
                    )
                }
                compose_field_row(label = stringResource(R.string.bcc)) {
                    chip_input(
                        chips = bcc_chips,
                        show_encryption_indicator = settings_state.preferences?.show_encryption_indicators != false &&
                            external_sender_tokens[from_alias] == null,
                        lock_status_for = ::chip_lock_status,
                        hide_lock_for = { it.trim().lowercase() in unregistered_aster_chips },
                        pgp_override = pgp_override,
                        on_toggle_pgp = {
                            pgp_override = RecipientEncryptionRules.toggle_override(pgp_override)
                            schedule_draft_save()
                        },
                        input = bcc_input,
                        on_input_change = { value ->
                            val result = parse_chips(value, bcc_input)
                            bcc_chips = bcc_chips + result.new_chips
                            bcc_input = result.remaining
                            if (result.new_chips.isNotEmpty()) schedule_draft_save()
                        },
                        on_commit = {
                            val result = commit_chips(bcc_input)
                            if (result.new_chips.isNotEmpty()) {
                                bcc_chips = bcc_chips + result.new_chips
                                bcc_input = result.remaining
                                schedule_draft_save()
                            }
                        },
                        on_remove = { idx ->
                            bcc_chips = bcc_chips.filterIndexed { i, _ -> i != idx }
                            schedule_draft_save()
                        },
                        suggestions = suggestion_pool,
                        on_suggestion_pick = { email ->
                            bcc_chips = bcc_chips + email
                            bcc_input = ""
                            schedule_draft_save()
                        },
                    )
                }
            }
            }
            AsterDivider()

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = AsterSpacing.lg, vertical = AsterSpacing.md),
            ) {
                BasicTextField(
                    value = subject,
                    onValueChange = {
                        subject = it
                        schedule_draft_save()
                    },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.titleSmall.copy(
                        color = colors.text_primary,
                        fontWeight = FontWeight.SemiBold,
                    ),
                    cursorBrush = SolidColor(colors.accent_blue),
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                        imeAction = ImeAction.Next,
                    ),
                    keyboardActions = KeyboardActions(onNext = { body_editor_ref.value?.requestFocus() }),
                    modifier = Modifier.fillMaxWidth().no_autofill(),
                    decorationBox = { inner ->
                        if (subject.isEmpty()) {
                            Text(
                                text = stringResource(R.string.subject),
                                style = MaterialTheme.typography.titleSmall,
                                color = colors.text_muted,
                            )
                        }
                        inner()
                    },
                )
            }
            AsterDivider()

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = AsterSpacing.lg, vertical = AsterSpacing.md),
            ) {
                val text_color_argb = colors.text_primary.toArgb()
                val muted_color_argb = colors.text_muted.toArgb()
                val cursor_color_argb = colors.accent_blue.toArgb()
                androidx.compose.ui.viewinterop.AndroidView(
                    factory = { ctx ->
                        RichBodyEditText(ctx).apply {
                            importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO
                            background = null
                            setPadding(0, 0, 0, 0)
                            compoundDrawablePadding = 0
                            gravity = android.view.Gravity.TOP or android.view.Gravity.START
                            setTextColor(text_color_argb)
                            setHintTextColor(muted_color_argb)
                            hint = ctx.getString(R.string.compose_email_hint)
                            textSize = 16f
                            setLineSpacing(0f, 1f)
                            includeFontPadding = false
                            isSingleLine = false
                            setHorizontallyScrolling(false)
                            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                                android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                                android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                            imeOptions = EditorInfo.IME_ACTION_NONE or EditorInfo.IME_FLAG_NO_FULLSCREEN
                            minHeight = (200 * resources.displayMetrics.density).toInt()
                            apply_body_accent(this, cursor_color_argb)
                            on_image_received = { uri -> insert_images(listOf(uri)) }
                            on_paste_clipboard = {
                                val image_uris = clipboard_image_uris()
                                if (image_uris.isNotEmpty()) insert_images(image_uris, skip_other_types = true)
                                image_uris.isNotEmpty()
                            }
                            on_selection_changed = { _, _ -> update_format_state() }
                            on_format_requested = { show_format_bar.value = !show_format_bar.value }
                            addTextChangedListener(object : android.text.TextWatcher {
                                override fun afterTextChanged(s: android.text.Editable?) {
                                    if (suspend_text_watcher) return
                                    val new_text = s?.toString().orEmpty()
                                    if (inline_images.isNotEmpty() && s != null &&
                                        new_text.count { it == IMG_MARKER } < inline_images.size
                                    ) {
                                        val survivors = mutableListOf<Uri>()
                                        for (i in new_text.indices) {
                                            if (new_text[i] != IMG_MARKER) continue
                                            val spans = s.getSpans(i, i + 1, AsterImageSpan::class.java)
                                            spans.firstOrNull()?.image_uri?.let { survivors.add(it) }
                                        }
                                        inline_images = inline_images.filter { it.uri in survivors }
                                    }
                                    if (new_text != body) {
                                        body = new_text
                                        schedule_draft_save()
                                    }
                                }
                                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                            })
                            setText(body)
                            text?.let { apply_compose_defaults(it) }
                            setSelection(if (caret_starts_above_signature(body)) 0 else text?.length ?: 0)
                            body_editor_ref.value = this
                        }
                    },
                    update = { et ->
                        val target_min = (compose_body_min_height_dp(signature_html.isNotBlank(), has_quote) * et.resources.displayMetrics.density).toInt()
                        if (et.minHeight != target_min) et.minHeight = target_min
                        if (et.currentTextColor != text_color_argb) et.setTextColor(text_color_argb)
                        if (et.currentHintTextColor != muted_color_argb) et.setHintTextColor(muted_color_argb)
                        if (et.highlightColor != body_highlight_color(cursor_color_argb)) apply_body_accent(et, cursor_color_argb)
                        if (!body.contentEquals(et.text ?: "")) {
                            val sel = et.selectionStart.coerceIn(0, body.length)
                            et.suspend_text_watcher = true
                            et.text?.let { replace_changed_text(it, body) } ?: et.setText(body)
                            et.suspend_text_watcher = false
                            et.text?.let { apply_compose_defaults(it) }
                            et.setSelection(sel)
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = compose_body_min_height_dp(signature_html.isNotBlank(), has_quote).dp),
                )

            }

            if (signature_html.isNotBlank()) {
                signature_preview_card(html = signature_html)
            }

            if (draft_held_now() || (original_withheld && (effective_mode == "forward" || quotes_replies))) {
                Text(
                    text = stringResource(R.string.compose_include_original),
                    color = colors.accent_blue,
                    modifier = Modifier
                        .padding(horizontal = AsterSpacing.lg)
                        .clickable(role = Role.Button) {
                            original_confirmed_for = recipients_to_confirm(to_chips + cc_chips + bcc_chips)
                            schedule_draft_save()
                        }
                        .padding(vertical = AsterSpacing.md)
                        .testTag("compose_include_original"),
                )
            }

            if (has_quote) {
                val quote_target_label = if (mode == "forward" || draft_quote?.is_forward == true) {
                    quote_forwarded_label
                } else {
                    quote_original_label
                }
                val quote_toggle_label = if (quoted_expanded) {
                    quote_hide_template.format(quote_target_label)
                } else {
                    quote_show_template.format(quote_target_label)
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = AsterSpacing.lg),
                ) {
                    Box(
                        modifier = Modifier
                            .acrylic(colors, SquircleShape(16.dp), colors.bg_secondary)
                            .clickable(role = Role.Button) { quoted_expanded = !quoted_expanded }
                            .semantics { contentDescription = quote_toggle_label }
                            .padding(horizontal = 16.dp, vertical = 7.dp)
                            .testTag("compose_quote_toggle"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = TablerIcons.Dots,
                            contentDescription = null,
                            tint = colors.text_muted,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    AnimatedVisibility(
                        visible = quoted_expanded,
                        enter = aster_expand_in(compose_reduce_motion),
                        exit = aster_collapse_out(compose_reduce_motion),
                    ) {
                        val editable_forward_seed = editor_forward_seed
                        val editable_reply_seed = reply_seed_html
                        if (editable_forward_seed != null) {
                            forward_block_editor(
                                seed_html = editable_forward_seed,
                                on_html_change = { edited ->
                                    if (edited != forward_edited_html) {
                                        forward_edited_html = edited
                                        schedule_draft_save()
                                    }
                                },
                                modifier = Modifier
                                    .padding(top = AsterSpacing.sm, bottom = AsterSpacing.sm)
                                    .clip(quoted_preview_card_shape)
                                    .testTag("compose_forward_editor"),
                            )
                        } else if (editable_reply_seed != null) {
                            forward_block_editor(
                                seed_html = editable_reply_seed,
                                on_html_change = { edited ->
                                    if (edited != reply_edited_html) {
                                        reply_edited_html = edited
                                        schedule_draft_save()
                                    }
                                },
                                modifier = Modifier
                                    .padding(top = AsterSpacing.sm, bottom = AsterSpacing.sm)
                                    .clip(quoted_preview_card_shape)
                                    .testTag("compose_reply_quote_editor"),
                            )
                        } else Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = AsterSpacing.sm, bottom = AsterSpacing.sm)
                                .acrylic(colors, quoted_preview_card_shape, colors.bg_secondary)
                                .padding(AsterSpacing.md)
                                .testTag("compose_quote_body"),
                        ) {
                            quoted_html_preview(html = draft_quote?.preview_html.orEmpty())
                        }
                    }
                }
                if (!quoted_expanded) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(72.dp)
                            .clickable(
                                interactionSource = null,
                                indication = null,
                            ) {
                                body_editor_ref.value?.let { et ->
                                    et.requestFocus()
                                    et.setSelection(et.text?.length ?: 0)
                                }
                            },
                    )
                }
            }

            Spacer(Modifier.height(AsterSpacing.lg))

            val forward_files_pending = forward_files_loading ||
                (forward_source != null && forward_state == forward_files_state.listing)
            AnimatedVisibility(
                visible = attachments.isNotEmpty() || inline_images.isNotEmpty() ||
                    public_key_state.shown != null || forward_files_pending,
                enter = aster_expand_in(compose_reduce_motion),
                exit = aster_collapse_out(compose_reduce_motion),
            ) {
                Column {
                AsterDivider()
                compose_attachment_list(attachments) { idx, att ->
                    attachments = attachments.filterIndexed { i, _ -> i != idx }
                    org.astermail.android.share.release_share_imports(listOf(att.uri))
                }
                if (forward_files_pending) forward_files_loading_row()
                public_key_attachment_row(public_key_state, on_change = { schedule_draft_save() })
                compose_total_size_row(attachments, inline_images)
                }
            }
        }

        AnimatedVisibility(
            visible = show_format_bar.value,
            enter = aster_expand_in(compose_reduce_motion, expand_from = Alignment.Bottom),
            exit = aster_collapse_out(compose_reduce_motion, shrink_towards = Alignment.Bottom),
        ) {
            Column {
                AsterDivider()
                compose_format_row(
                    bold = format_bold.value,
                    italic = format_italic.value,
                    underline = format_underline.value,
                    strike = format_strike.value,
                    quote = format_quote.value,
                    on_bold = { apply_inline_span({ android.text.style.StyleSpan(android.graphics.Typeface.BOLD) }, format_bold.value) },
                    on_italic = { apply_inline_span({ android.text.style.StyleSpan(android.graphics.Typeface.ITALIC) }, format_italic.value) },
                    on_underline = { apply_inline_span({ android.text.style.UnderlineSpan() }, format_underline.value) },
                    on_strike = { apply_inline_span({ android.text.style.StrikethroughSpan() }, format_strike.value) },
                    on_bullet = { apply_bullet_list() },
                    on_number = { apply_number_list() },
                    on_quote = { apply_blockquote() },
                    on_link = { link_dialog_text = "" },
                    on_rule = { apply_horizontal_rule() },
                    on_close = { show_format_bar.value = false },
                )
            }
        }
    }

    if (show_attach_sheet) {
        AttachSheet(
            state = attach_sheet_state,
            on_close = { show_attach_sheet = false },
            on_pick_file = {
                close_attach_sheet()
                attachment_sources.file_picker.launch(arrayOf("*/*"))
            },
            on_pick_photo = {
                close_attach_sheet()
                attachment_sources.image_picker.launch()
            },
        )
    }
    @Composable
    fun compose_screen_option_sheets() {
        if (show_from_sheet) {
            FromAliasSheet(
                state = from_sheet_state,
                current = from_alias,
                primary = primary_sender_email,
                options = alias_options,
                custom_domain_set = settings_state.custom_domain_addresses.map { it.address }.toSet(),
                catch_all_set = alias_options.toSet() - base_alias_options.toSet(),
                external_set = external_sender_tokens.keys.toSet(),
                sending_disabled_keys = sending_disabled_keys,
                on_close = { show_from_sheet = false },
                can_type_address = typed_catch_all_domains(catch_all_unlocked, settings_state.domains).isNotEmpty(),
                typed_options_for = { typed_query ->
                    typed_catch_all_options(
                        query = typed_query,
                        unlocked = catch_all_unlocked,
                        domains = settings_state.domains,
                        existing = alias_options,
                        disabled = turned_off_senders,
                    )
                },
                on_select_typed = { selected ->
                    typed_sender = selected
                    from_alias = selected
                    from_manually_selected = true
                    sender_picked = true
                    close_from_sheet()
                },
                on_select = { selected ->
                    from_alias = selected
                    from_manually_selected = true
                    sender_picked = true
                    close_from_sheet()
                },
                on_set_primary = { selected ->
                    val next = if (selected == primary_sender_email) {
                        null
                    } else {
                        sender_id_for_email(
                            selected,
                            user_email,
                            settings_state.aliases,
                            settings_state.ghost_aliases,
                            settings_state.custom_domain_addresses,
                            external_sender_ids,
                        )
                    }
                    settings_vm.set_default_sender(next)
                },
                on_create_ghost_alias = {
                    close_from_sheet()
                    show_ghost_alias_sheet = true
                },
                resolve_display_name = resolve_sender_display_name,
                resolve_picture = resolve_sender_picture,
            )
        }
        if (show_overflow_sheet) {
            OverflowSheet(
                state = overflow_sheet_state,
                scheduled_send = scheduled_send,
                expiring = expiring,
                priority = priority,
                public_key_state = public_key_state,
                on_public_key_change = { schedule_draft_save() },
                on_close = { show_overflow_sheet = false },
                on_toggle_scheduled = {
                    if (scheduled_send) {
                        scheduled_send = false
                        scheduled_at_iso = null
                    } else if (expiring) {
                        app_toast.show(context.getString(R.string.expiring_not_with_schedule))
                    } else {
                        close_overflow_sheet()
                        show_schedule_sheet = true
                    }
                },
                on_toggle_expiring = {
                    if (expiring) {
                        expiring = false
                        expires_at_iso = null
                        expiry_password = null
                        send_options_review = false
                        schedule_draft_save()
                    } else if (scheduled_send) {
                        app_toast.show(context.getString(R.string.expiring_not_with_schedule))
                    } else if (plan_vm.is_feature_locked("has_email_expiration") && !plan_state.is_loading) {
                        close_overflow_sheet()
                        org.astermail.android.ui.upgrade.UpgradeStore.show_plan_limit(null, null)
                    } else {
                        close_overflow_sheet()
                        show_expiring_sheet = true
                    }
                },
                on_open_templates = {
                    close_overflow_sheet()
                    templates_vm.load()
                    show_template_sheet = true
                },
                on_open_signature = {
                    close_overflow_sheet()
                    show_signature_sheet = true
                },
                on_open_priority = {
                    close_overflow_sheet()
                    show_priority_sheet = true
                },
            )
        }
    }

    compose_screen_option_sheets()

    @Composable
    fun compose_screen_picker_sheets() {
        if (show_priority_sheet) {
            PrioritySheet(
                state = priority_sheet_state,
                selected = priority,
                on_close = { show_priority_sheet = false },
                on_pick = { picked ->
                    priority = picked
                    close_priority_sheet()
                },
            )
        }

        if (show_template_sheet) {
            TemplatePickerSheet(
                state = template_sheet_state,
                items = templates_state.items,
                is_loading = templates_state.is_loading && templates_state.items.isEmpty(),
                on_close = { show_template_sheet = false },
                on_pick = { tpl ->
                    close_template_sheet()
                    body = insert_template_body(
                        body = body,
                        template = tpl.content,
                        signature = applied_signature,
                        watermark = context.getString(R.string.compose_footer_secured_by_plain),
                    )
                    app_toast.show(context.getString(R.string.template_inserted))
                },
            )
        }

        if (show_signature_sheet) {
            SignaturePickerSheet(
                state = signature_sheet_state,
                signatures = signatures_for_sender(signatures_list, signature_key, from_is_ghost),
                current_id = manual_signature_id,
                on_close = { show_signature_sheet = false },
                on_pick = { picked_id ->
                    close_signature_sheet()
                    val picked = if (picked_id == null) null
                        else signatures_list.firstOrNull { it.id == picked_id }
                    val new_content = plain_signature_with_separator(
                        picked?.takeIf { !it.is_html }?.content.orEmpty(),
                        signature_separator_enabled,
                    )
                    val next_html = html_signature_with_separator(
                        picked?.takeIf { it.is_html }?.content.orEmpty(),
                        signature_separator_enabled,
                    )
                    active_signature_placement = picked?.placement
                    active_signature_id = picked?.id
                    val watermark_suffix = "\n\n" + context.getString(R.string.compose_footer_secured_by_plain)
                    val swap = swap_signature(
                        body = body,
                        watermark_suffix = watermark_suffix,
                        applied = applied_signature.takeIf {
                            find_signature_block(body.removeSuffix(watermark_suffix), it) != null
                        }.orEmpty(),
                        next_plain = new_content,
                        next_html = next_html,
                        removed = false,
                    )
                    body = swap.body
                    signature_html = swap.html
                    applied_signature = swap.applied
                    signature_removed = false
                    manual_signature_id = picked_id
                },
            )
        }

        if (show_ghost_alias_sheet) {
            GhostAliasSheet(
                state = ghost_alias_sheet_state,
                on_close = { show_ghost_alias_sheet = false },
                on_pick = { days ->
                    close_ghost_alias_sheet()
                    scope.launch {
                        when (val result = settings_vm.create_ghost_alias_now(expires_in_days = days)) {
                            is SettingsViewModel.GhostAliasResult.Success -> {
                                from_alias = result.address
                                from_manually_selected = true
                                sender_picked = true
                                settings_vm.load_aliases()
                                app_toast.show(context.getString(R.string.ghost_alias_created, result.address))
                            }
                            is SettingsViewModel.GhostAliasResult.Failure -> {
                                send_error = result.message
                            }
                        }
                    }
                },
            )
        }

        if (show_expiring_sheet) {
            val expiry_recipients = to_chips.toList() + cc_chips.toList() + bcc_chips.toList()
            ExpiringSheet(
                state = expiring_sheet_state,
                password_mode = expiry_password_mode_for(
                    recipients = expiry_recipients,
                    password_locked = plan_vm.is_feature_locked("has_password_protected_messages") && !plan_state.is_loading,
                ),
                on_password_locked = {
                    close_expiring_sheet()
                    org.astermail.android.ui.upgrade.UpgradeStore.show_plan_limit(null, null)
                },
                initial_expires_ms = iso_to_epoch_ms(expires_at_iso),
                initial_password = expiry_password.orEmpty(),
                on_close = close_expiring_sheet,
                on_pick = { expires_epoch_ms, label, password ->
                    close_expiring_sheet()
                    expires_at_iso = java.time.Instant.ofEpochMilli(expires_epoch_ms).toString()
                    expiry_password = password
                    expiring = true
                    send_options_review = false
                    schedule_draft_save()
                    app_toast.show(context.getString(R.string.message_expires_in, label))
                },
            )
        }

        if (show_schedule_sheet) {
            ScheduleSheet(
                state = schedule_sheet_state,
                on_close = {
                    show_schedule_sheet = false
                    scheduled_send = schedule_kept_after_cancel(scheduled_at_iso, scheduled_send)
                },
                on_select = { target ->
                    close_schedule_sheet()
                    scheduled_at_iso = target.toInstant().toString()
                    scheduled_send = true
                },
                on_pick_custom = {
                    close_schedule_sheet()
                    show_schedule_picker = true
                },
            )
        }

        if (show_schedule_picker) {
            val picker_context = LocalContext.current
            val picker_theme = picker_theme_res()
            LaunchedEffect(Unit) {
                val limit_to_sealed_window = external_sender_tokens[from_alias] == null
                val calendar = org.astermail.android.ui.mail.AsterTimePreferences.account_calendar()
                calendar.timeInMillis = schedule_picker_start_ms(scheduled_at_iso)
                val date_picker = android.app.DatePickerDialog(
                    picker_context,
                    picker_theme,
                    { _, year, month, day ->
                        val time_picker = android.app.TimePickerDialog(
                            picker_context,
                            picker_theme,
                            { _, hour, minute ->
                                val cal = org.astermail.android.ui.mail.AsterTimePreferences.account_calendar()
                                cal.set(year, month, day, hour, minute, 0)
                                cal.set(java.util.Calendar.MILLISECOND, 0)
                                if (cal.timeInMillis < System.currentTimeMillis() + minimum_schedule_lead_ms) {
                                    show_schedule_picker = false
                                    send_error = context.getString(R.string.schedule_time_in_past)
                                } else if (
                                    limit_to_sealed_window &&
                                    org.astermail.android.mail.exceeds_sealed_schedule_window(
                                        cal.timeInMillis,
                                        System.currentTimeMillis(),
                                    )
                                ) {
                                    show_schedule_picker = false
                                    scheduled_send = schedule_kept_after_cancel(scheduled_at_iso, scheduled_send)
                                    send_error = context.getString(R.string.scheduled_too_far_ahead)
                                } else {
                                    scheduled_at_iso = java.time.Instant.ofEpochMilli(cal.timeInMillis).toString()
                                    scheduled_send = true
                                    show_schedule_picker = false
                                }
                            },
                            calendar.get(java.util.Calendar.HOUR_OF_DAY),
                            calendar.get(java.util.Calendar.MINUTE),
                            org.astermail.android.ui.mail.AsterTimePreferences.use_24h,
                        )
                        time_picker.setOnCancelListener {
                            show_schedule_picker = false
                            scheduled_send = schedule_kept_after_cancel(scheduled_at_iso, scheduled_send)
                        }
                        time_picker.aster_show()
                    },
                    calendar.get(java.util.Calendar.YEAR),
                    calendar.get(java.util.Calendar.MONTH),
                    calendar.get(java.util.Calendar.DAY_OF_MONTH),
                )
                date_picker.datePicker.minDate = System.currentTimeMillis()
                if (limit_to_sealed_window) {
                    date_picker.datePicker.maxDate =
                        org.astermail.android.mail.latest_sealed_schedule_ms(System.currentTimeMillis())
                }
                date_picker.with_account_week_start()
                date_picker.setOnCancelListener {
                    show_schedule_picker = false
                    scheduled_send = schedule_kept_after_cancel(scheduled_at_iso, scheduled_send)
                }
                date_picker.aster_show()
            }
        }
    }

    compose_screen_picker_sheets()

    @Composable
    fun compose_screen_dialogs() {
        compare_contact?.let { contact ->
            org.astermail.android.ui.safety.SafetyNumberDialog(
                email = contact,
                name = "",
                on_dismiss = { compare_contact = null },
                on_settled = {
                    send_error = null
                    do_send(skip_from_guard = true)
                },
            )
        }
        key_review?.let { review ->
            val review_context = LocalContext.current
            org.astermail.android.design.components.AsterDialog(
                on_dismiss = { key_review = null },
                title = stringResource(org.astermail.android.ui.mail.key_review_title(review.is_first_file)),
                message = org.astermail.android.ui.mail.key_review_text(
                    review.recipient.orEmpty(),
                    review.fingerprint,
                    review.is_first_file,
                ),
                footer = {
                    org.astermail.android.design.components.AsterDialogOutlineButton(
                        label = stringResource(R.string.cancel),
                        onClick = { key_review = null },
                    )
                    org.astermail.android.design.components.AsterDialogPrimaryButton(
                        label = stringResource(R.string.key_review_confirm),
                        onClick = {
                            key_review = null
                            scope.launch {
                                if (mail_vm.approve_account_key(compose_owner, review.recipient.orEmpty(), review.fingerprint)) {
                                    send_error = null
                                    do_send(skip_from_guard = true)
                                } else {
                                    send_error = review_context.getString(R.string.send_key_check_failed)
                                }
                            }
                        },
                    )
                },
            )
        }
        if (route_unconfirmed.isNotEmpty()) {
            val pending_routes = route_unconfirmed
            val route_context = LocalContext.current
            org.astermail.android.design.components.AsterDialog(
                on_dismiss = { route_unconfirmed = emptyList() },
                title = stringResource(R.string.route_change_title),
                message = stringResource(R.string.route_change_message, pending_routes.joinToString(", ")),
                footer = {
                    androidx.compose.foundation.layout.FlowRow(
                        modifier = androidx.compose.ui.Modifier.fillMaxWidth(),
                        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(
                            4.dp,
                            Alignment.End,
                        ),
                    ) {
                        androidx.compose.material3.TextButton(
                            modifier = androidx.compose.ui.Modifier.testTag("route_change_cancel"),
                            onClick = { route_unconfirmed = emptyList() },
                        ) {
                            Text(
                                text = stringResource(R.string.cancel),
                                color = colors.text_secondary,
                                fontSize = 14.sp,
                            )
                        }
                        androidx.compose.material3.TextButton(
                            modifier = androidx.compose.ui.Modifier.testTag("route_change_confirm"),
                            onClick = {
                                route_unconfirmed = emptyList()
                                scope.launch {
                                    if (mail_vm.accept_external_routes(pending_routes)) {
                                        do_send(skip_from_guard = true)
                                    } else {
                                        send_error = route_context.getString(R.string.send_key_check_failed)
                                    }
                                }
                            },
                        ) {
                            Text(
                                text = stringResource(R.string.route_change_confirm),
                                color = colors.accent_blue,
                                fontSize = 14.sp,
                            )
                        }
                    }
                },
            )
        }

        link_dialog_text?.let { pending_url ->
            org.astermail.android.design.components.AsterDialog(
                on_dismiss = { link_dialog_text = null },
                title = stringResource(R.string.insert_link),
                body = {
                    org.astermail.android.design.components.AsterTextField(
                        value = pending_url,
                        onValueChange = { link_dialog_text = it },
                        label = stringResource(R.string.link_url_label),
                        placeholder = stringResource(R.string.link_url_placeholder),
                        keyboard_options = androidx.compose.foundation.text.KeyboardOptions(
                            keyboardType = androidx.compose.ui.text.input.KeyboardType.Uri,
                        ),
                    )
                },
                footer = {
                    org.astermail.android.design.components.AsterDialogOutlineButton(
                        label = stringResource(R.string.cancel),
                        onClick = { link_dialog_text = null },
                    )
                    org.astermail.android.design.components.AsterDialogPrimaryButton(
                        label = stringResource(R.string.insert),
                        enabled = pending_url.isNotBlank(),
                        onClick = {
                            apply_link(pending_url)
                            link_dialog_text = null
                        },
                    )
                },
            )
        }

        if (confirm_encryption_off) {
            org.astermail.android.design.components.AsterDialog(
                on_dismiss = { confirm_encryption_off = false },
                title = stringResource(R.string.turn_off_encryption),
                message = stringResource(R.string.connected_account_encryption_removed),
                footer = {
                    androidx.compose.foundation.layout.FlowRow(
                        modifier = androidx.compose.ui.Modifier.fillMaxWidth(),
                        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(4.dp, Alignment.End),
                    ) {
                        androidx.compose.material3.TextButton(onClick = { confirm_encryption_off = false }) {
                            Text(stringResource(R.string.cancel))
                        }
                        androidx.compose.material3.TextButton(
                            onClick = {
                                pgp_override = pgp_override_after_choice(pgp_override, turn_off_confirmed = true)
                                confirm_encryption_off = false
                                schedule_draft_save()
                            },
                        ) {
                            Text(stringResource(R.string.turn_off_encryption))
                        }
                    }
                },
            )
        }

        if (key_trust_changes.isNotEmpty()) {
            val pending_changes = key_trust_changes
            val changed_list = pending_changes.joinToString(", ") { it.email }
            val key_trust_context = LocalContext.current
            val detail_lines = pending_changes.joinToString("\n") { change ->
                key_trust_context.getString(
                    R.string.key_trust_change_detail,
                    change.email,
                    change.prior_fingerprint.ifEmpty { key_trust_context.getString(R.string.unknown) },
                    change.new_fingerprint,
                )
            }
            org.astermail.android.design.components.AsterDialog(
                on_dismiss = { key_trust_changes = emptyList() },
                title = stringResource(R.string.key_trust_change_title),
                message = stringResource(R.string.key_trust_change_message, changed_list) +
                    "\n\n" + detail_lines,
                footer = {
                    androidx.compose.foundation.layout.FlowRow(
                        modifier = androidx.compose.ui.Modifier.fillMaxWidth(),
                        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(
                            4.dp,
                            Alignment.End,
                        ),
                    ) {
                        androidx.compose.material3.TextButton(
                            modifier = androidx.compose.ui.Modifier.testTag("key_trust_cancel"),
                            onClick = { key_trust_changes = emptyList() },
                        ) {
                            Text(
                                text = stringResource(R.string.cancel),
                                color = colors.text_secondary,
                                fontSize = 14.sp,
                            )
                        }
                        androidx.compose.material3.TextButton(
                            modifier = androidx.compose.ui.Modifier.testTag("key_trust_confirm"),
                            onClick = {
                                key_trust_changes = emptyList()
                                scope.launch {
                                    val results = pending_changes.map { change ->
                                        mail_vm.acknowledge_external_key_fingerprint_change(change, draft_session_id)
                                    }
                                    if (results.all { it }) {
                                        do_send(skip_from_guard = true, allow_key_change = true)
                                    } else {
                                        send_error = key_trust_context.getString(R.string.send_key_check_failed)
                                    }
                                }
                            },
                        ) {
                            Text(
                                text = stringResource(R.string.key_trust_change_confirm),
                                color = colors.accent_blue,
                                fontSize = 14.sp,
                            )
                        }
                    }
                },
            )
        }

        if (post_quantum_missing.isNotEmpty()) {
            org.astermail.android.ui.common.post_quantum_consent_dialog(
                missing = post_quantum_missing,
                downgraded = post_quantum_downgraded,
                unverified = post_quantum_unverified,
                on_cancel = {
                    post_quantum_downgraded = emptyList()
                    post_quantum_unverified = emptyList()
                    post_quantum_missing = emptyList()
                    post_quantum_shown = emptyMap()
                },
                on_send_anyway = {
                    val granted = post_quantum_shown
                    post_quantum_downgraded = emptyList()
                    post_quantum_unverified = emptyList()
                    post_quantum_missing = emptyList()
                    post_quantum_shown = emptyMap()
                    do_send(
                        skip_from_guard = true,
                        allow_non_post_quantum = true,
                        allow_key_change = true,
                        post_quantum_consent = granted,
                    )
                },
            )
        }

        if (show_mismatch_confirm) {
            val received_address = received_on_alias.orEmpty()
            val received_option = alias_options.firstOrNull { it.equals(received_address, ignoreCase = true) }
                ?.takeIf { !is_sending_disabled_sender(it, sending_disabled_keys) }
            sender_mismatch_confirm_dialog(
                received = received_address,
                from = from_alias,
                can_use_received = received_option != null,
                on_use_received = {
                    show_mismatch_confirm = false
                    if (received_option != null) {
                        from_alias = received_option
                        from_manually_selected = true
                        sender_picked = true
                        mismatch_acknowledged = true
                    }
                },
                on_cancel = { show_mismatch_confirm = false },
                on_send_anyway = {
                    show_mismatch_confirm = false
                    mismatch_acknowledged = true
                    do_send()
                },
            )
        }

        if (show_discard_dialog) {
            org.astermail.android.design.components.AsterDialog(
                on_dismiss = { show_discard_dialog = false },
                title = stringResource(
                    if (opened_saved_draft) R.string.compose_discard_changes_title else R.string.compose_discard_draft_title,
                ),
                message = stringResource(
                    if (opened_saved_draft) R.string.compose_discard_changes_message else R.string.compose_discard_draft_message,
                ),
                footer = {
                    org.astermail.android.design.components.AsterDialogDestructiveButton(
                        label = stringResource(if (opened_saved_draft) R.string.discard_changes else R.string.discard),
                        onClick = {
                            show_discard_dialog = false
                            draft_save_job?.cancel()
                            if (discard_deletes_draft(opened_saved_draft)) {
                                sent = true
                                discarded = true
                                mail_vm.discard_sent_draft(current_draft_id, draft_session_id)
                                current_draft_id = ""
                                on_back()
                                app_toast.show_after_transition(context.getString(R.string.draft_discarded))
                            } else {
                                discarded = true
                                on_back()
                                app_toast.show_after_transition(context.getString(R.string.draft_changes_discarded))
                            }
                        },
                    )
                    org.astermail.android.design.components.AsterDialogPrimaryButton(
                        label = stringResource(R.string.save_draft),
                        onClick = {
                            show_discard_dialog = false
                            save_draft_and_leave()
                        },
                    )
                },
            )
        }
    }

    compose_screen_dialogs()
}

private const val max_attachments_per_send = 50

private fun oversized_attachment_message(
    context: android.content.Context,
    file_name: String,
    file_size: Long = 0L,
): String {
    val max_size = format_file_size(AttachmentLimits.max_bytes())
    return if (AttachmentLimits.can_upgrade()) {
        context.getString(
            R.string.attachment_too_large_upgradable,
            file_name,
            max_size,
            format_file_size(AttachmentLimits.upgrade_target_bytes(file_size)),
        )
    } else {
        context.getString(R.string.attachment_too_large, file_name, max_size)
    }
}

@Composable
private fun compose_attachment_list(
    attachments: List<AttachmentItem>,
    on_remove: (Int, AttachmentItem) -> Unit,
) {
    if (attachments.isEmpty()) return
    val colors = AsterMaterial.colors
    Text(
        text = stringResource(R.string.compose_attachments),
        style = MaterialTheme.typography.labelMedium,
        color = colors.text_tertiary,
        fontWeight = FontWeight.Medium,
        modifier = Modifier.padding(
            start = AsterSpacing.lg,
            end = AsterSpacing.lg,
            top = AsterSpacing.md,
        ),
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(AsterSpring.spatial())
            .padding(horizontal = AsterSpacing.lg, vertical = AsterSpacing.sm),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        attachments.forEachIndexed { idx, att ->
            androidx.compose.runtime.key(att.uri) {
            val att_desc = "${att.name}, ${format_file_size(att.size)}"
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .acrylic(colors, SquircleShape(18.dp), colors.bg_secondary)
                    .padding(horizontal = AsterSpacing.md, vertical = AsterSpacing.sm)
                    .semantics(mergeDescendants = true) { contentDescription = att_desc }
                    .testTag(if (idx == 0) "attachment_chip" else "attachment_chip_$idx"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = TablerIcons.Paperclip,
                    contentDescription = null,
                    tint = colors.text_muted,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = att.name,
                    color = colors.text_primary,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = format_file_size(att.size),
                    color = colors.text_muted,
                    fontSize = 12.sp,
                )
                Spacer(Modifier.width(4.dp))
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .clickable { on_remove(idx, att) }
                        .testTag("remove_attachment_$idx"),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = TablerIcons.X,
                        contentDescription = stringResource(R.string.remove),
                        tint = colors.text_muted,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
            }
        }
    }
}

@Composable
private fun compose_total_size_row(attachments: List<AttachmentItem>, inline_images: List<AttachmentItem>) {
    if (attachments.isEmpty() && inline_images.isEmpty()) return
    val colors = AsterMaterial.colors
    val total_bytes = attachments.sumOf { it.size } + inline_images.sumOf { it.size }
    val max_bytes = AttachmentLimits.total_max_bytes()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = AsterSpacing.lg,
                end = AsterSpacing.lg,
                top = if (attachments.isEmpty()) AsterSpacing.md else 0.dp,
                bottom = AsterSpacing.md,
            )
            .testTag("compose_total_size"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.compose_total_size),
            style = MaterialTheme.typography.labelMedium,
            color = colors.text_tertiary,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = stringResource(
                R.string.usage_of,
                format_file_size(total_bytes),
                format_file_size(max_bytes),
            ),
            color = if (total_bytes > max_bytes) colors.danger else colors.text_muted,
            fontSize = 12.sp,
        )
    }
}

internal fun format_file_size(bytes: Long): String {
    return when {
        bytes < 1024 -> "$bytes B"
        bytes < 1024 * 1024 -> "${bytes / 1024} KB"
        else -> String.format(java.util.Locale.getDefault(), "%.1f MB", bytes / (1024.0 * 1024.0))
    }
}

@Composable
private fun send_fab(active: Boolean, enabled: Boolean, on_click: () -> Unit) {
    val colors = AsterMaterial.colors
    val bg by aster_animate_color(if (active) colors.accent_blue else colors.bg_hover, label = "send_fab_bg")
    val tint by aster_animate_color(if (active) colors.on_accent else colors.text_muted, label = "send_fab_tint")
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(bg)
            .clickable(enabled = enabled, onClick = on_click),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = TablerIcons.Send,
            contentDescription = stringResource(R.string.send),
            tint = tint,
            modifier = Modifier
                .size(18.dp)
                .offset(x = (-1).dp, y = 1.dp)
                .mirror_in_rtl(),
        )
    }
}

internal data class chip_parse_result(val new_chips: List<String>, val remaining: String)

internal fun cc_rows_visible(
    expanded: Boolean,
    cc: List<String>,
    bcc: List<String>,
    cc_text: String,
    bcc_text: String,
): Boolean = expanded || cc.isNotEmpty() || bcc.isNotEmpty() || cc_text.isNotBlank() || bcc_text.isNotBlank()

internal fun cc_rows_after_toggle(
    expanded: Boolean,
    cc: List<String>,
    bcc: List<String>,
    cc_text: String,
    bcc_text: String,
): Boolean = !expanded || cc_rows_visible(false, cc, bcc, cc_text, bcc_text)

private val compose_mode_options = listOf(
    "reply" to Pair(TablerIcons.ArrowBackUp.auto_mirrored(), R.string.reply),
    "reply_all" to Pair(TablerIcons.ArrowsLeft, R.string.reply_all),
    "forward" to Pair(TablerIcons.MailForward, R.string.forward),
)

private val numbered_list_line_regex = Regex("\\d+\\. .*")

private val email_chip_regex = Regex("^[^\\s@<>,;]+@[^\\s@<>,;]+\\.[^\\s@<>,;]+$")

private val angle_address_regex = Regex("<([^>]+)>")

private val single_named_address_regex = Regex("[^<>@]*<[^<>]+>")

private fun extract_chip_address(value: String): String =
    (angle_address_regex.find(value)?.groupValues?.get(1) ?: value).trim()

private fun is_valid_email_chip(value: String): Boolean =
    email_chip_regex.matches(extract_chip_address(value))

private const val COMPOSE_FOCUS_DELAY_MS = 250L

internal enum class compose_focus_target { none, recipients, body }

internal fun compose_initial_focus(
    mode: String?,
    is_blank_new_message: Boolean,
    has_recipient: Boolean,
): compose_focus_target = when {
    is_blank_new_message -> compose_focus_target.recipients
    mode == "reply" || mode == "reply_all" -> compose_focus_target.body
    mode == "forward" && !has_recipient -> compose_focus_target.recipients
    else -> compose_focus_target.none
}

internal fun commit_chips(text: String): chip_parse_result {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return chip_parse_result(emptyList(), text)
    val listed = parse_chips("$trimmed,", trimmed)
    if (single_named_address_regex.matches(trimmed) && is_valid_email_chip(trimmed)) {
        return chip_parse_result(listOf(extract_chip_address(trimmed)), "")
    }
    if (listed.new_chips.isEmpty()) return chip_parse_result(emptyList(), text)
    return listed
}

internal fun parse_chips(value: String, previous: String): chip_parse_result {
    if (value.isEmpty()) return chip_parse_result(emptyList(), "")
    if (value.length <= previous.length) return chip_parse_result(emptyList(), value)
    val last = value.last()
    if (last != ',' && last != ';' && last != ' ' && last != '\n') {
        return chip_parse_result(emptyList(), value)
    }
    val trimmed = value.trim().trimEnd(',', ';', ' ', '\n')
    if (trimmed.isEmpty()) return chip_parse_result(emptyList(), "")
    val parts = trimmed.split(',', ';', '\n')
        .flatMap { segment ->
            if (angle_address_regex.containsMatchIn(segment)) listOf(segment)
            else segment.split(' ')
        }
        .map { it.trim() }
        .filter { it.isNotEmpty() }
    val (valid, invalid) = parts.partition { is_valid_email_chip(it) }
    if (valid.isEmpty()) return chip_parse_result(emptyList(), value)
    val remaining = invalid.joinToString(" ")
    return chip_parse_result(valid.map { extract_chip_address(it) }, remaining)
}

@Composable
private fun chip_input(
    chips: List<String>,
    input: String,
    on_input_change: (String) -> Unit,
    on_commit: () -> Unit,
    on_remove: (Int) -> Unit,
    suggestions: List<Contact> = emptyList(),
    on_suggestion_pick: ((String) -> Unit)? = null,
    focus_requester: androidx.compose.ui.focus.FocusRequester? = null,
    show_encryption_indicator: Boolean = true,
    lock_status_for: (String) -> RecipientLockStatus = { RecipientLockStatus.TRANSIT },
    hide_lock_for: (String) -> Boolean = { false },
    pgp_override: Boolean? = null,
    on_toggle_pgp: () -> Unit = {},
) {
    val colors = AsterMaterial.colors
    val query = org.astermail.android.ui.search.fold_text(input.trim())
    var suggestions_dismissed by remember { mutableStateOf(false) }
    LaunchedEffect(chips.size) { suggestions_dismissed = false }
    val filtered_suggestions = remember(query, suggestions, chips) {
        if (query.isEmpty() || suggestions.isEmpty()) {
            emptyList()
        } else {
            val chosen = chips.map { it.lowercase() }
            suggestions
                .filter { contact ->
                    val email = contact.email.lowercase()
                    val folded_email = org.astermail.android.ui.search.fold_text(contact.email)
                    val folded_name = org.astermail.android.ui.search.fold_text(contact.name)
                    (folded_email.contains(query) || folded_name.contains(query)) &&
                        folded_email != query && email !in chosen
                }
                .take(3)
        }
    }
    val internal_focus_requester = remember { androidx.compose.ui.focus.FocusRequester() }
    val active_focus_requester = focus_requester ?: internal_focus_requester
    var field_focused by remember { mutableStateOf(false) }
    val field_interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val known_chips = remember { chips.toMutableSet() }
    val chip_reduce_motion = aster_reduce_motion()
    Box(modifier = Modifier.fillMaxWidth()) {
        androidx.compose.foundation.layout.FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .animateContentSize()
                .clickable(
                    indication = null,
                    interactionSource = field_interaction,
                ) { active_focus_requester.requestFocus() }
                .heightIn(min = 36.dp),
            horizontalArrangement = Arrangement.spacedBy(AsterSpacing.xs),
            verticalArrangement = Arrangement.spacedBy(AsterSpacing.xs),
        ) {
            chips.forEachIndexed { idx, chip ->
                androidx.compose.runtime.key(chip) {
                    val chip_appear = remember { MutableTransitionState(chip in known_chips) }
                    chip_appear.targetState = true
                    androidx.compose.runtime.SideEffect { known_chips.add(chip) }
                    AnimatedVisibility(
                        visibleState = chip_appear,
                        enter = if (chip_reduce_motion) {
                            org.astermail.android.design.aster_fade_in(true)
                        } else {
                            fadeIn(tween(AsterMotionSpec.color_ms, easing = AsterEasing.emphasized_decelerate)) +
                                scaleIn(
                                    animationSpec = tween(AsterMotionSpec.color_ms, easing = AsterEasing.emphasized_decelerate),
                                    initialScale = AsterMotionSpec.pop_from,
                                )
                        },
                        exit = ExitTransition.None,
                    ) {
                        recipient_chip(
                            text = chip,
                            show_encryption_indicator = show_encryption_indicator && !hide_lock_for(chip),
                            lock_status = lock_status_for(chip),
                            pgp_override = pgp_override,
                            on_toggle_pgp = on_toggle_pgp,
                        ) { on_remove(idx) }
                    }
                }
            }
            BasicTextField(
                value = input,
                onValueChange = on_input_change,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.text_primary),
                cursorBrush = SolidColor(colors.accent_blue),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Email,
                    imeAction = ImeAction.Next,
                ),
                keyboardActions = KeyboardActions(
                    onNext = { if (input.isBlank()) defaultKeyboardAction(ImeAction.Next) else on_commit() },
                    onDone = { on_commit() },
                    onSend = { on_commit() },
                ),
                modifier = Modifier
                    .no_autofill()
                    .widthIn(min = 140.dp)
                    .heightIn(min = 32.dp)
                    .focusRequester(active_focus_requester)
                    .onFocusChanged { focus ->
                        field_focused = focus.isFocused
                        if (!focus.isFocused) on_commit()
                    },
                decorationBox = { inner ->
                    Box(
                        modifier = Modifier.heightIn(min = 32.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (input.isEmpty()) {
                            Text(
                                text = stringResource(
                                    if (chips.isEmpty()) R.string.add_recipient else R.string.add_another_recipient,
                                ),
                                style = MaterialTheme.typography.bodyLarge,
                                color = colors.text_muted,
                                maxLines = 1,
                            )
                        }
                        inner()
                    }
                },
            )
        }
        val suggestions_visible = filtered_suggestions.isNotEmpty() &&
            !suggestions_dismissed &&
            field_focused &&
            on_suggestion_pick != null
        val suggestions_state = remember { MutableTransitionState(false) }
        suggestions_state.targetState = suggestions_visible
        val last_suggestions = remember { arrayOf(filtered_suggestions) }
        if (filtered_suggestions.isNotEmpty()) last_suggestions[0] = filtered_suggestions
        val rendered_suggestions = last_suggestions[0]
        if (suggestions_state.currentState || suggestions_state.targetState) {
            val suggestions_reduce_motion = aster_reduce_motion()
            val suggestions_density = LocalDensity.current
            var suggestions_open_upward by remember { mutableStateOf(false) }
            val suggestions_gap_px = with(suggestions_density) { AsterSpacing.xs.roundToPx() }
            val suggestions_position = remember(suggestions_gap_px) {
                anchored_below_position_provider(suggestions_gap_px) { flipped ->
                    suggestions_open_upward = flipped
                }
            }
            val suggestions_slide_px = with(suggestions_density) { AsterSlide.menu_dp.dp.roundToPx() }
            val suggestions_slide_offset =
                if (suggestions_open_upward) suggestions_slide_px else -suggestions_slide_px
            val suggestions_origin = TransformOrigin(
                pivotFractionX = 0f,
                pivotFractionY = if (suggestions_open_upward) 1f else 0f,
            )
            Popup(
                popupPositionProvider = suggestions_position,
                properties = PopupProperties(focusable = false),
            ) {
                AnimatedVisibility(
                    visibleState = suggestions_state,
                    enter = if (suggestions_reduce_motion) {
                        org.astermail.android.design.aster_fade_in(true)
                    } else {
                        fadeIn(
                            animationSpec = tween(
                                durationMillis = AsterDuration.menu_fade_enter,
                                easing = AsterEasing.menu_enter,
                            ),
                        ) + scaleIn(
                            animationSpec = tween(
                                durationMillis = AsterDuration.menu_enter,
                                easing = AsterEasing.menu_enter,
                            ),
                            initialScale = AsterScale.menu_enter_from,
                            transformOrigin = suggestions_origin,
                        ) + slideInVertically(
                            animationSpec = tween(
                                durationMillis = AsterDuration.menu_enter,
                                easing = AsterEasing.menu_enter,
                            ),
                            initialOffsetY = { suggestions_slide_offset },
                        )
                    },
                    exit = if (suggestions_reduce_motion) {
                        org.astermail.android.design.aster_fade_out(true)
                    } else {
                        fadeOut(
                            animationSpec = tween(
                                durationMillis = AsterDuration.menu_fade_exit,
                                easing = AsterEasing.menu_exit,
                            ),
                        ) + scaleOut(
                            animationSpec = tween(
                                durationMillis = AsterDuration.menu_exit,
                                easing = AsterEasing.menu_exit,
                            ),
                            targetScale = AsterScale.menu_exit_to,
                            transformOrigin = suggestions_origin,
                        ) + slideOutVertically(
                            animationSpec = tween(
                                durationMillis = AsterDuration.menu_exit,
                                easing = AsterEasing.menu_exit,
                            ),
                            targetOffsetY = { suggestions_slide_offset },
                        )
                    },
                ) {
                    val suggestions_shape = SquircleShape(18.dp)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .shadow(3.dp, suggestions_shape, clip = false)
                            .acrylic(colors, suggestions_shape, aster_menu_surface_color())
                            .padding(vertical = 4.dp),
                    ) {
                        rendered_suggestions.forEach { contact ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        suggestions_dismissed = true
                                        on_suggestion_pick?.invoke(contact.email)
                                    }
                                    .padding(horizontal = AsterSpacing.md, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                org.astermail.android.ui.mail.SenderAvatar(
                                    email = contact.email,
                                    name = contact.name,
                                    size = 24.dp,
                                )
                                Spacer(Modifier.width(AsterSpacing.sm))
                                Column(modifier = Modifier.weight(1f)) {
                                    if (contact.name.isNotBlank() && contact.name != contact.email) {
                                        Text(
                                            text = contact.name,
                                            color = colors.text_primary,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    Text(
                                        text = contact.email,
                                        color = colors.text_secondary,
                                        fontSize = 13.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private class anchored_below_position_provider(
    private val gap_px: Int,
    private val on_flip: (Boolean) -> Unit,
) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val x = anchorBounds.left
            .coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0))
        val below = anchorBounds.bottom + gap_px
        val above = anchorBounds.top - popupContentSize.height - gap_px
        val space_below = windowSize.height - below
        val flip = space_below < popupContentSize.height && above >= 0
        on_flip(flip)
        val y = if (flip) {
            above
        } else {
            below.coerceAtMost((windowSize.height - popupContentSize.height).coerceAtLeast(0))
        }
        return IntOffset(x, y)
    }
}

private fun derive_contact_name(email: String): String {
    val local_part = email.substringBefore('@')
    val derived = local_part.split(".", "_", "-")
        .filter { it.isNotBlank() }
        .joinToString(" ") { part -> part.replaceFirstChar { ch -> ch.uppercase() } }
    return derived.ifBlank { local_part }
}

private fun is_internal_email(email: String): Boolean =
    org.astermail.android.mail.is_internal_recipient(email)

private fun lock_title_res(status: RecipientLockStatus): Int = when (status) {
    RecipientLockStatus.ENCRYPTED -> R.string.end_to_end_encrypted
    RecipientLockStatus.UNKNOWN -> R.string.encryption_status_unknown
    RecipientLockStatus.KEY_INVALID -> R.string.recipient_key_outdated
    RecipientLockStatus.AVAILABLE -> R.string.encryption_available
    RecipientLockStatus.CHECKING, RecipientLockStatus.TRANSIT -> R.string.protected_in_transit
}

private fun lock_description_res(status: RecipientLockStatus, internal: Boolean): Int = when (status) {
    RecipientLockStatus.ENCRYPTED ->
        if (internal) R.string.e2e_recipient_description else R.string.recipient_published_key_description
    RecipientLockStatus.UNKNOWN -> R.string.encryption_status_unknown_description
    RecipientLockStatus.KEY_INVALID -> R.string.recipient_key_outdated_description
    RecipientLockStatus.AVAILABLE -> R.string.encryption_available_description
    RecipientLockStatus.CHECKING, RecipientLockStatus.TRANSIT -> R.string.transit_recipient_description
}

@Composable
private fun recipient_chip(
    text: String,
    show_encryption_indicator: Boolean = true,
    lock_status: RecipientLockStatus = RecipientLockStatus.TRANSIT,
    pgp_override: Boolean? = null,
    on_toggle_pgp: () -> Unit = {},
    on_remove: () -> Unit,
) {
    val colors = AsterMaterial.colors
    val context = LocalContext.current
    val contacts_vm: ContactsViewModel = hiltViewModel()
    val contacts_state by contacts_vm.state.collectAsStateWithLifecycle()
    val copy_action = org.astermail.android.ui.common.remember_copy_action()
    val normalized = remember(text) { text.trim() }
    val saved_contact = remember(normalized, contacts_state.contacts) {
        contacts_state.contacts.firstOrNull { it.email.equals(normalized, ignoreCase = true) }
    }
    val is_internal = remember(normalized) { is_internal_email(normalized) }
    val toggleable = lock_status == RecipientLockStatus.AVAILABLE
    val effective = RecipientEncryptionRules.effective_status(lock_status, pgp_override, toggleable)
    val pgp_active = pgp_override == true
    val accent = when (effective) {
        RecipientLockStatus.ENCRYPTED -> colors.accent_blue
        RecipientLockStatus.KEY_INVALID, RecipientLockStatus.UNKNOWN -> colors.warning
        else -> colors.text_muted
    }
    val lock_alpha = when {
        lock_status == RecipientLockStatus.CHECKING -> 0.4f
        toggleable && !pgp_active -> 0.7f
        else -> 1f
    }
    val lock_label = when {
        toggleable && pgp_active -> stringResource(R.string.tap_to_turn_off_encryption)
        toggleable -> stringResource(R.string.tap_to_encrypt)
        else -> stringResource(lock_title_res(effective))
    }
    var show_tooltip by remember { mutableStateOf(false) }
    var menu_open by remember { mutableStateOf(false) }
    Box {
        Row(
            modifier = Modifier
                .clip(SquircleShape(AsterRadius.pill))
                .acrylic(colors, SquircleShape(AsterRadius.pill), field_surface_color(colors))
                .clickable { menu_open = true }
                .padding(start = 6.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (show_encryption_indicator) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .clickable(enabled = lock_status != RecipientLockStatus.CHECKING) {
                            if (toggleable) on_toggle_pgp() else show_tooltip = !show_tooltip
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = TablerIcons.Lock,
                        contentDescription = lock_label,
                        tint = accent.copy(alpha = accent.alpha * lock_alpha),
                        modifier = Modifier.size(14.dp),
                    )
                }
                Spacer(Modifier.width(2.dp))
            }
            org.astermail.android.ui.mail.SenderAvatar(
                email = text,
                size = 20.dp,
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = text,
                style = MaterialTheme.typography.labelLarge,
                color = colors.text_primary,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 220.dp),
            )
            Spacer(Modifier.width(2.dp))
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .clickable(onClick = on_remove),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = TablerIcons.X,
                    contentDescription = stringResource(R.string.remove_named, text),
                    tint = colors.text_tertiary,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
        val copied_label = stringResource(R.string.copied_value, normalized)
        aster_menu(
            expanded = menu_open,
            on_dismiss = { menu_open = false },
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = AsterSpacing.md + 8.dp, vertical = AsterSpacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                org.astermail.android.ui.mail.SenderAvatar(email = normalized, size = 24.dp)
                Spacer(Modifier.width(AsterSpacing.sm))
                Text(
                    text = normalized,
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.text_secondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            aster_menu_item(
                label = stringResource(R.string.copy),
                icon = TablerIcons.Copy,
                on_click = {
                    menu_open = false
                    copy_action("email_address", normalized, copied_label)
                },
            )
            if (saved_contact == null) {
                aster_menu_item(
                    label = stringResource(R.string.add_to_contacts),
                    icon = TablerIcons.UserPlus,
                    on_click = {
                        menu_open = false
                        contacts_vm.save_contact(
                            Contact(
                                id = "",
                                name = derive_contact_name(normalized),
                                email = normalized,
                            ),
                        ) { saved ->
                            app_toast.show(
                                if (saved) {
                                    context.getString(R.string.contact_added_named, normalized)
                                } else {
                                    context.getString(R.string.contact_add_failed, normalized)
                                },
                            )
                        }
                    },
                )
            }
            aster_menu_item(
                label = stringResource(R.string.remove),
                icon = TablerIcons.Trash,
                destructive = true,
                on_click = {
                    menu_open = false
                    on_remove()
                },
            )
        }
    }

    if (show_tooltip) {
        org.astermail.android.design.components.AsterDialog(
            on_dismiss = { show_tooltip = false },
            title = stringResource(lock_title_res(effective)),
            message = stringResource(lock_description_res(effective, is_internal)),
            footer = {
                org.astermail.android.design.components.AsterDialogPrimaryButton(
                    label = stringResource(R.string.done),
                    onClick = { show_tooltip = false },
                )
            },
        )
    }
}

@Composable
private fun compose_format_row(
    bold: Boolean,
    italic: Boolean,
    underline: Boolean,
    strike: Boolean,
    quote: Boolean,
    on_bold: () -> Unit,
    on_italic: () -> Unit,
    on_underline: () -> Unit,
    on_strike: () -> Unit,
    on_bullet: () -> Unit,
    on_number: () -> Unit,
    on_quote: () -> Unit,
    on_link: () -> Unit,
    on_rule: () -> Unit,
    on_close: () -> Unit,
) {
    val colors = AsterMaterial.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .acrylic(colors, RectangleShape, colors.bg_secondary)
            .padding(horizontal = AsterSpacing.xs, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            format_icon_btn(TablerIcons.Bold, stringResource(R.string.bold), bold, on_bold)
            format_icon_btn(TablerIcons.Italic, stringResource(R.string.italic), italic, on_italic)
            format_icon_btn(TablerIcons.Underline, stringResource(R.string.underline), underline, on_underline)
            format_icon_btn(TablerIcons.Strikethrough, stringResource(R.string.strikethrough), strike, on_strike)
            format_divider()
            format_icon_btn(TablerIcons.List, stringResource(R.string.bullet_list), false, on_bullet)
            format_icon_btn(numbered_list_icon, stringResource(R.string.numbered_list), false, on_number)
            format_icon_btn(TablerIcons.Blockquote, stringResource(R.string.blockquote), quote, on_quote)
            format_divider()
            format_icon_btn(TablerIcons.Link, stringResource(R.string.insert_link), false, on_link)
            format_icon_btn(TablerIcons.Separator, stringResource(R.string.horizontal_rule), false, on_rule)
        }
        format_divider()
        format_icon_btn(TablerIcons.X, stringResource(R.string.close), false, on_close)
    }
}

@Composable
private fun format_divider() {
    Box(
        modifier = Modifier
            .padding(horizontal = 5.dp)
            .width(1.dp)
            .height(20.dp)
            .background(AsterMaterial.colors.border_secondary),
    )
}

@Composable
private fun format_icon_btn(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    active: Boolean,
    on_click: () -> Unit,
) {
    val colors = AsterMaterial.colors
    androidx.compose.foundation.layout.Box(
        modifier = Modifier
            .size(32.dp)
            .clip(AsterShapes.control)
            .background(if (active) tonal_surface_color(colors, colors.accent_blue) else androidx.compose.ui.graphics.Color.Transparent)
            .clickable(onClick = on_click),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            tint = if (active) colors.accent_blue else colors.text_secondary,
            modifier = Modifier.size(18.dp),
        )
    }
}

internal fun marked_draft_signature(stored: String): String? {
    val raw = split_draft_quote(stored)?.body_html ?: stored
    if (!raw.contains("aster_signature") && !raw.contains("data-aster-signature")) return null
    val inner = org.jsoup.Jsoup.parseBodyFragment(raw)
        .select("div.aster_signature, div[data-aster-signature=1]")
        .lastOrNull()?.html() ?: return null
    return editable_draft_text(inner).takeIf { it.isNotBlank() }
}

internal fun editable_draft_text(stored: String): String {
    val raw = split_draft_quote(stored)?.body_html ?: stored
    if (!raw.contains("<") || !raw.contains(">")) return raw
    return editable_draft_body(raw, 0).toString().trimEnd()
}

private const val DRAFT_HTML_FLAGS = android.text.Html.FROM_HTML_SEPARATOR_LINE_BREAK_LIST_ITEM or
    android.text.Html.FROM_HTML_SEPARATOR_LINE_BREAK_LIST or
    android.text.Html.FROM_HTML_SEPARATOR_LINE_BREAK_BLOCKQUOTE

private const val DRAFT_BULLET_GAP = 24

internal fun draft_files(attachments: List<AttachmentItem>, inline_images: List<AttachmentItem>): List<AttachmentItem> =
    attachments + inline_images

internal fun editable_draft_body(stored: String, rule_color: Int): android.text.Spanned {
    val raw = split_draft_quote(stored)?.body_html ?: stored
    if (!raw.contains("<") || !raw.contains(">")) return android.text.SpannableStringBuilder(raw)
    val rule_handler = android.text.Html.TagHandler { opening, tag, output, _ ->
        if (opening && tag.equals("hr", ignoreCase = true)) {
            if (output.isNotEmpty() && output.last() != '\n') output.append("\n")
            val start = output.length
            output.append(" \n")
            output.setSpan(
                android.text.Annotation("aster", "hr"),
                start,
                start + 1,
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
        }
    }
    val styled = android.text.SpannableStringBuilder(
        android.text.Html.fromHtml(STYLE_SCRIPT_TAG_RE.replace(raw, ""), DRAFT_HTML_FLAGS, null, rule_handler),
    )
    styled.getSpans(0, styled.length, android.text.style.ImageSpan::class.java).forEach { image ->
        val start = styled.getSpanStart(image)
        val end = styled.getSpanEnd(image)
        styled.removeSpan(image)
        styled.delete(start, end)
    }
    styled.getSpans(0, styled.length, android.text.style.BulletSpan::class.java).forEach { bullet ->
        val start = styled.getSpanStart(bullet)
        val end = styled.getSpanEnd(bullet)
        styled.removeSpan(bullet)
        styled.setSpan(
            android.text.style.BulletSpan(DRAFT_BULLET_GAP),
            start,
            end,
            android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
        )
    }
    styled.getSpans(0, styled.length, android.text.style.ParagraphStyle::class.java).forEach { paragraph ->
        styled.setSpan(
            paragraph,
            styled.getSpanStart(paragraph),
            styled.getSpanEnd(paragraph),
            android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
        )
    }
    val rules = styled.getSpans(0, styled.length, android.text.Annotation::class.java)
        .filter { it.key == "aster" && it.value == "hr" }
    rules.forEach { rule ->
        styled.setSpan(
            horizontal_rule_span(rule_color),
            styled.getSpanStart(rule),
            styled.getSpanEnd(rule),
            android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
        )
    }
    val last_rule_end = rules.maxOfOrNull { (styled.getSpanEnd(it) + 1).coerceAtMost(styled.length) } ?: 0
    val kept = maxOf(styled.toString().trimEnd().length, last_rule_end)
    styled.delete(kept, styled.length)
    return styled
}

internal data class text_change(val start: Int, val old_end: Int, val new_end: Int)

internal fun changed_text_range(old: CharSequence, new: CharSequence): text_change {
    val shared = minOf(old.length, new.length)
    var prefix = 0
    while (prefix < shared && old[prefix] == new[prefix]) prefix++
    var suffix = 0
    while (suffix < shared - prefix && old[old.length - 1 - suffix] == new[new.length - 1 - suffix]) suffix++
    return text_change(prefix, old.length - suffix, new.length - suffix)
}

internal fun replace_changed_text(editable: android.text.Editable, target: String) {
    val change = changed_text_range(editable, target)
    val styles = editable.getSpans(0, editable.length, Any::class.java).filter {
        it is android.text.style.CharacterStyle || it is android.text.style.ParagraphStyle
    }
    val before = styles.filter {
        editable.getSpanStart(it) < change.start && editable.getSpanEnd(it) == change.start
    }
    val after = styles.filter {
        editable.getSpanStart(it) == change.old_end && editable.getSpanEnd(it) > change.old_end
    }
    editable.replace(change.start, change.old_end, target, change.start, change.new_end)
    before.forEach {
        editable.setSpan(it, editable.getSpanStart(it), change.start, editable.getSpanFlags(it))
    }
    after.forEach {
        editable.setSpan(it, change.new_end, editable.getSpanEnd(it), editable.getSpanFlags(it))
    }
}

internal fun image_clip_uris(uris: List<Uri>, described_as_image: Boolean, type_of: (Uri) -> String?): List<Uri> =
    if (described_as_image) uris else uris.filter { type_of(it)?.startsWith("image/") == true }

internal suspend fun load_image_attachments(
    uris: List<Uri>,
    type_of: ((Uri) -> String?)?,
    load: (Uri) -> AttachmentItem?,
): List<Pair<Uri, AttachmentItem?>> = withContext(Dispatchers.IO) {
    uris.filter { type_of == null || type_of(it)?.startsWith("image/") == true }.map { it to load(it) }
}

private fun build_attachment_from_uri(
    context: android.content.Context,
    uri: android.net.Uri,
): AttachmentItem? {
    val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull() ?: "image/*"
    if (!mime.startsWith("image/")) return null
    var name = "pasted_image"
    var size = 0L
    runCatching {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val ni = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                val si = cursor.getColumnIndex(android.provider.OpenableColumns.SIZE)
                if (ni >= 0) name = cursor.getString(ni) ?: name
                if (si >= 0) size = cursor.getLong(si)
            }
        }
    }
    if (size == 0L) {
        runCatching {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                size = afd.length.takeIf { it > 0 } ?: 0L
            }
        }
    }
    return AttachmentItem(uri, name, size, mime)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ScheduleSheet(
    state: SheetState = rememberModalBottomSheetState(),
    on_close: () -> Unit,
    on_select: (java.time.ZonedDateTime) -> Unit,
    on_pick_custom: () -> Unit,
) {
    val colors = AsterMaterial.colors
    val now = java.time.ZonedDateTime.now(
        org.astermail.android.ui.mail.AsterTimePreferences.account_zone_id(),
    )
    val targets = remember(now.toLocalDate(), now.zone) {
        org.astermail.android.mail.schedule_targets(now)
    }
    val label_by_id = mapOf(
        org.astermail.android.mail.SCHEDULE_LABEL_ONE_HOUR to stringResource(R.string.schedule_in_one_hour),
        org.astermail.android.mail.SCHEDULE_LABEL_TONIGHT to stringResource(R.string.schedule_tonight),
        org.astermail.android.mail.SCHEDULE_LABEL_TOMORROW_MORNING to stringResource(R.string.schedule_tomorrow_morning),
        org.astermail.android.mail.SCHEDULE_LABEL_TOMORROW_AFTERNOON to stringResource(R.string.schedule_tomorrow_afternoon),
        org.astermail.android.mail.SCHEDULE_LABEL_MONDAY_MORNING to stringResource(R.string.schedule_monday_morning),
    )
    val labels = remember(now.toLocalDate(), now.zone, label_by_id) {
        org.astermail.android.mail.schedule_target_labels(now).mapNotNull { label_by_id[it] }
    }
    aster_modal_sheet(
        shape = org.astermail.android.ui.common.aster_sheet_shape,
        on_dismiss_request = on_close,
        sheet_state = state,
        container_color = sheet_container_color(colors),
        drag_handle = { AsterDragHandle() },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = AsterSpacing.md),
        ) {
            Text(
                text = stringResource(R.string.schedule_send),
                color = colors.text_primary,
                fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(
                    start = AsterSpacing.sm,
                    top = AsterSpacing.sm,
                    bottom = AsterSpacing.sm,
                ),
            )
            targets.forEachIndexed { index, target ->
                sheet_row(TablerIcons.Clock, labels[index], colors.text_primary) {
                    on_select(target)
                }
            }
            sheet_row(
                TablerIcons.Clock,
                stringResource(R.string.schedule_pick_date_time),
                colors.text_primary,
                on_pick_custom,
            )
            Spacer(Modifier.height(AsterSpacing.md))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AttachSheet(
    state: SheetState = rememberModalBottomSheetState(),
    on_close: () -> Unit,
    on_pick_file: () -> Unit,
    on_pick_photo: () -> Unit,
) {
    val colors = AsterMaterial.colors
    aster_modal_sheet(
        shape = org.astermail.android.ui.common.aster_sheet_shape,
        on_dismiss_request = on_close,
        sheet_state = state,
        container_color = sheet_container_color(colors),
        drag_handle = { AsterDragHandle() },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = AsterSpacing.md),
        ) {
            Text(
                text = stringResource(R.string.attach),
                color = colors.text_primary,
                fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(
                    start = AsterSpacing.sm,
                    top = AsterSpacing.sm,
                    bottom = AsterSpacing.sm,
                ),
            )
            sheet_row(TablerIcons.Folder, stringResource(R.string.device_file), colors.text_primary, on_pick_file)
            sheet_row(TablerIcons.Stack, stringResource(R.string.photos_and_videos), colors.text_primary, on_pick_photo)
            Spacer(Modifier.height(AsterSpacing.md))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FromAliasSheet(
    state: SheetState = rememberModalBottomSheetState(),
    current: String,
    primary: String,
    options: List<String>,
    custom_domain_set: Set<String> = emptySet(),
    catch_all_set: Set<String> = emptySet(),
    external_set: Set<String> = emptySet(),
    sending_disabled_keys: Set<String> = emptySet(),
    on_close: () -> Unit,
    on_select: (String) -> Unit,
    on_set_primary: (String) -> Unit,
    on_create_ghost_alias: () -> Unit,
    resolve_display_name: (String) -> String? = { null },
    resolve_picture: (String) -> String? = { null },
    can_type_address: Boolean = false,
    typed_options_for: (String) -> typed_catch_all_result = { typed_catch_all_result() },
    on_select_typed: (String) -> Unit = {},
) {
    val colors = AsterMaterial.colors
    val sheet_context = LocalContext.current
    var query by remember { mutableStateOf("") }
    val normalized_query = org.astermail.android.ui.search.fold_text(query.trim())
    val first_option = options.firstOrNull()
    val visible_options = remember(options, primary, normalized_query, external_set) {
        val filtered = if (normalized_query.isEmpty()) {
            options
        } else {
            options.filter { option ->
                org.astermail.android.ui.search.fold_text(option).contains(normalized_query) ||
                    resolve_display_name(option)?.let {
                        org.astermail.android.ui.search.fold_text(it).contains(normalized_query)
                    } == true
            }
        }
        val (pinned, rest) = filtered.partition { it.equals(primary, ignoreCase = true) }
        (pinned + rest).sortedBy { it in external_set }
    }
    val first_external_option = visible_options.firstOrNull { it in external_set }
    val typed = if (can_type_address) typed_options_for(query) else typed_catch_all_result()
    aster_modal_sheet(
        shape = org.astermail.android.ui.common.aster_sheet_shape,
        on_dismiss_request = on_close,
        sheet_state = state,
        container_color = sheet_container_color(colors),
        drag_handle = { AsterDragHandle() },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = AsterSpacing.md),
        ) {
            Text(
                text = stringResource(R.string.send_from),
                color = colors.text_primary,
                fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(
                    start = AsterSpacing.sm,
                    top = AsterSpacing.sm,
                    bottom = AsterSpacing.sm,
                ),
            )
            if (options.size >= 8 || can_type_address) {
                org.astermail.android.design.components.AsterTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = stringResource(
                        if (can_type_address) R.string.from_search_or_type else R.string.search_aliases,
                    ),
                    keyboard_options = KeyboardOptions(
                        keyboardType = KeyboardType.Email,
                        autoCorrectEnabled = false,
                    ),
                    leading_icon = {
                        Icon(
                            imageVector = TablerIcons.Search,
                            contentDescription = null,
                            tint = colors.text_muted,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = AsterSpacing.sm)
                        .testTag("from_sheet_search"),
                )
            }
            if (normalized_query.isNotEmpty() && visible_options.isEmpty() && typed.options.isEmpty()) {
                Text(
                    text = typed.invalid_domain?.let { stringResource(R.string.from_invalid_typed_address, it) }
                        ?: stringResource(R.string.no_results_found),
                    color = colors.text_muted,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = AsterSpacing.lg),
                    textAlign = TextAlign.Center,
                )
            }
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .clip(AsterShapes.island)
                    .background(island_surface_color(colors)),
            ) {
                if (typed.options.isNotEmpty()) {
                    item(key = "typed_header") {
                        Text(
                            text = stringResource(R.string.from_new_address),
                            color = colors.text_muted,
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(horizontal = AsterSpacing.sm, vertical = AsterSpacing.sm),
                        )
                    }
                    items(typed.options, key = { "typed_$it" }) { opt ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(SquircleShape(8.dp))
                                .clickable { on_select_typed(opt) }
                                .padding(horizontal = AsterSpacing.sm, vertical = 12.dp)
                                .testTag("from_sheet_typed_option"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            org.astermail.android.ui.mail.SenderAvatar(
                                email = opt,
                                name = "",
                                size = 32.dp,
                            )
                            Spacer(Modifier.width(AsterSpacing.md))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = opt,
                                    color = colors.text_primary,
                                    style = MaterialTheme.typography.bodyLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = stringResource(R.string.catch_all),
                                    color = colors.text_muted,
                                    fontSize = 12.sp,
                                )
                            }
                        }
                    }
                }
                items(visible_options, key = { it }) { opt ->
                    if (opt == first_external_option) {
                        Text(
                            text = stringResource(R.string.external_accounts),
                            color = colors.text_muted,
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier
                                .padding(horizontal = AsterSpacing.sm, vertical = AsterSpacing.sm)
                                .testTag("from_sheet_external_accounts"),
                        )
                    }
                    val label = when {
                        opt == first_option -> stringResource(R.string.primary_account)
                        catch_all_set.contains(opt) -> stringResource(R.string.catch_all)
                        external_set.contains(opt) -> stringResource(R.string.external_account)
                        custom_domain_set.contains(opt) -> stringResource(R.string.custom_domain)
                        else -> stringResource(R.string.alias)
                    }
                    val sending_blocked = is_sending_disabled_sender(opt, sending_disabled_keys)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(SquircleShape(8.dp))
                            .clickable {
                                if (sending_blocked) {
                                    org.astermail.android.ui.common.app_toast.show(sheet_context.getString(R.string.error_alias_sending_disabled).toString())
                                } else {
                                    on_select(opt)
                                }
                            }
                            .padding(horizontal = AsterSpacing.sm, vertical = 12.dp)
                            .testTag("from_sheet_option"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        org.astermail.android.ui.mail.SenderAvatar(
                            email = opt,
                            name = resolve_display_name(opt).orEmpty(),
                            size = 32.dp,
                            profile_picture_url = resolve_picture(opt),
                        )
                        Spacer(Modifier.width(AsterSpacing.md))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = opt,
                                color = colors.text_primary,
                                style = MaterialTheme.typography.bodyLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = when {
                                    sending_blocked -> stringResource(R.string.alias_sending_disabled)
                                    opt == primary -> stringResource(R.string.primary_badge)
                                    else -> label
                                },
                                color = when {
                                    sending_blocked -> colors.danger
                                    opt == primary -> colors.accent_blue
                                    else -> colors.text_muted
                                },
                                fontSize = 12.sp,
                                modifier = if (sending_blocked) Modifier.testTag("from_sheet_sending_disabled") else Modifier,
                            )
                        }
                        if (catch_all_set.contains(opt)) {
                            Spacer(Modifier.size(36.dp))
                        } else Icon(
                            imageVector = if (opt == primary) pin_icon_filled else pin_icon,
                            contentDescription = stringResource(R.string.set_as_primary),
                            tint = if (opt == primary) colors.accent_blue else colors.text_muted,
                            modifier = Modifier
                                .size(36.dp)
                                .clip(SquircleShape(8.dp))
                                .clickable { on_set_primary(opt) }
                                .padding(8.dp)
                                .rotate(if (opt == primary) -38f else 0f),
                        )
                        if (opt == current) {
                            Icon(
                                imageVector = TablerIcons.Check,
                                contentDescription = null,
                                tint = colors.accent_blue,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }
            if (normalized_query.isEmpty()) {
                Spacer(Modifier.height(AsterSpacing.island_gap))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(AsterShapes.island)
                        .background(island_surface_color(colors))
                        .clickable(onClick = on_create_ghost_alias)
                        .padding(horizontal = AsterSpacing.sm, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = ghost_mask_icon,
                        contentDescription = null,
                        tint = colors.accent_blue,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(AsterSpacing.md))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.generate_ghost_alias),
                            color = colors.accent_blue,
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        Text(
                            text = stringResource(R.string.ghost_alias_subtitle),
                            color = colors.text_muted,
                            fontSize = 12.sp,
                        )
                    }
                }
            }
            Spacer(Modifier.height(AsterSpacing.md))
        }
    }
}

@Composable
internal fun sender_mismatch_confirm_dialog(
    received: String,
    from: String,
    can_use_received: Boolean,
    on_use_received: () -> Unit,
    on_cancel: () -> Unit,
    on_send_anyway: () -> Unit,
) {
    org.astermail.android.design.components.AsterDialog(
        on_dismiss = on_cancel,
        title = stringResource(
            if (received.isBlank()) R.string.reply_from_unknown_title else R.string.reply_from_mismatch_title,
        ),
        message = if (received.isBlank()) {
            stringResource(R.string.reply_from_unknown_message, from)
        } else {
            stringResource(R.string.reply_from_mismatch_message, received, from)
        },
        footer = {
            if (can_use_received) {
                org.astermail.android.design.components.AsterDialogOutlineButton(
                    label = stringResource(R.string.reply_from_mismatch_use_received),
                    onClick = on_use_received,
                    modifier = Modifier.testTag("sender_mismatch_confirm_use_received"),
                )
            } else {
                org.astermail.android.design.components.AsterDialogOutlineButton(
                    label = stringResource(R.string.cancel),
                    onClick = on_cancel,
                    modifier = Modifier.testTag("sender_mismatch_confirm_cancel"),
                )
            }
            org.astermail.android.design.components.AsterDialogPrimaryButton(
                label = stringResource(R.string.reply_from_mismatch_send_anyway),
                onClick = on_send_anyway,
                modifier = Modifier.testTag("sender_mismatch_confirm_send"),
            )
        },
    )
}

@Composable
internal fun compose_send_error_bar(
    message: String,
    show_upgrade: Boolean,
    on_upgrade: () -> Unit,
    on_dismiss: () -> Unit,
) {
    val colors = AsterMaterial.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(tonal_surface_color(colors, colors.danger))
            .padding(horizontal = AsterSpacing.lg, vertical = AsterSpacing.sm)
            .testTag("compose_send_error"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = message,
                color = colors.danger,
                fontSize = 13.sp,
            )
            if (show_upgrade) {
                Text(
                    text = stringResource(R.string.upgrade_view_plans),
                    color = colors.accent_blue,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clickable(role = Role.Button, onClick = on_upgrade)
                        .padding(top = 2.dp),
                )
            }
        }
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .clickable(role = Role.Button, onClick = on_dismiss),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = TablerIcons.X,
                contentDescription = stringResource(R.string.dismiss),
                tint = colors.danger,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}

@Composable
internal fun sender_mismatch_banner(
    received: String,
    from: String,
    can_switch: Boolean,
    on_switch: () -> Unit,
    on_dismiss: () -> Unit,
) {
    val colors = AsterMaterial.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = AsterSpacing.md, vertical = AsterSpacing.sm)
            .acrylic(colors, AsterShapes.island, island_surface_color(colors))
            .padding(horizontal = AsterSpacing.md, vertical = AsterSpacing.sm)
            .testTag("sender_mismatch_banner"),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Icon(
                imageVector = alias_at_icon,
                contentDescription = null,
                tint = colors.accent_blue,
                modifier = Modifier
                    .padding(top = 2.dp)
                    .size(18.dp),
            )
            Spacer(Modifier.width(AsterSpacing.sm))
            Text(
                text = if (received.isBlank()) {
                    stringResource(R.string.reply_from_unknown_message, from)
                } else {
                    stringResource(R.string.reply_from_mismatch_banner, received, from)
                },
                color = colors.text_primary,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            androidx.compose.material3.TextButton(
                onClick = on_dismiss,
                modifier = Modifier.testTag("sender_mismatch_dismiss"),
            ) {
                Text(
                    text = stringResource(R.string.reply_from_mismatch_dismiss),
                    color = colors.text_secondary,
                    fontSize = 14.sp,
                )
            }
            if (can_switch) {
                androidx.compose.material3.TextButton(
                    onClick = on_switch,
                    modifier = Modifier.testTag("sender_mismatch_switch"),
                ) {
                    Text(
                        text = stringResource(R.string.reply_from_mismatch_send_from, received),
                        color = colors.accent_blue,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
internal fun recipient_lane_key_missing_banner(
    email: String,
    on_dismiss: () -> Unit,
) {
    val colors = AsterMaterial.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = AsterSpacing.md, vertical = AsterSpacing.sm)
            .acrylic(colors, AsterShapes.island, island_surface_color(colors))
            .padding(horizontal = AsterSpacing.md, vertical = AsterSpacing.sm)
            .testTag("recipient_lane_key_missing_banner"),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Icon(
                imageVector = TablerIcons.AlertTriangle,
                contentDescription = null,
                tint = colors.text_secondary,
                modifier = Modifier
                    .padding(top = 2.dp)
                    .size(18.dp),
            )
            Spacer(Modifier.width(AsterSpacing.sm))
            Text(
                text = stringResource(R.string.recipient_lane_key_missing, email),
                color = colors.text_primary,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            androidx.compose.material3.TextButton(
                onClick = on_dismiss,
                modifier = Modifier.testTag("recipient_lane_key_missing_dismiss"),
            ) {
                Text(
                    text = stringResource(R.string.reply_from_mismatch_dismiss),
                    color = colors.text_secondary,
                    fontSize = 14.sp,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OverflowSheet(
    state: SheetState = rememberModalBottomSheetState(),
    scheduled_send: Boolean,
    expiring: Boolean,
    priority: org.astermail.android.mail.MailPriority,
    public_key_state: public_key_attachment_state,
    on_public_key_change: () -> Unit,
    on_close: () -> Unit,
    on_toggle_scheduled: () -> Unit,
    on_toggle_expiring: () -> Unit,
    on_open_templates: () -> Unit,
    on_open_signature: () -> Unit,
    on_open_priority: () -> Unit,
) {
    val colors = AsterMaterial.colors
    aster_modal_sheet(
        shape = org.astermail.android.ui.common.aster_sheet_shape,
        on_dismiss_request = on_close,
        sheet_state = state,
        container_color = sheet_container_color(colors),
        drag_handle = { AsterDragHandle() },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = AsterSpacing.md),
        ) {
            Text(
                text = stringResource(R.string.more_options),
                color = colors.text_primary,
                fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(
                    start = AsterSpacing.sm,
                    top = AsterSpacing.xs,
                    bottom = AsterSpacing.xs,
                ),
            )
            toggle_sheet_row(
                TablerIcons.Clock,
                stringResource(R.string.schedule_send),
                scheduled_send,
                on_toggle_scheduled,
            )
            toggle_sheet_row(
                TablerIcons.ShieldLock,
                stringResource(R.string.expiring_email),
                expiring,
                on_toggle_expiring,
            )
            toggle_sheet_row(
                TablerIcons.Flag,
                stringResource(R.string.mail_priority),
                priority != org.astermail.android.mail.MailPriority.NORMAL,
                on_open_priority,
            )
            public_key_sheet_row(
                available = public_key_state.export != null,
                active = public_key_state.shown != null,
                on_click = {
                    public_key_state.choose(!public_key_state.wanted)
                    on_public_key_change()
                },
            )
            sheet_row(
                TablerIcons.FileText,
                stringResource(R.string.use_template),
                colors.text_primary,
                on_open_templates,
            )
            sheet_row(
                TablerIcons.Signature,
                stringResource(R.string.signature_select),
                colors.text_primary,
                on_open_signature,
            )
            Spacer(Modifier.height(AsterSpacing.md))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PrioritySheet(
    state: SheetState = rememberModalBottomSheetState(),
    selected: org.astermail.android.mail.MailPriority,
    on_close: () -> Unit,
    on_pick: (org.astermail.android.mail.MailPriority) -> Unit,
) {
    val colors = AsterMaterial.colors
    aster_modal_sheet(
        shape = org.astermail.android.ui.common.aster_sheet_shape,
        on_dismiss_request = on_close,
        sheet_state = state,
        container_color = sheet_container_color(colors),
        drag_handle = { AsterDragHandle() },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = AsterSpacing.md)
                .testTag("priority_sheet"),
        ) {
            Text(
                text = stringResource(R.string.mail_priority),
                color = colors.text_primary,
                fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(
                    start = AsterSpacing.sm,
                    top = AsterSpacing.xs,
                    bottom = AsterSpacing.xs,
                ),
            )
            org.astermail.android.mail.MailPriority.entries.forEach { option ->
                toggle_sheet_row(
                    TablerIcons.Flag,
                    stringResource(priority_option_label(option)),
                    option == selected,
                ) { on_pick(option) }
            }
            Spacer(Modifier.height(AsterSpacing.md))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TemplatePickerSheet(
    state: SheetState = rememberModalBottomSheetState(),
    items: List<org.astermail.android.templates.DecryptedTemplate>,
    is_loading: Boolean,
    on_close: () -> Unit,
    on_pick: (org.astermail.android.templates.DecryptedTemplate) -> Unit,
) {
    val colors = AsterMaterial.colors
    aster_modal_sheet(
        shape = org.astermail.android.ui.common.aster_sheet_shape,
        on_dismiss_request = on_close,
        sheet_state = state,
        container_color = sheet_container_color(colors),
        drag_handle = { AsterDragHandle() },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = AsterSpacing.md),
        ) {
            Text(
                text = stringResource(R.string.pick_template),
                color = colors.text_primary,
                fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(
                    start = AsterSpacing.sm,
                    top = AsterSpacing.sm,
                    bottom = AsterSpacing.xs,
                ),
            )
            when {
                is_loading -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(AsterSpacing.xl),
                        contentAlignment = Alignment.Center,
                    ) {
                        org.astermail.android.design.components.aster_spinner(
                            modifier = Modifier.size(28.dp),
                            color = colors.accent_blue,
                            stroke_width = 2.dp,
                        )
                    }
                }
                items.isEmpty() -> {
                    Text(
                        text = stringResource(R.string.no_templates),
                        color = colors.text_muted,
                        fontSize = 14.sp,
                        modifier = Modifier.padding(AsterSpacing.md),
                    )
                }
                else -> {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 420.dp)
                            .vertical_scroll_with_indicator(),
                    ) {
                    items.forEach { tpl ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { on_pick(tpl) }
                                .padding(horizontal = AsterSpacing.sm, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = TablerIcons.FileText,
                                contentDescription = null,
                                tint = colors.text_secondary,
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(Modifier.width(AsterSpacing.md))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = tpl.name.ifBlank { stringResource(R.string.unnamed_template) },
                                    color = colors.text_primary,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (tpl.category.isNotBlank() || tpl.content.isNotBlank()) {
                                    val subtitle = if (tpl.category.isNotBlank()) {
                                        tpl.category
                                    } else {
                                        tpl.content.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
                                    }
                                    Text(
                                        text = subtitle,
                                        color = colors.text_muted,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                    }
                }
            }
            Spacer(Modifier.height(AsterSpacing.md))
        }
    }
}

internal fun compose_body_min_height_dp(has_html_signature: Boolean, has_quote: Boolean): Int = when {
    has_html_signature -> 48
    has_quote -> 72
    else -> 200
}

internal fun signature_html_has_images(html: String): Boolean =
    html.contains("<img", ignoreCase = true) || html.contains("background-image", ignoreCase = true)

@Composable
internal fun signature_preview_card(html: String) {
    if (signature_html_has_images(html)) {
        signature_web_card(html)
    } else {
        signature_native_block(html)
    }
}

private fun body_highlight_color(accent_argb: Int): Int = (accent_argb and 0x00FFFFFF) or 0x55000000.toInt()

private fun apply_body_accent(editor: android.widget.EditText, accent_argb: Int) {
    val density = editor.resources.displayMetrics.density
    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
        try {
            val cursor_drawable = android.graphics.drawable.GradientDrawable().apply {
                setSize((2 * density).toInt(), 0)
                setColor(accent_argb)
            }
            editor.textCursorDrawable = cursor_drawable
        } catch (_: Throwable) {}
    }
    editor.highlightColor = body_highlight_color(accent_argb)
    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
        try {
            val handle_drawable = android.graphics.drawable.GradientDrawable().apply {
                setColor(accent_argb)
                cornerRadius = 8f * density
                setSize((20 * density).toInt(), (20 * density).toInt())
            }
            editor.setTextSelectHandle(handle_drawable)
            editor.setTextSelectHandleLeft(handle_drawable)
            editor.setTextSelectHandleRight(handle_drawable)
        } catch (_: Throwable) {}
    }
}

private val signature_render_cache = android.util.LruCache<String, CharSequence>(16)

private fun render_signature_html(html: String): CharSequence {
    signature_render_cache.get(html)?.let { return it }
    val safe_html = org.astermail.android.ui.mail.EmailHtmlSanitizer.sanitize(
        html,
        org.astermail.android.ui.mail.EmailHtmlSanitizer.SanitizeOptions(
            clean_tracking_links = false,
            remove_tracking_pixels = false,
            block_remote_fonts = false,
            block_remote_css = false,
        ),
    )
    val spanned = androidx.core.text.HtmlCompat.fromHtml(
        safe_html,
        androidx.core.text.HtmlCompat.FROM_HTML_MODE_COMPACT,
    )
    var end = spanned.length
    while (end > 0 && spanned[end - 1].isWhitespace()) end--
    val rendered: CharSequence = android.text.SpannedString(spanned.subSequence(0, end))
    signature_render_cache.put(html, rendered)
    return rendered
}

@Composable
private fun signature_native_block(html: String) {
    val colors = AsterMaterial.colors
    val text_color_argb = colors.text_primary.toArgb()
    val link_color_argb = colors.accent_blue.toArgb()
    val rendered_state = produceState<CharSequence?>(initialValue = signature_render_cache.get(html), html) {
        value = signature_render_cache.get(html)
            ?: withContext(Dispatchers.Default) { render_signature_html(html) }
    }
    androidx.compose.ui.viewinterop.AndroidView(
        factory = { ctx ->
            android.widget.TextView(ctx).apply {
                textSize = 16f
                includeFontPadding = false
                setLineSpacing(0f, 1f)
                isClickable = false
                isFocusable = false
            }
        },
        update = { tv ->
            tv.setTextColor(text_color_argb)
            tv.setLinkTextColor(link_color_argb)
            val rendered = rendered_state.value
            if (rendered != null && (tv.text?.toString() != rendered.toString() || tv.tag != html)) {
                tv.tag = html
                tv.text = rendered
            }
        },
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = AsterSpacing.lg)
            .testTag("compose_signature_block"),
    )
}

@Composable
private fun signature_web_card(html: String) {
    val colors = AsterMaterial.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = AsterSpacing.lg, vertical = AsterSpacing.sm),
    ) {
        Text(
            text = stringResource(R.string.signature),
            color = colors.text_muted,
            fontSize = 12.sp,
        )
        Spacer(Modifier.height(6.dp))
        signature_html_web_preview(
            html = html,
            modifier = Modifier
                .fillMaxWidth()
                .clip(SquircleShape(16.dp))
                .height(160.dp),
        )
    }
}

@Composable
internal fun signature_html_web_preview(html: String, modifier: Modifier = Modifier) {
    if (!org.astermail.android.ui.common.remember_webview_usable()) {
        org.astermail.android.ui.common.webview_unavailable_notice(modifier)
        return
    }
    androidx.compose.ui.viewinterop.AndroidView(
        factory = { ctx ->
            android.webkit.WebView(ctx).apply {
                importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
                settings.javaScriptEnabled = false
                settings.blockNetworkLoads = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
                webViewClient = object : android.webkit.WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        view: android.webkit.WebView,
                        request: android.webkit.WebResourceRequest,
                    ): Boolean = true

                    override fun onRenderProcessGone(
                        view: android.webkit.WebView?,
                        detail: android.webkit.RenderProcessGoneDetail?,
                    ): Boolean {
                        runCatching {
                            (view?.parent as? android.view.ViewGroup)?.removeView(view)
                            view?.destroy()
                        }
                        return true
                    }
                }
                isVerticalScrollBarEnabled = false
                isHorizontalScrollBarEnabled = false
                setBackgroundColor(android.graphics.Color.WHITE)
            }
        },
        update = { wv ->
            if (wv.tag == html) return@AndroidView
            val safe_html = org.astermail.android.ui.mail.EmailHtmlSanitizer.sanitize(
                html,
                org.astermail.android.ui.mail.EmailHtmlSanitizer.SanitizeOptions(
                    clean_tracking_links = false,
                    remove_tracking_pixels = false,
                    block_remote_fonts = true,
                    block_remote_css = true,
                ),
            )
            val doc = "<!DOCTYPE html><html><head><meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'; style-src 'unsafe-inline'; img-src data:;\">" +
                "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">" +
                "<style>body{margin:10px;font-family:sans-serif;font-size:14px;color:#222222;background:#ffffff;}img{max-width:100%;height:auto;}</style>" +
                "</head><body>" + safe_html + "</body></html>"
            wv.tag = html
            wv.loadDataWithBaseURL(null, doc, "text/html", "utf-8", null)
        },
        onRelease = { wv ->
            runCatching {
                wv.stopLoading()
                wv.destroy()
            }
        },
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SignaturePickerSheet(
    state: SheetState = rememberModalBottomSheetState(),
    signatures: List<DecryptedSignature>,
    current_id: String?,
    on_close: () -> Unit,
    on_pick: (String?) -> Unit,
) {
    val colors = AsterMaterial.colors
    aster_modal_sheet(
        shape = org.astermail.android.ui.common.aster_sheet_shape,
        on_dismiss_request = on_close,
        sheet_state = state,
        container_color = sheet_container_color(colors),
        drag_handle = { AsterDragHandle() },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = AsterSpacing.md),
        ) {
            Text(
                text = stringResource(R.string.signature_select),
                color = colors.text_primary,
                fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(
                    start = AsterSpacing.sm,
                    top = AsterSpacing.sm,
                    bottom = AsterSpacing.xs,
                ),
            )
            val is_none_selected = current_id == null
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { on_pick(null) }
                    .padding(horizontal = AsterSpacing.sm, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = TablerIcons.X,
                    contentDescription = null,
                    tint = if (is_none_selected) colors.accent_blue else colors.text_secondary,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(AsterSpacing.md))
                Text(
                    text = stringResource(R.string.signature_none),
                    color = if (is_none_selected) colors.accent_blue else colors.text_primary,
                    fontSize = 15.sp,
                    fontWeight = if (is_none_selected) FontWeight.SemiBold else FontWeight.Normal,
                    modifier = Modifier.weight(1f),
                )
            }
            signatures.forEach { sig ->
                val is_selected = current_id == sig.id
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { on_pick(sig.id) }
                        .padding(horizontal = AsterSpacing.sm, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = TablerIcons.FileText,
                        contentDescription = null,
                        tint = if (is_selected) colors.accent_blue else colors.text_secondary,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(AsterSpacing.md))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = sig.name.ifBlank { stringResource(R.string.unnamed_template) },
                            color = if (is_selected) colors.accent_blue else colors.text_primary,
                            fontSize = 15.sp,
                            fontWeight = if (is_selected) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val preview_line = remember(sig.id, sig.content, sig.is_html) {
                            if (sig.is_html) {
                                org.astermail.android.mail.strip_body_html(sig.content)
                            } else {
                                sig.content.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
                            }
                        }
                        if (preview_line.isNotBlank()) {
                            Text(
                                text = preview_line,
                                color = colors.text_muted,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    if (is_selected) {
                        Icon(
                            imageVector = TablerIcons.Check,
                            contentDescription = null,
                            tint = colors.accent_blue,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
            Spacer(Modifier.height(AsterSpacing.md))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GhostAliasSheet(
    state: SheetState = rememberModalBottomSheetState(),
    on_close: () -> Unit,
    on_pick: (Int) -> Unit,
) {
    val colors = AsterMaterial.colors
    aster_modal_sheet(
        shape = org.astermail.android.ui.common.aster_sheet_shape,
        on_dismiss_request = on_close,
        sheet_state = state,
        container_color = sheet_container_color(colors),
        drag_handle = { AsterDragHandle() },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = AsterSpacing.md),
        ) {
            Text(
                text = stringResource(R.string.generate_ghost_alias),
                color = colors.text_primary,
                fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(
                    start = AsterSpacing.sm,
                    top = AsterSpacing.sm,
                    bottom = AsterSpacing.xs,
                ),
            )
            Text(
                text = stringResource(R.string.ghost_alias_subtitle),
                color = colors.text_muted,
                fontSize = 13.sp,
                modifier = Modifier.padding(
                    start = AsterSpacing.sm,
                    end = AsterSpacing.sm,
                    bottom = AsterSpacing.sm,
                ),
            )
            sheet_row(ghost_mask_icon, pluralStringResource(R.plurals.valid_for_days, 30, 30), colors.text_primary) { on_pick(30) }
            Spacer(Modifier.height(AsterSpacing.md))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ExpiringSheet(
    state: SheetState = rememberModalBottomSheetState(),
    on_close: () -> Unit,
    on_pick: (expires_epoch_ms: Long, label: String, password: String?) -> Unit,
    password_mode: ExpiryPasswordMode = ExpiryPasswordMode.AVAILABLE,
    on_password_locked: () -> Unit = {},
    initial_expires_ms: Long? = null,
    initial_password: String = "",
) {
    val colors = AsterMaterial.colors
    val sheet_context = LocalContext.current
    val sheet_picker_theme = picker_theme_res()
    val opened_expires_ms = remember { initial_expires_ms?.takeIf { it > System.currentTimeMillis() } }
    val opened_password = remember { initial_password }
    var password by remember { mutableStateOf(opened_password) }
    var password_visible by remember { mutableStateOf(false) }
    var selected_hours by remember { mutableStateOf<Int?>(null) }
    var custom_epoch_ms by remember { mutableStateOf(opened_expires_ms) }
    val password_arg = password.trim().ifBlank { null }
        ?.takeIf { password_mode == ExpiryPasswordMode.AVAILABLE }
    val password_weak = password_arg != null && !org.astermail.android.mail.is_strong_message_password(password_arg)
    val one_hour_label_top = stringResource(R.string.duration_one_hour)
    val one_day_label_top = stringResource(R.string.duration_one_day)
    val seven_days_label_top = pluralStringResource(R.plurals.duration_n_days, 7, 7)
    val thirty_days_label_top = pluralStringResource(R.plurals.duration_n_days, 30, 30)
    val format_custom_label: (Long) -> String = { epoch_ms ->
        epoch_ms.format_full_datetime()
    }
    val open_custom_picker: () -> Unit = {
        val calendar = org.astermail.android.ui.mail.AsterTimePreferences.account_calendar().apply {
            custom_epoch_ms?.let { timeInMillis = it }
        }
        val date_picker = android.app.DatePickerDialog(
            sheet_context,
            sheet_picker_theme,
            { _, year, month, day ->
                val time_picker = android.app.TimePickerDialog(
                    sheet_context,
                    sheet_picker_theme,
                    { _, hour, minute ->
                        val cal = org.astermail.android.ui.mail.AsterTimePreferences.account_calendar()
                        cal.set(year, month, day, hour, minute, 0)
                        cal.set(java.util.Calendar.MILLISECOND, 0)
                        if (cal.timeInMillis <= System.currentTimeMillis()) {
                            app_toast.show(sheet_context.getString(R.string.expiry_time_in_past))
                        } else {
                            custom_epoch_ms = cal.timeInMillis
                            selected_hours = null
                        }
                    },
                    calendar.get(java.util.Calendar.HOUR_OF_DAY),
                    calendar.get(java.util.Calendar.MINUTE),
                    org.astermail.android.ui.mail.AsterTimePreferences.use_24h,
                )
                time_picker.aster_show()
            },
            calendar.get(java.util.Calendar.YEAR),
            calendar.get(java.util.Calendar.MONTH),
            calendar.get(java.util.Calendar.DAY_OF_MONTH),
        )
        date_picker.datePicker.minDate = System.currentTimeMillis()
        date_picker.with_account_week_start()
        date_picker.aster_show()
    }
    val commit_or_close: () -> Unit = commit@{
        val hours = selected_hours
        val custom = custom_epoch_ms
        if (password_weak || (hours == null && custom == null)) {
            on_close()
            return@commit
        }
        if (hours != null) {
            val label = when (hours) {
                1 -> one_hour_label_top
                24 -> one_day_label_top
                24 * 7 -> seven_days_label_top
                else -> thirty_days_label_top
            }
            on_pick(System.currentTimeMillis() + hours * 3_600_000L, label, password_arg)
            return@commit
        }
        if (custom != null) {
            if (custom <= System.currentTimeMillis()) {
                app_toast.show(sheet_context.getString(R.string.expiry_time_in_past))
                return@commit
            }
            on_pick(custom, format_custom_label(custom), password_arg)
        }
    }
    val dismiss_sheet: () -> Unit = {
        if (selected_hours == null && custom_epoch_ms == opened_expires_ms && password == opened_password) {
            on_close()
        } else {
            commit_or_close()
        }
    }
    aster_modal_sheet(
        shape = org.astermail.android.ui.common.aster_sheet_shape,
        on_dismiss_request = dismiss_sheet,
        sheet_state = state,
        container_color = sheet_container_color(colors),
        drag_handle = { AsterDragHandle() },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .vertical_scroll_with_indicator()
                .padding(horizontal = AsterSpacing.md),
        ) {
            Text(
                text = stringResource(R.string.set_message_expiry),
                color = colors.text_primary,
                fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.padding(
                    start = AsterSpacing.sm,
                    top = AsterSpacing.sm,
                    bottom = AsterSpacing.xs,
                ),
            )
            Text(
                text = stringResource(R.string.message_expiry_subtitle),
                color = colors.text_muted,
                fontSize = 13.sp,
                modifier = Modifier.padding(
                    start = AsterSpacing.sm,
                    end = AsterSpacing.sm,
                    bottom = AsterSpacing.sm,
                ),
            )
            toggle_sheet_row(TablerIcons.ShieldLock, stringResource(R.string.expires_in_hour), selected_hours == 1) { selected_hours = 1; custom_epoch_ms = null }
            toggle_sheet_row(TablerIcons.ShieldLock, stringResource(R.string.expires_in_day), selected_hours == 24) { selected_hours = 24; custom_epoch_ms = null }
            toggle_sheet_row(TablerIcons.ShieldLock, pluralStringResource(R.plurals.expires_in_days, 7, 7), selected_hours == 24 * 7) { selected_hours = 24 * 7; custom_epoch_ms = null }
            toggle_sheet_row(TablerIcons.ShieldLock, pluralStringResource(R.plurals.expires_in_days, 30, 30), selected_hours == 24 * 30) { selected_hours = 24 * 30; custom_epoch_ms = null }
            toggle_sheet_row(
                TablerIcons.Clock,
                custom_epoch_ms?.let { stringResource(R.string.expires_custom_at, format_custom_label(it)) } ?: stringResource(R.string.expires_custom),
                custom_epoch_ms != null,
            ) { open_custom_picker() }
            if (password_mode == ExpiryPasswordMode.LOCKED) {
                Spacer(Modifier.height(AsterSpacing.md))
                toggle_sheet_row(
                    TablerIcons.Lock,
                    stringResource(R.string.expiry_password_label),
                    false,
                ) { on_password_locked() }
            }
            if (password_mode == ExpiryPasswordMode.AVAILABLE) {
                Spacer(Modifier.height(AsterSpacing.md))
                Text(
                    text = stringResource(R.string.expiry_password_label),
                    color = colors.text_primary,
                    fontWeight = FontWeight.Medium,
                    fontSize = 14.sp,
                    modifier = Modifier.padding(start = AsterSpacing.sm),
                )
                Text(
                    text = stringResource(R.string.expiry_password_subtitle),
                    color = colors.text_muted,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(start = AsterSpacing.sm, end = AsterSpacing.sm, top = 2.dp, bottom = AsterSpacing.xs),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = AsterSpacing.sm)
                        .clip(AsterShapes.control)
                        .acrylic(colors, RectangleShape, field_surface_color(colors))
                        .padding(start = AsterSpacing.md, end = AsterSpacing.xs, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BasicTextField(
                        value = password,
                        onValueChange = { password = it },
                        singleLine = true,
                        visualTransformation = if (password_visible) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        },
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            autoCorrectEnabled = false,
                            capitalization = KeyboardCapitalization.None,
                        ),
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.text_primary),
                        cursorBrush = androidx.compose.ui.graphics.SolidColor(colors.accent_blue),
                        modifier = Modifier
                            .weight(1f)
                            .padding(vertical = 6.dp)
                            .no_autofill()
                            .testTag("expiry_password_field"),
                        decorationBox = { inner ->
                            if (password.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.expiry_password_label),
                                    color = colors.text_muted,
                                    style = MaterialTheme.typography.bodyLarge,
                                )
                            }
                            inner()
                        },
                    )
                    Icon(
                        imageVector = if (password_visible) TablerIcons.EyeOff else TablerIcons.Eye,
                        contentDescription = stringResource(
                            if (password_visible) R.string.hide_password else R.string.show_password,
                        ),
                        tint = colors.text_muted,
                        modifier = Modifier
                            .size(36.dp)
                            .clip(SquircleShape(AsterRadius.sm))
                            .clickable { password_visible = !password_visible }
                            .padding(9.dp),
                    )
                }
                if (password_weak) {
                    Text(
                        text = stringResource(R.string.message_password_weak_hint),
                        color = colors.text_muted,
                        fontSize = 12.sp,
                        modifier = Modifier
                            .padding(start = AsterSpacing.sm, end = AsterSpacing.sm, top = AsterSpacing.xs)
                            .testTag("expiry_password_weak_hint"),
                    )
                }
            }
            Spacer(Modifier.height(AsterSpacing.md))
            org.astermail.android.design.components.AsterButton(
                label = stringResource(R.string.accept),
                onClick = commit_or_close,
                enabled = (selected_hours != null || custom_epoch_ms != null) && !password_weak,
                modifier = Modifier.padding(horizontal = AsterSpacing.sm),
            )
            Spacer(Modifier.height(AsterSpacing.lg))
        }
    }
}

@Composable
private fun sheet_row(
    icon: ImageVector,
    label: String,
    tint: Color,
    on_click: () -> Unit,
) {
    val colors = AsterMaterial.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(SquircleShape(8.dp))
            .clickable(onClick = on_click)
            .padding(horizontal = AsterSpacing.sm, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = colors.text_muted,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(AsterSpacing.md))
        Text(
            text = label,
            color = tint,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun toggle_sheet_row(
    icon: ImageVector,
    label: String,
    active: Boolean,
    on_click: () -> Unit,
) {
    val colors = AsterMaterial.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(SquircleShape(8.dp))
            .selectable(selected = active, onClick = on_click)
            .padding(horizontal = AsterSpacing.sm, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (active) colors.accent_blue else colors.text_muted,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(AsterSpacing.md))
        Text(
            text = label,
            color = colors.text_primary,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f),
        )
        if (active) {
            Icon(
                imageVector = TablerIcons.Check,
                contentDescription = null,
                tint = colors.accent_blue,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

private const val minimum_schedule_lead_ms = 60_000L

private const val DEFAULT_SCHEDULE_DELAY_MS = 60 * 60 * 1000L

internal fun schedule_kept_after_cancel(scheduled_at_iso: String?, scheduled_send: Boolean): Boolean =
    scheduled_send && scheduled_at_iso != null

internal fun schedule_picker_start_ms(
    scheduled_at_iso: String?,
    now_ms: Long = System.currentTimeMillis(),
): Long = iso_to_epoch_ms(scheduled_at_iso)?.takeIf { it > now_ms } ?: (now_ms + DEFAULT_SCHEDULE_DELAY_MS)

internal fun remove_inline_span(
    editable: android.text.Spannable,
    start: Int,
    end: Int,
    make_span: () -> Any,
) {
    val wanted = make_span()
    val wanted_style = (wanted as? android.text.style.StyleSpan)?.style
    for (span in editable.getSpans(start, end, wanted::class.java)) {
        if ((span as? android.text.style.StyleSpan)?.style != wanted_style) continue
        if (editable.getSpanFlags(span) and android.text.Spanned.SPAN_COMPOSING != 0) continue
        val span_start = editable.getSpanStart(span)
        val span_end = editable.getSpanEnd(span)
        editable.removeSpan(span)
        if (span_start < start) {
            editable.setSpan(make_span(), span_start, start, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        if (span_end > end) {
            editable.setSpan(make_span(), end, span_end, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }
}

internal fun is_scheduled_time_passed(
    scheduled_at_iso: String,
    now_ms: Long = System.currentTimeMillis(),
): Boolean {
    val scheduled_at_ms = runCatching { java.time.Instant.parse(scheduled_at_iso).toEpochMilli() }
        .getOrNull() ?: return false
    return scheduled_at_ms <= now_ms
}

private const val KEY_TRUST_LOOKUP_TIMEOUT_MS = 50_000L
private const val KEY_TRUST_PREFETCH_DELAY_MS = 600L

const val POST_QUANTUM_COVERAGE_TIMEOUT_MS = 15_000L
private const val max_recipients_per_field = 50
private const val max_recipients_per_send = 100

private fun escape_html(s: String): String =
    s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

private fun format_quote_timestamp(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""
    val instant = runCatching { java.time.OffsetDateTime.parse(trimmed).toInstant() }
        .recoverCatching { java.time.Instant.parse(trimmed) }
        .getOrNull() ?: return trimmed
    return runCatching {
        java.time.format.DateTimeFormatter
            .ofLocalizedDateTime(java.time.format.FormatStyle.MEDIUM, java.time.format.FormatStyle.SHORT)
            .withZone(org.astermail.android.ui.mail.AsterTimePreferences.account_zone_id())
            .format(instant)
    }.getOrDefault(trimmed)
}

private fun safe_href(raw: String): String? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty() || trimmed.length > 2048) return null
    if (trimmed.any { it.isISOControl() }) return null
    val lower = trimmed.lowercase()
    val allowed = lower.startsWith("https://") || lower.startsWith("http://") || lower.startsWith("mailto:")
    if (!allowed) return null
    return escape_html(trimmed)
}

private fun inline_style_at(editable: android.text.Editable, index: Int): inline_style_state {
    val styles = editable.getSpans(index, index + 1, android.text.style.StyleSpan::class.java)
    return inline_style_state(
        font_size_px = editable
            .getSpans(index, index + 1, android.text.style.AbsoluteSizeSpan::class.java)
            .lastOrNull()
            ?.size,
        font_color = editable
            .getSpans(index, index + 1, android.text.style.ForegroundColorSpan::class.java)
            .lastOrNull()
            ?.let { serializable_font_color(it.foregroundColor) },
        href = editable
            .getSpans(index, index + 1, android.text.style.URLSpan::class.java)
            .firstNotNullOfOrNull { safe_href(it.url ?: "") },
        bold = styles.any {
            it.style == android.graphics.Typeface.BOLD || it.style == android.graphics.Typeface.BOLD_ITALIC
        },
        italic = styles.any {
            it.style == android.graphics.Typeface.ITALIC || it.style == android.graphics.Typeface.BOLD_ITALIC
        },
        underline = editable
            .getSpans(index, index + 1, android.text.style.UnderlineSpan::class.java)
            .isNotEmpty(),
        strike = editable
            .getSpans(index, index + 1, android.text.style.StrikethroughSpan::class.java)
            .isNotEmpty(),
    )
}

private fun render_inline_html(editable: android.text.Editable, start: Int, end: Int): String {
    if (start >= end) return ""
    return render_inline_style_html(
        length = end - start,
        style_at = { offset -> inline_style_at(editable, start + offset) },
        char_at = { offset ->
            val ch = editable[start + offset]
            if (ch == IMG_MARKER) ch.toString() else escape_html(ch.toString())
        },
    )
}

private fun has_rich_spans(editable: android.text.Spanned): Boolean {
    val end = editable.length
    return editable.getSpans(0, end, android.text.style.AbsoluteSizeSpan::class.java).isNotEmpty() ||
        editable.getSpans(0, end, android.text.style.ForegroundColorSpan::class.java).isNotEmpty() ||
        editable.getSpans(0, end, android.text.style.StyleSpan::class.java).isNotEmpty() ||
        editable.getSpans(0, end, android.text.style.UnderlineSpan::class.java).isNotEmpty() ||
        editable.getSpans(0, end, android.text.style.StrikethroughSpan::class.java).isNotEmpty() ||
        editable.getSpans(0, end, android.text.style.BulletSpan::class.java).isNotEmpty() ||
        editable.getSpans(0, end, android.text.style.QuoteSpan::class.java).isNotEmpty() ||
        editable.getSpans(0, end, android.text.style.URLSpan::class.java).isNotEmpty() ||
        editable.getSpans(0, end, android.text.Annotation::class.java).any { it.key == "aster" && it.value == "hr" }
}

internal fun formatted_body_from(editable: android.text.SpannableStringBuilder?, plain_body: String): String {
    if (editable == null || !has_rich_spans(editable)) return plain_body
    return render_spanned_html(editable)
}

private fun render_spanned_html(editable: android.text.Editable): String {
    val text = editable.toString()
    val line_bounds = mutableListOf<Pair<Int, Int>>()
    var cursor = 0
    while (cursor <= text.length) {
        val nl = text.indexOf('\n', cursor)
        val stop = if (nl < 0) text.length else nl
        line_bounds.add(cursor to stop)
        if (nl < 0) break
        cursor = nl + 1
    }
    val out = StringBuilder()
    var index = 0
    while (index < line_bounds.size) {
        val (line_start, line_end) = line_bounds[index]
        val probe_end = if (line_end > line_start) line_end else minOf(line_start + 1, editable.length)
        val is_hr = line_start < probe_end && editable
            .getSpans(line_start, probe_end, android.text.Annotation::class.java)
            .any { it.key == "aster" && it.value == "hr" }
        if (is_hr) {
            out.append("<hr>")
            index++
            continue
        }
        val is_bullet = line_start < probe_end &&
            editable.getSpans(line_start, probe_end, android.text.style.BulletSpan::class.java).isNotEmpty()
        val is_quote = line_start < probe_end &&
            editable.getSpans(line_start, probe_end, android.text.style.QuoteSpan::class.java).isNotEmpty()
        if (is_bullet) {
            out.append("<ul>")
            while (index < line_bounds.size) {
                val (s, e) = line_bounds[index]
                val pe = if (e > s) e else minOf(s + 1, editable.length)
                if (s >= pe || editable.getSpans(s, pe, android.text.style.BulletSpan::class.java).isEmpty()) break
                out.append("<li dir=\"auto\">").append(render_inline_html(editable, s, e)).append("</li>")
                index++
            }
            out.append("</ul>")
            continue
        }
        if (is_quote) {
            out.append(BIDI_QUOTE_OPEN)
            var first = true
            while (index < line_bounds.size) {
                val (s, e) = line_bounds[index]
                val pe = if (e > s) e else minOf(s + 1, editable.length)
                if (s >= pe || editable.getSpans(s, pe, android.text.style.QuoteSpan::class.java).isEmpty()) break
                if (!first) out.append("<br>")
                out.append(render_inline_html(editable, s, e))
                first = false
                index++
            }
            out.append("</blockquote>")
            continue
        }
        out.append(render_inline_html(editable, line_start, line_end))
        val next = line_bounds.getOrNull(index + 1)
        if (next != null) {
            val (ns, ne) = next
            val npe = if (ne > ns) ne else minOf(ns + 1, editable.length)
            val next_block = ns < npe && (
                editable.getSpans(ns, npe, android.text.style.BulletSpan::class.java).isNotEmpty() ||
                    editable.getSpans(ns, npe, android.text.style.QuoteSpan::class.java).isNotEmpty() ||
                    editable.getSpans(ns, npe, android.text.Annotation::class.java).any { it.key == "aster" && it.value == "hr" }
                )
            if (!next_block) out.append("<br>")
        }
        index++
    }
    return out.toString()
}

internal fun insert_template_body(
    body: String,
    template: String,
    signature: String,
    watermark: String,
): String {
    if (template.isBlank()) return body
    val watermark_suffix = "\n\n$watermark"
    val has_watermark = body.endsWith(watermark_suffix)
    val without_watermark = if (has_watermark) body.dropLast(watermark_suffix.length) else body
    val has_signature = signature.isNotBlank() && without_watermark.endsWith(signature)
    val core = if (has_signature) without_watermark.dropLast(signature.length) else without_watermark
    val trimmed_core = core.trimEnd('\n', ' ')
    val separator = if (trimmed_core.isBlank()) "" else "\n\n"
    val signature_block = if (has_signature) "\n\n$signature" else ""
    val watermark_block = if (has_watermark) watermark_suffix else ""
    return trimmed_core + separator + template.trim() + signature_block + watermark_block
}

private val STYLE_SCRIPT_TAG_RE = Regex("(?is)<(style|script|title)\\b[^>]*>.*?</\\1\\s*>")

private const val IMG_MARKER = '￼'

private class AsterImageSpan(d: android.graphics.drawable.Drawable, val image_uri: Uri) :
    android.text.style.ImageSpan(d, android.text.style.ImageSpan.ALIGN_BOTTOM)

private fun max_image_dims(et: android.widget.EditText, intrinsic_w: Int = -1): Pair<Int, Int> {
    val available = (et.width - et.paddingLeft - et.paddingRight).takeIf { it > 0 }
        ?: (et.context.resources.displayMetrics.widthPixels - 96)
    val density = et.context.resources.displayMetrics.density
    val display_h = et.context.resources.displayMetrics.heightPixels
    val natural = if (intrinsic_w > 0) intrinsic_w else available
    val max_w = natural.coerceAtMost(available).coerceAtLeast(1)
    val max_h = (display_h * 0.6f).toInt().coerceAtLeast((160 * density).toInt())
    return max_w to max_h
}

private fun fit(intrinsic_w: Int, intrinsic_h: Int, max_w: Int, max_h: Int): Pair<Int, Int> {
    if (intrinsic_w <= 0 || intrinsic_h <= 0) return max_w to (max_w / 2).coerceAtLeast(1)
    val ratio = intrinsic_h.toFloat() / intrinsic_w
    var w = max_w
    var h = (w * ratio).toInt()
    if (h > max_h) {
        h = max_h
        w = (h / ratio).toInt().coerceAtLeast(1)
    }
    return w to h.coerceAtLeast(1)
}

private fun apply_image_span_placeholder(et: android.widget.EditText, marker_pos: Int, uri: Uri) {
    val text = et.text ?: return
    if (marker_pos < 0 || marker_pos >= text.length) return
    if (text[marker_pos] != IMG_MARKER) return
    val (max_w, max_h) = max_image_dims(et)
    val (w, h) = fit(2, 1, max_w, max_h)
    val placeholder = android.graphics.drawable.ColorDrawable(0x22888888)
    placeholder.setBounds(0, 0, w, h)
    val span = AsterImageSpan(placeholder, uri)
    text.setSpan(span, marker_pos, marker_pos + 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    et.invalidate()
}

private fun load_image_span_async(et: android.widget.EditText, uri: Uri) {
    val ctx = et.context
    val request = coil.request.ImageRequest.Builder(ctx)
        .data(uri)
        .target(
            onSuccess = { drawable ->
                val text = et.text ?: return@target
                val spans = text.getSpans(0, text.length, AsterImageSpan::class.java)
                val match = spans.firstOrNull { it.image_uri == uri } ?: return@target
                val start = text.getSpanStart(match)
                val end = text.getSpanEnd(match)
                if (start < 0 || end < 0 || end > text.length) return@target
                val (max_w, max_h) = max_image_dims(et, drawable.intrinsicWidth)
                val (w, h) = fit(drawable.intrinsicWidth, drawable.intrinsicHeight, max_w, max_h)
                drawable.setBounds(0, 0, w, h)
                text.removeSpan(match)
                val new_span = AsterImageSpan(drawable, uri)
                text.setSpan(new_span, start, end, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                val owner = et as? RichBodyEditText
                owner?.suspend_text_watcher = true
                val sel = et.selectionStart
                et.setText(text as CharSequence, android.widget.TextView.BufferType.EDITABLE)
                et.setSelection(sel.coerceIn(0, et.text?.length ?: 0))
                owner?.suspend_text_watcher = false
                et.invalidate()
            },
        )
        .build()
    coil.Coil.imageLoader(ctx).enqueue(request)
}

internal const val format_menu_item_id = 0x00A57E01

internal class RichBodyEditText(context: android.content.Context) : android.widget.EditText(context) {
    var on_image_received: ((Uri) -> Unit)? = null
    var on_paste_clipboard: (() -> Boolean)? = null
    var on_selection_changed: ((Int, Int) -> Unit)? = null
    var on_format_requested: (() -> Unit)? = null
    var suspend_text_watcher: Boolean = false

    init {
        customSelectionActionModeCallback = object : android.view.ActionMode.Callback {
            override fun onCreateActionMode(mode: android.view.ActionMode, menu: android.view.Menu): Boolean {
                menu.add(
                    android.view.Menu.NONE,
                    format_menu_item_id,
                    0,
                    context.getString(R.string.format),
                ).setShowAsAction(
                    android.view.MenuItem.SHOW_AS_ACTION_ALWAYS or
                        android.view.MenuItem.SHOW_AS_ACTION_WITH_TEXT,
                )
                return true
            }

            override fun onPrepareActionMode(mode: android.view.ActionMode, menu: android.view.Menu): Boolean = false

            override fun onActionItemClicked(mode: android.view.ActionMode, item: android.view.MenuItem): Boolean {
                if (item.itemId != format_menu_item_id) return false
                val picked_start = selectionStart
                val picked_end = selectionEnd
                on_format_requested?.invoke()
                mode.finish()
                val length = text?.length ?: 0
                if (picked_start in 0..length && picked_end in 0..length) setSelection(picked_start, picked_end)
                return true
            }

            override fun onDestroyActionMode(mode: android.view.ActionMode) {}
        }
    }

    override fun onSelectionChanged(selStart: Int, selEnd: Int) {
        super.onSelectionChanged(selStart, selEnd)
        on_selection_changed?.invoke(selStart, selEnd)
    }

    private fun maybe_delete_selected_image(): Boolean {
        val text = this.text ?: return false
        val s = selectionStart
        val e = selectionEnd
        if (s == e || s !in 0 until text.length || e != s + 1) return false
        if (text[s] != IMG_MARKER) return false
        val spans = text.getSpans(s, s + 1, AsterImageSpan::class.java)
        if (spans.isEmpty()) return false
        val ds = if (s > 0 && text[s - 1] == '\n') s - 1 else s
        val de = if (e < text.length && text[e] == '\n') e + 1 else e
        text.delete(ds, de)
        return true
    }

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        val ic = super.onCreateInputConnection(outAttrs) ?: return null
        EditorInfoCompat.setContentMimeTypes(
            outAttrs,
            arrayOf("image/*", "image/png", "image/jpeg", "image/gif", "image/webp"),
        )
        val callback = InputConnectionCompat.OnCommitContentListener { info, flags, _ ->
            val grant = (flags and InputConnectionCompat.INPUT_CONTENT_GRANT_READ_URI_PERMISSION) != 0
            if (grant) {
                runCatching { info.requestPermission() }.getOrElse { return@OnCommitContentListener false }
            }
            on_image_received?.invoke(info.contentUri)
            true
        }
        val wrapped = object : android.view.inputmethod.InputConnectionWrapper(ic, true) {
            override fun sendKeyEvent(event: android.view.KeyEvent): Boolean {
                if (event.action == android.view.KeyEvent.ACTION_DOWN &&
                    event.keyCode == android.view.KeyEvent.KEYCODE_DEL &&
                    maybe_delete_selected_image()
                ) return true
                return super.sendKeyEvent(event)
            }
            override fun deleteSurroundingText(before: Int, after: Int): Boolean {
                if (maybe_delete_selected_image()) return true
                return super.deleteSurroundingText(before, after)
            }
            override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
                if (text.isNullOrEmpty() && maybe_delete_selected_image()) return true
                return super.commitText(text, newCursorPosition)
            }
        }
        @Suppress("DEPRECATION")
        return InputConnectionCompat.createWrapper(wrapped, outAttrs, callback)
    }

    override fun onTextContextMenuItem(id: Int): Boolean {
        if (id == android.R.id.paste || id == android.R.id.pasteAsPlainText) {
            if (on_paste_clipboard?.invoke() == true) return true
        }
        if (id == android.R.id.paste && paste_html_with_line_breaks()) return true
        return super.onTextContextMenuItem(id)
    }

    private fun paste_html_with_line_breaks(): Boolean {
        val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
            as? android.content.ClipboardManager ?: return false
        val clip = cm.primaryClip ?: return false
        val pasted = android.text.SpannableStringBuilder()
        for (i in 0 until clip.itemCount) {
            val item = clip.getItemAt(i)
            if (item.htmlText.isNullOrEmpty()) return false
            val plain = item.text?.toString() ?: return false
            if (pasted.isNotEmpty()) pasted.append('\n')
            pasted.append(merge_paste_line_breaks(item.coerceToStyledText(context), plain))
        }
        if (pasted.isEmpty()) return false
        val editable = text ?: return false
        val start = minOf(selectionStart, selectionEnd).coerceIn(0, editable.length)
        val end = maxOf(selectionStart, selectionEnd).coerceIn(0, editable.length)
        editable.replace(start, end, pasted)
        setSelection((start + pasted.length).coerceAtMost(editable.length))
        return true
    }

    override fun onTouchEvent(event: android.view.MotionEvent): Boolean {
        if (event.action == android.view.MotionEvent.ACTION_UP) {
            val text = this.text
            val layout = this.layout
            if (text != null && layout != null) {
                val x = event.x.toInt() - totalPaddingLeft + scrollX
                val y = event.y.toInt() - totalPaddingTop + scrollY
                val line = layout.getLineForVertical(y)
                val offset = layout.getOffsetForHorizontal(line, x.toFloat())
                val candidates = intArrayOf(offset, offset - 1).filter { it in 0 until text.length }
                for (cand in candidates) {
                    if (text[cand] != IMG_MARKER) continue
                    val spans = text.getSpans(cand, cand + 1, AsterImageSpan::class.java)
                    if (spans.isEmpty()) continue
                    requestFocus()
                    setSelection(cand, cand + 1)
                    return true
                }
            }
        }
        return super.onTouchEvent(event)
    }
}

private fun iso_to_epoch_ms(raw: String?): Long? {
    val trimmed = raw?.trim().orEmpty()
    if (trimmed.isEmpty()) return null
    return runCatching { java.time.OffsetDateTime.parse(trimmed).toInstant() }
        .recoverCatching { java.time.Instant.parse(trimmed) }
        .getOrNull()
        ?.toEpochMilli()
}

@Composable
private fun compose_status_banner(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    text: String,
    change_label: String,
    on_change: () -> Unit,
    on_cancel: () -> Unit,
    test_tag: String,
) {
    val colors = AsterMaterial.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = AsterSpacing.lg, vertical = AsterSpacing.sm)
            .acrylic(colors, AsterShapes.island, colors.bg_secondary)
            .clickable { on_change() }
            .padding(start = AsterSpacing.md, end = AsterSpacing.xs, top = 6.dp, bottom = 6.dp)
            .testTag(test_tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = colors.accent_blue,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(AsterSpacing.sm))
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = colors.text_primary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = change_label,
            style = MaterialTheme.typography.labelLarge,
            color = colors.accent_blue,
            maxLines = 1,
            modifier = Modifier
                .clip(SquircleShape(AsterRadius.sm))
                .clickable { on_change() }
                .padding(horizontal = AsterSpacing.sm, vertical = 6.dp),
        )
        Icon(
            imageVector = TablerIcons.X,
            contentDescription = stringResource(R.string.cancel),
            tint = colors.text_muted,
            modifier = Modifier
                .size(32.dp)
                .clip(SquircleShape(AsterRadius.sm))
                .clickable { on_cancel() }
                .padding(7.dp),
        )
    }
}

internal const val max_saved_text_chars = 50_000

internal fun bounded_saved_text(value: String): String? = value.takeIf { it.length <= max_saved_text_chars }

private val bounded_text_saver = androidx.compose.runtime.saveable.Saver<androidx.compose.runtime.MutableState<String>, String>(
    save = { bounded_saved_text(it.value) },
    restore = { androidx.compose.runtime.mutableStateOf(it) },
)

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


package org.astermail.android.ui.mail

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import compose.icons.TablerIcons
import compose.icons.tablericons.ChevronDown
import org.astermail.android.R
import org.astermail.android.billing.PlanLimitsViewModel
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterShapes
import org.astermail.android.design.AsterSpacing
import org.astermail.android.design.acrylic
import org.astermail.android.design.components.AsterCompactButton
import org.astermail.android.design.components.aster_menu
import org.astermail.android.design.components.aster_menu_item
import org.astermail.android.mail.invite.attendee_response
import org.astermail.android.mail.invite.build_invite_identity
import org.astermail.android.mail.invite.event_status
import org.astermail.android.mail.invite.format_invite_range
import org.astermail.android.mail.invite.is_itip_attachment
import org.astermail.android.mail.invite.invite_card_input
import org.astermail.android.mail.invite.invite_card_view_model
import org.astermail.android.mail.invite.invite_date_badge
import org.astermail.android.mail.invite.invite_guest
import org.astermail.android.mail.invite.invite_heading
import org.astermail.android.mail.invite.invite_identity_address
import org.astermail.android.mail.invite.invite_load_state
import org.astermail.android.mail.invite.invite_reply_choices
import org.astermail.android.mail.invite.reply_identity_for
import org.astermail.android.mail.invite.invite_response_label
import org.astermail.android.mail.invite.invite_sender_type
import org.astermail.android.mail.invite.itip_js_trim
import org.astermail.android.mail.invite.itip_method
import org.astermail.android.mail.invite.view
import org.astermail.android.settings.shared_settings_view_model
import org.astermail.android.ui.compose.is_catch_all_unlocked

private val invite_choices = listOf(
    attendee_response.accepted to R.string.itip_invite_yes,
    attendee_response.tentative to R.string.itip_invite_maybe,
    attendee_response.declined to R.string.itip_invite_no,
)

@Composable
private fun invite_guest_color(response: String): Color {
    val colors = AsterMaterial.colors
    return when (response) {
        attendee_response.accepted -> colors.success
        attendee_response.tentative -> colors.warning
        attendee_response.declined -> colors.danger
        else -> colors.text_muted
    }
}

@Composable
internal fun invite_card(msg: ThreadMessage, my_email: String, sender_identity_mismatch: Boolean) {
    val candidate = remember(msg.id, msg.body, msg.body_html, msg.attachments) {
        msg.attachments.any { is_itip_attachment(it.filename, it.content_type) }
    }
    if (candidate) invite_card_body(msg, my_email, sender_identity_mismatch)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun invite_card_body(msg: ThreadMessage, my_email: String, sender_identity_mismatch: Boolean) {
    val vm: invite_card_view_model = hiltViewModel(key = "invite_${msg.id}")
    val settings_vm = shared_settings_view_model()
    val settings by settings_vm.state.collectAsStateWithLifecycle()
    val plan_vm: PlanLimitsViewModel = hiltViewModel()
    val plan by plan_vm.state.collectAsStateWithLifecycle()
    val catch_all_enabled = is_catch_all_unlocked(plan.limits)
    val identity = remember(
        my_email,
        settings.user?.display_name,
        settings.aliases,
        settings.custom_domain_addresses,
        settings.ghost_aliases,
        settings.domains,
        catch_all_enabled,
        settings.aliases_settled,
        settings.custom_domain_addresses_settled,
        settings.ghost_aliases_settled,
    ) {
        val addresses = buildList {
            settings.aliases.filter { !it.decryption_failed }.forEach {
                add(invite_identity_address(it.address, invite_sender_type.alias, it.can_send, it.alias_address_hash, it.encrypted_display_name))
            }
            settings.custom_domain_addresses.filter { !it.decryption_failed }.forEach {
                add(invite_identity_address(it.address, invite_sender_type.domain, it.can_send, it.local_part_hash, it.encrypted_display_name))
            }
            settings.ghost_aliases.filter { !it.decryption_failed && it.decrypted_address.contains('@') }.forEach {
                add(invite_identity_address(it.decrypted_address, invite_sender_type.ghost, it.can_send, it.alias_address_hash, null))
            }
        }
        build_invite_identity(
            my_email = my_email,
            my_display_name = settings.user?.display_name,
            addresses = addresses,
            catch_all_domains = settings.domains
                .filter { it.status == "active" && it.catch_all_enabled && !it.is_shared }
                .map { it.domain_name },
            catch_all_enabled = catch_all_enabled,
            identities_incomplete = !settings.aliases_settled ||
                !settings.custom_domain_addresses_settled ||
                !settings.ghost_aliases_settled ||
                settings.aliases.any { it.decryption_failed } ||
                settings.custom_domain_addresses.any { it.decryption_failed } ||
                settings.ghost_aliases.any { it.decryption_failed },
            routing_tokens = org.astermail.android.ui.compose.reaction_routing_token_map(
                aliases = settings.aliases,
                custom_domain_addresses = settings.custom_domain_addresses,
                ghost_aliases = settings.ghost_aliases,
                include_unsendable = true,
            ),
        )
    }
    SideEffect { vm.set_identity(identity) }
    val input = invite_card_input(
        email_id = msg.id,
        sender_email = msg.sender_email,
        body = msg.body,
        html = msg.body_html,
        attachments = msg.attachments,
        item_type = msg.item_type,
        is_external = msg.is_external,
        system_origin = msg.system_origin,
        dmarc_result = msg.dmarc_result,
        timestamp = msg.timestamp,
        sender_identity_mismatch = sender_identity_mismatch,
        e2e_verified = msg.e2e_verified,
        routing_token = msg.routing_token,
        recipients = listOfNotNull(extract_delivered_to(msg.raw_headers)) + msg.to_addresses + msg.cc_addresses,
    )
    LaunchedEffect(input.key, identity.self_email) {
        vm.set_identity(identity)
        vm.load(input)
    }
    val state by vm.state.collectAsStateWithLifecycle()
    val auto_add_mode = settings.preferences?.calendar_auto_add_invitations.orEmpty()
    LaunchedEffect(state.load, state.email_id, state.sender_proven, auto_add_mode, identity.self_email) {
        vm.auto_add(auto_add_mode)
    }
    if (state.load != invite_load_state.ready || state.email_id != msg.id) return
    val message = state.message ?: return
    val view = state.view(identity) ?: return
    val context = LocalContext.current
    val colors = AsterMaterial.colors

    val shown = state.event?.blob
    val title_raw = shown?.title ?: message.event.title
    val title = itip_js_trim(title_raw).ifEmpty { stringResource(R.string.itip_untitled_event) }
    val starts_at = shown?.starts_at ?: message.event.starts_at
    val ends_at = shown?.ends_at ?: message.event.ends_at
    val is_all_day = shown?.is_all_day ?: message.event.is_all_day
    val when_label = remember(starts_at, ends_at, is_all_day) { format_invite_range(context, starts_at, ends_at, is_all_day) }
    val badge = remember(starts_at) { invite_date_badge(context, starts_at) }
    val heading = stringResource(
        when (view.heading) {
            invite_heading.request -> R.string.itip_invite_card_request
            invite_heading.update -> R.string.itip_invite_card_update
            invite_heading.cancel -> R.string.itip_invite_card_cancel
            invite_heading.reply -> R.string.itip_invite_card_reply
        },
    )
    val organizer = message.organizer
    val organizer_label = when {
        view.is_self_organizer -> stringResource(R.string.itip_invite_card_you)
        organizer != null -> organizer.display_name?.let { itip_js_trim(it) }?.takeIf { it.isNotEmpty() } ?: organizer.email
        else -> null
    }
    val sender_label = msg.sender_email.ifEmpty { organizer?.email.orEmpty() }
    val busy = state.is_busy

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = AsterSpacing.md)
            .padding(bottom = AsterSpacing.sm)
            .acrylic(colors, AsterShapes.island, tint = colors.bg_card)
            .padding(horizontal = AsterSpacing.md, vertical = 12.dp)
            .testTag("invite_card"),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Column(
                modifier = Modifier
                    .widthIn(min = 44.dp)
                    .acrylic(colors, AsterShapes.item, tint = colors.bg_primary)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(badge.month.uppercase(), color = colors.accent_blue, fontSize = 11.sp, lineHeight = 13.sp, fontWeight = FontWeight.SemiBold)
                Text(badge.day, color = colors.text_primary, fontSize = 18.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.width(AsterSpacing.md))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = heading.uppercase(),
                    color = colors.text_muted,
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.semantics { heading() },
                )
                Spacer(Modifier.height(2.dp))
                FlowRow(verticalArrangement = Arrangement.Center, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = title,
                        color = colors.text_primary,
                        fontSize = 15.sp,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.SemiBold,
                        textDecoration = if (view.is_canceled) TextDecoration.LineThrough else null,
                        modifier = Modifier.testTag("invite_card_title"),
                    )
                    if (view.is_canceled) {
                        invite_chip(stringResource(R.string.itip_invite_card_canceled_chip), colors.danger)
                    } else if (state.event != null) {
                        invite_chip(stringResource(R.string.itip_invite_card_in_calendar), colors.success)
                    }
                }
                Spacer(Modifier.height(2.dp))
                Text(when_label, color = colors.text_secondary, fontSize = 13.sp, lineHeight = 18.sp)
                if (view.show_unverified) {
                    Text(
                        stringResource(R.string.itip_invite_card_unverified_sender, sender_label),
                        color = colors.warning,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        modifier = Modifier.testTag("invite_card_unverified"),
                    )
                }
                if (view.show_organizer_mismatch) {
                    Text(
                        stringResource(R.string.itip_invite_card_organizer_mismatch, sender_label, organizer?.email.orEmpty()),
                        color = colors.warning,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        modifier = Modifier.testTag("invite_card_mismatch"),
                    )
                }
            }
        }
        val link = view.meeting_link
        if (link != null) {
            Spacer(Modifier.height(AsterSpacing.sm))
            Row(verticalAlignment = Alignment.CenterVertically) {
                AsterCompactButton(
                    label = stringResource(R.string.itip_invite_card_join),
                    onClick = { open_invite_link(link) },
                    modifier = Modifier.testTag("invite_card_join"),
                )
                Spacer(Modifier.width(AsterSpacing.sm))
                Text(
                    text = android.net.Uri.parse(link).host.orEmpty(),
                    color = colors.text_muted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (view.show_location) {
            Spacer(Modifier.height(6.dp))
            Text(view.location, color = colors.text_secondary, fontSize = 13.sp, lineHeight = 18.sp)
        }
        if (organizer_label != null) {
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.itip_invite_card_organizer_label, organizer_label),
                color = colors.text_secondary,
                fontSize = 13.sp,
                lineHeight = 18.sp,
            )
        }
        if (view.guests.isNotEmpty()) {
            Spacer(Modifier.height(AsterSpacing.sm))
            Text(stringResource(R.string.itip_invite_card_guests), color = colors.text_muted, fontSize = 12.sp, lineHeight = 16.sp)
            Spacer(Modifier.height(4.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                view.guests.forEach { guest_chip(it) }
            }
        }

        state.compare_contact?.let { contact ->
            org.astermail.android.ui.safety.SafetyNumberDialog(
                email = contact,
                name = "",
                on_dismiss = vm::close_comparison,
                on_settled = vm::retry_compared_reply,
            )
        }
        state.key_review?.let { review ->
            org.astermail.android.design.components.AsterDialog(
                on_dismiss = vm::close_key_review,
                title = stringResource(key_review_title(review.is_first_file)),
                message = key_review_text(review.contact, review.fingerprint, review.is_first_file),
                footer = {
                    org.astermail.android.design.components.AsterDialogOutlineButton(
                        label = stringResource(R.string.cancel),
                        onClick = vm::close_key_review,
                    )
                    org.astermail.android.design.components.AsterDialogPrimaryButton(
                        label = stringResource(R.string.key_review_confirm),
                        onClick = vm::approve_reviewed_key,
                    )
                },
            )
        }
        val pending = state.pending_response
        Spacer(Modifier.height(AsterSpacing.sm))
        when {
            pending != null -> {
                Text(
                    stringResource(R.string.itip_invite_card_reply_confirm, sender_label, organizer?.email.orEmpty()),
                    color = colors.text_secondary,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                )
                Spacer(Modifier.height(AsterSpacing.sm))
                Row(horizontalArrangement = Arrangement.spacedBy(AsterSpacing.sm)) {
                    AsterCompactButton(
                        label = stringResource(R.string.itip_invite_card_reply_confirm_send),
                        onClick = { vm.respond(pending, confirmed = true) },
                        enabled = !busy,
                        modifier = Modifier.testTag("invite_card_confirm_send"),
                    )
                    AsterCompactButton(
                        label = stringResource(R.string.cancel),
                        onClick = { vm.cancel_pending() },
                        fill = colors.bg_primary,
                        content_color = colors.text_primary,
                        modifier = Modifier.testTag("invite_card_confirm_cancel"),
                    )
                }
            }
            message.method == itip_method.request && view.can_respond -> {
                val reply_identity = state.reply_identity_for(identity)
                val can_answer = !busy && reply_identity?.blocked != true
                Text(stringResource(R.string.itip_invite_your_response), color = colors.text_muted, fontSize = 12.sp, lineHeight = 16.sp)
                Spacer(Modifier.height(4.dp))
                if (reply_identity != null) {
                    invite_reply_from_row(
                        address = reply_identity.reply_email.takeUnless { reply_identity.blocked },
                        options = invite_reply_choices(identity.options),
                        enabled = !busy,
                        on_choose = vm::choose_sender,
                    )
                    Spacer(Modifier.height(4.dp))
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(AsterSpacing.sm), verticalArrangement = Arrangement.spacedBy(AsterSpacing.sm)) {
                    invite_choices.forEach { (response, label) ->
                        val selected = view.own_response == response
                        AsterCompactButton(
                            label = stringResource(label),
                            onClick = { vm.respond(response) },
                            enabled = can_answer,
                            fill = if (selected) colors.accent_blue else colors.bg_primary,
                            content_color = if (selected) colors.on_accent else colors.text_primary,
                            modifier = Modifier.testTag("invite_card_$response"),
                        )
                    }
                    if (state.calendar_ok && state.event == null && view.own_response == null) {
                        AsterCompactButton(
                            label = stringResource(R.string.itip_invite_card_add),
                            onClick = { vm.respond(null) },
                            enabled = !busy,
                            fill = colors.bg_primary,
                            content_color = colors.text_primary,
                            modifier = Modifier.testTag("invite_card_add"),
                        )
                    }
                }
                if (state.calendar_note) {
                    Spacer(Modifier.height(4.dp))
                    Text(stringResource(R.string.itip_invite_card_calendar_failed), color = colors.warning, fontSize = 12.sp, lineHeight = 16.sp)
                }
            }
            message.method == itip_method.request && !view.foreign_update -> {
                Text(stringResource(R.string.itip_invite_card_organizer_self), color = colors.text_muted, fontSize = 12.sp, lineHeight = 16.sp)
            }
            view.foreign_update -> {
                Text(
                    stringResource(R.string.itip_invite_card_update_unmatched),
                    color = colors.warning,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    modifier = Modifier.testTag("invite_card_foreign_update"),
                )
            }
            message.method == itip_method.cancel && view.target != null -> {
                val event = state.event
                val show_sync = if (event != null) event.blob.status != event_status.cancelled else !view.instance_cancelled
                Row(horizontalArrangement = Arrangement.spacedBy(AsterSpacing.sm)) {
                    if (show_sync) {
                        AsterCompactButton(
                            label = stringResource(R.string.itip_invite_card_mark_canceled),
                            onClick = { vm.cancel_sync() },
                            enabled = !busy,
                            fill = colors.bg_primary,
                            content_color = colors.text_primary,
                            modifier = Modifier.testTag("invite_card_cancel_sync"),
                        )
                    }
                    if (event != null) {
                        AsterCompactButton(
                            label = stringResource(R.string.itip_invite_card_remove_canceled),
                            onClick = { vm.remove() },
                            enabled = !busy,
                            fill = colors.danger,
                            content_color = colors.on_accent,
                            modifier = Modifier.testTag("invite_card_remove"),
                        )
                    }
                }
            }
            message.method == itip_method.reply && state.reply_note != null -> {
                val note = state.reply_note
                if (note != null) {
                    Text(stringResource(note), color = colors.text_secondary, fontSize = 12.sp, lineHeight = 16.sp, modifier = Modifier.testTag("invite_card_reply_note"))
                }
            }
        }
    }
}

@Composable
internal fun invite_reply_from_row(
    address: String?,
    options: List<String>,
    enabled: Boolean,
    on_choose: (String) -> Unit,
) {
    val colors = AsterMaterial.colors
    var expanded by remember { mutableStateOf(false) }
    val selectable = options.size > 1 || address == null
    val text_color = if (address == null) colors.warning else colors.text_secondary
    Box {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .clickable(enabled = enabled && selectable) { expanded = true }
                .padding(vertical = 4.dp)
                .testTag("invite_card_reply_from"),
        ) {
            Text(
                text = if (address == null) {
                    stringResource(R.string.itip_invite_card_choose_from)
                } else {
                    stringResource(R.string.itip_invite_card_reply_from, address)
                },
                color = text_color,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (selectable) {
                Spacer(Modifier.width(4.dp))
                Icon(
                    imageVector = TablerIcons.ChevronDown,
                    contentDescription = null,
                    tint = text_color,
                    modifier = Modifier.size(16.dp).testTag("invite_card_reply_from_chevron"),
                )
            }
        }
        aster_menu(expanded = expanded, on_dismiss = { expanded = false }) {
            options.forEach { option ->
                aster_menu_item(
                    label = option,
                    on_click = {
                        expanded = false
                        on_choose(option)
                    },
                    selected = option == address,
                )
            }
        }
    }
}

@Composable
private fun invite_chip(label: String, color: Color) {
    Text(
        text = label,
        color = color,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(top = 3.dp),
    )
}

@Composable
private fun guest_chip(guest: invite_guest) {
    val colors = AsterMaterial.colors
    val name = if (guest.is_self) {
        stringResource(R.string.itip_invite_card_you)
    } else {
        guest.display_name?.let { itip_js_trim(it) }?.takeIf { it.isNotEmpty() } ?: guest.email
    }
    val status = stringResource(invite_response_label(guest.response))
    Row(
        modifier = Modifier
            .acrylic(colors, AsterShapes.pill, tint = colors.bg_primary)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(7.dp).background(invite_guest_color(guest.response), CircleShape))
        Spacer(Modifier.width(6.dp))
        Text(
            text = name,
            color = colors.text_primary,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .widthIn(max = 200.dp)
                .semantics { stateDescription = status },
        )
    }
}

private fun open_invite_link(link: String) {
    org.astermail.android.mail.invite.safe_http_url(link)?.let { open_mail_link(it) }
}

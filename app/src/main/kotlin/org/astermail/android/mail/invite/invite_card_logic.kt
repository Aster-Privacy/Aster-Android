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


package org.astermail.android.mail.invite

import kotlinx.coroutines.CancellationException
import org.astermail.android.mail.is_aster_domain_sender

enum class invite_heading { request, update, cancel, reply }

enum class invite_toast_kind {
    save_failed,
    added,
    declined,
    removed,
    reply_sent,
    calendar_failed,
    reply_address_unavailable,
    reply_send_failed,
}

data class invite_guest(
    val email: String,
    val display_name: String?,
    val is_self: Boolean,
    val response: String,
)

data class invite_view(
    val is_self_organizer: Boolean,
    val guests: List<invite_guest>,
    val own_response: String?,
    val can_respond: Boolean,
    val target: invite_stored_event?,
    val foreign_update: Boolean,
    val show_unverified: Boolean,
    val show_organizer_mismatch: Boolean,
    val confirm_before_reply: Boolean,
    val instance_cancelled: Boolean,
    val is_canceled: Boolean,
    val heading: invite_heading,
    val location: String,
    val show_location: Boolean,
    val meeting_link: String?,
    val trusted_sender: String?,
)

data class invite_view_input(
    val message: itip_message,
    val event: invite_stored_event?,
    val series: invite_stored_event?,
    val provenance: invite_provenance,
    val is_own_copy: Boolean,
    val stored_answer: invite_answer?,
    val optimistic: String?,
    val sender_email: String?,
    val self_email: String,
    val own: invite_own_addresses,
)

fun invite_trusted_sender(provenance: invite_provenance, sender_email: String?): String? =
    if (provenance.trusted) sender_email?.takeIf { it.isNotEmpty() } else null

fun invite_sender_proven(e2e_verified: Boolean, is_external: Boolean, sender_email: String?): Boolean =
    e2e_verified || (is_external && !is_aster_domain_sender(sender_email.orEmpty()))

fun invite_proven_sender(state: invite_card_state): String? =
    if (state.sender_proven) invite_trusted_sender(state.provenance, state.sender_email) else null

fun invite_self_email(value: String?): String = itip_js_trim(value ?: "").lowercase()

fun derive_invite_view(input: invite_view_input): invite_view {
    val message = input.message
    val event = input.event
    val series = input.series
    val self_email = input.self_email
    val own = input.own
    val trusted_sender = invite_trusted_sender(input.provenance, input.sender_email)
    val organizer = message.organizer
    val is_self_organizer = when {
        organizer != null -> own.is_own(organizer.email, self_email)
        event != null -> is_event_organizer(event.blob, self_email, own)
        else -> false
    }
    val event_attendees = event?.blob?.attendees.orEmpty()
    val attendees = (if (event_attendees.isNotEmpty()) event_attendees else message.attendees).filter { !it.is_organizer }
    val event_response = event_attendees.firstOrNull { !it.is_organizer && own.is_own(it.email, self_email) }?.response
    val remembered = input.stored_answer?.takeIf { it.sequence >= message.sequence }?.response
    val own_response = input.optimistic
        ?: event_response?.takeIf { it != attendee_response.needs_action }
        ?: remembered
    val self_is_guest = attendees.any { own.is_own(it.email, self_email) }
    val has_organizer = organizer != null || (event ?: series)?.let { stored_organizer_email(it.blob) } != null
    val can_respond = has_organizer && (!is_self_organizer || self_is_guest)
    val target = event ?: series
    val is_reply = message.method == itip_method.reply
    val foreign_update = target != null && !is_reply && !update_from_organizer(message, target.blob, trusted_sender)
    val show_unverified = !input.provenance.trusted && !is_reply && !(input.is_own_copy && is_self_organizer)
    val organizer_mismatch = !is_reply && !input.is_own_copy && organizer != null &&
        organizer_differs_from_sender(message, input.sender_email, self_email, own)
    val confirm_before_reply = organizer_mismatch && organizer != null && !own.is_own(organizer.email, self_email)
    val recurrence_id = message.recurrence_id
    val instance_cancelled = event == null && series != null && recurrence_id != null &&
        recurrence_id in series.blob.recurrence_exceptions
    val is_canceled = message.method == itip_method.cancel || event?.blob?.status == event_status.cancelled
    val heading = when {
        message.method == itip_method.cancel -> invite_heading.cancel
        is_reply -> invite_heading.reply
        message.sequence > 0 -> invite_heading.update
        else -> invite_heading.request
    }
    val meeting_link = find_meeting_link(message.event.conference_url, message.event.location, message.event.description)
    val location = itip_js_trim(message.event.location)
    val guests = attendees.map {
        val is_self = own.is_own(it.email, self_email)
        invite_guest(
            email = it.email,
            display_name = it.display_name,
            is_self = is_self,
            response = if (is_self && message.method == itip_method.request && own_response != null) own_response else it.response,
        )
    }
    return invite_view(
        is_self_organizer = is_self_organizer,
        guests = guests,
        own_response = own_response,
        can_respond = can_respond,
        target = target,
        foreign_update = foreign_update,
        show_unverified = show_unverified,
        show_organizer_mismatch = organizer_mismatch && !show_unverified,
        confirm_before_reply = confirm_before_reply,
        instance_cancelled = instance_cancelled,
        is_canceled = is_canceled,
        heading = heading,
        location = location,
        show_location = location.isNotEmpty() && location != meeting_link,
        meeting_link = meeting_link,
        trusted_sender = trusted_sender,
    )
}

fun invite_reply_addresses(message: itip_message, event: invite_stored_event?): List<String?> =
    (event?.blob?.attendees.orEmpty() + message.attendees).filter { !it.is_organizer }.map { it.email }

data class invite_reply_request(
    val event: itip_event,
    val organizer: itip_party,
    val attendee: itip_party,
    val sender: invite_reply_sender?,
    val response: String,
    val sequence: Int,
)

data class invite_respond_outcome(
    val toast: invite_toast_kind?,
    val event: invite_stored_event?,
    val replace_event: Boolean,
    val roll_back: Boolean,
    val remembered: String?,
    val calendar_note: Boolean,
    val failure: Throwable? = null,
)

suspend fun <T> invite_guard(block: suspend () -> T): T? = try {
    block()
} catch (t: CancellationException) {
    throw t
} catch (_: Throwable) {
    null
}

class invite_respond_request(
    val next: String?,
    val message: itip_message,
    val event: invite_stored_event?,
    val series: invite_stored_event?,
    val previous: String?,
    val identity: invite_reply_identity,
    val self_email: String,
    val own: invite_own_addresses,
    val trusted_sender: String?,
    val calendar_ok: Boolean,
)

suspend fun run_invite_respond(
    request: invite_respond_request,
    store: invite_store?,
    send: suspend (invite_reply_request) -> Boolean,
    remember: suspend (String) -> Unit,
): invite_respond_outcome {
    val next = request.next
    val message = request.message
    val identity = request.identity
    val saved = if (request.calendar_ok && store != null) {
        invite_guard {
            store.save_request_response(
                message,
                identity.attendee_email,
                next,
                request.event,
                request.trusted_sender,
                request.series,
            )
        }
    } else {
        null
    }
    if (next == null) {
        if (saved == null) return invite_respond_outcome(invite_toast_kind.save_failed, null, false, false, null, false)
        return invite_respond_outcome(invite_toast_kind.added, saved.event, true, false, null, false)
    }
    val organizer_email = message.organizer?.email ?: saved?.event?.blob?.organizer_email ?: ""
    val needs_reply = organizer_email.isNotEmpty() && !request.own.is_own(organizer_email, request.self_email)
    if (!needs_reply) {
        if (saved == null) return invite_respond_outcome(invite_toast_kind.save_failed, null, false, true, null, false)
        remember(next)
        val toast = if (next == attendee_response.declined) invite_toast_kind.declined else invite_toast_kind.added
        return invite_respond_outcome(toast, saved.event, true, false, next, false)
    }
    val reply_event = saved?.event?.to_itip_event()
        ?: message.to_itip_event(message_attendees(message, identity.attendee_email, next))
    val sequence = if (saved != null) saved.event.blob.sequence ?: 0 else message.sequence
    val organizer = message.organizer?.let { itip_party(it.email, it.display_name) } ?: itip_party(organizer_email, null)
    var failure: Throwable? = null
    val sent = if (identity.blocked) {
        false
    } else {
        try {
            send(
                invite_reply_request(
                    event = reply_event,
                    organizer = organizer,
                    attendee = itip_party(identity.reply_email, identity.display_name),
                    sender = identity.sender,
                    response = next,
                    sequence = sequence,
                ),
            )
        } catch (t: CancellationException) {
            throw t
        } catch (t: Throwable) {
            failure = t
            false
        }
    }
    if (!sent) {
        val toast = if (identity.blocked) invite_toast_kind.reply_address_unavailable else invite_toast_kind.reply_send_failed
        if (saved != null && store != null && saved.created) {
            invite_guard { store.remove_event(saved.event) }
            return invite_respond_outcome(toast, null, false, true, null, false, failure)
        }
        if (saved != null && store != null) {
            val restored = invite_guard {
                store.set_own_response(saved.event, identity.attendee_email, request.previous ?: attendee_response.needs_action)
            }
            return invite_respond_outcome(toast, restored ?: request.event, true, true, null, false, failure)
        }
        return invite_respond_outcome(toast, null, false, true, null, false, failure)
    }
    remember(next)
    val calendar_missed = request.calendar_ok && saved == null
    val toast = if (calendar_missed) invite_toast_kind.calendar_failed else invite_toast_kind.reply_sent
    return invite_respond_outcome(toast, saved?.event, saved != null, false, next, calendar_missed)
}

const val invite_auto_add_always = "always"

fun invite_should_auto_add(mode: String, state: invite_card_state, context: invite_identity_context): Boolean {
    if (mode != invite_auto_add_always || state.load != invite_load_state.ready) return false
    if (!state.sender_proven || !state.calendar_ok || state.is_own_copy || state.event != null || state.stored_answer != null) return false
    val message = state.message ?: return false
    if (message.method != itip_method.request || message.uid.isNullOrEmpty() || message.organizer == null) return false
    val view = state.view(context) ?: return false
    return view.trusted_sender != null &&
        !view.is_self_organizer &&
        !view.is_canceled &&
        !view.instance_cancelled &&
        !view.foreign_update &&
        !view.show_organizer_mismatch &&
        message.event.status != event_status.cancelled
}

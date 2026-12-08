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

import java.time.ZoneOffset

const val max_series_exceptions = 500

data class invite_stored_event(
    val id: String,
    val calendar_id: String,
    val version: Long?,
    val blob: event_blob,
)

data class invite_calendar_info(
    val id: String,
    val is_default: Boolean,
)

interface invite_calendar_backend {
    suspend fun events(): List<invite_stored_event>
    suspend fun event(id: String): invite_stored_event?
    suspend fun calendars(): List<invite_calendar_info>
    suspend fun create(calendar_id: String, blob: event_blob): invite_stored_event?
    suspend fun update(event: invite_stored_event, blob: event_blob): invite_stored_event?
    suspend fun delete(event: invite_stored_event): Boolean
}

fun invite_stored_event.to_itip_event(): itip_event = itip_event(
    id = id,
    recurrence_master_id = null,
    title = blob.title,
    description = blob.description,
    location = blob.location,
    starts_at = blob.starts_at,
    ends_at = blob.ends_at,
    is_all_day = blob.is_all_day,
    status = blob.status,
    availability = blob.availability,
    visibility = blob.visibility,
    conference_url = blob.conference_url,
    reminder_minutes = blob.reminder_minutes,
    attendees = blob.attendees,
    recurrence = blob.recurrence,
    recurrence_exceptions = blob.recurrence_exceptions,
    uid = blob.uid,
    recurrence_id = blob.recurrence_id,
)

fun itip_message.to_itip_event(attendees: List<calendar_attendee>): itip_event = itip_event(
    id = "",
    recurrence_master_id = null,
    title = event.title,
    description = event.description,
    location = event.location,
    starts_at = event.starts_at,
    ends_at = event.ends_at,
    is_all_day = event.is_all_day,
    status = if (method == itip_method.cancel) event_status.cancelled else event.status,
    availability = event.availability,
    visibility = event.visibility,
    conference_url = event.conference_url,
    reminder_minutes = event.reminder_minutes,
    attendees = attendees,
    recurrence = if (recurrence_id != null) null else event.recurrence,
    recurrence_exceptions = if (recurrence_id != null) emptyList() else event.recurrence_exceptions,
    uid = uid,
    recurrence_id = recurrence_id,
)

fun message_attendees(message: itip_message, self_email: String, response: String?): List<calendar_attendee> {
    val seen = HashSet<String>()
    val result = ArrayList<calendar_attendee>()
    fun push(attendee: calendar_attendee) {
        val key = itip_js_trim(attendee.email).lowercase()
        if (key.isEmpty() || !seen.add(key)) return
        result.add(attendee)
    }
    message.organizer?.let { push(it.copy(is_organizer = true)) }
    message.attendees.forEach { push(it) }
    if (self_email.isNotEmpty() && self_email.lowercase() !in seen) {
        push(calendar_attendee(email = self_email, display_name = null, response = attendee_response.needs_action, is_organizer = false))
    }
    if (response == null) return result
    return result.map { if (same_address(it.email, self_email)) it.copy(response = response) else it }
}

private fun same_recurrence_id(a: String?, b: String?): Boolean = (a ?: "") == (b ?: "")

class invite_store(
    private val backend: invite_calendar_backend,
    private val own: invite_own_addresses,
) {
    suspend fun find_event_by_uid(
        uid: String,
        recurrence_id: String?,
        near: String,
        organizer_email: String?,
    ): invite_stored_event? {
        if (itip_parse_date(near, ZoneOffset.UTC) == null) return null
        val matches = backend.events().filter {
            it.blob.trashed_at.isNullOrEmpty() && it.blob.uid == uid && same_recurrence_id(it.blob.recurrence_id, recurrence_id)
        }
        if (matches.isEmpty()) return null
        fun rank(event: invite_stored_event): Int {
            val known = stored_organizer_email(event.blob)
            val organizer_match = organizer_email != null && known != null && same_address(known, organizer_email)
            return (if (organizer_match) 2 else 0) + 1
        }
        return matches.sortedWith(
            compareByDescending<invite_stored_event> { rank(it) }.thenByDescending { it.blob.sequence ?: 0 },
        ).first()
    }

    suspend fun find_message_event(message: itip_message): invite_stored_event? {
        val uid = message.uid?.takeIf { it.isNotEmpty() } ?: return null
        return find_event_by_uid(uid, message.recurrence_id, message.event.starts_at, message.organizer?.email)
    }

    suspend fun find_series_master(message: itip_message): invite_stored_event? {
        val uid = message.uid?.takeIf { it.isNotEmpty() } ?: return null
        if (message.recurrence_id.isNullOrEmpty()) return null
        val master = find_event_by_uid(uid, null, message.event.starts_at, message.organizer?.email)
        return master?.takeIf { it.blob.recurrence != null }
    }

    private suspend fun default_calendar_id(): String? {
        val calendars = backend.calendars()
        return (calendars.firstOrNull { it.is_default } ?: calendars.firstOrNull())?.id
    }

    private suspend fun current_event(event: invite_stored_event): invite_stored_event? {
        val current = backend.event(event.id) ?: return null
        return current.takeIf { it.blob.trashed_at.isNullOrEmpty() }
    }

    private fun with_exception(master: invite_stored_event, recurrence_id: String): event_blob? {
        val exceptions = master.blob.recurrence_exceptions
        if (recurrence_id in exceptions || exceptions.size >= max_series_exceptions) return null
        return master.blob.copy(recurrence_exceptions = exceptions + recurrence_id)
    }

    private suspend fun kept_exceptions(incoming: List<String>, previous: invite_stored_event?): List<String> {
        val uid = previous?.blob?.uid?.takeIf { it.isNotEmpty() } ?: return incoming
        val overridden = backend.events()
            .filter {
                it.blob.trashed_at.isNullOrEmpty() && it.blob.uid == uid &&
                    it.blob.recurrence_id != null && it.id != previous.id
            }
            .mapNotNull { it.blob.recurrence_id }
            .toSet()
        val merged = incoming.toMutableList()
        for (value in previous.blob.recurrence_exceptions) {
            if (value in overridden && value !in merged) merged.add(value)
        }
        return merged.take(max_series_exceptions)
    }

    suspend fun message_to_draft(
        message: itip_message,
        attendees: List<calendar_attendee>,
        previous: invite_stored_event?,
        trusted: Boolean = true,
        self_email: String = "",
    ): event_blob {
        val entry = message.event
        val base = previous?.blob
        val is_instance = message.recurrence_id != null
        val kept_attendees = attendees.map { attendee ->
            val prior = base?.attendees?.firstOrNull { same_address(it.email, attendee.email) }
            val claimed = if (!trusted && attendee.is_organizer && own.is_own(attendee.email, self_email)) {
                attendee.copy(is_organizer = false)
            } else {
                attendee
            }
            if (!prior?.responded_at.isNullOrEmpty() && claimed.responded_at.isNullOrEmpty()) {
                claimed.copy(responded_at = prior?.responded_at)
            } else {
                claimed
            }
        }
        val organizer_email = if (trusted) {
            message.organizer?.email ?: base?.organizer_email
        } else {
            base?.organizer_email
        }
        return event_blob(
            title = entry.title,
            description = entry.description,
            location = entry.location,
            starts_at = entry.starts_at,
            ends_at = entry.ends_at,
            is_all_day = entry.is_all_day,
            status = if (message.method == itip_method.cancel) event_status.cancelled else entry.status,
            availability = entry.availability,
            visibility = entry.visibility,
            event_kind = base?.event_kind ?: event_kind.default,
            working_location = null,
            color = base?.color,
            conference_url = entry.conference_url,
            guests_can_modify = false,
            guests_can_invite = base?.guests_can_invite ?: true,
            guests_can_see_guests = base?.guests_can_see_guests ?: true,
            attendees = kept_attendees,
            tags = base?.tags ?: emptyList(),
            reminder_minutes = base?.reminder_minutes ?: entry.reminder_minutes,
            recurrence = if (is_instance) null else entry.recurrence,
            recurrence_exceptions = if (is_instance) emptyList() else kept_exceptions(entry.recurrence_exceptions, previous),
            is_completed = false,
            uid = message.uid,
            recurrence_id = message.recurrence_id,
            sequence = message.sequence,
            organizer_email = organizer_email,
        )
    }

    suspend fun uid_held_by_other_organizer(message: itip_message, sender_email: String?): Boolean {
        val uid = message.uid?.takeIf { it.isNotEmpty() } ?: return false
        val organizer = message.organizer?.email ?: ""
        return backend.events().any { event ->
            if (!event.blob.trashed_at.isNullOrEmpty() || event.blob.uid != uid) return@any false
            val known = stored_organizer_email(event.blob)
            known == null || !same_address(known, organizer) || !update_from_organizer(message, event.blob, sender_email)
        }
    }

    private fun stale_attendees(
        existing: event_blob,
        incoming: List<calendar_attendee>,
        self_email: String,
        response: String?,
    ): List<calendar_attendee> {
        val kept = existing.attendees.map {
            if (response != null && same_address(it.email, self_email)) it.copy(response = response) else it
        }
        val own_entry = incoming.firstOrNull { same_address(it.email, self_email) }
        if (response == null || own_entry == null || kept.any { same_address(it.email, self_email) }) return kept
        return kept + own_entry.copy(response = response, is_organizer = false)
    }

    suspend fun save_request_response(
        message: itip_message,
        self_email: String,
        response: String?,
        existing_snapshot: invite_stored_event?,
        sender_email: String?,
        series_snapshot: invite_stored_event? = null,
    ): invite_save_result? {
        val attendees = message_attendees(message, self_email, response)
        val existing = if (existing_snapshot != null) current_event(existing_snapshot) else find_message_event(message)
        if (existing_snapshot != null && existing == null) return null
        val series = when {
            existing != null -> null
            series_snapshot != null -> current_event(series_snapshot)
            else -> find_series_master(message)
        }
        if (existing == null && series_snapshot != null && series == null) return null
        val recurrence_id = message.recurrence_id
        if (existing == null && series != null && !recurrence_id.isNullOrEmpty()) {
            if (!update_from_organizer(message, series.blob, sender_email)) return null
            val already_excluded = recurrence_id in series.blob.recurrence_exceptions
            val exception = with_exception(series, recurrence_id)
            if (!already_excluded && exception == null) return null
            val master = if (exception != null) backend.update(series, exception) else series
            if (master == null) return null
            suspend fun restore_series() {
                if (exception == null) return
                runCatching {
                    backend.update(
                        master,
                        master.blob.copy(recurrence_exceptions = master.blob.recurrence_exceptions.filter { it != recurrence_id }),
                    )
                }
            }
            val created = try {
                backend.create(series.calendar_id, message_to_draft(message, attendees, series))
            } catch (t: Throwable) {
                restore_series()
                throw t
            }
            if (created == null) restore_series()
            return created?.let { invite_save_result(it, created = true) }
        }
        if (existing != null) {
            if (!update_from_organizer(message, existing.blob, sender_email)) return null
            val stale = (existing.blob.sequence ?: 0) > message.sequence
            val draft = if (stale) {
                existing.blob.copy(attendees = stale_attendees(existing.blob, attendees, self_email, response))
            } else {
                message_to_draft(message, attendees, existing)
            }
            return backend.update(existing, draft)?.let { invite_save_result(it, created = false) }
        }
        if (uid_held_by_other_organizer(message, sender_email)) return null
        val calendar_id = default_calendar_id() ?: return null
        val trusted = sender_email != null &&
            !(own.is_own(message.organizer?.email ?: "", self_email) &&
                organizer_differs_from_sender(message, sender_email, self_email, own))
        val created = backend.create(calendar_id, message_to_draft(message, attendees, null, trusted, self_email))
        return created?.let { invite_save_result(it, created = true) }
    }

    suspend fun apply_cancel(message: itip_message, snapshot: invite_stored_event, sender_email: String?): invite_stored_event? {
        val existing = current_event(snapshot) ?: return null
        if (!update_from_organizer(message, existing.blob, sender_email)) return null
        if (message.sequence < (existing.blob.sequence ?: 0)) return existing
        val recurrence_id = message.recurrence_id
        if (!recurrence_id.isNullOrEmpty() && existing.blob.recurrence_id.isNullOrEmpty() && existing.blob.recurrence != null) {
            val exception = with_exception(existing, recurrence_id)
                ?: return if (recurrence_id in existing.blob.recurrence_exceptions) existing else null
            return backend.update(existing, exception)
        }
        return backend.update(existing, existing.blob.copy(status = event_status.cancelled))
    }

    suspend fun apply_reply(
        message: itip_message,
        snapshot: invite_stored_event,
        sender_email: String?,
        self_email: String,
        received_at: String?,
    ): invite_stored_event? {
        val existing = current_event(snapshot) ?: return null
        val reply = reply_from_sender(message, existing.blob, sender_email)
        if (reply == null || received_at.isNullOrEmpty() ||
            !is_event_organizer(existing.blob, self_email, own) ||
            !reply_is_current(message, existing.blob, reply.email, received_at)
        ) {
            return snapshot
        }
        val received = itip_parse_date(received_at, ZoneOffset.UTC) ?: return snapshot
        val responded_at = itip_iso(received)
        val attendees = existing.blob.attendees.map {
            if (!it.is_organizer && same_address(reply.email, it.email)) {
                it.copy(response = reply.response, responded_at = responded_at)
            } else {
                it
            }
        }
        return backend.update(existing, existing.blob.copy(attendees = attendees))
    }

    suspend fun set_own_response(snapshot: invite_stored_event, self_email: String, response: String): invite_stored_event? {
        val event = current_event(snapshot) ?: return null
        val has_self = event.blob.attendees.any { same_address(it.email, self_email) }
        val attendees = if (has_self) {
            event.blob.attendees.map { if (same_address(it.email, self_email)) it.copy(response = response) else it }
        } else {
            event.blob.attendees + calendar_attendee(email = self_email, display_name = null, response = response, is_organizer = false)
        }
        return backend.update(event, event.blob.copy(attendees = attendees))
    }

    suspend fun remove_event(event: invite_stored_event): Boolean = backend.delete(event)
}

data class invite_save_result(
    val event: invite_stored_event,
    val created: Boolean,
)

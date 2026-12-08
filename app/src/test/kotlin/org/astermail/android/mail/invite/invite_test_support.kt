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

class fake_invite_backend(
    initial: List<invite_stored_event> = emptyList(),
    private val calendar_list: List<invite_calendar_info> = listOf(invite_calendar_info("cal-1", true)),
) : invite_calendar_backend {
    val stored = LinkedHashMap<String, invite_stored_event>().apply { initial.forEach { put(it.id, it) } }
    var next_id = 1
    var fail_create = false
    var fail_update = false
    val deleted = ArrayList<String>()

    override suspend fun events(): List<invite_stored_event> = stored.values.toList()
    override suspend fun event(id: String): invite_stored_event? = stored[id]
    override suspend fun calendars(): List<invite_calendar_info> = calendar_list

    override suspend fun create(calendar_id: String, blob: event_blob): invite_stored_event? {
        if (fail_create) return null
        val event = invite_stored_event("new-${next_id++}", calendar_id, 1, blob)
        stored[event.id] = event
        return event
    }

    override suspend fun update(event: invite_stored_event, blob: event_blob): invite_stored_event? {
        if (fail_update) return null
        val updated = event.copy(version = (event.version ?: 0) + 1, blob = blob)
        stored[event.id] = updated
        return updated
    }

    override suspend fun delete(event: invite_stored_event): Boolean {
        deleted.add(event.id)
        return stored.remove(event.id) != null
    }
}

object invite_test_data {
    const val self = "me@astermail.org"
    const val boss = "boss@example.org"

    fun request_ics(
        organizer: String = boss,
        sequence: Int = 0,
        method: String = itip_method.request,
        recurrence_id_line: String? = null,
        attendee: String = self,
    ): String = listOfNotNull(
        "BEGIN:VCALENDAR",
        "VERSION:2.0",
        "PRODID:-//Test//Test//EN",
        "METHOD:$method",
        "BEGIN:VEVENT",
        "UID:uid-1@example.org",
        "DTSTAMP:20261208T093005Z",
        "SEQUENCE:$sequence",
        "DTSTART:20261210T150000Z",
        "DTEND:20261210T160000Z",
        recurrence_id_line,
        "SUMMARY:Planning review",
        "ORGANIZER;CN=Pat Boss:mailto:$organizer",
        "ATTENDEE;CN=Me;PARTSTAT=NEEDS-ACTION;RSVP=TRUE:mailto:$attendee",
        "END:VEVENT",
        "END:VCALENDAR",
    ).joinToString("\r\n")

    fun message(
        organizer: String = boss,
        sequence: Int = 0,
        method: String = itip_method.request,
        attendee: String = self,
    ): itip_message = requireNotNull(parse_itip_message(request_ics(organizer, sequence, method, attendee = attendee)))

    fun stored(
        id: String = "evt-1",
        organizer: String = boss,
        sequence: Int = 0,
        self_response: String = attendee_response.needs_action,
        responded_at: String? = null,
        guest: String = self,
    ): invite_stored_event = invite_stored_event(
        id = id,
        calendar_id = "cal-1",
        version = 1,
        blob = event_blob(
            title = "Planning review",
            starts_at = "2026-12-10T15:00:00.000Z",
            ends_at = "2026-12-10T16:00:00.000Z",
            attendees = listOf(
                calendar_attendee(organizer, "Pat Boss", attendee_response.accepted, true),
                calendar_attendee(guest, null, self_response, false, responded_at),
            ),
            uid = "uid-1@example.org",
            sequence = sequence,
            organizer_email = organizer,
        ),
    )
}

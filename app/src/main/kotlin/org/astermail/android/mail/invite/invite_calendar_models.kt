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

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

object event_status {
    const val confirmed = "confirmed"
    const val tentative = "tentative"
    const val cancelled = "cancelled"
    val all = listOf(confirmed, tentative, cancelled)
}

object event_availability {
    const val busy = "busy"
    const val free = "free"
    val all = listOf(busy, free)
}

object event_visibility {
    const val default = "default"
    const val public = "public"
    const val private = "private"
    const val default_ = default
    const val public_ = public
    const val private_ = private
    val all = listOf(default, public, private)
}

object event_kind {
    const val default = "default"
    const val default_ = default
    const val out_of_office = "out_of_office"
    const val focus_time = "focus_time"
    const val task = "task"
    const val working_location = "working_location"
    const val birthday = "birthday"
    val all = listOf(default, out_of_office, focus_time, task, working_location, birthday)
}

object working_location {
    const val home = "home"
    const val office = "office"
    const val other = "other"
    val all = listOf(home, office, other)
}

object attendee_response {
    const val needs_action = "needs_action"
    const val accepted = "accepted"
    const val declined = "declined"
    const val tentative = "tentative"
    val all = listOf(needs_action, accepted, declined, tentative)
}

object recurrence_frequency {
    const val daily = "daily"
    const val weekly = "weekly"
    const val monthly = "monthly"
    const val yearly = "yearly"
    val all = listOf(daily, weekly, monthly, yearly)
}


@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class calendar_blob(
    val name: String,
    val color: String,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val icon: String? = null,
)

@Serializable
data class recurrence_rule(
    val frequency: String,
    val interval: Int = 1,
    val by_weekday: List<Int> = emptyList(),
    val count: Int? = null,
    val until: String? = null,
    val by_month_day: List<Int>? = null,
    val by_month: List<Int>? = null,
    val by_set_pos: List<Int>? = null,
    val week_start: Int? = null,
    val extra_dates: List<String>? = null,
    val time_zone: String? = null,
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class calendar_attendee(
    val email: String,
    val display_name: String? = null,
    val response: String = attendee_response.needs_action,
    val is_organizer: Boolean = false,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val responded_at: String? = null,
)

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class event_blob(
    val title: String,
    val description: String = "",
    val location: String = "",
    val starts_at: String,
    val ends_at: String,
    val is_all_day: Boolean = false,
    val status: String = event_status.confirmed,
    val availability: String = event_availability.busy,
    val visibility: String = event_visibility.default,
    val event_kind: String = org.astermail.android.mail.invite.event_kind.default,
    val working_location: String? = null,
    val color: String? = null,
    val conference_url: String = "",
    val guests_can_modify: Boolean = false,
    val guests_can_invite: Boolean = true,
    val guests_can_see_guests: Boolean = true,
    val attendees: List<calendar_attendee> = emptyList(),
    val tags: List<String> = emptyList(),
    val reminder_minutes: Int? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val reminders: List<Int>? = null,
    val recurrence: recurrence_rule? = null,
    val recurrence_exceptions: List<String> = emptyList(),
    val is_completed: Boolean = false,
    val uid: String? = null,
    val recurrence_id: String? = null,
    val sequence: Int? = null,
    val organizer_email: String? = null,
    val trashed_at: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val task_meta: JsonObject? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val start_time_zone: String? = null,
    @EncodeDefault(EncodeDefault.Mode.NEVER)
    val end_time_zone: String? = null,
)


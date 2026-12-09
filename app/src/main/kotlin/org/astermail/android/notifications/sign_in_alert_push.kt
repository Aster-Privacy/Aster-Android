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

package org.astermail.android.notifications

import org.astermail.android.guard.guard_dedupe_key
import org.astermail.android.guard.guard_event
import org.astermail.android.guard.guard_push
import org.astermail.android.guard.guard_uuid_field
import org.json.JSONObject

const val LOGIN_ALERT_PUSH_TYPE = "login_alert"
const val SIGN_IN_NOTICE_FIELD = "sign_in_notice"

data class sign_in_alert_push(
    val session_id: String,
    val guard_request_id: String?,
    val device: String = "",
    val browser: String = "",
    val location: String = "",
    val time: String = "",
)

fun parse_login_alert_push(payload: JSONObject): sign_in_alert_push? {
    if (payload.optString("type") != LOGIN_ALERT_PUSH_TYPE) return null
    val session_id = payload.optString("session_id", "")
    if (session_id.isBlank()) return null
    return sign_in_alert_push(
        session_id = session_id,
        guard_request_id = guard_uuid_field(payload.optString("guard_request_id", "")),
        device = sanitize_alert_field(payload.optString("device", "")),
        browser = sanitize_alert_field(payload.optString("browser", "")),
        location = sanitize_alert_field(payload.optString("location", "")),
        time = sanitize_alert_field(payload.optString("time", "")),
    )
}

fun sign_in_notice_push(payload: JSONObject): sign_in_alert_push? {
    if (payload.optString("type") != "new_mail") return null
    val notice = payload.optJSONObject(SIGN_IN_NOTICE_FIELD) ?: return null
    val session_id = notice.optString("session_id", "")
    if (session_id.isBlank()) return null
    return sign_in_alert_push(
        session_id = session_id,
        guard_request_id = guard_uuid_field(notice.optString("guard_request_id", "")),
    )
}

fun sign_in_alert_key(session_id: String): String =
    NotificationDedupe.event_key(NotificationDedupe.LOGIN_ALERT_EVENT, session_id)

fun guard_prompt_key(request_id: String): String =
    guard_dedupe_key(guard_push(guard_event.sign_in_request, request_id, ""))

fun handle_sign_in_alert_push(
    push: sign_in_alert_push,
    claim: (String) -> Boolean,
    seen: (String) -> Boolean,
    note: (sign_in_alert_push) -> Unit,
    enqueue: (sign_in_alert_push) -> Unit,
): PushResult {
    if (!claim(sign_in_alert_key(push.session_id))) return PushResult.Ignore
    runCatching { note(push) }
    val request_id = push.guard_request_id
    if (request_id != null && seen(guard_prompt_key(request_id))) return PushResult.Ignore
    enqueue(push)
    return PushResult.Shown
}

//
// Aster Communications Inc.
//
// Copyright (c) 2026 Aster Communications Inc.
//
// This file is part of this project.
//
// This program is free software: you can redistribute it and/or modify
// it under the terms of the AGPLv3 as published by
// the Free Software Foundation, either version 3 of the License, or
// (at your option) any later version.
//
// This program is distributed in the hope that it will be useful,
// but WITHOUT ANY WARRANTY; without even the implied warranty of
// MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
// AGPLv3 for more details.
//
// You should have received a copy of the AGPLv3
// along with this program. If not, see <https://www.gnu.org/licenses/>.
//

package org.astermail.android.mail

import org.json.JSONArray
import org.json.JSONObject

data class ScheduledMessageContent(
    val to: List<String>,
    val cc: List<String>,
    val bcc: List<String>,
    val body: String,
)

private fun JSONArray?.addresses(): List<String> =
    if (this == null) emptyList() else (0 until length()).map { optString(it) }.filter { it.isNotBlank() }

fun scheduled_message_content(envelope: JSONObject): ScheduledMessageContent = ScheduledMessageContent(
    to = envelope.optJSONArray("to_recipients").addresses(),
    cc = envelope.optJSONArray("cc_recipients").addresses(),
    bcc = envelope.optJSONArray("bcc_recipients").addresses(),
    body = envelope.optString("body"),
)

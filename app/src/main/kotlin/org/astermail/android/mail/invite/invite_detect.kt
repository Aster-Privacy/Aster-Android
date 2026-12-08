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

const val max_invite_source_chars = 2 * 1024 * 1024
const val max_invite_attachments = 25

private const val js_space_chars = "\\s\u00a0\u1680\u2000-\u200a\u2028\u2029\u202f\u205f\u3000\ufeff"
private val invite_url_pattern = Regex("https?://[^$js_space_chars<>\"'()]+", RegexOption.IGNORE_CASE)
private const val invite_link_scan_chars = 20_000

private fun trim_trailing_punctuation(value: String): String = value.trimEnd { it in ".,;:!?" }

fun find_meeting_link(conference_url: String?, location: String?, description: String?): String? {
    safe_http_url(conference_url)?.let { return it }
    for (source in listOf(location, description)) {
        if (source.isNullOrEmpty()) continue
        for (match in invite_url_pattern.findAll(source.take(invite_link_scan_chars))) {
            safe_http_url(trim_trailing_punctuation(match.value))?.let { return it }
        }
    }
    return null
}

fun invite_link_host(url: String): String = try {
    val uri = java.net.URI(url)
    val host = uri.host
    when {
        host.isNullOrEmpty() -> url
        uri.port != -1 -> "$host:${uri.port}"
        else -> host
    }
} catch (_: Exception) {
    url
}

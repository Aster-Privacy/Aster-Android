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

package org.astermail.android.family

private const val link_host = "app.astermail.org"
private const val link_path = "/join/family"
private const val link_max_length = 512
private val link_value = Regex("[A-Za-z0-9_-]{16,256}")

class family_invite_link internal constructor(val value: String) {
    override fun toString(): String = "family_invite_link"
}

fun parse_family_invite(raw: String?): family_invite_link? {
    if (raw == null || raw.length > link_max_length) return null
    val uri = runCatching { java.net.URI(raw) }.getOrNull() ?: return null
    if (!uri.scheme.equals("https", ignoreCase = true)) return null
    if (!uri.host.equals(link_host, ignoreCase = true)) return null
    if (uri.rawUserInfo != null || (uri.port != -1 && uri.port != 443)) return null
    if (uri.rawPath?.trimEnd('/') != link_path) return null
    val value = uri.rawQuery.orEmpty()
        .split('&')
        .firstOrNull { it.startsWith("token=") }
        ?.removePrefix("token=")
        ?: return null
    return if (link_value.matches(value)) family_invite_link(value) else null
}

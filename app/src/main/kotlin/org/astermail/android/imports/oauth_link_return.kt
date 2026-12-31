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

package org.astermail.android.imports

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.net.URLDecoder
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow

const val OAUTH_RETURN_TO = "aster://oauth/callback"
const val OAUTH_LINK_TTL_MS = 10 * 60_000L

private const val oauth_reason_unknown = "unknown"
private const val max_oauth_code_length = 2048
private val oauth_state_pattern = Regex("^[0-9a-f]{64}$")
private val oauth_reason_pattern = Regex("^[a-z_]{1,64}$")

data class oauth_return(
    val state: String,
    val code: String? = null,
    val error: String? = null,
)

data class pending_oauth_link(
    val state: String,
    val provider: String,
    val account_token: String,
    val expires_at: Long,
    val only_new: Boolean = false,
) {
    fun is_expired(now: Long = System.currentTimeMillis()): Boolean = expires_at <= now
}

object oauth_return_store {
    val pending = MutableStateFlow<oauth_return?>(null)
    var open_screens = 0
}

private fun query_values(query: String): Map<String, String>? = try {
    query.split('&').filter { it.isNotEmpty() }.associate { pair ->
        val name = pair.substringBefore('=')
        URLDecoder.decode(name, "UTF-8") to URLDecoder.decode(pair.substringAfter('=', ""), "UTF-8")
    }
} catch (_: IllegalArgumentException) {
    null
}

fun parse_oauth_return(raw: String?): oauth_return? {
    if (raw == null || !raw.startsWith("$OAUTH_RETURN_TO?")) return null
    val values = query_values(raw.substringAfter('?').substringBefore('#')) ?: return null
    val state = values["state"].orEmpty()
    if (!oauth_state_pattern.matches(state)) return null
    val error = values["error"]
    if (error != null) {
        return oauth_return(state, error = error.takeIf { oauth_reason_pattern.matches(it) } ?: oauth_reason_unknown)
    }
    val code = values["code"].orEmpty()
    if (code.isEmpty() || code.length > max_oauth_code_length) return null
    return oauth_return(state, code = code)
}

fun oauth_state_of(authorize_url: String): String? {
    val query = authorize_url.substringAfter('?', "").substringBefore('#')
    return query_values(query)?.get("state")?.takeIf { oauth_state_pattern.matches(it) }
}

class PendingOAuthLinks @Inject constructor(@ApplicationContext context: Context) {
    private val prefs by lazy { context.getSharedPreferences("pending_oauth_link", Context.MODE_PRIVATE) }

    fun expect(link: pending_oauth_link) {
        prefs.edit()
            .putString("state", link.state)
            .putString("provider", link.provider)
            .putString("account_token", link.account_token)
            .putLong("expires_at", link.expires_at)
            .putBoolean("only_new", link.only_new)
            .commit()
    }

    fun has_any(): Boolean = prefs.contains("state")

    fun find(state: String): pending_oauth_link? {
        if (prefs.getString("state", null) != state) return null
        return pending_oauth_link(
            state = state,
            provider = prefs.getString("provider", null).orEmpty(),
            account_token = prefs.getString("account_token", null).orEmpty(),
            expires_at = prefs.getLong("expires_at", 0L),
            only_new = prefs.getBoolean("only_new", false),
        )
    }

    fun take(state: String): pending_oauth_link? {
        val link = find(state) ?: return null
        clear()
        return link
    }

    fun clear() {
        prefs.edit().clear().commit()
    }
}

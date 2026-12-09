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

import android.content.SharedPreferences
import java.security.MessageDigest

object DeadSessionGate {
    const val KEY_TOKEN_HASH = "dead_session_token_hash"
    const val KEY_UNTIL_MS = "dead_session_until_ms"
    const val RECHECK_MS = 24L * 60L * 60L * 1000L

    fun token_hash(refresh_token: String?): String? {
        if (refresh_token.isNullOrEmpty()) return null
        val digest = MessageDigest.getInstance("SHA-256").digest(refresh_token.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun is_paused(prefs: SharedPreferences, refresh_token: String?, now_ms: Long = System.currentTimeMillis()): Boolean {
        val hash = token_hash(refresh_token) ?: return false
        if (prefs.getString(KEY_TOKEN_HASH, null) != hash) return false
        return now_ms < prefs.getLong(KEY_UNTIL_MS, 0L)
    }

    fun mark_dead(prefs: SharedPreferences, refresh_token: String?, now_ms: Long = System.currentTimeMillis()) {
        val hash = token_hash(refresh_token) ?: return
        prefs.edit()
            .putString(KEY_TOKEN_HASH, hash)
            .putLong(KEY_UNTIL_MS, now_ms + RECHECK_MS)
            .apply()
    }

    suspend fun confirm_dead(
        refresh: suspend () -> org.astermail.android.api.auth.RefreshOutcome,
        me: suspend () -> Unit,
    ): Boolean {
        val outcome = try {
            refresh()
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            return false
        }
        if (outcome != org.astermail.android.api.auth.RefreshOutcome.AuthFailed &&
            outcome != org.astermail.android.api.auth.RefreshOutcome.Revoked
        ) {
            return false
        }
        return org.astermail.android.api.auth.confirm_session_rejected(me)
    }
}

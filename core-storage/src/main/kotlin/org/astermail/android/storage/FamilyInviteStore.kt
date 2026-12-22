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

package org.astermail.android.storage

import android.content.Context
import android.content.SharedPreferences

interface PendingFamilyInvite {
    suspend fun read(): String?
    suspend fun write(link_token: String): Boolean
    suspend fun clear(link_token: String)
}

class FamilyInviteStore(
    private val now_ms: () -> Long = System::currentTimeMillis,
    private val open_prefs: suspend () -> SharedPreferences,
) : PendingFamilyInvite {

    constructor(context: Context) : this(
        open_prefs = { SecurePrefs.open_async(context, prefs_name) },
    )

    override suspend fun read(): String? {
        val prefs = opened() ?: return null
        return runCatching {
            val saved = prefs.getString(key_link, null) ?: return null
            val age = now_ms() - prefs.getLong(key_saved_at, 0L)
            if (age in 0..max_age_ms) return saved
            prefs.edit().remove(key_link).remove(key_saved_at).commit()
            null
        }.getOrNull()
    }

    override suspend fun write(link_token: String): Boolean {
        val prefs = opened() ?: return false
        return runCatching {
            prefs.edit().putString(key_link, link_token).putLong(key_saved_at, now_ms()).commit()
        }.getOrDefault(false)
    }

    override suspend fun clear(link_token: String) {
        val prefs = opened() ?: return
        runCatching {
            if (prefs.getString(key_link, null) != link_token) return
            prefs.edit().remove(key_link).remove(key_saved_at).commit()
        }
    }

    private suspend fun opened(): SharedPreferences? = try {
        open_prefs()
    } catch (t: kotlin.coroutines.cancellation.CancellationException) {
        throw t
    } catch (_: Throwable) {
        null
    }

    companion object {
        const val prefs_name = "aster_family_invite_v1"
        const val max_age_ms = 30L * 24 * 60 * 60 * 1000
        private const val key_link = "link"
        private const val key_saved_at = "saved_at"
    }
}

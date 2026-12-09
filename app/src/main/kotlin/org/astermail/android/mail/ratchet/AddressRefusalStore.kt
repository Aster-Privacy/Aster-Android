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

package org.astermail.android.mail.ratchet

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
open class AddressRefusalStore @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val prefs by lazy { context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }

    open fun refused_until(key: String): Long = runCatching { prefs.getLong(key, 0L) }.getOrDefault(0L)

    open fun refuse(key: String, until: Long, now: Long) {
        runCatching {
            val editor = prefs.edit()
            if (prefs.all.size >= MAX_ENTRIES) {
                prefs.all.forEach { (stored, value) -> if ((value as? Long ?: 0L) <= now) editor.remove(stored) }
            }
            editor.putLong(key, until).apply()
        }
    }

    companion object {
        private const val PREFS_NAME = "address_bundle_refusals"
        private const val MAX_ENTRIES = 256

        fun key_of(user_id: String, form: String): String {
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            val bytes = digest.digest("$user_id|$form".toByteArray(Charsets.UTF_8))
            return bytes.joinToString("") { "%02x".format(it) }
        }
    }
}

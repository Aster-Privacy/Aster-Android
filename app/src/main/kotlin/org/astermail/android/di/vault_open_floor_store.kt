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

package org.astermail.android.di

import android.content.SharedPreferences
import org.astermail.android.crypto.VaultOpenFloorStore

class SecureVaultOpenFloorStore(
    private val prefs: () -> SharedPreferences?,
) : VaultOpenFloorStore {

    override fun iterations(account: String): Int? = runCatching {
        val opened = prefs() ?: return@runCatching null
        val key = iterations_key(account)
        if (opened.contains(key)) opened.getInt(key, 0).takeIf { it > 0 } else null
    }.getOrNull()

    override fun save_iterations(account: String, iterations: Int): Boolean =
        write { putInt(iterations_key(account), iterations) }

    override fun unbound_retired(account: String): Boolean = runCatching {
        prefs()?.getBoolean(retired_key(account), false) == true
    }.getOrDefault(false)

    override fun save_unbound_retired(account: String): Boolean =
        write { putBoolean(retired_key(account), true) }

    override fun clear_unbound_retired(account: String): Boolean =
        write { remove(retired_key(account)) }

    override fun forget(account: String): Boolean =
        write { remove(iterations_key(account)).remove(retired_key(account)).remove(recovery_seen_key(account)) }

    override fun recovery_seen(account: String): Long? = runCatching {
        val opened = prefs() ?: return@runCatching null
        val key = recovery_seen_key(account)
        if (opened.contains(key)) opened.getLong(key, 0L).takeIf { it >= 0 } else null
    }.getOrNull()

    override fun save_recovery_seen(account: String, count: Long): Boolean =
        write { putLong(recovery_seen_key(account), count) }

    private fun write(change: SharedPreferences.Editor.() -> SharedPreferences.Editor): Boolean = runCatching {
        val editor = prefs()?.edit() ?: return@runCatching false
        editor.change().commit()
    }.getOrDefault(false)

    companion object {
        const val PREFS_NAME = "aster_vault_open_floor_v1"

        fun iterations_key(account: String): String = "iterations_$account"

        fun retired_key(account: String): String = "unbound_retired_$account"

        fun recovery_seen_key(account: String): String = "recovery_seen_$account"
    }
}

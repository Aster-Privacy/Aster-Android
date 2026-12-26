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

import android.content.Context

class family_stored_dismissals(private val context: Context) : family_dismissals {
    private val preferences by lazy { context.getSharedPreferences("family_changes_notice", Context.MODE_PRIVATE) }

    override fun read(account_id: String): Set<String> =
        preferences.getStringSet(account_id, null)?.toSet().orEmpty()

    override fun write(account_id: String, keys: Set<String>) {
        preferences.edit().putStringSet(account_id, keys).apply()
    }
}

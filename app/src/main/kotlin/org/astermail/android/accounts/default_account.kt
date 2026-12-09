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

package org.astermail.android.accounts

import org.astermail.android.storage.StoredAccount

fun default_badge_account_id(accounts: List<StoredAccount>, explicit_default: String?): String? {
    if (explicit_default != null && accounts.any { it.id == explicit_default }) return explicit_default
    return accounts.minByOrNull { it.added_at }?.id
}

fun cold_start_account_id(explicit_default: String?, current_id: String?, account_ids: List<String>): String? {
    if (explicit_default == null) return null
    if (explicit_default == current_id) return null
    return explicit_default.takeIf { it in account_ids }
}

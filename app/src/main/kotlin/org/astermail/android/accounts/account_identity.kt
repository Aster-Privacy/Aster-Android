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

import org.astermail.android.auth.same_account
import org.astermail.android.storage.StoredAccount

fun profile_belongs_to_current_account(profile_user_id: String?, current_account_id: String?): Boolean =
    current_account_id == null || same_account(profile_user_id, current_account_id)

fun current_account_email(
    profile_user_id: String?,
    profile_email: String?,
    accounts: List<StoredAccount>,
    current_account_id: String?,
): String {
    val profile_email_for_current = profile_email
        ?.takeIf { it.isNotBlank() }
        ?.takeIf { profile_user_id != null && profile_belongs_to_current_account(profile_user_id, current_account_id) }
    return profile_email_for_current
        ?: accounts.firstOrNull { it.id == current_account_id }?.email
        ?: accounts.firstOrNull()?.email
        ?: profile_email.orEmpty()
}

data class AccountIdentity(
    val email: String,
    val display_name: String,
    val profile_picture: String?,
    val profile_color: String?,
)

fun current_account_identity(
    profile: org.astermail.android.api.auth.UserInfo?,
    stored: StoredAccount?,
): AccountIdentity {
    val live = profile?.takeIf { stored == null || same_account(it.user_id, stored.id) }
    if (live == null) {
        return AccountIdentity(
            email = stored?.email.orEmpty(),
            display_name = stored?.display_name.orEmpty(),
            profile_picture = stored?.profile_picture,
            profile_color = stored?.profile_color,
        )
    }
    return AccountIdentity(
        email = live.email?.takeIf { it.isNotBlank() } ?: stored?.email.orEmpty(),
        display_name = live.display_name ?: stored?.display_name.orEmpty(),
        profile_picture = live.profile_picture,
        profile_color = live.profile_color,
    )
}

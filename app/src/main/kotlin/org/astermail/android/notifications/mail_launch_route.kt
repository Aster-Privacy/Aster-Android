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

import android.content.Context
import android.content.Intent
import org.astermail.android.MainActivity
import org.astermail.android.guard.guard_launch_route
import org.astermail.android.guard.guard_launch_route_for

data class mail_launch_target(val route: guard_launch_route, val account_id: String?)

fun mail_launch_target_for(
    account_tag: String?,
    current_account: String?,
    stored_accounts: List<String>,
    has_session: (String) -> Boolean,
): mail_launch_target {
    if (account_tag.isNullOrBlank()) return mail_launch_target(guard_launch_route.current, current_account)
    val account = (listOfNotNull(current_account) + stored_accounts)
        .firstOrNull { MailPollingWorker.account_tag(it) == account_tag }
    return mail_launch_target(guard_launch_route_for(account, current_account, has_session), account)
}

internal fun mail_open_intent(context: Context, item_id: String): Intent =
    Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or
            Intent.FLAG_ACTIVITY_CLEAR_TOP or
            Intent.FLAG_ACTIVITY_SINGLE_TOP
        putExtra(MainActivity.EXTRA_OPEN_EMAIL_ID, item_id)
        MailPollingWorker.current_account_tag(context).takeIf { it.isNotBlank() }?.let {
            putExtra(MailPollingWorker.EXTRA_NOTIFIED_ACCOUNT, it)
        }
        putExtra(internal_launch_token.EXTRA_TOKEN, internal_launch_token.get(context))
    }

object notification_open_marker {
    private val item_id = java.util.concurrent.atomic.AtomicReference<String?>(null)

    fun note(opened_id: String) = item_id.set(opened_id)

    fun take(opened_id: String): Boolean {
        val noted = item_id.get() ?: return false
        return noted == opened_id && item_id.compareAndSet(noted, null)
    }
}

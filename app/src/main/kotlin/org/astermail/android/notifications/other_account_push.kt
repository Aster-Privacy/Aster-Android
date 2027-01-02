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

fun handle_other_account_push(
    context: Context,
    account_id: String,
    payload: String?,
    account_label: String? = UnifiedPushState.account_label(context, account_id),
): PushResult {
    if (!push_payload_wants_alert(payload)) return PushResult.Ignore
    if (MailPollingWorker.is_quiet_hours_now(context)) return PushResult.Ignore
    if (!MailPollingWorker.is_notify_new_email(context) && !MailPollingWorker.is_notify_replies(context)) {
        return PushResult.Ignore
    }
    val item_id = push_payload_item_id(payload)
    if (!MailPollingWorker.claim_push_generic(context, item_id)) return PushResult.Ignore
    if (!MailPollingWorker.show_account_generic(context, account_id, account_label)) {
        if (item_id.isNotBlank()) MailPollingWorker.release_item_notification(context, item_id)
        return PushResult.Ignore
    }
    return PushResult.Shown
}

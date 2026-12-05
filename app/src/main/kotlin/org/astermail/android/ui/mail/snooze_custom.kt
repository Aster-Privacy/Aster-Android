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

package org.astermail.android.ui.mail

import org.astermail.android.R

internal const val MAX_SNOOZE_DAYS = 365L

internal fun latest_snooze_ms(now_ms: Long): Long =
    now_ms + java.util.concurrent.TimeUnit.DAYS.toMillis(MAX_SNOOZE_DAYS)

internal fun show_custom_snooze_picker(
    context: android.content.Context,
    theme_res: Int,
    on_picked: (String) -> Unit,
) {
    val tomorrow_morning = snooze_targets(
        java.time.ZonedDateTime.now(AsterTimePreferences.account_zone_id()),
    )[1]
    show_reschedule_picker(
        context = context,
        theme_res = theme_res,
        initial_iso = tomorrow_morning.toInstant().toString(),
        on_picked = on_picked,
        on_cancel = {},
        on_invalid = {
            org.astermail.android.ui.common.app_toast.show(context.getString(R.string.snooze_time_passed))
        },
        on_too_far_ahead = {
            org.astermail.android.ui.common.app_toast.show(context.getString(R.string.snooze_too_far_ahead))
        },
        latest_ms = ::latest_snooze_ms,
    )
}

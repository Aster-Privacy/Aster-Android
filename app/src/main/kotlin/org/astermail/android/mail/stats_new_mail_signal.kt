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
package org.astermail.android.mail

import org.astermail.android.api.mail.MailUserStatsResponse

internal data class InboxCountSignal(val inbox: Int, val unread: Int)

internal fun inbox_count_signal(stats: MailUserStatsResponse): InboxCountSignal =
    InboxCountSignal(inbox = stats.inbox, unread = stats.unread)

internal fun inbox_count_grew(previous: InboxCountSignal?, next: InboxCountSignal): Boolean {
    if (previous == null) return false
    return next.inbox > previous.inbox || next.unread > previous.unread
}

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

internal fun inbox_row_is_read(
    item_type: String?,
    server_is_read: Boolean?,
    meta_is_read: Boolean?,
    is_trashed: Boolean,
    thread_unread_count: Int?,
    grouped: Boolean,
): Boolean {
    if (is_trashed) return true
    val is_sent_type = item_type == "sent" || item_type == "draft" || item_type == "scheduled"
    val own_is_read = is_sent_type || (server_is_read ?: meta_is_read ?: false)
    return own_is_read && !(grouped && (thread_unread_count ?: 0) > 0)
}

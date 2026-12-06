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

package org.astermail.android.security

object AppLockNotificationPolicy {
    const val HIDE_CONTENT_DEFAULT = false

    fun hides_content(app_lock_configured: Boolean, hide_setting: Boolean): Boolean =
        app_lock_configured && hide_setting

    fun redacts_public_version(app_lock_configured: Boolean, private_mode: Boolean): Boolean =
        app_lock_configured || private_mode

    fun offers_copy_code(app_lock_configured: Boolean, has_code: Boolean): Boolean =
        has_code && !app_lock_configured
}

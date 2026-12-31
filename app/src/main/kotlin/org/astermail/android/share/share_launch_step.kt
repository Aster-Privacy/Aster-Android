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

package org.astermail.android.share

internal enum class share_launch_step { wait, ask_to_sign_in, open }

internal fun share_launch_step_for(
    has_share: Boolean,
    is_signed_in: Boolean,
    is_locked: Boolean,
): share_launch_step = when {
    !has_share || is_locked -> share_launch_step.wait
    !is_signed_in -> share_launch_step.ask_to_sign_in
    else -> share_launch_step.open
}

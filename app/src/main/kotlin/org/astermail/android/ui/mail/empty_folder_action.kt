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

import androidx.annotation.StringRes
import org.astermail.android.R

internal enum class empty_folder_action(
    val folder: String,
    @StringRes val label: Int,
    @StringRes val confirm_message: Int,
) {
    trash("trash", R.string.empty_trash, R.string.empty_trash_confirm),
    spam("spam", R.string.empty_spam, R.string.empty_spam_confirm),
}

internal fun empty_folder_action_for(folder: String): empty_folder_action? =
    empty_folder_action.entries.firstOrNull { it.folder == folder }

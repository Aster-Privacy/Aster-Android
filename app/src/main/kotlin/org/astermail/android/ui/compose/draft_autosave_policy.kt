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

package org.astermail.android.ui.compose

internal fun draft_autosave_allowed(
    auto_save_enabled: Boolean,
    is_sending: Boolean,
    sent: Boolean,
    discarded: Boolean,
    has_content: Boolean,
): Boolean = auto_save_enabled && !is_sending && !sent && !discarded && has_content

internal enum class compose_back_action { leave, ask, save_and_leave }

internal fun compose_back_action_for(
    save_mode: String?,
    has_unsaved_changes: Boolean,
): compose_back_action = when {
    !has_unsaved_changes -> compose_back_action.leave
    org.astermail.android.api.preferences.normalize_draft_save_mode(save_mode) ==
        org.astermail.android.api.preferences.DRAFT_SAVE_MODE_AUTOMATIC -> compose_back_action.save_and_leave
    else -> compose_back_action.ask
}

internal fun draft_background_save_enabled(
    auto_save_enabled: Boolean,
    save_mode: String?,
    opened_saved_draft: Boolean,
): Boolean = auto_save_enabled && (
    !opened_saved_draft ||
        org.astermail.android.api.preferences.normalize_draft_save_mode(save_mode) ==
        org.astermail.android.api.preferences.DRAFT_SAVE_MODE_AUTOMATIC
    )

internal fun discard_deletes_draft(opened_saved_draft: Boolean): Boolean = !opened_saved_draft

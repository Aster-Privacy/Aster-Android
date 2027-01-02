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

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.remember
import org.astermail.android.mail.InboxUiState

internal fun leaving_action(leaving: MutableState<Boolean>, action: () -> Unit): () -> Unit = {
    leaving.value = true
    action()
}

internal class held_value<T>(private var shown: T) {
    fun next(leaving: Boolean, value: T): T {
        if (!leaving) shown = value
        return shown
    }
}

@Composable
internal fun <T> hold_while_leaving(leaving: Boolean, key: Any, value: T): T =
    remember(key) { held_value(value) }.next(leaving, value)

internal fun opened_from_spam_list(list: InboxUiState, email_id: String): Boolean =
    list.current_folder == "spam" && list.items.any { it.id == email_id }

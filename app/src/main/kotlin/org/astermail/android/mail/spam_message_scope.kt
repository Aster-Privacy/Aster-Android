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

internal fun thread_without_messages(state: ThreadUiState, item_ids: Collection<String>): ThreadUiState {
    val ids = item_ids.toHashSet()
    if (state.messages.none { it.id in ids }) return state
    return state.copy(messages = state.messages.filter { it.id !in ids })
}

internal fun thread_with_messages_restored(
    current: ThreadUiState,
    before: ThreadUiState,
    item_ids: Collection<String>,
): ThreadUiState {
    if (current.item?.id != before.item?.id) return current
    val ids = item_ids.toHashSet()
    val present = current.messages.associateBy { it.id }
    val missing = before.messages.filter { it.id in ids && it.id !in present }
    if (missing.isEmpty()) return current
    val before_order = before.messages.map { it.id }.toHashSet()
    val merged = before.messages.mapNotNull { present[it.id] ?: it.takeIf { m -> m.id in ids } } +
        current.messages.filter { it.id !in before_order }
    return current.copy(messages = merged)
}

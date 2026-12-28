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

package org.astermail.android.contacts

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge

internal const val SAVED_NAME_REFRESH_DELAY_MS = 250L

private enum class SavedNameChange { Local, Remote, Keys }

internal suspend fun keep_saved_names_current(
    local_changes: Flow<Unit>,
    remote_changes: Flow<Unit>,
    keys_changes: Flow<Unit>,
    refresh_from_cache: suspend () -> Boolean,
    refresh_from_server: suspend () -> Boolean,
    warm: suspend () -> Boolean,
) {
    var cache_due = false
    var server_due = false
    merge(
        local_changes.map { SavedNameChange.Local },
        remote_changes.map { SavedNameChange.Remote },
        keys_changes.map { SavedNameChange.Keys },
    ).collectLatest { change ->
        when (change) {
            SavedNameChange.Local -> cache_due = true
            SavedNameChange.Remote -> server_due = true
            SavedNameChange.Keys -> Unit
        }
        delay(SAVED_NAME_REFRESH_DELAY_MS)
        if (cache_due && refresh_safely(refresh_from_cache)) cache_due = false
        if (server_due && refresh_safely(refresh_from_server)) server_due = false
        if (change == SavedNameChange.Keys) refresh_safely(warm)
    }
}

private suspend fun refresh_safely(refresh: suspend () -> Boolean): Boolean {
    val refreshed = try {
        refresh()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        false
    }
    currentCoroutineContext().ensureActive()
    return refreshed
}

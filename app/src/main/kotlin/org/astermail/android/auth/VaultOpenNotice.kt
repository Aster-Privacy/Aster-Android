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

package org.astermail.android.auth

import javax.crypto.AEADBadTagException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import org.astermail.android.crypto.UnboundVaultBelowBindingFloorException

fun is_definite_vault_open_failure(failed: Throwable): Boolean =
    failed is AEADBadTagException && failed !is UnboundVaultBelowBindingFloorException

class OlderVaultCopyException : IllegalStateException("older vault copy")

class VaultOpenNotice(
    load: () -> Set<String> = { emptySet() },
    private val save: (Set<String>) -> Unit = {},
) {
    private val _failed = MutableStateFlow(load())
    val failed: StateFlow<Set<String>> = _failed.asStateFlow()

    fun report_failed(account_id: String) {
        if (account_id.isEmpty()) return
        change { it + account_id }
    }

    fun report_opened(account_id: String) {
        change { it - account_id }
    }

    fun dismiss(account_id: String) {
        change { it - account_id }
    }

    private fun change(transform: (Set<String>) -> Set<String>) {
        val before = _failed.getAndUpdate(transform)
        if (before != transform(before)) save(_failed.value)
    }
}

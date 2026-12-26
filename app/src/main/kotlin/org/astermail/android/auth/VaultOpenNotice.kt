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

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class VaultOpenNotice(
    load: () -> Set<String> = { emptySet() },
    private val save: (Set<String>) -> Unit = {},
) {
    private val _failed = MutableStateFlow(load())
    val failed: StateFlow<Set<String>> = _failed.asStateFlow()

    fun report_failed(account_id: String) {
        if (account_id.isEmpty()) return
        store(_failed.value + account_id)
    }

    fun report_opened(account_id: String) {
        store(_failed.value - account_id)
    }

    fun dismiss(account_id: String) {
        store(_failed.value - account_id)
    }

    private fun store(accounts: Set<String>) {
        if (accounts == _failed.value) return
        _failed.value = accounts
        save(accounts)
    }
}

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

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

@HiltViewModel
class VaultNoticeViewModel @Inject constructor(
    private val auth_repository: AuthRepository,
) : ViewModel() {
    val failed_accounts: StateFlow<Set<String>> get() = auth_repository.vault_open_failed
    val older_copy_accounts: StateFlow<Set<String>> get() = auth_repository.vault_older_copy

    init {
        if (auth_repository.vault_open_failed.value.isNotEmpty() || auth_repository.vault_older_copy.value.isNotEmpty()) {
            viewModelScope.launch { auth_repository.try_refresh_vault_keys() }
        }
    }

    fun dismiss() {
        auth_repository.dismiss_vault_open_failed()
    }
}

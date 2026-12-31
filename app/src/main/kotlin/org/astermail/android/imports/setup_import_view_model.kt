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

package org.astermail.android.imports

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.astermail.android.api.external_accounts.ExternalAccountsApi
import org.astermail.android.api.external_accounts.SyncProgress
import org.astermail.android.api.external_accounts.TestConnectionRequest

enum class SetupImportError { PASSWORD, CONNECTION }

data class SetupImportState(
    val testing: Boolean = false,
    val error: SetupImportError? = null,
    val progress: SyncProgress? = null,
)

private const val progress_poll_ms = 2_000L
private val refused_words = listOf("auth", "credential", "password", "login")

internal fun setup_import_error(message: String): SetupImportError =
    if (refused_words.any { message.contains(it, ignoreCase = true) }) {
        SetupImportError.PASSWORD
    } else {
        SetupImportError.CONNECTION
    }

@HiltViewModel
class SetupImportViewModel @Inject constructor(
    private val api: ExternalAccountsApi,
) : ViewModel() {

    private val _state = MutableStateFlow(SetupImportState())
    val state: StateFlow<SetupImportState> = _state.asStateFlow()
    private var test_job: Job? = null
    private var watch_job: Job? = null
    private var watched_token: String? = null

    fun test(request: TestConnectionRequest, on_ok: () -> Unit) {
        if (_state.value.testing) return
        _state.update { it.copy(testing = true, error = null) }
        test_job = viewModelScope.launch {
            val error = try {
                val result = api.test_connection(request)
                if (result.success) null else setup_import_error(result.message)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                SetupImportError.CONNECTION
            }
            ensureActive()
            _state.update { it.copy(testing = false, error = error) }
            if (error == null) on_ok()
        }
    }

    fun cancel_test() {
        test_job?.cancel()
        _state.update { it.copy(testing = false, error = null) }
    }

    fun clear_error() = _state.update { it.copy(error = null) }

    fun reset() {
        watch_job?.cancel()
        watched_token = null
        _state.value = SetupImportState()
    }

    fun watch(account_token: String) {
        if (watched_token == account_token) return
        watched_token = account_token
        watch_job?.cancel()
        _state.update { it.copy(progress = null) }
        watch_job = viewModelScope.launch {
            while (true) {
                try {
                    val progress = api.get_sync_progress(account_token)
                    _state.update { it.copy(progress = progress) }
                    if (progress.status == "complete" || progress.status == "error") return@launch
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                }
                delay(progress_poll_ms)
            }
        }
    }
}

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

package org.astermail.android.ui.settings.detail

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.astermail.android.auth.PasskeyCancelledException
import org.astermail.android.auth.SecurityKeySession
import org.astermail.android.auth.SecurityKeyUiState
import org.astermail.android.auth.security_key_transports
import org.astermail.android.settings.KeySessionRunner
import org.astermail.android.settings.host_activity

class ReauthKeyReader(
    val state: StateFlow<SecurityKeyUiState>,
    val run: KeySessionRunner?,
    val submit_pin: (CharArray) -> Unit,
    val cancel: () -> Unit,
)

@Composable
fun remember_reauth_key_reader(): ReauthKeyReader {
    val context = LocalContext.current
    val activity = remember(context) { context.host_activity() }
    val attached = remember(activity) { AtomicBoolean(true) }
    val reader = remember(activity) {
        val session = activity
            ?.takeIf { security_key_transports(it).any }
            ?.let { SecurityKeySession(it) }
        ReauthKeyReader(
            state = session?.state ?: MutableStateFlow(SecurityKeyUiState.Idle),
            run = session?.let { active_session ->
                { prepare, origin ->
                    if (!attached.get()) throw PasskeyCancelledException()
                    active_session.assert(prepare, origin, from_fallback = true)
                }
            },
            submit_pin = { pin -> session?.submit_pin(pin) },
            cancel = { session?.cancel() },
        )
    }
    DisposableEffect(reader) {
        onDispose {
            attached.set(false)
            reader.cancel()
        }
    }
    return reader
}

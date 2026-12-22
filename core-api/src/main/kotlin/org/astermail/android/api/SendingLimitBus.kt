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

package org.astermail.android.api

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow

const val SENDING_LIMITED_CODE = "SENDING_LIMITED"

data class SendingLimitState(
    val limited: Boolean = false,
    val can_verify_by_upgrade: Boolean = true,
)

object SendingLimitBus {
    private val _state = MutableStateFlow(SendingLimitState())
    val state: StateFlow<SendingLimitState> = _state.asStateFlow()

    private val _notices = Channel<Unit>(Channel.CONFLATED)
    val notices: Flow<Unit> = _notices.receiveAsFlow()

    private val _refresh_requests = MutableSharedFlow<Unit>(
        replay = 0,
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val refresh_requests: SharedFlow<Unit> = _refresh_requests.asSharedFlow()

    fun on_refused(can_verify_by_upgrade: Boolean) {
        _state.value = SendingLimitState(limited = true, can_verify_by_upgrade = can_verify_by_upgrade)
        _notices.trySend(Unit)
        request_refresh()
    }

    fun on_status(limited: Boolean, can_verify_by_upgrade: Boolean) {
        _state.value = SendingLimitState(
            limited = limited,
            can_verify_by_upgrade = !limited || can_verify_by_upgrade,
        )
    }

    fun block_send(): Boolean {
        if (!_state.value.limited) return false
        _notices.trySend(Unit)
        request_refresh()
        return true
    }

    fun request_refresh() {
        _refresh_requests.tryEmit(Unit)
    }

    fun take_notice(): Boolean = _notices.tryReceive().isSuccess

    fun reset() {
        _state.value = SendingLimitState()
        take_notice()
    }
}

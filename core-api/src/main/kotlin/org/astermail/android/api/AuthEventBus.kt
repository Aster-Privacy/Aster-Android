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

import kotlinx.coroutines.asContextElement
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withContext

object AuthEventBus {
    private val signals_suppressed = ThreadLocal<Boolean>()

    suspend fun <T> without_signals(block: suspend () -> T): T =
        withContext(signals_suppressed.asContextElement(value = true)) { block() }

    private fun suppressed(): Boolean = signals_suppressed.get() == true

    private val _unauthorized = MutableSharedFlow<Unit>(
        replay = 1,
        extraBufferCapacity = 4,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    val unauthorized: SharedFlow<Unit> = _unauthorized.asSharedFlow()

    fun emit_unauthorized() {
        if (suppressed()) return
        _unauthorized.tryEmit(Unit)
    }

    private val _suspended = MutableSharedFlow<Unit>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    val suspended: SharedFlow<Unit> = _suspended.asSharedFlow()

    fun emit_suspended() {
        if (suppressed()) return
        _suspended.tryEmit(Unit)
    }
}

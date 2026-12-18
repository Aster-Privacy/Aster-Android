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

package org.astermail.android.ui.auth

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

class SignInCaptchaRelay(private val timeout_ms: Long = 15_000L) {
    private val lock = Any()
    private var waiter: CompletableDeferred<String?>? = null

    val is_waiting: Boolean
        get() = synchronized(lock) { waiter != null }

    fun offer(token: String): Boolean {
        val pending = synchronized(lock) { waiter.also { waiter = null } } ?: return false
        return pending.complete(token.takeIf { it.isNotBlank() })
    }

    fun fail() {
        val pending = synchronized(lock) { waiter.also { waiter = null } }
        pending?.complete(null)
    }

    suspend fun next(request_new_token: suspend () -> Unit): String? {
        val pending = CompletableDeferred<String?>()
        val replaced = synchronized(lock) { waiter.also { waiter = pending } }
        replaced?.complete(null)
        request_new_token()
        val token = withTimeoutOrNull(timeout_ms) { pending.await() }
        synchronized(lock) { if (waiter === pending) waiter = null }
        return token
    }
}

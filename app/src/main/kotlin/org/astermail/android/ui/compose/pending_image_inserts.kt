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
package org.astermail.android.ui.compose

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal const val BACK_IMAGE_WAIT_MS = 3_000L

internal class PendingImageInserts {
    private val inserts = mutableListOf<Deferred<Boolean>>()
    private var waiting: Job? = null
    private var wait_run = 0

    var is_waiting by mutableStateOf(false)
        private set

    fun start(scope: CoroutineScope, insert: suspend () -> Boolean) {
        inserts.removeAll { it.isCompleted }
        inserts += scope.async { insert() }
    }

    fun stop_waiting() {
        waiting?.cancel()
        waiting = null
        wait_run += 1
        is_waiting = false
    }

    fun then(scope: CoroutineScope, give_up_after_ms: Long? = null, action: () -> Unit) {
        stop_waiting()
        val running = inserts.filter { it.isActive }
        if (running.isEmpty()) {
            action()
            return
        }
        val run = wait_run
        is_waiting = give_up_after_ms == null
        waiting = scope.launch {
            try {
                if (give_up_after_ms != null) {
                    withTimeoutOrNull(give_up_after_ms) { running.awaitAll() }
                    action()
                } else if (running.awaitAll().all { it }) {
                    action()
                }
            } finally {
                if (run == wait_run) is_waiting = false
            }
        }
    }
}

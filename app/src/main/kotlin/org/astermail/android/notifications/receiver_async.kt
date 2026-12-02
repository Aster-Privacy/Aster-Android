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

package org.astermail.android.notifications

import android.content.BroadcastReceiver
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

private val receiver_executor: ExecutorService = Executors.newFixedThreadPool(2) { runnable ->
    Thread(runnable, "aster-receiver").apply { isDaemon = true }
}

fun run_then_finish(
    execute: (Runnable) -> Unit,
    finish: () -> Unit,
    block: () -> Unit,
) {
    val submitted = runCatching {
        execute(
            Runnable {
                try {
                    runCatching(block)
                } finally {
                    runCatching(finish)
                }
            },
        )
    }.isSuccess
    if (!submitted) runCatching(finish)
}

fun BroadcastReceiver.run_async(block: () -> Unit) {
    val pending = goAsync()
    run_then_finish(
        execute = { receiver_executor.execute(it) },
        finish = { pending.finish() },
        block = block,
    )
}

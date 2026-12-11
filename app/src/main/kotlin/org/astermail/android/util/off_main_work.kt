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
package org.astermail.android.util

import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val off_main_scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

@OptIn(ExperimentalCoroutinesApi::class)
private val in_order_dispatcher = Dispatchers.IO.limitedParallelism(1)

internal fun <T> run_off_main(work: () -> T, on_done: (T) -> Unit) =
    run_off_main_on(Dispatchers.IO, work, on_done)

internal fun <T> run_off_main_in_order(work: () -> T, on_done: (T) -> Unit = {}) =
    run_off_main_on(in_order_dispatcher, work, on_done)

private fun <T> run_off_main_on(dispatcher: CoroutineDispatcher, work: () -> T, on_done: (T) -> Unit) {
    off_main_scope.launch {
        on_done(withContext(dispatcher) { work() })
    }
}

internal suspend fun <T> keep_finished_work(
    work_context: CoroutineContext,
    work: suspend CoroutineScope.() -> T,
): T {
    var finished: Result<T>? = null
    return try {
        withContext(work_context) { work().also { finished = Result.success(it) } }
    } catch (cancelled: CancellationException) {
        (finished ?: throw cancelled).getOrThrow()
    }
}

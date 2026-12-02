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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReceiverAsyncTest {

    @Test
    fun block_runs_before_finish() {
        val order = mutableListOf<String>()
        run_then_finish(
            execute = { it.run() },
            finish = { order.add("finish") },
            block = { order.add("block") },
        )
        assertEquals(listOf("block", "finish"), order)
    }

    @Test
    fun finish_runs_when_block_throws() {
        var finished = false
        run_then_finish(
            execute = { it.run() },
            finish = { finished = true },
            block = { error("boom") },
        )
        assertTrue(finished)
    }

    @Test
    fun finish_runs_when_executor_rejects() {
        var finished = false
        var ran = false
        run_then_finish(
            execute = { throw java.util.concurrent.RejectedExecutionException() },
            finish = { finished = true },
            block = { ran = true },
        )
        assertTrue(finished)
        assertEquals(false, ran)
    }

    @Test
    fun block_does_not_run_on_caller_thread_when_executor_is_a_thread() {
        val caller = Thread.currentThread()
        var worker: Thread? = null
        val latch = java.util.concurrent.CountDownLatch(1)
        run_then_finish(
            execute = { Thread(it).start() },
            finish = { latch.countDown() },
            block = { worker = Thread.currentThread() },
        )
        assertTrue(latch.await(5, java.util.concurrent.TimeUnit.SECONDS))
        assertTrue(worker !== caller)
    }
}

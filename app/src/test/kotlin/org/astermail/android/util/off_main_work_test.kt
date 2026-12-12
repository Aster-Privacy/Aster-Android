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

import android.app.Application
import android.os.Looper
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class off_main_work_test {

    private fun pump_until(done: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (!done() && System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
        assertTrue("timed out", done())
    }

    @Test
    fun work_leaves_the_main_thread_and_the_result_comes_back_to_it() {
        val main = Thread.currentThread()
        var work_thread: Thread? = null
        var done_thread: Thread? = null
        val work_may_finish = CountDownLatch(1)
        run_off_main({
            work_thread = Thread.currentThread()
            work_may_finish.await(5, TimeUnit.SECONDS)
            7
        }) {
            assertEquals(7, it)
            done_thread = Thread.currentThread()
        }
        assertNull(done_thread)
        work_may_finish.countDown()
        pump_until { done_thread != null }
        assertNotSame(main, work_thread)
        assertSame(main, done_thread)
    }

    @Test
    fun ordered_writes_keep_the_order_they_were_asked_for() {
        val first_may_finish = CountDownLatch(1)
        val written = Collections.synchronizedList(mutableListOf<Int>())
        run_off_main_in_order({
            first_may_finish.await(5, TimeUnit.SECONDS)
            written.add(0)
        })
        for (value in 1..20) run_off_main_in_order({ written.add(value) })
        first_may_finish.countDown()
        pump_until { written.size == 21 }
        assertEquals((0..20).toList(), written.toList())
    }

    @Test
    fun a_finished_result_survives_a_caller_that_was_cancelled_meanwhile() = runBlocking {
        var kept: String? = null
        val job = launch {
            val caller = currentCoroutineContext().job
            kept = keep_finished_work(Dispatchers.IO) {
                caller.cancel()
                "done"
            }
        }
        job.join()
        assertEquals("done", kept)
    }

    @Test
    fun unfinished_work_still_stops_with_its_caller() = runBlocking {
        val started = CompletableDeferred<Unit>()
        var stopped: Throwable? = null
        val job = launch {
            try {
                keep_finished_work<Unit>(Dispatchers.IO) {
                    started.complete(Unit)
                    awaitCancellation()
                }
            } catch (cancelled: CancellationException) {
                stopped = cancelled
                throw cancelled
            }
        }
        started.await()
        job.cancel()
        job.join()
        assertTrue(stopped is CancellationException)
    }

    @Test
    fun a_failure_reaches_the_caller_unchanged() = runBlocking {
        val result = runCatching { keep_finished_work<Unit>(Dispatchers.IO) { throw IllegalStateException("no") } }
        assertTrue(result.exceptionOrNull() is IllegalStateException)
        assertEquals("no", result.exceptionOrNull()?.message)
    }
}

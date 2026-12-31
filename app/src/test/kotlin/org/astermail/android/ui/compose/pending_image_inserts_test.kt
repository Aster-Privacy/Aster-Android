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

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class pending_image_inserts_test {

    @Test
    fun sending_waits_for_an_image_that_is_still_loading() = runTest {
        val pending = PendingImageInserts()
        val loaded = CompletableDeferred<Unit>()
        val events = mutableListOf<String>()
        pending.start(this) {
            loaded.await()
            events += "image"
            true
        }
        pending.then(this) { events += "send" }
        runCurrent()
        assertEquals(emptyList<String>(), events)
        loaded.complete(Unit)
        runCurrent()
        assertEquals(listOf("image", "send"), events)
    }

    @Test
    fun sending_stops_when_the_image_could_not_be_added() = runTest {
        val pending = PendingImageInserts()
        val loaded = CompletableDeferred<Boolean>()
        var sends = 0
        pending.start(this) { loaded.await() }
        pending.then(this) { sends += 1 }
        loaded.complete(false)
        runCurrent()
        assertEquals(0, sends)
        pending.then(this) { sends += 1 }
        assertEquals(1, sends)
    }

    @Test
    fun a_second_tap_sends_once() = runTest {
        val pending = PendingImageInserts()
        val loaded = CompletableDeferred<Boolean>()
        var sends = 0
        pending.start(this) { loaded.await() }
        pending.then(this) { sends += 1 }
        pending.then(this) { sends += 1 }
        loaded.complete(true)
        runCurrent()
        assertEquals(1, sends)
    }

    @Test
    fun leaving_does_not_wait_forever() = runTest {
        val pending = PendingImageInserts()
        val loaded = CompletableDeferred<Boolean>()
        var left = 0
        pending.start(this) { loaded.await() }
        pending.then(this, BACK_IMAGE_WAIT_MS) { left += 1 }
        runCurrent()
        assertEquals(0, left)
        advanceTimeBy(BACK_IMAGE_WAIT_MS + 1)
        runCurrent()
        assertEquals(1, left)
        loaded.complete(true)
    }

    @Test
    fun waiting_to_send_is_visible_until_the_image_is_added() = runTest {
        val pending = PendingImageInserts()
        val loaded = CompletableDeferred<Boolean>()
        pending.start(this) { loaded.await() }
        assertFalse(pending.is_waiting)
        pending.then(this) {}
        runCurrent()
        assertTrue(pending.is_waiting)
        loaded.complete(true)
        runCurrent()
        assertFalse(pending.is_waiting)
    }

    @Test
    fun waiting_to_send_ends_when_the_image_fails_or_the_wait_is_cancelled() = runTest {
        val pending = PendingImageInserts()
        val failing = CompletableDeferred<Boolean>()
        pending.start(this) { failing.await() }
        pending.then(this) {}
        failing.complete(false)
        runCurrent()
        assertFalse(pending.is_waiting)

        val stopped = CompletableDeferred<Boolean>()
        pending.start(this) { stopped.await() }
        pending.then(this) {}
        runCurrent()
        pending.stop_waiting()
        assertFalse(pending.is_waiting)
        stopped.complete(true)
    }

    @Test
    fun a_second_tap_keeps_the_wait_visible() = runTest {
        val pending = PendingImageInserts()
        val loaded = CompletableDeferred<Boolean>()
        pending.start(this) { loaded.await() }
        pending.then(this) {}
        runCurrent()
        pending.then(this) {}
        runCurrent()
        assertTrue(pending.is_waiting)
        loaded.complete(true)
        runCurrent()
        assertFalse(pending.is_waiting)
    }

    @Test
    fun leaving_is_not_shown_as_sending() = runTest {
        val pending = PendingImageInserts()
        val loaded = CompletableDeferred<Boolean>()
        pending.start(this) { loaded.await() }
        pending.then(this, BACK_IMAGE_WAIT_MS) {}
        runCurrent()
        assertFalse(pending.is_waiting)
        loaded.complete(true)
    }
}

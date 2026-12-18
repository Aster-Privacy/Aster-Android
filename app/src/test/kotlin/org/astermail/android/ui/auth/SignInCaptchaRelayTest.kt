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

import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SignInCaptchaRelayTest {

    @Test
    fun a_token_with_no_one_waiting_stays_with_the_form() {
        val relay = SignInCaptchaRelay()
        assertFalse(relay.offer("token"))
    }

    @Test
    fun a_waiting_sign_in_gets_the_next_token_once() = runBlocking {
        val relay = SignInCaptchaRelay()
        var resets = 0
        val pending = async { relay.next { resets += 1 } }
        while (!relay.is_waiting) yield()
        assertTrue(relay.offer("fresh"))
        assertEquals("fresh", pending.await())
        assertEquals(1, resets)
        assertFalse(relay.offer("later"))
    }

    @Test
    fun a_failed_challenge_ends_the_wait_without_a_token() = runBlocking {
        val relay = SignInCaptchaRelay()
        val pending = async { relay.next {} }
        while (!relay.is_waiting) yield()
        relay.fail()
        assertNull(pending.await())
    }

    @Test
    fun the_wait_ends_without_a_token_after_the_timeout() = runBlocking {
        val relay = SignInCaptchaRelay(timeout_ms = 10L)
        assertNull(relay.next {})
        assertFalse(relay.is_waiting)
    }
}

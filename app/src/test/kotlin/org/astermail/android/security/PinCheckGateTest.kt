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

package org.astermail.android.security

import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PinCheckGateTest {

    private fun count_failures_concurrently(run: (() -> Unit) -> Unit): Int {
        var stored_failures = 0
        val both_read = CountDownLatch(2)
        val record_failure = {
            val seen = stored_failures
            both_read.countDown()
            both_read.await(1_000, TimeUnit.MILLISECONDS)
            stored_failures = seen + 1
        }
        val threads = List(2) { Thread { run(record_failure) } }
        threads.forEach { it.start() }
        threads.forEach { it.join(5_000) }
        return stored_failures
    }

    @Test
    fun concurrent_wrong_pins_each_count_toward_the_lockout() {
        val gate = PinCheckGate()
        assertEquals(2, count_failures_concurrently { check -> gate.run(check) })
    }

    @Test
    fun unserialized_checks_lose_a_failure() {
        assertEquals(1, count_failures_concurrently { check -> check() })
    }

    @Test
    fun the_gate_returns_the_check_result() {
        val gate = PinCheckGate()
        assertEquals(true, gate.run { true })
        assertEquals(false, gate.run { false })
    }

    @Test
    fun verify_pin_runs_through_the_gate() {
        val source = File("src/main/kotlin/org/astermail/android/security/AppLockStore.kt")
            .readText()
            .replace("\r\n", "\n")
        assertTrue(
            "verify_pin must run each check through the pin check gate",
            Regex("""fun verify_pin\(pin: String, unlock_session: Boolean = true\): Boolean =\s*pin_check_gate\.run \{""")
                .containsMatchIn(source),
        )
    }
}

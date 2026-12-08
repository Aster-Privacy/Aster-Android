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

package org.astermail.android.mail

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DetailActionGateTest {

    private var now = 10_000L
    private val gate = detail_action_gate(cooldown_ms = 700L, clock = { now })

    @Test
    fun first_tap_runs() {
        assertTrue(gate.try_begin())
    }

    @Test
    fun repeat_tap_inside_the_cooldown_is_ignored() {
        assertTrue(gate.try_begin())
        now += 120L
        assertFalse(gate.try_begin())
        now += 400L
        assertFalse(gate.try_begin())
    }

    @Test
    fun tap_after_the_cooldown_runs_again() {
        assertTrue(gate.try_begin())
        now += 700L
        assertTrue(gate.try_begin())
    }

    @Test
    fun ignored_taps_do_not_extend_the_cooldown() {
        assertTrue(gate.try_begin())
        now += 600L
        assertFalse(gate.try_begin())
        now += 100L
        assertTrue(gate.try_begin())
    }
}

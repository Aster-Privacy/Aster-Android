// Aster Mail - Privacy-first encrypted email
// Copyright (C) 2026 Aster Privacy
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

package org.astermail.android.ui.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PullRefreshArcTest {

    @Test
    fun `the pull arc grows from nothing to its full sweep at the threshold`() {
        assertEquals(0f, pull_arc_sweep(0f), 0.01f)
        assertEquals(270f, pull_arc_sweep(1f), 0.01f)
        assertEquals(270f, pull_arc_sweep(3f), 0.01f)
        assertTrue(pull_arc_sweep(0.5f) in 1f..269f)
    }

    @Test
    fun `the spinner starts where the pull left the arc and settles to a fixed sweep`() {
        assertEquals(270f, spin_arc_sweep(270f, 0L), 0.01f)
        assertEquals(100f, spin_arc_sweep(270f, 5_000L), 0.01f)
        assertEquals(100f, spin_arc_sweep(0f, 5_000L), 0.01f)
        assertEquals(30f, spin_arc_start(30f, 0L), 0.01f)
        assertTrue(spin_arc_start(30f, 400L) > 30f)
    }

    @Test
    fun `overpulling turns the arc without a jump at the threshold`() {
        assertEquals(pull_arc_start(1f, 0f), pull_arc_start(1f, 0.0001f), 0.1f)
        assertTrue(pull_arc_start(1f, 1f) > pull_arc_start(1f, 0f))
    }
}

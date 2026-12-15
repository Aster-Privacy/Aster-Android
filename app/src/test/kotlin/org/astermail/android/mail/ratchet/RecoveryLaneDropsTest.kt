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

package org.astermail.android.mail.ratchet

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class RecoveryLaneDropsTest {
    private val bob = "bob@example.org"
    private var now = 1_000L

    @Before
    fun setup() {
        RecoveryLaneDrops.clear()
        RecoveryLaneDrops.clock = { now }
    }

    @After
    fun teardown() {
        RecoveryLaneDrops.clear()
        RecoveryLaneDrops.clock = { System.nanoTime() / 1_000_000L }
    }

    @Test
    fun `compose recipients match a noted drop regardless of case or display name`() {
        RecoveryLaneDrops.note_drop("Bob@Example.org")

        val shown = RecoveryLaneDrops.dropped_among(
            listOf("Bob Smith <bob@example.org>", "carol@example.org", "BOB@example.org"),
            RecoveryLaneDrops.drops.value,
        )

        assertEquals(listOf(bob), shown)
    }

    @Test
    fun `a returning key outside a send keeps the drop`() {
        RecoveryLaneDrops.note_drop(bob)
        RecoveryLaneDrops.mark_shown("compose-a", listOf(bob))

        RecoveryLaneDrops.note_key_present(bob)

        assertTrue(RecoveryLaneDrops.is_dropped(bob))
    }

    @Test
    fun `a send clears a drop only when its own compose saw the notice`() {
        RecoveryLaneDrops.note_drop(bob)
        RecoveryLaneDrops.mark_shown("compose-a", listOf(bob))

        RecoveryLaneDrops.arm("compose-b", listOf(bob))
        RecoveryLaneDrops.note_key_present(bob)
        assertTrue(RecoveryLaneDrops.is_dropped(bob))

        RecoveryLaneDrops.arm("compose-a", listOf(bob))
        RecoveryLaneDrops.note_key_present(bob)
        assertFalse(RecoveryLaneDrops.is_dropped(bob))
    }

    @Test
    fun `a send releases its arm once its own seal settles`() {
        RecoveryLaneDrops.note_drop(bob)
        RecoveryLaneDrops.mark_shown("compose-a", listOf(bob))

        RecoveryLaneDrops.holding("compose-a", listOf(bob)) { }
        RecoveryLaneDrops.note_key_present(bob)

        assertTrue(RecoveryLaneDrops.is_dropped(bob))
    }

    @Test
    fun `a queued send keeps the arm until its own seal settles`() {
        RecoveryLaneDrops.note_drop(bob)
        RecoveryLaneDrops.mark_shown("compose-a", listOf(bob))

        RecoveryLaneDrops.holding("compose-a", listOf(bob)) {
            RecoveryLaneDrops.hand_off("compose-a", "pending-1")
        }
        RecoveryLaneDrops.note_key_present(bob)

        assertFalse(RecoveryLaneDrops.is_dropped(bob))
    }

    @Test
    fun `an outbox retry after the first seal never clears the drop`() {
        RecoveryLaneDrops.note_drop(bob)
        RecoveryLaneDrops.mark_shown("compose-a", listOf(bob))
        RecoveryLaneDrops.holding("compose-a", listOf(bob)) {
            RecoveryLaneDrops.hand_off("compose-a", "pending-1")
        }

        RecoveryLaneDrops.disarm("pending-1")
        RecoveryLaneDrops.note_key_present(bob)

        assertTrue(RecoveryLaneDrops.is_dropped(bob))
    }

    @Test
    fun `closing a compose without sending forgets that it saw the notice`() {
        RecoveryLaneDrops.note_drop(bob)
        RecoveryLaneDrops.mark_shown("compose-a", listOf(bob))

        RecoveryLaneDrops.forget_viewer("compose-a")
        RecoveryLaneDrops.arm("compose-a", listOf(bob))
        RecoveryLaneDrops.note_key_present(bob)

        assertTrue(RecoveryLaneDrops.is_dropped(bob))
    }

    @Test
    fun `an arm that outlives the hold time no longer clears`() {
        RecoveryLaneDrops.note_drop(bob)
        RecoveryLaneDrops.mark_shown("compose-a", listOf(bob))
        RecoveryLaneDrops.arm("compose-a", listOf(bob))

        now += RecoveryLaneDrops.ARM_HOLD_MS + 1
        RecoveryLaneDrops.note_key_present(bob)

        assertTrue(RecoveryLaneDrops.is_dropped(bob))
    }

    @Test
    fun `a new drop resets earlier marks and arms`() {
        RecoveryLaneDrops.note_drop(bob)
        RecoveryLaneDrops.mark_shown("compose-a", listOf(bob))
        RecoveryLaneDrops.arm("compose-a", listOf(bob))

        RecoveryLaneDrops.note_drop(bob)
        RecoveryLaneDrops.note_key_present(bob)

        assertTrue(RecoveryLaneDrops.is_dropped(bob))
    }

    @Test
    fun `dismissing removes the notice`() {
        RecoveryLaneDrops.note_drop(bob)
        RecoveryLaneDrops.dismiss("BOB@example.org")

        assertFalse(RecoveryLaneDrops.is_dropped(bob))
        assertTrue(RecoveryLaneDrops.dropped_among(listOf(bob), RecoveryLaneDrops.drops.value).isEmpty())
    }
}

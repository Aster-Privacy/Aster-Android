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

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class RecoveryLaneDropsTest {
    private val bob = "bob@example.org"
    private val owner = "account-a"
    private val other = "account-b"
    private var now = 1_000L

    @Before
    fun setup() {
        RecoveryLaneDrops.clear_all()
        RecoveryLaneDrops.clock = { now }
    }

    @After
    fun teardown() {
        RecoveryLaneDrops.clear_all()
        RecoveryLaneDrops.clock = { System.nanoTime() / 1_000_000L }
    }

    @Test
    fun `compose recipients match a noted drop regardless of case or display name`() {
        RecoveryLaneDrops.note_drop(owner, "Bob@Example.org")

        val shown = RecoveryLaneDrops.dropped_among(
            owner,
            listOf("Bob Smith <bob@example.org>", "carol@example.org", "BOB@example.org"),
            RecoveryLaneDrops.drops.value,
        )

        assertEquals(listOf(bob), shown)
    }

    @Test
    fun `a returning key outside a send keeps the drop`() {
        RecoveryLaneDrops.note_drop(owner, bob)
        RecoveryLaneDrops.mark_shown(owner, "compose-a", listOf(bob))

        RecoveryLaneDrops.note_key_present(owner, bob)

        assertTrue(RecoveryLaneDrops.is_dropped(owner, bob))
    }

    @Test
    fun `a send clears a drop only when its own compose saw the notice`() {
        RecoveryLaneDrops.note_drop(owner, bob)
        RecoveryLaneDrops.mark_shown(owner, "compose-a", listOf(bob))

        RecoveryLaneDrops.arm(owner, "compose-b", listOf(bob))
        RecoveryLaneDrops.note_key_present(owner, bob)
        assertTrue(RecoveryLaneDrops.is_dropped(owner, bob))

        RecoveryLaneDrops.arm(owner, "compose-a", listOf(bob))
        RecoveryLaneDrops.note_key_present(owner, bob)
        assertFalse(RecoveryLaneDrops.is_dropped(owner, bob))
    }

    @Test
    fun `a send releases its arm once its own seal settles`() {
        RecoveryLaneDrops.note_drop(owner, bob)
        RecoveryLaneDrops.mark_shown(owner, "compose-a", listOf(bob))

        RecoveryLaneDrops.holding(owner, "compose-a", listOf(bob)) { }
        RecoveryLaneDrops.note_key_present(owner, bob)

        assertTrue(RecoveryLaneDrops.is_dropped(owner, bob))
    }

    @Test
    fun `a queued send keeps the arm until its own seal settles`() {
        RecoveryLaneDrops.note_drop(owner, bob)
        RecoveryLaneDrops.mark_shown(owner, "compose-a", listOf(bob))

        RecoveryLaneDrops.holding(owner, "compose-a", listOf(bob)) {
            RecoveryLaneDrops.hand_off("compose-a", "pending-1")
        }
        RecoveryLaneDrops.note_key_present(owner, bob)

        assertFalse(RecoveryLaneDrops.is_dropped(owner, bob))
    }

    @Test
    fun `an outbox retry after the first seal never clears the drop`() {
        RecoveryLaneDrops.note_drop(owner, bob)
        RecoveryLaneDrops.mark_shown(owner, "compose-a", listOf(bob))
        RecoveryLaneDrops.holding(owner, "compose-a", listOf(bob)) {
            RecoveryLaneDrops.hand_off("compose-a", "pending-1")
        }

        RecoveryLaneDrops.disarm("pending-1")
        RecoveryLaneDrops.note_key_present(owner, bob)

        assertTrue(RecoveryLaneDrops.is_dropped(owner, bob))
    }

    @Test
    fun `closing a compose without sending forgets that it saw the notice`() {
        RecoveryLaneDrops.note_drop(owner, bob)
        RecoveryLaneDrops.mark_shown(owner, "compose-a", listOf(bob))

        RecoveryLaneDrops.forget_viewer("compose-a")
        RecoveryLaneDrops.arm(owner, "compose-a", listOf(bob))
        RecoveryLaneDrops.note_key_present(owner, bob)

        assertTrue(RecoveryLaneDrops.is_dropped(owner, bob))
    }

    @Test
    fun `an arm that outlives the hold time no longer clears`() {
        RecoveryLaneDrops.note_drop(owner, bob)
        RecoveryLaneDrops.mark_shown(owner, "compose-a", listOf(bob))
        RecoveryLaneDrops.arm(owner, "compose-a", listOf(bob))

        now += RecoveryLaneDrops.ARM_HOLD_MS + 1
        RecoveryLaneDrops.note_key_present(owner, bob)

        assertTrue(RecoveryLaneDrops.is_dropped(owner, bob))
    }

    @Test
    fun `a new drop resets earlier marks and arms`() {
        RecoveryLaneDrops.note_drop(owner, bob)
        RecoveryLaneDrops.mark_shown(owner, "compose-a", listOf(bob))
        RecoveryLaneDrops.arm(owner, "compose-a", listOf(bob))

        RecoveryLaneDrops.note_drop(owner, bob)
        RecoveryLaneDrops.note_key_present(owner, bob)

        assertTrue(RecoveryLaneDrops.is_dropped(owner, bob))
    }

    @Test
    fun `dismissing removes the notice`() {
        RecoveryLaneDrops.note_drop(owner, bob)
        RecoveryLaneDrops.dismiss(owner, "BOB@example.org")

        assertFalse(RecoveryLaneDrops.is_dropped(owner, bob))
        assertTrue(RecoveryLaneDrops.dropped_among(owner, listOf(bob), RecoveryLaneDrops.drops.value).isEmpty())
    }

    @Test
    fun `another account neither sees nor clears a drop`() {
        RecoveryLaneDrops.note_drop(owner, bob)

        assertFalse(RecoveryLaneDrops.is_dropped(other, bob))
        assertTrue(RecoveryLaneDrops.dropped_among(other, listOf(bob), RecoveryLaneDrops.drops.value).isEmpty())

        RecoveryLaneDrops.mark_shown(other, "compose-b", listOf(bob))
        RecoveryLaneDrops.arm(other, "compose-b", listOf(bob))
        RecoveryLaneDrops.note_key_present(other, bob)
        RecoveryLaneDrops.dismiss(other, bob)

        assertTrue(RecoveryLaneDrops.is_dropped(owner, bob))
        assertEquals(listOf(bob), RecoveryLaneDrops.dropped_among(owner, listOf(bob), RecoveryLaneDrops.drops.value))
    }

    @Test
    fun `a compose arm in one account does not clear the same recipient in another`() {
        RecoveryLaneDrops.note_drop(owner, bob)
        RecoveryLaneDrops.note_drop(other, bob)
        RecoveryLaneDrops.mark_shown(other, "compose-b", listOf(bob))

        RecoveryLaneDrops.arm(other, "compose-b", listOf(bob))
        RecoveryLaneDrops.note_key_present(owner, bob)

        assertTrue(RecoveryLaneDrops.is_dropped(owner, bob))
        assertTrue(RecoveryLaneDrops.is_dropped(other, bob))
    }

    @Test
    fun `signing out one account keeps the drops of the others`() {
        RecoveryLaneDrops.note_drop(owner, bob)
        RecoveryLaneDrops.note_drop(other, bob)

        RecoveryLaneDrops.clear_account(other)

        assertTrue(RecoveryLaneDrops.is_dropped(owner, bob))
        assertFalse(RecoveryLaneDrops.is_dropped(other, bob))

        RecoveryLaneDrops.clear_account(owner)

        assertFalse(RecoveryLaneDrops.is_dropped(owner, bob))
    }

    @Test
    fun `account ids match drops regardless of case or padding`() {
        RecoveryLaneDrops.note_drop("Account-A", bob)

        assertTrue(RecoveryLaneDrops.is_dropped(" account-a ", bob))
        assertEquals(listOf(bob), RecoveryLaneDrops.dropped_among("ACCOUNT-A", listOf(bob), RecoveryLaneDrops.drops.value))

        RecoveryLaneDrops.clear_account("account-a")

        assertFalse(RecoveryLaneDrops.is_dropped("Account-A", bob))
    }

    @Test
    fun `a drop with no account is never noted or shown`() {
        RecoveryLaneDrops.note_drop(null, bob)
        RecoveryLaneDrops.note_drop("  ", bob)

        assertFalse(RecoveryLaneDrops.is_dropped(owner, bob))
        assertFalse(RecoveryLaneDrops.is_dropped(other, bob))
        assertFalse(RecoveryLaneDrops.is_dropped(null, bob))
        assertTrue(RecoveryLaneDrops.dropped_among(owner, listOf(bob), RecoveryLaneDrops.drops.value).isEmpty())
        assertTrue(RecoveryLaneDrops.dropped_among(null, listOf(bob), RecoveryLaneDrops.drops.value).isEmpty())
        assertTrue(RecoveryLaneDrops.drops.value.isEmpty())
    }

    @Test
    fun `no account cannot mark, arm, dismiss or clear an owned drop`() {
        RecoveryLaneDrops.note_drop(owner, bob)

        RecoveryLaneDrops.mark_shown(null, "compose-a", listOf(bob))
        RecoveryLaneDrops.arm(null, "compose-a", listOf(bob))
        RecoveryLaneDrops.arm(owner, "compose-a", listOf(bob))
        RecoveryLaneDrops.note_key_present(owner, bob)
        RecoveryLaneDrops.note_key_present(null, bob)
        RecoveryLaneDrops.dismiss(" ", bob)
        RecoveryLaneDrops.clear_account(null)

        assertTrue(RecoveryLaneDrops.is_dropped(owner, bob))
    }

    @Test
    fun `a lane note files under the account that queued the send`() = runBlocking {
        assertEquals(other, lane_drop_owner { other })
        val queued = with_queued_send_owner(owner) { lane_drop_owner { other } }
        assertEquals(owner, queued)
        assertEquals(other, with_queued_send_owner(" ") { lane_drop_owner { other } })

        with_queued_send_owner(owner) {
            RecoveryLaneDrops.note_drop(lane_drop_owner { other }, bob)
        }

        assertTrue(RecoveryLaneDrops.is_dropped(owner, bob))
        assertFalse(RecoveryLaneDrops.is_dropped(other, bob))
    }
}

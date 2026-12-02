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

package org.astermail.android.mail.ratchet

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfSendPolicyTest {

    private val me = "windy@astermail.org"
    private val friend = "friend@astermail.org"
    private val own = setOf(me)
    private val ratchet_calls = ArrayList<List<String>>()
    private val own_calls = ArrayList<String>()

    private suspend fun seal(shared: List<String>, hidden: List<String> = emptyList(), is_own: (String) -> Boolean = { it in own }): SelfAwareSeal {
        ratchet_calls.clear()
        own_calls.clear()
        return seal_with_self_policy(
            from_addr = me,
            shared_internal = shared,
            hidden_bcc = hidden,
            is_own_address = is_own,
            seal_ratchet = { targets ->
                ratchet_calls.add(targets)
                "ratchet:" + targets.joinToString(",")
            },
            seal_own_copy = { recipient ->
                own_calls.add(recipient)
                "pgp:$recipient"
            },
        )
    }

    @Test
    fun `a send to your own address makes no ratchet copy for it`() = runTest {
        val sealed = seal(listOf(me))
        assertEquals("pgp:$me", sealed.shared_body)
        assertEquals(mapOf(me to "pgp:$me"), sealed.recipient_bodies)
        assertTrue(ratchet_calls.isEmpty())
    }

    @Test
    fun `a mixed send ratchets the others and seals only your copy`() = runTest {
        val sealed = seal(listOf(friend, me))
        assertEquals(listOf(listOf(friend)), ratchet_calls)
        assertEquals("ratchet:$friend", sealed.shared_body)
        assertEquals(mapOf(me to "pgp:$me"), sealed.recipient_bodies)
        assertEquals(listOf(me), own_calls)
    }

    @Test
    fun `a send without your address stays on the ratchet`() = runTest {
        val sealed = seal(listOf(friend))
        assertEquals(listOf(listOf(friend)), ratchet_calls)
        assertTrue(own_calls.isEmpty())
        assertTrue(sealed.recipient_bodies.isEmpty())
    }

    @Test
    fun `look-alike and other users' addresses never count as yours`() = runTest {
        val others = listOf(
            "windy@astermail.org.evil.com",
            "windy@aster.cx",
            "windyy@astermail.org",
            "windy@astermai1.org",
            "someone.else@realiased.me",
        )
        for (other in others) {
            val sealed = seal(listOf(other))
            assertEquals(listOf(listOf(other)), ratchet_calls)
            assertTrue(own_calls.isEmpty())
            assertFalse(sealed.shared_body.startsWith("pgp:"))
            assertTrue(sealed.recipient_bodies.isEmpty())
        }
    }

    @Test
    fun `a hidden recipient keeps the ratchet beside your own copy`() = runTest {
        val hidden = "secret@astermail.org"
        val sealed = seal(listOf(me), listOf(hidden))
        assertEquals(listOf(listOf(hidden)), ratchet_calls)
        assertEquals("ratchet:$hidden", sealed.recipient_bodies[hidden])
        assertEquals("pgp:$me", sealed.recipient_bodies[me])
        assertEquals("pgp:$me", sealed.shared_body)
    }

    @Test
    fun `a hidden copy to yourself is sealed without a ratchet`() = runTest {
        val sealed = seal(listOf(friend), listOf(me))
        assertEquals(listOf(listOf(friend)), ratchet_calls)
        assertEquals(mapOf(me to "pgp:$me"), sealed.recipient_bodies)
    }

    @Test
    fun `hidden recipients alone still fall back to your own address for the shared body`() = runTest {
        val hidden = "secret@astermail.org"
        val sealed = seal(emptyList(), listOf(hidden))
        assertEquals(listOf(listOf(me), listOf(hidden)), ratchet_calls)
        assertEquals("ratchet:$hidden", sealed.recipient_bodies[hidden])
    }
}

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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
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
    fun `hidden recipients alone leave the shared body sealed to your own key`() = runTest {
        val hidden = "secret@astermail.org"
        val sealed = seal(emptyList(), listOf(hidden))
        assertEquals(listOf(listOf(hidden)), ratchet_calls)
        assertEquals(listOf(me), own_calls)
        assertEquals("pgp:$me", sealed.shared_body)
        assertEquals(mapOf(hidden to "ratchet:$hidden"), sealed.recipient_bodies)
    }

    @Test
    fun `plus tagged and dotted forms match the own address on the hosted domain`() {
        val known = listOf("windy.cat@astermail.org")
        assertTrue(matches_own_address("windycat@astermail.org", known))
        assertTrue(matches_own_address("Windy.Cat+news@AsterMail.org", known))
        assertTrue(matches_own_address("w.i.n.d.y.c.a.t@astermail.org", known))
    }

    @Test
    fun `dots stay significant on a custom domain and plus tags are stripped`() {
        val known = listOf("windy.cat@custom.example")
        assertTrue(matches_own_address("windy.cat+x@custom.example", known))
        assertFalse(matches_own_address("windycat@custom.example", known))
    }

    @Test
    fun `look alike addresses do not match`() {
        val known = listOf("windy@astermail.org")
        assertFalse(matches_own_address("windy@astermail.org.evil.example", known))
        assertFalse(matches_own_address("windy@aster.cx", known))
        assertFalse(matches_own_address("windyy@astermail.org", known))
        assertFalse(matches_own_address("", known))
        assertFalse(matches_own_address("+tag@astermail.org", listOf("+tag@astermail.org")))
        assertFalse(matches_own_address("windy@astermail.org", listOf(null, "")))
    }

    @Test
    fun `a registered alias matches and another users alias does not`() {
        val known = listOf("windy@astermail.org", "side.alias@astermail.org")
        assertTrue(matches_own_address("sidealias+a@astermail.org", known))
        assertFalse(matches_own_address("other@astermail.org", known))
    }

    @Test
    fun `self copy addresses are parsed from the server message`() {
        assertEquals(
            listOf("a@astermail.org", "b@custom.example"),
            parse_self_copy_addresses("a@astermail.org,b@custom.example,a@astermail.org"),
        )
        assertTrue(parse_self_copy_addresses("not an address @@ x@").isEmpty())
    }

    @Test
    fun `the own copy is sealed only to the local own key`() {
        val seen = ArrayList<List<String>>()
        val sealed = seal_to_own_key_only(
            own_public_key = "OWN_KEY",
            can_encrypt_to = { it == "OWN_KEY" },
            encrypt_and_sign = { keys -> seen.add(keys); "sealed" },
        )
        assertEquals("sealed", sealed)
        assertEquals(listOf(listOf("OWN_KEY")), seen)
    }

    @Test
    fun `a missing or unusable own key fails closed without sealing`() {
        var called = false
        for (key in listOf<String?>(null, "", "  ", "BAD")) {
            try {
                seal_to_own_key_only(key, { it == "OWN_KEY" }, { called = true; "x" })
                fail("expected failure for $key")
            } catch (_: PgpFallbackSealException) {
            }
        }
        assertFalse(called)
        try {
            seal_to_own_key_only("OWN_KEY", { true }, { null })
            fail("expected failure")
        } catch (_: PgpFallbackSealException) {
        }
        assertNull(null)
    }

    @Test
    fun `structured self addresses win over message text`() {
        val details = mapOf("self_addresses" to "a@astermail.org\nb@custom.example")
        assertEquals(
            listOf("a@astermail.org", "b@custom.example"),
            read_self_addresses(details, "ignored c@x.example"),
        )
        assertEquals(listOf("c@x.example"), read_self_addresses(emptyMap(), "c@x.example"))
    }

    @Test
    fun `a hostile server naming a contact is not learned`() {
        val known = listOf("me@astermail.org", "side@custom.example")
        assertTrue(accept_learned_own_addresses(listOf("friend@gmail.com"), known).isEmpty())
        assertTrue(accept_learned_own_addresses(listOf("other@astermail.org"), known).isEmpty())
        assertTrue(accept_learned_own_addresses(listOf("other@realiased.me"), known).isEmpty())
    }

    @Test
    fun `an address in an own custom domain or an exact own form is learned`() {
        val known = listOf("me@astermail.org", "side@custom.example")
        assertEquals(
            listOf("catchall@custom.example"),
            accept_learned_own_addresses(listOf("catchall@custom.example"), known),
        )
        assertEquals(
            listOf("m.e+x@astermail.org"),
            accept_learned_own_addresses(listOf("m.e+x@astermail.org"), known),
        )
    }

    @Test
    fun `canonical form parity with the server on shared and custom domains`() {
        assertEquals("me@astermail.org", canonical_own_address_form("M.e+tag@AsterMail.org"))
        assertEquals("me@aster.me", canonical_own_address_form("M.e+tag@Aster.me"))
        assertEquals("a.b@custom.example", canonical_own_address_form("a.b@custom.example"))
        assertFalse(matches_own_address("ab@custom.example", listOf("a.b@custom.example")))
        assertTrue(matches_own_address("a.b@realiased.me", listOf("ab@realiased.me")))
        assertEquals("", canonical_own_address_form("@x.example"))
    }
}

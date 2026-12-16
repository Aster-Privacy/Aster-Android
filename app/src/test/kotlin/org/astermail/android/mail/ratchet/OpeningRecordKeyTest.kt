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

import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class OpeningRecordKeyTest {

    private val identity = "BAEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQE="
    private val ephemeral = "BAICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgICAgI="
    private val dh_one = "BAMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwMDAwM="
    private val dh_two = "BAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQEBAQ="
    private val nonce = "BQUFBQUFBQUFBQUF"
    private val ciphertext = "BgYGBgYGBgYGBgYGBgYGBgYGBgYGBgYGBgYGBgYGBgY="
    private val padded_dh = " \r\n\t$dh_one"

    @Before
    fun set_up() {
        mockkStatic(android.util.Base64::class)
        every { android.util.Base64.encodeToString(any(), any()) } answers {
            java.util.Base64.getEncoder().encodeToString(firstArg())
        }
        every { android.util.Base64.decode(any<String>(), any()) } answers {
            java.util.Base64.getDecoder().decode(firstArg<String>().filterNot { it.isWhitespace() })
        }
    }

    @After
    fun tear_down() {
        unmockkStatic(android.util.Base64::class)
    }

    private fun opening(
        ephemeral_key: String = ephemeral,
        dh_public: String = dh_one,
        message_number: Int = 7,
        nonce: String = this.nonce,
        ciphertext: String = this.ciphertext,
        pq_ciphertext: String? = null,
    ) = RatchetRecipientData(
        ephemeral_key = ephemeral_key,
        header = MessageHeader(dh_public = dh_public, previous_chain_length = 0, message_number = message_number),
        ciphertext = ciphertext,
        nonce = nonce,
        pq_ciphertext = pq_ciphertext,
    )

    private fun keys(recipient: RatchetRecipientData = opening()): List<String> =
        LaneReplay.bootstrap_record_keys(identity, recipient)!!

    private fun raw_key(dh_public: String): String =
        LaneReplay.legacy_bootstrap_key(identity, ephemeral, null, dh_public, "7")

    private fun claim(stored: Any?, recipient: RatchetRecipientData, message: String) =
        LaneReplay.claim_bootstrap(stored, keys(recipient), message, 100L)

    private fun split_record() = LaneReplayRecord(
        0,
        listOf(
            LaneReplayEntry(raw_key(dh_one), "m1", 10),
            LaneReplayEntry(raw_key(padded_dh), "m2", 11),
        ),
    )

    @Test
    fun the_key_matches_bridge() {
        assertEquals("LhkFz+P0Q69CJrNhpYmcIw==", LaneReplay.opening_record_key(identity, opening()))
    }

    @Test
    fun whitespace_and_spare_bits_are_the_same_opening() {
        val base = LaneReplay.opening_record_key(identity, opening())

        assertEquals(base, LaneReplay.opening_record_key(identity, opening(ephemeral_key = " \r\n\t$ephemeral")))
        assertEquals(base, LaneReplay.opening_record_key(identity, opening(dh_public = padded_dh)))
        assertEquals(base, LaneReplay.opening_record_key(identity, opening(ephemeral_key = ephemeral.dropLast(2) + "J=")))
        assertEquals(base, LaneReplay.opening_record_key(identity, opening(ciphertext = ciphertext.dropLast(2) + "Z=")))
    }

    @Test
    fun an_unused_post_quantum_ciphertext_is_the_same_opening() {
        assertEquals(
            LaneReplay.opening_record_key(identity, opening()),
            LaneReplay.opening_record_key(identity, opening(pq_ciphertext = "CQkJ")),
        )
    }

    @Test
    fun a_different_opening_has_a_different_key() {
        val base = LaneReplay.opening_record_key(identity, opening())

        assertNotEquals(base, LaneReplay.opening_record_key(identity, opening(dh_public = dh_two)))
        assertNotEquals(base, LaneReplay.opening_record_key(identity, opening(message_number = 8)))
        assertNotEquals(base, LaneReplay.opening_record_key(identity, opening(nonce = "BwcHBwcHBwcHBwcH")))
    }

    @Test
    fun an_undecodable_opening_has_no_key() {
        assertNull(LaneReplay.opening_record_key(identity, opening(message_number = -1)))
        assertNull(LaneReplay.opening_record_key(identity, opening(nonce = "!")))
        assertNull(LaneReplay.bootstrap_record_keys(identity, opening(message_number = -1)))
    }

    @Test
    fun respelled_openings_are_refused() {
        val stored = claim(LaneReplay.EMPTY, opening(), "m1").record

        assertEquals(BootstrapClaim.REPLAYED, claim(stored, opening(ephemeral_key = " \r\n\t$ephemeral"), "m2").claim)
        assertEquals(BootstrapClaim.REPLAYED, claim(stored, opening(dh_public = padded_dh), "m2").claim)
        assertEquals(BootstrapClaim.REPLAYED, claim(stored, opening(pq_ciphertext = "CQkJ"), "m2").claim)
        assertEquals(BootstrapClaim.SAME_MESSAGE, claim(stored, opening(dh_public = padded_dh), "m1").claim)
    }

    @Test
    fun an_opening_recorded_by_an_older_build_is_still_used() {
        val stored = LaneReplayRecord(0, listOf(LaneReplayEntry(raw_key(dh_one), "m1", 10)))

        assertEquals(BootstrapClaim.SAME_MESSAGE, claim(stored, opening(), "m1").claim)
        assertEquals(BootstrapClaim.REPLAYED, claim(stored, opening(), "m2").claim)
        assertEquals(BootstrapClaim.REPLAYED, claim(stored, opening(dh_public = padded_dh), "m2").claim)
    }

    @Test
    fun an_older_record_gains_the_new_key() {
        val stored = LaneReplayRecord(0, listOf(LaneReplayEntry(raw_key(dh_one), "m1", 10)))

        val outcome = claim(stored, opening(), "m1")

        assertTrue(outcome.changed)
        assertTrue(outcome.record.e.any { it.k == keys()[0] && it.m == "m1" && it.t == 10L })
        assertEquals(BootstrapClaim.REPLAYED, claim(outcome.record, opening(pq_ciphertext = "CQkJ"), "m2").claim)
    }

    @Test
    fun a_respelled_copy_an_older_build_recorded_does_not_take_the_opening() {
        val outcome = claim(split_record(), opening(dh_public = padded_dh), "m2")

        assertEquals(BootstrapClaim.REPLAYED, outcome.claim)
        assertFalse(outcome.changed)
    }

    @Test
    fun the_original_still_opens_once_a_respelled_copy_was_recorded() {
        val outcome = claim(split_record(), opening(), "m1")

        assertEquals(BootstrapClaim.SAME_MESSAGE, outcome.claim)
        assertEquals(BootstrapClaim.REPLAYED, claim(outcome.record, opening(dh_public = padded_dh), "m2").claim)
    }

    @Test
    fun a_reseen_older_opening_keeps_one_slot() {
        val stored = LaneReplayRecord(0, listOf(LaneReplayEntry(raw_key(dh_one), "m1", 10)))

        val outcome = claim(stored, opening(), "m1")

        assertEquals(BootstrapClaim.SAME_MESSAGE, outcome.claim)
        assertEquals(listOf(LaneReplayEntry(keys()[0], "m1", 10)), outcome.record.e)
        val again = claim(outcome.record, opening(), "m1")
        assertEquals(BootstrapClaim.SAME_MESSAGE, again.claim)
        assertEquals(1, again.record.e.size)
        assertEquals(BootstrapClaim.REPLAYED, claim(again.record, opening(dh_public = padded_dh), "m2").claim)
    }

    @Test
    fun a_respelled_ephemeral_key_is_the_same_key() {
        val spare_bits = ephemeral.dropLast(2) + "J="

        assertTrue(LaneReplay.same_key_text(ephemeral, " \r\n\t$ephemeral"))
        assertTrue(LaneReplay.same_key_text(ephemeral, spare_bits))
        assertFalse(LaneReplay.same_key_text(ephemeral, dh_one))
        assertTrue(RatchetIdentityPinRules.pq_prekey_accepts(ephemeral, " \r\n\t$ephemeral"))
        assertTrue(RatchetIdentityPinRules.pq_prekey_accepts(ephemeral, spare_bits))
        assertFalse(RatchetIdentityPinRules.pq_prekey_accepts(ephemeral, dh_one))
    }
}

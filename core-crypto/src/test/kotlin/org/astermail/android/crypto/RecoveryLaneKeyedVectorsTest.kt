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

package org.astermail.android.crypto

import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import org.astermail.android.crypto.ratchet.RatchetCrypto
import org.astermail.android.crypto.ratchet.RecoveryLane
import org.astermail.android.crypto.ratchet.RecoveryLaneKey
import org.astermail.android.crypto.ratchet.RecoveryLaneKeyed
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class RecoveryLaneKeyedVectorsTest {

    private lateinit var inputs: JSONObject
    private lateinit var expected: JSONObject

    @Before
    fun set_up() {
        mockkStatic(android.util.Base64::class)
        every { android.util.Base64.decode(any<String>(), any()) } answers {
            val text = firstArg<String>()
            val flags = secondArg<Int>()
            if (flags and android.util.Base64.URL_SAFE != 0) {
                java.util.Base64.getUrlDecoder().decode(text.trimEnd('='))
            } else {
                java.util.Base64.getDecoder().decode(text)
            }
        }
        every { android.util.Base64.encodeToString(any<ByteArray>(), any()) } answers {
            val bytes = firstArg<ByteArray>()
            val flags = secondArg<Int>()
            if (flags and android.util.Base64.URL_SAFE != 0) {
                java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
            } else {
                java.util.Base64.getEncoder().encodeToString(bytes)
            }
        }
        val stream = checkNotNull(
            javaClass.classLoader?.getResourceAsStream("recovery_lane_keyed_vectors.json"),
        )
        val vectors = JSONObject(stream.bufferedReader().use { it.readText() })
        inputs = vectors.getJSONObject("inputs")
        expected = vectors.getJSONObject("expected")
    }

    @After
    fun tear_down() {
        unmockkStatic(android.util.Base64::class)
    }

    private fun b64(value: String): ByteArray = java.util.Base64.getDecoder().decode(value)

    private fun enc(value: ByteArray): String = java.util.Base64.getEncoder().encodeToString(value)

    private fun now(): Long = inputs.getLong("not_after") - RecoveryLaneKey.LIFETIME_SECONDS

    private fun vector_key(): RecoveryLaneKey.Built = RecoveryLaneKey.build(
        inputs.getString("recipient_identity_jwk"),
        inputs.getString("recipient_identity_public"),
        inputs.getLong("lane_key_id"),
        inputs.getLong("not_after"),
        b64(inputs.getString("lane_ec_private")),
        b64(inputs.getString("lane_kem_seed")),
    )

    private fun transcript(message_number: Int? = null): RecoveryLane.Transcript {
        val t = inputs.getJSONObject("transcript")
        return RecoveryLane.Transcript(
            dh_public = t.getString("dh_public"),
            previous_chain_length = t.getInt("previous_chain_length"),
            message_number = message_number ?: t.getInt("message_number"),
            nonce = t.getString("nonce"),
            sent_at = t.getLong("sent_at"),
        )
    }

    private fun expected_lane(): RecoveryLane.Data {
        val lane = expected.getJSONObject("lane")
        return RecoveryLane.Data(
            v = lane.getInt("v"),
            epk = lane.getString("epk"),
            kem_ct = lane.getString("kem_ct"),
            ciphertext = null,
            nonce = null,
            rid = lane.getString("rid"),
            sct = lane.getString("sct"),
            snonce = lane.getString("snonce"),
            t = lane.getLong("t"),
            lk = lane.getLong("lk"),
        )
    }

    private fun expected_secret(): RecoveryLaneKey.Secret = checkNotNull(
        RecoveryLaneKey.open_private(
            inputs.getString("recipient_identity_jwk"),
            expected.getString("record"),
            expected.getString("sealed_private"),
        ),
    )

    @Test
    fun builds_the_lane_key_record_byte_for_byte() {
        val built = vector_key()
        assertEquals(expected.getString("record"), built.record)
        assertEquals(expected.getString("lane_ec_public"), built.secret.key.ec_public)
        assertEquals(expected.getString("lane_pq_public"), built.secret.key.pq_public)
        assertEquals(expected.getString("lane_pq_secret"), enc(built.secret.pq_secret))
        val digest = RatchetCrypto.sha256(RecoveryLaneKey.encode_message(built.secret.key))
        assertEquals(
            expected.getString("record_message_sha256"),
            digest.joinToString("") { "%02x".format(it) },
        )
    }

    @Test
    fun seals_the_private_half_byte_for_byte_and_opens_it_again() {
        val built = vector_key()
        val sealed = RecoveryLaneKey.seal_private(
            inputs.getString("recipient_identity_jwk"),
            built.record,
            built.secret,
            b64(inputs.getString("storage_nonce")),
        )
        assertEquals(expected.getString("sealed_private"), sealed)
        val opened = expected_secret()
        assertEquals(expected.getString("lane_pq_secret"), enc(opened.pq_secret))
        assertEquals(inputs.getString("lane_ec_private"), enc(opened.ec_private))
        assertNull(
            RecoveryLaneKey.open_private(
                inputs.getString("sender_identity_jwk"),
                expected.getString("record"),
                expected.getString("sealed_private"),
            ),
        )
    }

    @Test
    fun seals_the_lane_byte_for_byte() {
        val lane = RecoveryLaneKeyed.seal(
            inputs.getString("plaintext"),
            inputs.getString("conversation_id"),
            inputs.getString("sender_identity_public"),
            inputs.getString("sender_identity_jwk"),
            vector_key().secret.key,
            transcript(),
            RecoveryLaneKeyed.Randomness(
                b64(inputs.getString("ephemeral_private")),
                b64(inputs.getString("kem_message")),
                b64(inputs.getString("lane_nonce")),
            ),
        )
        assertEquals(expected_lane(), lane)
    }

    @Test
    fun opens_the_vector_lane_with_the_lane_key() {
        val opened = RecoveryLaneKeyed.open(
            expected_lane(),
            inputs.getString("conversation_id"),
            inputs.getString("sender_identity_public"),
            inputs.getString("recipient_identity_jwk"),
            expected_secret(),
            transcript(),
        )
        assertEquals(inputs.getString("plaintext"), opened)
    }

    @Test
    fun verifies_the_record_only_for_its_identity_and_lifetime() {
        val record = expected.getString("record")
        val key = RecoveryLaneKey.verify_record(record, inputs.getString("recipient_identity_public"), now())
        assertEquals(inputs.getLong("lane_key_id"), key?.lane_key_id)
        assertNull(RecoveryLaneKey.verify_record(record, inputs.getString("sender_identity_public"), now()))
        assertNull(
            RecoveryLaneKey.verify_record(
                record,
                inputs.getString("recipient_identity_public"),
                inputs.getLong("not_after"),
            ),
        )
        assertNull(
            RecoveryLaneKey.verify_record(
                record,
                inputs.getString("recipient_identity_public"),
                inputs.getLong("not_after") - RecoveryLaneKey.MAX_AHEAD_SECONDS - 1,
            ),
        )
        val tampered = b64(record)
        tampered[60] = (tampered[60].toInt() xor 1).toByte()
        assertNull(RecoveryLaneKey.verify_record(enc(tampered), inputs.getString("recipient_identity_public"), now()))
    }

    @Test
    fun stays_closed_to_the_long_term_identity_keys_alone() {
        val own = RecoveryLane.OwnKeys(
            identity_jwk = inputs.getString("recipient_identity_jwk"),
            identity_public = inputs.getString("recipient_identity_public"),
        )
        assertNull(
            RecoveryLane.open_unauthenticated(
                expected_lane(),
                inputs.getString("conversation_id"),
                inputs.getString("sender_identity_public"),
                own,
                "",
            ),
        )
        val other = RecoveryLaneKey.generate(
            inputs.getString("recipient_identity_jwk"),
            inputs.getString("recipient_identity_public"),
            now(),
        ).secret
        assertNull(
            RecoveryLaneKeyed.open(
                expected_lane().copy(lk = other.key.lane_key_id),
                inputs.getString("conversation_id"),
                inputs.getString("sender_identity_public"),
                inputs.getString("recipient_identity_jwk"),
                other,
                transcript(),
            ),
        )
    }

    @Test
    fun rejects_a_changed_transcript_or_binding() {
        val secret = expected_secret()
        val conversation = inputs.getString("conversation_id")
        val sender = inputs.getString("sender_identity_public")
        val jwk = inputs.getString("recipient_identity_jwk")
        assertNull(RecoveryLaneKeyed.open(expected_lane(), conversation, sender, jwk, secret, transcript(6)))
        assertNull(RecoveryLaneKeyed.open(expected_lane(), conversation, sender, jwk, secret, null))
        assertNull(RecoveryLaneKeyed.open(expected_lane().copy(lk = 8), conversation, sender, jwk, secret, transcript()))
        assertNull(RecoveryLaneKeyed.open(expected_lane().copy(v = 1), conversation, sender, jwk, secret, transcript()))
        assertNull(
            RecoveryLaneKeyed.open(
                expected_lane().copy(rid = inputs.getString("sender_identity_public")),
                conversation,
                sender,
                jwk,
                secret,
                transcript(),
            ),
        )
        assertNull(RecoveryLaneKeyed.open(expected_lane(), "other", sender, jwk, secret, transcript()))
    }

    @Test
    fun still_opens_lanes_written_by_the_current_release() {
        val recipient = RecoveryLane.RecipientKeys(
            identity_public = inputs.getString("recipient_identity_public"),
            pq_identity_public = null,
        )
        val lane = RecoveryLane.seal(
            "current lane",
            inputs.getString("conversation_id"),
            inputs.getString("sender_identity_public"),
            recipient,
            inputs.getString("sender_identity_jwk"),
            transcript(),
        )
        assertEquals(RecoveryLane.VERSION, lane.v)
        assertNotNull(lane.ciphertext)
        val own = RecoveryLane.OwnKeys(
            identity_jwk = inputs.getString("recipient_identity_jwk"),
            identity_public = inputs.getString("recipient_identity_public"),
        )
        assertEquals(
            "current lane",
            RecoveryLane.open(
                lane,
                inputs.getString("conversation_id"),
                inputs.getString("sender_identity_public"),
                own,
                "",
                transcript(),
            ),
        )
    }
}

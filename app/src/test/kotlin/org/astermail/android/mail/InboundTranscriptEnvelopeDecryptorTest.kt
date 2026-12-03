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

import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class InboundTranscriptEnvelopeDecryptorTest {

    private lateinit var vectors: JSONObject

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

        val stream = checkNotNull(
            javaClass.classLoader?.getResourceAsStream("inbound_transcript_envelope_vectors.json"),
        )
        vectors = JSONObject(stream.bufferedReader().use { it.readText() })
    }

    @After
    fun tear_down() {
        unmockkAll()
    }

    private val other_owner = "11111111-1111-1111-1111-111111111111"

    private fun decode(value: String): ByteArray = java.util.Base64.getDecoder().decode(value)

    private fun b64(bytes: ByteArray): String = java.util.Base64.getEncoder().encodeToString(bytes)

    private fun b64url(bytes: ByteArray): String =
        java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    private fun recipient_point() = decode(vectors.getString("recipient_p256_public_sec1_b64"))

    private fun pq_secret_b64() = vectors.getString("recipient_ml_kem768_decapsulation_key_b64")

    private fun identity_jwk(point: ByteArray? = recipient_point()): String {
        val jwk = JSONObject()
            .put("kty", "EC")
            .put("crv", "P-256")
            .put("d", b64url(decode(vectors.getString("recipient_p256_private_scalar_b64"))))
        if (point != null) {
            jwk.put("x", b64url(point.copyOfRange(1, 33))).put("y", b64url(point.copyOfRange(33, 65)))
        }
        return jwk.toString()
    }

    private fun key_set(
        jwk: String = identity_jwk(),
        pq_secret: String? = pq_secret_b64(),
    ) = InboundRatchetKeySet(identity_jwk = jwk, pq_identity_secret_b64 = pq_secret)

    private fun owner() = vectors.getString("bound_owner_user_id")

    private fun block() = vectors.getJSONObject("pq_transcript")

    private fun envelope() = decode(block().getString("envelope_b64"))

    private fun nonce() = decode(block().getString("nonce_b64"))

    private fun open(
        enc: ByteArray = envelope(),
        owner_user_id: String? = owner(),
        keys: List<InboundRatchetKeySet> = listOf(key_set()),
    ) = InboundEnvelopeDecryptor.decrypt_bytes(enc, nonce(), keys, owner_user_id)

    private fun expected_plaintext() = vectors.getString("plaintext_utf8").toByteArray()

    private fun flipped(index: Int) = envelope().also { it[index] = (it[index].toInt() xor 0x01).toByte() }

    @Test
    fun transcript_envelope_matches_the_backend_wire_layout() {
        val enc = envelope()

        assertEquals(7, block().getInt("marker"))
        assertEquals(InboundEnvelopeDecryptor.PQ_TRANSCRIPT_MARKER, enc[0])
        assertEquals(0x04.toByte(), enc[1])
        assertEquals(1154, InboundEnvelopeDecryptor.header_length(0x07))
        assertTrue(enc.size > 1 + 65 + 1088 + 16)
        assertTrue(InboundEnvelopeDecryptor.is_owner_bound(0x07))
    }

    @Test
    fun opens_every_transcript_vector_for_its_owner() {
        assertArrayEquals(expected_plaintext(), open())
    }

    @Test
    fun opens_through_the_base64_entry_point_and_with_legacy_markers_refused() {
        assertArrayEquals(
            expected_plaintext(),
            InboundEnvelopeDecryptor.decrypt(block().getString("envelope_b64"), nonce(), listOf(key_set()), owner()),
        )
        assertArrayEquals(
            expected_plaintext(),
            InboundEnvelopeDecryptor.decrypt_bytes(
                envelope(),
                nonce(),
                listOf(key_set()),
                owner(),
                legacy_markers = false,
            ),
        )
    }

    @Test
    fun opens_with_a_private_only_identity_key() {
        assertArrayEquals(expected_plaintext(), open(keys = listOf(key_set(jwk = identity_jwk(point = null)))))
    }

    @Test
    fun opens_when_identity_and_pq_keys_live_in_separate_sets() {
        val keys = listOf(key_set(pq_secret = null), key_set(jwk = "", pq_secret = pq_secret_b64()))

        assertArrayEquals(expected_plaintext(), open(keys = keys))
    }

    @Test
    fun does_not_open_for_another_account_or_without_one() {
        for (missing in listOf(other_owner, null, "", "user-1")) {
            assertNull(open(owner_user_id = missing))
        }
    }

    @Test
    fun does_not_open_when_relabeled_as_an_older_format() {
        for (marker in listOf<Byte>(0x04, 0x06)) {
            val enc = envelope().also { it[0] = marker }

            assertNull(open(enc = enc))
            assertNull(open(enc = enc, owner_user_id = null))
        }
    }

    @Test
    fun binds_the_recipient_public_point() {
        val point = recipient_point().also { it[64] = (it[64].toInt() xor 0x01).toByte() }

        assertNull(open(keys = listOf(key_set(jwk = identity_jwk(point)))))
    }

    @Test
    fun rejects_a_malformed_recipient_point() {
        val half = JSONObject(identity_jwk()).apply { remove("y") }.toString()
        val short_x = JSONObject(identity_jwk()).put("x", b64url(ByteArray(31) { 1 })).toString()

        assertNull(open(keys = listOf(key_set(jwk = half))))
        assertNull(open(keys = listOf(key_set(jwk = short_x))))
    }

    @Test
    fun rejects_an_altered_ciphertext_kem_ciphertext_or_ephemeral_key() {
        for (index in listOf(envelope().size - 1, 1 + 65 + 10, 1 + 65 + 1087, 40)) {
            assertNull(open(enc = flipped(index)))
        }
    }

    @Test
    fun rejects_a_decapsulation_key_of_the_wrong_length() {
        val secret = decode(pq_secret_b64())
        val seed = vectors.getString("recipient_ml_kem768_seed_b64")

        for (wrong in listOf(b64(secret.copyOfRange(0, 2399)), b64(secret + 0x00), seed)) {
            assertNull(open(keys = listOf(key_set(pq_secret = wrong))))
        }
    }

    @Test
    fun rejects_an_altered_encapsulation_key_inside_the_decapsulation_key() {
        val secret = decode(pq_secret_b64())
        secret[1152 + 100] = (secret[1152 + 100].toInt() xor 0x01).toByte()

        assertNull(open(keys = listOf(key_set(pq_secret = b64(secret)))))
    }

    @Test
    fun rejects_truncated_envelopes_and_bad_nonces() {
        val enc = envelope()

        for (length in listOf(0, 1, 66, 1154, 1155, enc.size - 1)) {
            assertNull(open(enc = enc.copyOfRange(0, length)))
        }
        assertNull(InboundEnvelopeDecryptor.decrypt_bytes(enc, ByteArray(11), listOf(key_set()), owner()))
        assertNull(InboundEnvelopeDecryptor.decrypt_bytes(enc, ByteArray(12), listOf(key_set()), owner()))
    }
}

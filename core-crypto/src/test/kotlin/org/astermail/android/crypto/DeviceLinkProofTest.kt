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

import org.astermail.android.crypto.ratchet.RatchetCrypto
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceLinkProofTest {

    private val vector: Map<String, String> =
        requireNotNull(javaClass.getResource("/device_link_proof_vector.txt"))
            .readText()
            .lines()
            .filter { it.contains('=') }
            .associate { it.substringBefore('=') to it.substringAfter('=').trim() }

    private val recipient = DeviceEnvelope.DeviceRecipient(
        ed25519_pk = decode("ed25519_pk"),
        mlkem_pk = decode("mlkem_pk"),
        x25519_pk = decode("x25519_pk"),
    )
    private val plaintext = vector.getValue("plaintext").toByteArray(Charsets.UTF_8)
    private val link_code = vector.getValue("link_code")
    private val proof_code = vector.getValue("proof_code")

    private fun decode(name: String) = DeviceEnvelope.base64url_decode(vector.getValue(name))

    private fun open(envelope: ByteArray) = DeviceEnvelope.open_secret_for_device(
        envelope,
        recipient,
        decode("mlkem_decaps"),
        decode("x25519_scalar"),
        DeviceEnvelope.ENVELOPE_V2,
    )

    private fun carries_proof(
        envelope: ByteArray,
        code: String,
        link: String,
        changed_shared_byte: Int? = null,
    ): Boolean {
        val eph_end = 4 + DeviceEnvelope.X25519_PK_BYTES
        val ct_end = eph_end + DeviceEnvelope.MLKEM_768_CT_BYTES
        val transcript = DeviceEnvelope.envelope_v2_transcript(
            recipient,
            envelope.copyOfRange(4, eph_end),
            envelope.copyOfRange(eph_end, ct_end),
        )
        val shared_secrets = RatchetCrypto.ml_kem_768_decapsulate(
            envelope.copyOfRange(eph_end, ct_end),
            decode("mlkem_decaps"),
        ) + DeviceEnvelope.x25519_agree(decode("x25519_scalar"), envelope.copyOfRange(4, eph_end))
        changed_shared_byte?.let { shared_secrets[it] = (shared_secrets[it].toInt() xor 1).toByte() }
        val expected = DeviceLinkProof.nonce(
            DeviceLinkProof.derive_key(code, link, recipient),
            link,
            transcript,
            shared_secrets,
            open(envelope),
        )
        return expected.contentEquals(envelope.copyOfRange(ct_end, ct_end + DeviceEnvelope.XNONCE_BYTES))
    }

    @Test
    fun matches_the_shared_vector() {
        val envelope = decode("envelope_v2_proof_code")

        assertArrayEquals(plaintext, open(envelope))
        assertTrue(carries_proof(envelope, proof_code, link_code))
        assertTrue(carries_proof(envelope, "abcd-efgh-jklm-npqr", "abcd-2345"))
    }

    @Test
    fun sealed_link_opens_as_before_and_carries_the_proof() {
        val envelope = DeviceEnvelope.seal_secret_for_linked_device(plaintext, recipient, "ABCD-2345", proof_code)

        assertArrayEquals(plaintext, open(envelope))
        assertTrue(carries_proof(envelope, proof_code, link_code))
        assertFalse(carries_proof(envelope, "ABCDEFGHJKLMNPQS", link_code))
        assertFalse(carries_proof(envelope, proof_code, "ABCD2346"))
    }

    @Test
    fun the_proof_depends_on_both_shared_secrets() {
        val envelope = decode("envelope_v2_proof_code")

        assertFalse(carries_proof(envelope, proof_code, link_code, changed_shared_byte = 0))
        assertFalse(carries_proof(envelope, proof_code, link_code, changed_shared_byte = 32))
    }

    @Test
    fun envelope_without_a_proof_still_opens_and_does_not_match() {
        val envelope = decode("envelope_v2")

        assertArrayEquals(plaintext, open(envelope))
        assertFalse(carries_proof(envelope, proof_code, link_code))
    }

    @Test
    fun generated_codes_are_long_and_unambiguous() {
        val shape = Regex("([A-HJ-NP-Z2-9]{4}-){3}[A-HJ-NP-Z2-9]{4}")
        val codes = List(50) { DeviceLinkProof.generate_code() }

        assertTrue(codes.all { shape.matches(it) })
        assertEquals(codes.size, codes.toSet().size)
    }

    @Test
    fun malformed_codes_are_refused() {
        for (code in listOf("", "ABCD", "ABCDEFGHJKLMNPQ0")) {
            assertThrows(IllegalArgumentException::class.java) {
                DeviceLinkProof.derive_key(code, link_code, recipient)
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            DeviceLinkProof.derive_key(proof_code, "ABCD", recipient)
        }
    }
}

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
import org.astermail.android.crypto.ratchet.RatchetCrypto
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class RatchetKeyCommitmentTest {

    @Before
    fun set_up() {
        mockkStatic(android.util.Base64::class)
        every { android.util.Base64.encodeToString(any(), any()) } answers {
            java.util.Base64.getEncoder().encodeToString(firstArg())
        }
        every { android.util.Base64.decode(any<String>(), any()) } answers {
            val text = firstArg<String>()
            val flags = secondArg<Int>()
            if (flags and android.util.Base64.URL_SAFE != 0) {
                java.util.Base64.getUrlDecoder().decode(text.trimEnd('='))
            } else {
                java.util.Base64.getMimeDecoder().decode(text)
            }
        }
    }

    @After
    fun tear_down() {
        DoubleRatchet.require_key_commitment = false
        unmockkStatic(android.util.Base64::class)
    }

    private val key_seven = ByteArray(32) { 7 }
    private val key_seven_commitment = "1YNAa3Cn0FMUi5u9T4m8gmB2rBSvt+jp8kU4JkBUKOc="
    private val counting_commitment = "yv7P84ilX9WUWG2QgI17g8spLsfa3VCivc6umQ+yFYw="

    private fun b64url(bytes: ByteArray): String =
        java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    private fun to_private_jwk(kp: RatchetCrypto.EcKeyPair): String {
        val d = RatchetCrypto.private_to_raw_d(kp.private_key)
        val x = kp.public_raw.copyOfRange(1, 33)
        val y = kp.public_raw.copyOfRange(33, 65)
        return "{\"kty\":\"EC\",\"crv\":\"P-256\",\"x\":\"${b64url(x)}\",\"y\":\"${b64url(y)}\",\"d\":\"${b64url(d)}\"}"
    }

    private fun session(): Pair<RatchetState, RatchetState> {
        val prekey = RatchetCrypto.generate_p256_keypair()
        val prekey_public = RatchetCrypto.b64_encode(prekey.public_raw)
        val shared = ByteArray(32) { 7 }
        val sender = DoubleRatchet.init_sender("conv", shared, prekey_public)
        val receiver = X3dh.init_receiver_state("conv", shared, to_private_jwk(prekey), prekey_public)
        return sender to receiver
    }

    private class Sealed(val data: RatchetRecipientData, val commitment: String)

    private fun sealed(sender: RatchetState, text: String): Sealed {
        val result = DoubleRatchet.encrypt(sender, text)
        val data = RatchetRecipientData(
            header = result.header,
            ciphertext = RatchetCrypto.b64_encode(result.ciphertext),
            nonce = RatchetCrypto.b64_encode(result.nonce),
        )
        return Sealed(data, RatchetKeyCommitment.encode(result.message_key))
    }

    private fun refused_with(message: String, block: () -> Unit) {
        val outcome = runCatching(block)
        assertTrue(outcome.isFailure)
        assertEquals(message, outcome.exceptionOrNull()?.message)
    }

    @Test
    fun `the commitment matches the web vectors`() {
        assertEquals(key_seven_commitment, RatchetKeyCommitment.encode(key_seven))
        assertEquals(counting_commitment, RatchetKeyCommitment.encode(ByteArray(32) { it.toByte() }))
    }

    @Test
    fun `a missing commitment holds and a malformed one does not`() {
        assertTrue(RatchetKeyCommitment.holds(key_seven, null))
        assertTrue(RatchetKeyCommitment.holds(key_seven, key_seven_commitment))
        val malformed = listOf(
            counting_commitment,
            key_seven_commitment.trimEnd('='),
            key_seven_commitment.replace('+', '-').replace('/', '_'),
            java.util.Base64.getEncoder().encodeToString(ByteArray(16) { 7 }),
            key_seven_commitment + "AAAA",
            " $key_seven_commitment",
            key_seven_commitment.substring(0, 42) + "d=",
            "",
        )
        for (value in malformed) assertFalse(value, RatchetKeyCommitment.holds(key_seven, value))
    }

    @Test
    fun `a committed message opens and a wrong commitment keeps the state`() {
        val (sender, receiver) = session()
        val first = sealed(sender, "first")
        val before = receiver.recv_message_number

        refused_with(RatchetKeyCommitment.mismatch_error) {
            DoubleRatchet.decrypt(receiver, first.data.copy(kc = counting_commitment))
        }
        assertEquals(before, receiver.recv_message_number)
        refused_with(RatchetKeyCommitment.mismatch_error) {
            DoubleRatchet.decrypt(receiver, first.data.copy(kc = "not base64"))
        }

        assertEquals("first", DoubleRatchet.decrypt(receiver, first.data.copy(kc = first.commitment)))
        val second = sealed(sender, "second")
        assertEquals("second", DoubleRatchet.decrypt(receiver, second.data))
    }

    @Test
    fun `a skipped key is kept when the commitment is wrong`() {
        val (sender, receiver) = session()
        val first = sealed(sender, "first")
        val second = sealed(sender, "second")
        assertEquals("second", DoubleRatchet.decrypt(receiver, second.data.copy(kc = second.commitment)))
        assertEquals(1, receiver.skipped_message_keys.size)

        assertTrue(runCatching { DoubleRatchet.decrypt(receiver, first.data.copy(kc = counting_commitment)) }.isFailure)
        assertEquals(1, receiver.skipped_message_keys.size)
        assertEquals("first", DoubleRatchet.decrypt(receiver, first.data.copy(kc = first.commitment)))
        assertEquals(0, receiver.skipped_message_keys.size)
    }

    @Test
    fun `the recovery lane path checks the commitment`() {
        val (sender, _) = session()
        val result = DoubleRatchet.encrypt(sender, "lane")
        val data = RatchetRecipientData(
            header = result.header,
            ciphertext = RatchetCrypto.b64_encode(result.ciphertext),
            nonce = RatchetCrypto.b64_encode(result.nonce),
        )
        val commitment = RatchetKeyCommitment.encode(result.message_key)

        assertEquals("lane", DoubleRatchet.decrypt_with_message_key(data, result.message_key))
        assertEquals("lane", DoubleRatchet.decrypt_with_message_key(data.copy(kc = commitment), result.message_key))
        refused_with(RatchetKeyCommitment.mismatch_error) {
            DoubleRatchet.decrypt_with_message_key(data.copy(kc = counting_commitment), result.message_key)
        }
    }

    @Test
    fun `a committed message marks the session`() {
        val (sender, receiver) = session()
        val first = sealed(sender, "first")
        assertFalse(receiver.key_committed)
        assertEquals("first", DoubleRatchet.decrypt(receiver, first.data))
        assertFalse(receiver.key_committed)

        val second = sealed(sender, "second")
        assertEquals("second", DoubleRatchet.decrypt(receiver, second.data.copy(kc = second.commitment)))
        assertTrue(receiver.key_committed)
    }

    @Test
    fun `a wrong commitment does not mark the session`() {
        val (sender, receiver) = session()
        val first = sealed(sender, "first")
        assertTrue(runCatching { DoubleRatchet.decrypt(receiver, first.data.copy(kc = counting_commitment)) }.isFailure)
        assertFalse(receiver.key_committed)
    }

    @Test
    fun `an opened skipped key with a commitment marks the session`() {
        val (sender, receiver) = session()
        val first = sealed(sender, "first")
        val second = sealed(sender, "second")
        assertEquals("second", DoubleRatchet.decrypt(receiver, second.data))
        assertFalse(receiver.key_committed)
        assertEquals("first", DoubleRatchet.decrypt(receiver, first.data.copy(kc = first.commitment)))
        assertTrue(receiver.key_committed)
    }

    @Test
    fun `an uncommitted message on a committed session opens while the switch is off`() {
        val (sender, receiver) = session()
        val first = sealed(sender, "first")
        assertEquals("first", DoubleRatchet.decrypt(receiver, first.data.copy(kc = first.commitment)))
        val second = sealed(sender, "second")
        assertEquals("second", DoubleRatchet.decrypt(receiver, second.data))
        assertTrue(receiver.key_committed)
    }

    @Test
    fun `the switch refuses an uncommitted message on a committed session`() {
        DoubleRatchet.require_key_commitment = true
        val (sender, receiver) = session()
        val first = sealed(sender, "first")
        val second = sealed(sender, "second")
        val third = sealed(sender, "third")
        assertEquals("third", DoubleRatchet.decrypt(receiver, third.data.copy(kc = third.commitment)))
        val before = receiver.recv_message_number
        val skipped_before = receiver.skipped_message_keys.size

        refused_with(DoubleRatchet.uncommitted_refused_error) { DoubleRatchet.decrypt(receiver, first.data) }
        assertEquals(before, receiver.recv_message_number)
        assertEquals(skipped_before, receiver.skipped_message_keys.size)

        assertEquals("first", DoubleRatchet.decrypt(receiver, first.data.copy(kc = first.commitment)))
        val fourth = sealed(sender, "fourth")
        refused_with(DoubleRatchet.uncommitted_refused_error) { DoubleRatchet.decrypt(receiver, fourth.data) }
        assertEquals("second", DoubleRatchet.decrypt(receiver, second.data.copy(kc = second.commitment)))
    }

    @Test
    fun `the switch still opens uncommitted mail on a session that never used a commitment`() {
        DoubleRatchet.require_key_commitment = true
        val (sender, receiver) = session()
        val first = sealed(sender, "first")
        assertEquals("first", DoubleRatchet.decrypt(receiver, first.data))
        assertFalse(receiver.key_committed)
    }

    @Test
    fun `the session mark survives a round trip and an older state reads as unmarked`() {
        val json = kotlinx.serialization.json.Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            explicitNulls = false
        }
        val (_, receiver) = session()
        receiver.key_committed = true
        val encoded = json.encodeToString(RatchetState.serializer(), receiver)
        assertTrue(encoded.contains("\"key_committed\":true"))
        assertTrue(json.decodeFromString(RatchetState.serializer(), encoded).key_committed)

        val legacy = json.parseToJsonElement(encoded).let { element ->
            kotlinx.serialization.json.JsonObject(
                (element as kotlinx.serialization.json.JsonObject).filterKeys { it != "key_committed" },
            )
        }.toString()
        assertFalse(json.decodeFromString(RatchetState.serializer(), legacy).key_committed)
    }
}

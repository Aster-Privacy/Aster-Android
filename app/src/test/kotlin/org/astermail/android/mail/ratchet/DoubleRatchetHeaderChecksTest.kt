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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class DoubleRatchetHeaderChecksTest {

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
        DoubleRatchet.unbound_policy = DoubleRatchet.UnboundPolicy.ACCEPT
        unmockkStatic(android.util.Base64::class)
    }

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

    private fun sealed(sender: RatchetState, text: String): RatchetRecipientData {
        val result = DoubleRatchet.encrypt(sender, text)
        return RatchetRecipientData(
            header = result.header,
            ciphertext = RatchetCrypto.b64_encode(result.ciphertext),
            nonce = RatchetCrypto.b64_encode(result.nonce),
        )
    }

    private fun unbound(sender: RatchetState, text: String): RatchetRecipientData {
        val result = DoubleRatchet.encrypt(sender, "discarded")
        val nonce = RatchetCrypto.random_bytes(12)
        val ciphertext = RatchetCrypto.aes_gcm_encrypt(text.toByteArray(Charsets.UTF_8), result.message_key, nonce, null)
        return RatchetRecipientData(
            header = result.header.copy(v = null),
            ciphertext = RatchetCrypto.b64_encode(ciphertext),
            nonce = RatchetCrypto.b64_encode(nonce),
        )
    }

    private fun snapshot(state: RatchetState): RatchetState =
        state.copy(
            skipped_message_keys = state.skipped_message_keys.toMutableList(),
            consumed_message_keys = state.consumed_message_keys.toMutableList(),
        )

    private fun refused_with(message: String, block: () -> Unit) {
        val outcome = runCatching(block)
        assertTrue(outcome.isFailure)
        assertEquals(message, outcome.exceptionOrNull()?.message)
    }

    @Test
    fun `a header version of zero is refused and keeps the state`() {
        val (sender, receiver) = session()
        val genuine = sealed(sender, "first")
        val before = snapshot(receiver)

        assertTrue(runCatching { DoubleRatchet.decrypt(receiver, genuine.copy(header = genuine.header.copy(v = 0))) }.isFailure)

        assertEquals(before, receiver)
        assertEquals("first", DoubleRatchet.decrypt(receiver, genuine))
    }

    @Test
    fun `a nonce that is not twelve bytes is refused`() {
        val (sender, receiver) = session()
        val genuine = sealed(sender, "first")
        val long_nonce = genuine.copy(nonce = RatchetCrypto.b64_encode(ByteArray(16)))
        val short_nonce = genuine.copy(nonce = RatchetCrypto.b64_encode(ByteArray(8)))

        refused_with(DoubleRatchet.malformed_header_error) { DoubleRatchet.decrypt(receiver, long_nonce) }
        refused_with(DoubleRatchet.malformed_header_error) { DoubleRatchet.decrypt(receiver, short_nonce) }
        assertEquals("first", DoubleRatchet.decrypt(receiver, genuine))
    }

    @Test
    fun `a ratchet key that is not a canonical uncompressed point is refused`() {
        val (sender, receiver) = session()
        val genuine = sealed(sender, "first")
        val raw = RatchetCrypto.b64_decode(genuine.header.dh_public)
        val compressed = byteArrayOf(if (raw[64].toInt() and 1 == 0) 0x02 else 0x03) + raw.copyOfRange(1, 33)
        val variants = listOf(
            RatchetCrypto.b64_encode(compressed),
            genuine.header.dh_public + "\n",
            genuine.header.dh_public.chunked(16).joinToString("\r\n"),
        )

        for (dh_public in variants) {
            val forged = genuine.copy(header = genuine.header.copy(dh_public = dh_public))
            refused_with(DoubleRatchet.malformed_header_error) { DoubleRatchet.decrypt(receiver, forged) }
        }
        assertEquals("first", DoubleRatchet.decrypt(receiver, genuine))
    }

    @Test
    fun `an unbound header opens by default and is refused when the policy refuses it`() {
        val (sender, receiver) = session()
        val first = unbound(sender, "old client")
        val second = unbound(sender, "old client again")

        assertEquals("old client", DoubleRatchet.decrypt(receiver, first))

        DoubleRatchet.unbound_policy = DoubleRatchet.UnboundPolicy.REFUSE
        val before = snapshot(receiver)
        refused_with(DoubleRatchet.unbound_refused_error) { DoubleRatchet.decrypt(receiver, second) }
        assertEquals(before, receiver)
    }

    @Test
    fun `skips across two chains are counted together`() {
        val (sender, receiver) = session()
        assertEquals("first", DoubleRatchet.decrypt(receiver, sealed(sender, "first")))
        val genuine = sealed(sender, "second")
        val next_chain = RatchetCrypto.b64_encode(RatchetCrypto.generate_p256_keypair().public_raw)
        val header = genuine.header.copy(dh_public = next_chain, previous_chain_length = 700, message_number = 700)
        val before = snapshot(receiver)

        refused_with("too many skipped messages (1399)") {
            DoubleRatchet.decrypt(receiver, genuine.copy(header = header))
        }
        assertEquals(before, receiver)
    }

    @Test
    fun `a skipped key that does not open the message falls through to the chain`() {
        val (sender, receiver) = session()
        val first = sealed(sender, "first")
        val second = sealed(sender, "second")
        assertEquals("first", DoubleRatchet.decrypt(receiver, first))
        receiver.skipped_message_keys.add(
            SkippedMessageKey(
                dh_public = second.header.dh_public,
                message_number = second.header.message_number,
                message_key = RatchetCrypto.b64_encode(ByteArray(32) { 4 }),
                timestamp = System.currentTimeMillis(),
            ),
        )

        assertEquals("second", DoubleRatchet.decrypt(receiver, second))
    }
}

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
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class HandshakeV5VectorTest {

    private lateinit var keys: JSONObject
    private lateinit var vectors: JSONObject

    private val pq_prekey_id = 7
    private val initiator_fingerprint = ByteArray(20) { 0xa1.toByte() }
    private val responder_fingerprint = ByteArray(20) { 0xb2.toByte() }

    private enum class Mode(val wire: String) { NONE("none"), IDENTITY("identity"), ONETIME("onetime") }

    private fun b64(name: String): ByteArray = java.util.Base64.getDecoder().decode(keys.getString(name))

    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    private fun unhex(text: String): ByteArray =
        ByteArray(text.length / 2) { i -> text.substring(i * 2, i * 2 + 2).toInt(16).toByte() }

    private fun std_b64(bytes: ByteArray): String = java.util.Base64.getEncoder().encodeToString(bytes)

    private val kem_pair by lazy { RatchetCrypto.ml_kem_768_keypair_from_seed(b64("kem_seed")) }

    private fun kem_shared(): ByteArray = RatchetCrypto.ml_kem_768_decapsulate(b64("kem_ciphertext"), kem_pair.secret_key)

    private fun one_time_id(): Int = keys.getInt("one_time_prekey_id")

    private fun receive_v5(
        mode: Mode,
        with_opk: Boolean,
        initiator: ByteArray = initiator_fingerprint,
    ): HandshakeV5.Secret = X3dh.receive_handshake(
        receiver_identity_jwk = keys.getString("receiver_identity_jwk"),
        receiver_signed_prekey_jwk = keys.getString("receiver_signed_prekey_jwk"),
        sender_identity_raw = b64("sender_identity_raw"),
        sender_ephemeral_raw = b64("sender_ephemeral_raw"),
        pq_shared_secret = if (mode == Mode.NONE) null else kem_shared(),
        pq_from_identity = mode == Mode.IDENTITY,
        x3dh_version = X3dh.VERSION_ACCOUNT_BOUND,
        pq_ciphertext = if (mode == Mode.NONE) null else b64("kem_ciphertext"),
        one_time_prekey_jwk = if (with_opk) keys.getString("receiver_one_time_prekey_jwk") else null,
        one_time_prekey_id = if (with_opk) one_time_id() else null,
        account_binding = HandshakeV5.Binding(
            initiator_fingerprint = initiator,
            responder_fingerprint = responder_fingerprint,
            responder_pq_identity = kem_pair.public_key,
        ),
        pq_public = if (mode == Mode.NONE) null else kem_pair.public_key,
        pq_key_id = when (mode) {
            Mode.NONE -> null
            Mode.IDENTITY -> X3dh.PQ_IDENTITY_KEY_ID
            Mode.ONETIME -> pq_prekey_id
        },
    )

    private fun spec_transcript(mode: Mode, with_opk: Boolean): ByteArray {
        val onetime = mode == Mode.ONETIME
        return HandshakeV5.encode_fields(
            listOf(
                "aster/handshake/transcript/v5".toByteArray(Charsets.UTF_8),
                byteArrayOf(5),
                initiator_fingerprint,
                responder_fingerprint,
                b64("sender_identity_raw"),
                b64("receiver_identity_raw"),
                b64("receiver_signed_prekey_raw"),
                b64("sender_ephemeral_raw"),
                if (with_opk) HandshakeV5.encode_u32(one_time_id()) else null,
                if (with_opk) b64("receiver_one_time_prekey_raw") else null,
                RatchetCrypto.sha256(kem_pair.public_key),
                if (onetime) HandshakeV5.encode_u32(pq_prekey_id) else null,
                if (onetime) RatchetCrypto.sha256(kem_pair.public_key) else null,
                if (mode == Mode.NONE) null else RatchetCrypto.sha256(b64("kem_ciphertext")),
            ),
        )
    }

    private fun legacy_secret(version: Int, mode: Mode): String = hex(
        X3dh.perform_receiver(
            receiver_identity_jwk = keys.getString("receiver_identity_jwk"),
            receiver_signed_prekey_jwk = keys.getString("receiver_signed_prekey_jwk"),
            sender_identity_raw = b64("sender_identity_raw"),
            sender_ephemeral_raw = b64("sender_ephemeral_raw"),
            pq_shared_secret = if (mode == Mode.NONE) null else kem_shared(),
            pq_from_identity = mode == Mode.IDENTITY,
            x3dh_version = version,
            pq_ciphertext = b64("kem_ciphertext"),
            one_time_prekey_jwk = if (version == 4) keys.getString("receiver_one_time_prekey_jwk") else null,
            one_time_prekey_id = if (version == 4) one_time_id() else null,
        ),
    )

    private fun mode_of(wire: String): Mode = Mode.values().first { it.wire == wire }

    private fun header_of(json: JSONObject): MessageHeader = MessageHeader(
        dh_public = json.getString("dh_public"),
        previous_chain_length = json.getInt("previous_chain_length"),
        message_number = json.getInt("message_number"),
        v = json.getInt("v"),
        sb = json.optString("sb").takeIf { it.isNotEmpty() },
    )

    @Before
    fun set_up() {
        mockkStatic(android.util.Base64::class)
        every { android.util.Base64.encodeToString(any(), any()) } answers {
            val bytes = firstArg<ByteArray>()
            val flags = secondArg<Int>()
            if (flags and android.util.Base64.URL_SAFE != 0) {
                java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
            } else {
                java.util.Base64.getEncoder().encodeToString(bytes)
            }
        }
        every { android.util.Base64.decode(any<String>(), any()) } answers {
            val text = firstArg<String>()
            val flags = secondArg<Int>()
            if (flags and android.util.Base64.URL_SAFE != 0) {
                java.util.Base64.getUrlDecoder().decode(text.trimEnd('='))
            } else {
                java.util.Base64.getDecoder().decode(text)
            }
        }
        keys = load("x3dh_v4_vectors.json")
        vectors = load("handshake_v5_vectors.json")
    }

    private fun load(name: String): JSONObject {
        val stream = checkNotNull(javaClass.classLoader?.getResourceAsStream(name))
        return JSONObject(stream.bufferedReader().use { it.readText() })
    }

    @After
    fun tear_down() {
        unmockkStatic(android.util.Base64::class)
    }

    @Test
    fun legacy_versions_one_to_four_stay_byte_identical() {
        val legacy = vectors.getJSONArray("legacy")
        assertEquals(12, legacy.length())
        for (index in 0 until legacy.length()) {
            val entry = legacy.getJSONObject(index)
            val version = entry.getInt("version")
            val mode = mode_of(entry.getString("mode"))
            assertEquals("v$version ${mode.wire}", entry.getString("expected_output"), legacy_secret(version, mode))
        }
    }

    @Test
    fun legacy_receive_carries_no_session_binding() {
        val secret = X3dh.receive_handshake(
            receiver_identity_jwk = keys.getString("receiver_identity_jwk"),
            receiver_signed_prekey_jwk = keys.getString("receiver_signed_prekey_jwk"),
            sender_identity_raw = b64("sender_identity_raw"),
            sender_ephemeral_raw = b64("sender_ephemeral_raw"),
            x3dh_version = X3dh.VERSION_ONE_TIME_BOUND,
            one_time_prekey_jwk = keys.getString("receiver_one_time_prekey_jwk"),
            one_time_prekey_id = one_time_id(),
        )

        assertNull(secret.session_binding)
        assertEquals(keys.getString("classical_v4"), hex(secret.shared_secret))
    }

    @Test
    fun the_ml_kem_public_key_is_recovered_from_the_secret_key() {
        assertArrayEquals(kem_pair.public_key, HandshakeV5.pq_public_from_secret(kem_pair.secret_key))
    }

    @Test
    fun v5_transcript_binding_and_secret_match_every_case() {
        val cases = vectors.getJSONArray("v5")
        assertEquals(4, cases.length())
        for (index in 0 until cases.length()) {
            val entry = cases.getJSONObject(index)
            val mode = mode_of(entry.getString("mode"))
            val with_opk = entry.getBoolean("one_time_prekey")
            val label = "${mode.wire} opk=$with_opk"
            val transcript = spec_transcript(mode, with_opk)

            assertEquals(label, entry.getString("transcript"), hex(transcript))
            assertEquals(label, entry.getString("session_binding"), hex(RatchetCrypto.sha256(transcript)))

            val derived = receive_v5(mode, with_opk)
            assertEquals(label, entry.getString("expected_output"), hex(derived.shared_secret))
            assertEquals(label, entry.getString("session_binding"), hex(checkNotNull(derived.session_binding)))
        }
    }

    @Test
    fun v5_transcript_builder_matches_the_spec_encoding() {
        val entry = vectors.getJSONArray("v5").getJSONObject(3)
        val transcript = HandshakeV5.transcript(
            HandshakeV5.TranscriptInput(
                ik_a = b64("sender_identity_raw"),
                ik_b = b64("receiver_identity_raw"),
                spk = b64("receiver_signed_prekey_raw"),
                ek = b64("sender_ephemeral_raw"),
                opk = b64("receiver_one_time_prekey_raw"),
                opk_id = one_time_id(),
                kem_ct = b64("kem_ciphertext"),
                pq_public = kem_pair.public_key,
                pq_key_id = pq_prekey_id,
                binding = HandshakeV5.Binding(initiator_fingerprint, responder_fingerprint, kem_pair.public_key),
            ),
        )

        assertEquals(entry.getString("transcript"), hex(transcript))
    }

    @Test
    fun a_transcript_without_required_fields_is_refused() {
        assertThrows(IllegalArgumentException::class.java) {
            HandshakeV5.transcript(
                HandshakeV5.TranscriptInput(
                    ik_a = b64("sender_identity_raw"),
                    ik_b = b64("receiver_identity_raw"),
                    spk = b64("receiver_signed_prekey_raw"),
                    ek = b64("sender_ephemeral_raw"),
                    opk = null,
                    opk_id = null,
                    kem_ct = null,
                    pq_public = null,
                    pq_key_id = null,
                    binding = null,
                ),
            )
        }
    }

    @Test
    fun an_account_bound_receive_without_a_binding_is_refused() {
        assertThrows(IllegalArgumentException::class.java) {
            X3dh.receive_handshake(
                receiver_identity_jwk = keys.getString("receiver_identity_jwk"),
                receiver_signed_prekey_jwk = keys.getString("receiver_signed_prekey_jwk"),
                sender_identity_raw = b64("sender_identity_raw"),
                sender_ephemeral_raw = b64("sender_ephemeral_raw"),
                x3dh_version = X3dh.VERSION_ACCOUNT_BOUND,
            )
        }
    }

    @Test
    fun one_time_prekey_signature_vector_verifies_and_a_forged_one_fails() {
        val vector = vectors.getJSONObject("negative").getJSONObject("one_time_prekey_signature")
        val key_id = vector.getInt("key_id")
        val public_key = vector.getString("public_key")

        assertEquals(
            vector.getString("digest"),
            hex(HandshakeV5.one_time_prekey_digest(HandshakeV5.KIND_EC, key_id, std_b64_decode(public_key))),
        )
        assertTrue(
            HandshakeV5.verify_one_time_prekey(
                vector.getString("signing_public_key"),
                HandshakeV5.KIND_EC,
                key_id,
                public_key,
                vector.getString("signature"),
            ),
        )
        assertFalse(
            HandshakeV5.verify_one_time_prekey(
                vector.getString("signing_public_key"),
                HandshakeV5.KIND_EC,
                key_id,
                public_key,
                vector.getString("forged_signature"),
            ),
        )
        assertFalse(
            HandshakeV5.verify_one_time_prekey(
                vector.getString("signing_public_key"),
                HandshakeV5.KIND_PQ,
                key_id,
                public_key,
                vector.getString("signature"),
            ),
        )
        assertFalse(
            HandshakeV5.verify_one_time_prekey(null, HandshakeV5.KIND_EC, key_id, public_key, vector.getString("signature")),
        )
        assertFalse(
            HandshakeV5.verify_one_time_prekey(vector.getString("signing_public_key"), HandshakeV5.KIND_EC, key_id, public_key, null),
        )
    }

    private fun std_b64_decode(text: String): ByteArray = java.util.Base64.getDecoder().decode(text)

    @Test
    fun the_bundle_signing_key_matches_the_vector_and_signs_deterministically() {
        val vector = vectors.getJSONObject("negative").getJSONObject("one_time_prekey_signature")
        val signing_key = checkNotNull(HandshakeV5.derive_bundle_signing_key(keys.getString("receiver_identity_jwk")))

        assertEquals(vector.getString("signing_public_key"), signing_key.identity_public)
        val signature = HandshakeV5.sign_one_time_prekey(
            signing_key,
            HandshakeV5.KIND_EC,
            vector.getInt("key_id"),
            vector.getString("public_key"),
        )
        assertEquals(vector.getString("signature"), signature)
    }

    @Test
    fun a_wrong_account_fingerprint_changes_the_secret() {
        val vector = vectors.getJSONObject("negative").getJSONObject("wrong_account_fingerprint")
        val wrong = unhex(vector.getString("initiator_fingerprint"))
        val right = receive_v5(Mode.NONE, false)
        val derived = receive_v5(Mode.NONE, false, wrong)

        assertEquals(vector.getString("expected_output"), hex(derived.shared_secret))
        assertNotEquals(hex(right.shared_secret), hex(derived.shared_secret))
        assertNotEquals(hex(checkNotNull(right.session_binding)), hex(checkNotNull(derived.session_binding)))
    }

    @Test
    fun account_fingerprints_round_trip_through_lowercase_hex() {
        val fingerprint = unhex("5ea1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1")

        assertEquals("5ea1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1a1", HandshakeV5.fingerprint_to_hex(fingerprint))
        assertArrayEquals(fingerprint, HandshakeV5.fingerprint_bytes("5EA1 A1A1 A1A1 A1A1 A1A1 A1A1 A1A1 A1A1 A1A1 A1A1"))
        assertNull(HandshakeV5.fingerprint_from_hex("5EA1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1A1"))
        assertNull(HandshakeV5.fingerprint_from_hex("5ea1"))
        assertNull(HandshakeV5.fingerprint_from_hex(null))
    }

    @Test
    fun header_ad_matches_formats_two_and_three() {
        val vector = vectors.getJSONObject("negative").getJSONObject("header_ad")
        val header = header_of(vector.getJSONObject("header"))
        val tampered = header_of(vector.getJSONObject("tampered_header"))

        assertEquals(vector.getString("ad_v3"), hex(DoubleRatchet.serialize_header_for_ad(header)))
        assertEquals(
            vector.getString("ad_v2"),
            hex(DoubleRatchet.serialize_header_for_ad(header.copy(v = 2, sb = null))),
        )
        assertNotEquals(vector.getString("ad_v3"), hex(DoubleRatchet.serialize_header_for_ad(tampered)))
        assertThrows(IllegalArgumentException::class.java) {
            DoubleRatchet.serialize_header_for_ad(header.copy(sb = null))
        }
    }

    @Test
    fun a_bound_session_only_accepts_its_own_v3_headers() {
        val binding = std_b64(RatchetCrypto.sha256(byteArrayOf(1, 2, 3)))
        val header = MessageHeader(dh_public = "AA==", previous_chain_length = 0, message_number = 0, v = 3, sb = binding)

        HandshakeV5.check_bound_header(header, binding)
        HandshakeV5.check_bound_header(header.copy(v = 2, sb = null), null)
        assertThrows(BoundSessionHeaderException::class.java) {
            HandshakeV5.check_bound_header(header.copy(v = 2, sb = null), binding)
        }
        assertThrows(BoundSessionHeaderException::class.java) {
            HandshakeV5.check_bound_header(header.copy(sb = std_b64(ByteArray(32))), binding)
        }
    }

    private fun bound_pair(): Pair<RatchetState, RatchetState> {
        val shared_secret = ByteArray(32) { 9 }
        val binding = std_b64(RatchetCrypto.sha256(byteArrayOf(4, 5, 6)))
        val spk_b64 = keys.getString("receiver_signed_prekey_raw")
        val bob = X3dh.init_receiver_state(
            conversation_id = "conv-v5",
            shared_secret = shared_secret.copyOf(),
            own_signed_prekey_jwk = keys.getString("receiver_signed_prekey_jwk"),
            own_signed_prekey_public_b64 = spk_b64,
        ).also { it.session_binding = binding }
        val alice = DoubleRatchet.init_sender("conv-v5", shared_secret.copyOf(), spk_b64)
            .also { it.session_binding = binding }
        return alice to bob
    }

    private fun as_recipient(sent: DoubleRatchet.EncryptResult, header: MessageHeader = sent.header) =
        RatchetRecipientData(
            header = header,
            ciphertext = std_b64(sent.ciphertext),
            nonce = std_b64(sent.nonce),
        )

    @Test
    fun a_bound_ratchet_round_trips_with_v3_headers() {
        val (alice, bob) = bound_pair()
        val sent = DoubleRatchet.encrypt(alice, "hello")

        assertEquals(3, sent.header.v)
        assertEquals(alice.session_binding, sent.header.sb)
        assertEquals("hello", DoubleRatchet.decrypt(bob, as_recipient(sent)))
    }

    @Test
    fun a_bound_ratchet_rejects_a_tampered_counter() {
        val (alice, bob) = bound_pair()
        val sent = DoubleRatchet.encrypt(alice, "hello")

        assertThrows(Exception::class.java) {
            DoubleRatchet.decrypt(bob, as_recipient(sent, sent.header.copy(previous_chain_length = 1)))
        }
    }

    @Test
    fun a_bound_ratchet_rejects_another_binding_and_an_unbound_header() {
        val (alice, bob) = bound_pair()
        val sent = DoubleRatchet.encrypt(alice, "hello")

        assertThrows(BoundSessionHeaderException::class.java) {
            DoubleRatchet.decrypt(bob, as_recipient(sent, sent.header.copy(sb = std_b64(ByteArray(32)))))
        }
        assertThrows(BoundSessionHeaderException::class.java) {
            DoubleRatchet.decrypt(bob, as_recipient(sent, sent.header.copy(v = 2, sb = null)))
        }
    }

    @Test
    fun an_unbound_ratchet_keeps_sending_v2_headers() {
        val spk_b64 = keys.getString("receiver_signed_prekey_raw")
        val alice = DoubleRatchet.init_sender("conv-v4", ByteArray(32) { 9 }, spk_b64)
        val sent = DoubleRatchet.encrypt(alice, "hello")

        assertEquals(2, sent.header.v)
        assertNull(sent.header.sb)
    }

    private fun sender_and_receiver(one_time_signature: String?): Pair<X3dh.SenderResult, HandshakeV5.Secret> {
        val signing_key = checkNotNull(HandshakeV5.derive_bundle_signing_key(keys.getString("receiver_identity_jwk")))
        val opk_b64 = keys.getString("receiver_one_time_prekey_raw")
        val opk = (one_time_id() to b64("receiver_one_time_prekey_raw")).takeIf {
            HandshakeV5.verify_one_time_prekey(
                signing_key.identity_public,
                HandshakeV5.KIND_EC,
                one_time_id(),
                opk_b64,
                one_time_signature,
            )
        }
        val sender_jwk = RatchetCrypto.p256_private_to_jwk(RatchetCrypto.generate_p256_keypair().private_key)
        val sent = X3dh.perform_sender(
            sender_identity_jwk = sender_jwk,
            recipient_identity_raw = b64("receiver_identity_raw"),
            recipient_signed_prekey_raw = b64("receiver_signed_prekey_raw"),
            recipient_pq_identity = kem_pair.public_key,
            signature_covers_pq_identity = true,
            x3dh_version = X3dh.VERSION_MAX,
            recipient_one_time_prekey = opk,
            advertised_x3dh_version = HandshakeV5.VERSION,
            account_binding = HandshakeV5.Binding(initiator_fingerprint, responder_fingerprint),
        )
        val pq_shared = sent.pq_ciphertext?.let { RatchetCrypto.ml_kem_768_decapsulate(it, kem_pair.secret_key) }
        val received = X3dh.receive_handshake(
            receiver_identity_jwk = keys.getString("receiver_identity_jwk"),
            receiver_signed_prekey_jwk = keys.getString("receiver_signed_prekey_jwk"),
            sender_identity_raw = RatchetCrypto.p256_public_raw_from_private_jwk(sender_jwk),
            sender_ephemeral_raw = sent.ephemeral_public_raw,
            pq_shared_secret = pq_shared,
            pq_from_identity = sent.pq_mode == X3dh.PqMode.IDENTITY,
            x3dh_version = sent.x3dh_version,
            pq_ciphertext = sent.pq_ciphertext,
            one_time_prekey_jwk = keys.getString("receiver_one_time_prekey_jwk").takeIf { sent.one_time_prekey_id != null },
            one_time_prekey_id = sent.one_time_prekey_id,
            account_binding = HandshakeV5.Binding(initiator_fingerprint, responder_fingerprint, kem_pair.public_key),
            pq_public = kem_pair.public_key.takeIf { sent.pq_ciphertext != null },
            pq_key_id = sent.pq_key_id,
        )
        return sent to received
    }

    @Test
    fun v5_runs_between_two_clients_with_a_signed_one_time_prekey() {
        val signing_key = checkNotNull(HandshakeV5.derive_bundle_signing_key(keys.getString("receiver_identity_jwk")))
        val signature = HandshakeV5.sign_one_time_prekey(
            signing_key,
            HandshakeV5.KIND_EC,
            one_time_id(),
            keys.getString("receiver_one_time_prekey_raw"),
        )
        val (sent, received) = sender_and_receiver(signature)

        assertEquals(X3dh.VERSION_ACCOUNT_BOUND, sent.x3dh_version)
        assertEquals(one_time_id(), sent.one_time_prekey_id)
        assertEquals(X3dh.PqMode.IDENTITY, sent.pq_mode)
        assertEquals(hex(sent.shared_secret), hex(received.shared_secret))
        assertEquals(hex(checkNotNull(sent.session_binding)), hex(checkNotNull(received.session_binding)))
    }

    @Test
    fun v5_skips_an_unsigned_or_forged_one_time_prekey() {
        val forged = vectors.getJSONObject("negative").getJSONObject("one_time_prekey_signature")
            .getString("forged_signature")
        for (signature in listOf(null, forged)) {
            val (sent, received) = sender_and_receiver(signature)

            assertEquals(X3dh.VERSION_ACCOUNT_BOUND, sent.x3dh_version)
            assertNull(sent.one_time_prekey_id)
            assertEquals(hex(sent.shared_secret), hex(received.shared_secret))
        }
    }

    @Test
    fun a_downgrade_after_v5_is_refused() {
        val vector = vectors.getJSONObject("negative").getJSONObject("downgrade")
        val remembered = vector.getInt("remembered_x3dh_version")
        val advertised = vector.getInt("bundle_x3dh_max_version")

        val error = assertThrows(HandshakeDowngradeException::class.java) {
            HandshakeV5.require_no_downgrade(advertised >= HandshakeV5.VERSION, remembered)
        }
        assertEquals(vector.getString("error"), error.message)
        HandshakeV5.require_no_downgrade(true, remembered)
        HandshakeV5.require_no_downgrade(false, X3dh.VERSION_ONE_TIME_BOUND)
        HandshakeV5.require_no_downgrade(false, null)
    }

    @Test
    fun the_switch_publishes_the_v5_handshake_by_default() {
        assertTrue(ADVERTISE_HANDSHAKE_V5)
        assertEquals(HandshakeV5.VERSION, EnvelopeCapabilityReporter.reported_x3dh_max_version(true))
        assertEquals(X3dh.VERSION_MAX, EnvelopeCapabilityReporter.reported_x3dh_max_version(false))
        assertNotEquals(HandshakeV5.VERSION, X3dh.VERSION_MAX)
    }
}

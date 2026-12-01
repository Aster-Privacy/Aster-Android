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

package org.astermail.android.crypto.ratchet

import java.security.SecureRandom

object RecoveryLaneKeyed {

    const val VERSION = 2

    private const val LABEL = "aster.ratchet.recovery.lane.v2"
    private const val NONCE_BYTES = 12
    private const val MAX_SAFE_INTEGER = 9_007_199_254_740_991L

    class Randomness(
        val ephemeral_private: ByteArray,
        val kem_message: ByteArray,
        val nonce: ByteArray,
    )

    private class FixedRandom(private val bytes: ByteArray) : SecureRandom() {
        private var offset = 0

        override fun nextBytes(out: ByteArray) {
            check(offset + out.size <= bytes.size) { "fixed randomness exhausted" }
            System.arraycopy(bytes, offset, out, 0, out.size)
            offset += out.size
        }
    }

    private fun fresh_randomness(): Randomness {
        val ephemeral = RatchetCrypto.generate_p256_keypair()
        return Randomness(
            RatchetCrypto.private_to_raw_d(ephemeral.private_key),
            RatchetCrypto.random_bytes(32),
            RatchetCrypto.random_bytes(NONCE_BYTES),
        )
    }

    private fun binding_info(
        conversation_id: String,
        sender_identity_public: String,
        lane_key: RecoveryLaneKey.Public,
        epk: String,
        kem_ct: String,
        transcript: RecoveryLane.Transcript,
    ): ByteArray = RecoveryLane.frame_and_digest(
        listOf(
            LABEL,
            conversation_id,
            sender_identity_public,
            lane_key.identity_public,
            lane_key.lane_key_id.toString(),
            lane_key.ec_public,
            lane_key.pq_public,
            epk,
            kem_ct,
            transcript.dh_public,
            transcript.previous_chain_length.toString(),
            transcript.message_number.toString(),
            transcript.nonce,
            transcript.sent_at.toString(),
        ),
    )

    private fun encapsulate(public_key: ByteArray, kem_message: ByteArray): RatchetCrypto.MlKemEncapsulation {
        require(kem_message.size == 32) { "bad kem message" }
        val params = org.bouncycastle.crypto.params.MLKEMParameters.ml_kem_768
        val pub = org.bouncycastle.crypto.params.MLKEMPublicKeyParameters(params, public_key)
        val generator = org.bouncycastle.crypto.kems.MLKEMGenerator(FixedRandom(kem_message.copyOf()))
        val encap = generator.generateEncapsulated(pub)
        return RatchetCrypto.MlKemEncapsulation(encap.encapsulation, encap.secret)
    }

    fun seal(
        plaintext: String,
        conversation_id: String,
        sender_identity_public: String,
        sender_identity_jwk: String?,
        lane_key: RecoveryLaneKey.Public,
        transcript: RecoveryLane.Transcript,
        randomness: Randomness = fresh_randomness(),
    ): RecoveryLane.Data {
        if (sender_identity_jwk.isNullOrBlank()) throw RecoveryLane.SenderKeyMissingException()
        require(transcript.sent_at in 1..MAX_SAFE_INTEGER) { "recovery lane needs a send time" }
        val static_secret = RecoveryLane.sender_static_agreement(sender_identity_jwk, lane_key.identity_public)
        var dh_secret: ByteArray? = null
        var shared: ByteArray? = null
        return try {
            val epk = RatchetCrypto.b64_encode(RecoveryLaneKey.ec_public_raw(randomness.ephemeral_private))
            dh_secret = RecoveryLaneKey.agreement(
                randomness.ephemeral_private,
                RatchetCrypto.b64_decode(lane_key.ec_public),
            )
            val encapsulation = encapsulate(RatchetCrypto.b64_decode(lane_key.pq_public), randomness.kem_message)
            shared = encapsulation.shared_secret
            val kem_ct = RatchetCrypto.b64_encode(encapsulation.ciphertext)
            val info = binding_info(conversation_id, sender_identity_public, lane_key, epk, kem_ct, transcript)
            val key = RecoveryLane.derive_lane_key(listOf(dh_secret, static_secret, shared), info, LABEL)
            val sealed = try {
                RatchetCrypto.aes_gcm_encrypt(plaintext.toByteArray(Charsets.UTF_8), key, randomness.nonce, info)
            } finally {
                key.fill(0)
            }
            RecoveryLane.Data(
                v = VERSION,
                epk = epk,
                kem_ct = kem_ct,
                ciphertext = null,
                nonce = null,
                rid = lane_key.identity_public,
                sct = RatchetCrypto.b64_encode(sealed),
                snonce = RatchetCrypto.b64_encode(randomness.nonce),
                t = transcript.sent_at,
                lk = lane_key.lane_key_id,
            )
        } finally {
            static_secret.fill(0)
            dh_secret?.fill(0)
            shared?.fill(0)
        }
    }

    fun open(
        data: RecoveryLane.Data,
        conversation_id: String,
        sender_identity_public: String,
        own_identity_jwk: String,
        lane_secret: RecoveryLaneKey.Secret,
        transcript: RecoveryLane.Transcript?,
    ): String? {
        val kem_ct = data.kem_ct
        val sct = data.sct
        val snonce = data.snonce
        if (data.v != VERSION ||
            data.lk != lane_secret.key.lane_key_id ||
            data.rid != lane_secret.key.identity_public ||
            transcript == null ||
            kem_ct.isNullOrEmpty() ||
            sct.isNullOrEmpty() ||
            snonce.isNullOrEmpty()
        ) {
            return null
        }
        val secrets = mutableListOf<ByteArray>()
        var key: ByteArray? = null
        return try {
            secrets.add(RecoveryLaneKey.agreement(lane_secret.ec_private, RatchetCrypto.b64_decode(data.epk)))
            secrets.add(RecoveryLane.static_agreement(own_identity_jwk, sender_identity_public))
            secrets.add(RatchetCrypto.ml_kem_768_decapsulate(RatchetCrypto.b64_decode(kem_ct), lane_secret.pq_secret))
            val info = binding_info(conversation_id, sender_identity_public, lane_secret.key, data.epk, kem_ct, transcript)
            key = RecoveryLane.derive_lane_key(secrets, info, LABEL)
            String(
                RatchetCrypto.aes_gcm_decrypt(RatchetCrypto.b64_decode(sct), key, RatchetCrypto.b64_decode(snonce), info),
                Charsets.UTF_8,
            )
        } catch (_: Throwable) {
            null
        } finally {
            secrets.forEach { it.fill(0) }
            key?.fill(0)
        }
    }
}

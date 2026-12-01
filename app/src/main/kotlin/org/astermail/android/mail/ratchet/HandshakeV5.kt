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

import org.astermail.android.crypto.ratchet.AddressIdentity
import org.astermail.android.crypto.ratchet.DerivedAddressKey
import org.astermail.android.crypto.ratchet.RatchetCrypto

const val ADVERTISE_HANDSHAKE_V5 = false

class HandshakeDowngradeException : IllegalStateException(HandshakeV5.DOWNGRADE_ERROR)

class BoundSessionHeaderException : IllegalStateException(HandshakeV5.BOUND_SESSION_ERROR)

object HandshakeV5 {

    const val VERSION = 5
    const val HEADER_VERSION_BOUND = 3
    const val DOWNGRADE_ERROR = "Recipient no longer offers the account bound handshake"
    const val BOUND_SESSION_ERROR = "Refusing a header outside the bound session"
    const val MALFORMED_HEADER_ERROR = "Malformed ratchet header"
    const val INCOMPLETE_TRANSCRIPT_ERROR = "Incomplete handshake transcript"
    const val MISSING_BINDING_ERROR = "Missing account binding for the handshake"
    const val KIND_EC = 1
    const val KIND_PQ = 2
    const val ML_KEM_768_DK_PKE_LEN = 1152

    private val transcript_label = "aster/handshake/transcript/v5".toByteArray(Charsets.UTF_8)
    private val one_time_prekey_label = "aster/handshake/one-time-prekey/v5".toByteArray(Charsets.UTF_8)
    private val header_label = "aster/ratchet/header/v3".toByteArray(Charsets.UTF_8)
    private val fingerprint_pattern = Regex("^(?:[0-9a-f]{2}){20,32}$")

    data class Binding(
        val initiator_fingerprint: ByteArray,
        val responder_fingerprint: ByteArray,
        val responder_pq_identity: ByteArray? = null,
    )

    data class TranscriptInput(
        val ik_a: ByteArray?,
        val ik_b: ByteArray?,
        val spk: ByteArray?,
        val ek: ByteArray,
        val opk: ByteArray?,
        val opk_id: Int?,
        val kem_ct: ByteArray?,
        val pq_public: ByteArray?,
        val pq_key_id: Int?,
        val binding: Binding?,
    )

    data class Secret(
        val shared_secret: ByteArray,
        val session_binding: ByteArray?,
    )

    fun encode_u32(value: Int): ByteArray = byteArrayOf(
        (value ushr 24).toByte(),
        (value ushr 16).toByte(),
        (value ushr 8).toByte(),
        value.toByte(),
    )

    fun encode_fields(fields: List<ByteArray?>): ByteArray {
        val total = fields.sumOf { 5 + (it?.size ?: 0) }
        val out = ByteArray(total)
        var offset = 0
        fields.forEachIndexed { index, field ->
            out[offset] = (index + 1).toByte()
            encode_u32(field?.size ?: 0).copyInto(out, offset + 1)
            offset += 5
            if (field != null) {
                field.copyInto(out, offset)
                offset += field.size
            }
        }
        return out
    }

    private fun hash_or_null(value: ByteArray?): ByteArray? = value?.let { RatchetCrypto.sha256(it) }

    fun transcript(input: TranscriptInput): ByteArray {
        val required = listOf(
            input.binding?.initiator_fingerprint,
            input.binding?.responder_fingerprint,
            input.ik_a,
            input.ik_b,
            input.spk,
        )
        if (required.any { it == null || it.isEmpty() }) {
            throw IllegalArgumentException(INCOMPLETE_TRANSCRIPT_ERROR)
        }
        val pq_one_time = input.pq_public != null &&
            input.pq_key_id != null &&
            input.pq_key_id != X3dh.PQ_IDENTITY_KEY_ID
        return encode_fields(
            listOf(
                transcript_label,
                byteArrayOf(VERSION.toByte()),
                input.binding?.initiator_fingerprint,
                input.binding?.responder_fingerprint,
                input.ik_a,
                input.ik_b,
                input.spk,
                input.ek,
                input.opk_id?.let { X3dh.encode_one_time_prekey_id(it) },
                input.opk,
                hash_or_null(input.binding?.responder_pq_identity),
                if (pq_one_time) encode_u32(input.pq_key_id ?: 0) else null,
                if (pq_one_time) hash_or_null(input.pq_public) else null,
                hash_or_null(input.kem_ct),
            ),
        )
    }

    fun derive(
        info: ByteArray,
        dh_outputs: List<ByteArray?>,
        pq_shared_secret: ByteArray?,
        input: TranscriptInput,
    ): Secret {
        val transcript = transcript(input)
        val ikm = encode_fields(dh_outputs + listOf(pq_shared_secret, transcript))
        try {
            return Secret(
                shared_secret = RatchetCrypto.hkdf_sha256(ikm, ByteArray(32), info, 32),
                session_binding = RatchetCrypto.sha256(transcript),
            )
        } finally {
            ikm.fill(0)
        }
    }

    fun one_time_prekey_digest(kind: Int, key_id: Int, public_key: ByteArray): ByteArray =
        RatchetCrypto.sha256(
            encode_fields(
                listOf(
                    one_time_prekey_label,
                    byteArrayOf(kind.toByte()),
                    encode_u32(key_id),
                    public_key,
                ),
            ),
        )

    fun derive_bundle_signing_key(ratchet_identity_jwk: String?): DerivedAddressKey? =
        AddressIdentity.derive_bundle_signing_key(ratchet_identity_jwk)

    fun sign_one_time_prekey(
        signing_key: DerivedAddressKey,
        kind: Int,
        key_id: Int,
        public_key_b64: String,
    ): String {
        val digest = one_time_prekey_digest(kind, key_id, RatchetCrypto.b64_decode(public_key_b64))
        return RatchetCrypto.b64_encode(AddressIdentity.sign_prehashed(digest, signing_key.identity_jwk))
    }

    fun verify_one_time_prekey(
        signing_public_key_b64: String?,
        kind: Int,
        key_id: Int,
        public_key_b64: String?,
        signature_b64: String?,
    ): Boolean {
        if (signing_public_key_b64.isNullOrBlank() || signature_b64.isNullOrBlank() || public_key_b64 == null) {
            return false
        }
        return try {
            AddressIdentity.verify_prehashed(
                one_time_prekey_digest(kind, key_id, RatchetCrypto.b64_decode(public_key_b64)),
                RatchetCrypto.b64_decode(signature_b64),
                RatchetCrypto.b64_decode(signing_public_key_b64),
            )
        } catch (_: Throwable) {
            false
        }
    }

    fun fingerprint_to_hex(bytes: ByteArray): String =
        bytes.joinToString("") { "%02x".format(it.toInt() and 0xff) }

    fun fingerprint_from_hex(hex: String?): ByteArray? {
        if (hex == null || !fingerprint_pattern.matches(hex)) return null
        return ByteArray(hex.length / 2) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
    }

    fun fingerprint_bytes(fingerprint: String?): ByteArray? {
        if (fingerprint.isNullOrBlank()) return null
        val normalized = fingerprint.filterNot { it.isWhitespace() || it == ':' }.lowercase(java.util.Locale.ROOT)
        return fingerprint_from_hex(normalized)
    }

    fun require_no_downgrade(account_bound: Boolean, remembered_x3dh_version: Int?) {
        if (!account_bound && (remembered_x3dh_version ?: 0) >= VERSION) {
            throw HandshakeDowngradeException()
        }
    }

    fun header_ad_v3(header: MessageHeader): ByteArray {
        val version = header.v ?: X3dh.VERSION_LEGACY
        val sb = header.sb
        if (sb.isNullOrEmpty()) throw IllegalArgumentException(MALFORMED_HEADER_ERROR)
        return encode_fields(
            listOf(
                header_label,
                byteArrayOf(version.toByte()),
                RatchetCrypto.b64_decode(sb),
                RatchetCrypto.b64_decode(header.dh_public),
                encode_u32(header.previous_chain_length),
                encode_u32(header.message_number),
            ),
        )
    }

    fun check_bound_header(header: MessageHeader, session_binding: String?) {
        if (session_binding == null) return
        if ((header.v ?: X3dh.VERSION_LEGACY) < HEADER_VERSION_BOUND || header.sb != session_binding) {
            throw BoundSessionHeaderException()
        }
    }

    fun pq_public_from_secret(secret_key: ByteArray): ByteArray? {
        val end = ML_KEM_768_DK_PKE_LEN + X3dh.ML_KEM_768_EK_LEN
        if (secret_key.size < end) return null
        return secret_key.copyOfRange(ML_KEM_768_DK_PKE_LEN, end)
    }
}

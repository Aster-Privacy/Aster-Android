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

import org.astermail.android.crypto.ratchet.RatchetCrypto

data class InboundRatchetKeySet(
    val identity_jwk: String,
    val pq_identity_secret_b64: String?,
)

object InboundEnvelopeDecryptor {

    const val ECDH_MARKER: Byte = 0x02
    const val ECDH_COMPRESSED_MARKER: Byte = 0x03
    const val PQ_HYBRID_MARKER: Byte = 0x04
    const val ECDH_BOUND_MARKER: Byte = 0x05
    const val PQ_HYBRID_BOUND_MARKER: Byte = 0x06
    const val PQ_TRANSCRIPT_MARKER: Byte = 0x07

    private const val EPH_KEY_LEN = 65
    private const val ML_KEM_CT_LEN = 1088
    private const val MAX_DECOMPRESSED_BYTES = 48L * 1024 * 1024

    private val ECDH_INFO = "aster-inbound-v1".toByteArray(Charsets.UTF_8)
    private val PQ_HYBRID_INFO = "aster-inbound-pq-v1".toByteArray(Charsets.UTF_8)
    private val ECDH_BOUND_INFO = "aster-inbound-v2".toByteArray(Charsets.UTF_8)
    private val PQ_HYBRID_BOUND_INFO = "aster-inbound-pq-v2".toByteArray(Charsets.UTF_8)
    private val BOUND_AAD_LABEL = "aster-inbound-v2".toByteArray(Charsets.UTF_8)
    private val PQ_TRANSCRIPT_LABEL = "aster-inbound-pq-v3".toByteArray(Charsets.UTF_8)
    private const val OWNER_LEN = 16
    private const val P256_COORDINATE_LEN = 32
    private const val ML_KEM_SECRET_KEY_LEN = 2400
    private const val ML_KEM_PUBLIC_KEY_OFFSET = 1152
    private const val ML_KEM_PUBLIC_KEY_LEN = 1184

    private fun is_pq(marker: Byte) =
        marker == PQ_HYBRID_MARKER || marker == PQ_HYBRID_BOUND_MARKER || marker == PQ_TRANSCRIPT_MARKER

    fun is_owner_bound(marker: Byte) =
        marker == ECDH_BOUND_MARKER || marker == PQ_HYBRID_BOUND_MARKER || marker == PQ_TRANSCRIPT_MARKER

    fun marker_of(encrypted_b64: String): Byte? =
        runCatching { android.util.Base64.decode(encrypted_b64, android.util.Base64.DEFAULT) }
            .getOrNull()
            ?.firstOrNull()

    fun owner_bytes(user_id: String?): ByteArray? {
        val hex = user_id?.trim()?.replace("-", "") ?: return null
        if (hex.length != OWNER_LEN * 2 || hex.any { it !in '0'..'9' && it !in 'a'..'f' && it !in 'A'..'F' }) return null
        return ByteArray(OWNER_LEN) { index -> hex.substring(index * 2, index * 2 + 2).toInt(16).toByte() }
    }

    private fun bound_aad(enc: ByteArray, header_len: Int, owner: ByteArray): ByteArray =
        BOUND_AAD_LABEL + enc[0] + owner + enc.copyOfRange(1, header_len)

    fun decrypt(
        encrypted_b64: String,
        nonce: ByteArray,
        key_sets: List<InboundRatchetKeySet>,
        owner_user_id: String? = null,
        legacy_markers: Boolean = true,
    ): ByteArray? {
        if (nonce.size != 12) return null

        val enc = runCatching {
            android.util.Base64.decode(encrypted_b64, android.util.Base64.DEFAULT)
        }.getOrNull() ?: return null

        return decrypt_bytes(enc, nonce, key_sets, owner_user_id, legacy_markers)
    }

    fun decrypt_bytes(
        enc: ByteArray,
        nonce: ByteArray,
        key_sets: List<InboundRatchetKeySet>,
        owner_user_id: String? = null,
        legacy_markers: Boolean = true,
    ): ByteArray? {
        if (nonce.size != 12 || enc.isEmpty()) return null

        val marker = enc[0]
        if (!legacy_markers && !is_owner_bound(marker)) return null
        val header_len = header_length(marker) ?: return null
        if (enc.size <= header_len) return null
        val owner = if (is_owner_bound(marker)) owner_bytes(owner_user_id) ?: return null else null
        val aad = owner?.let { bound_aad(enc, header_len, it) }

        for (key_set in key_sets) {
            val plaintext = if (is_pq(marker)) {
                key_set.pq_identity_secret_b64?.let { pq_secret ->
                    decrypt_pq_hybrid(enc, nonce, key_set.identity_jwk, pq_secret, owner, aad)
                }
            } else {
                decrypt_ecdh(enc, nonce, key_set.identity_jwk, marker != ECDH_MARKER, aad)
            }
            if (plaintext != null) return plaintext
        }

        if (!is_pq(marker)) return null

        for ((identity_index, identity_set) in key_sets.withIndex()) {
            if (identity_set.identity_jwk.isBlank()) continue
            for ((pq_index, pq_set) in key_sets.withIndex()) {
                if (pq_index == identity_index) continue
                val pq_secret = pq_set.pq_identity_secret_b64 ?: continue
                val plaintext = decrypt_pq_hybrid(enc, nonce, identity_set.identity_jwk, pq_secret, owner, aad)
                if (plaintext != null) return plaintext
            }
        }

        return null
    }

    fun header_length(marker: Byte): Int? = when (marker) {
        ECDH_MARKER, ECDH_COMPRESSED_MARKER, ECDH_BOUND_MARKER -> 1 + EPH_KEY_LEN
        PQ_HYBRID_MARKER, PQ_HYBRID_BOUND_MARKER, PQ_TRANSCRIPT_MARKER -> 1 + EPH_KEY_LEN + ML_KEM_CT_LEN
        else -> null
    }

    private fun decrypt_ecdh(
        enc: ByteArray,
        nonce: ByteArray,
        identity_jwk: String,
        compressed: Boolean,
        aad: ByteArray?,
    ): ByteArray? {
        var shared_secret: ByteArray? = null
        var aes_key: ByteArray? = null
        var plaintext: ByteArray? = null
        return try {
            val ephemeral_public = RatchetCrypto.parse_p256_public_raw(
                enc.copyOfRange(1, 1 + EPH_KEY_LEN),
            )
            val identity_private = RatchetCrypto.parse_p256_private_jwk(identity_jwk)
            shared_secret = RatchetCrypto.ecdh(identity_private, ephemeral_public)
            if (shared_secret.size < 32) return null
            val info = if (aad == null) ECDH_INFO else ECDH_BOUND_INFO
            aes_key = RatchetCrypto.hkdf_sha256(shared_secret, ByteArray(0), info, 32)
            plaintext = RatchetCrypto.aes_gcm_decrypt(
                enc.copyOfRange(1 + EPH_KEY_LEN, enc.size),
                aes_key,
                nonce,
                aad,
            )
            if (compressed) inflate_zlib(plaintext) else plaintext.copyOf()
        } catch (_: Throwable) {
            null
        } finally {
            shared_secret?.fill(0)
            aes_key?.fill(0)
            plaintext?.fill(0)
        }
    }

    private fun decrypt_pq_hybrid(
        enc: ByteArray,
        nonce: ByteArray,
        identity_jwk: String,
        pq_identity_secret_b64: String,
        owner: ByteArray?,
        aad: ByteArray?,
    ): ByteArray? {
        var ecdh_shared: ByteArray? = null
        var pq_secret: ByteArray? = null
        var ml_kem_shared: ByteArray? = null
        var ikm: ByteArray? = null
        var aes_key: ByteArray? = null
        var plaintext: ByteArray? = null
        return try {
            val ephemeral_public = RatchetCrypto.parse_p256_public_raw(
                enc.copyOfRange(1, 1 + EPH_KEY_LEN),
            )
            val identity_private = RatchetCrypto.parse_p256_private_jwk(identity_jwk)
            ecdh_shared = RatchetCrypto.ecdh(identity_private, ephemeral_public)
            if (ecdh_shared.size < 32) return null

            pq_secret = RatchetCrypto.b64_decode(pq_identity_secret_b64)
            val transcript = enc[0] == PQ_TRANSCRIPT_MARKER
            if (transcript && (owner == null || aad == null || pq_secret.size != ML_KEM_SECRET_KEY_LEN)) return null
            ml_kem_shared = RatchetCrypto.ml_kem_768_decapsulate(
                enc.copyOfRange(1 + EPH_KEY_LEN, 1 + EPH_KEY_LEN + ML_KEM_CT_LEN),
                pq_secret,
            )
            if (ml_kem_shared.size < 32) return null

            if (transcript) {
                ikm = transcript_ikm(enc, ecdh_shared, ml_kem_shared, identity_jwk, pq_secret) ?: return null
                aes_key = RatchetCrypto.hkdf_sha256(ikm, PQ_TRANSCRIPT_LABEL, PQ_TRANSCRIPT_LABEL + owner!!, 32)
            } else {
                ikm = ByteArray(64)
                System.arraycopy(ecdh_shared, 0, ikm, 0, 32)
                System.arraycopy(ml_kem_shared, 0, ikm, 32, 32)
                val info = if (aad == null) PQ_HYBRID_INFO else PQ_HYBRID_BOUND_INFO
                aes_key = RatchetCrypto.hkdf_sha256(ikm, ByteArray(0), info, 32)
            }

            plaintext = RatchetCrypto.aes_gcm_decrypt(
                enc.copyOfRange(1 + EPH_KEY_LEN + ML_KEM_CT_LEN, enc.size),
                aes_key,
                nonce,
                aad,
            )
            inflate_zlib(plaintext)
        } catch (_: Throwable) {
            null
        } finally {
            ecdh_shared?.fill(0)
            pq_secret?.fill(0)
            ml_kem_shared?.fill(0)
            ikm?.fill(0)
            aes_key?.fill(0)
            plaintext?.fill(0)
        }
    }

    private fun transcript_ikm(
        enc: ByteArray,
        ecdh_shared: ByteArray,
        ml_kem_shared: ByteArray,
        identity_jwk: String,
        pq_secret: ByteArray,
    ): ByteArray? {
        val recipient_point = recipient_public_point(identity_jwk) ?: return null
        val pq_public_hash = RatchetCrypto.sha256(
            pq_secret.copyOfRange(ML_KEM_PUBLIC_KEY_OFFSET, ML_KEM_PUBLIC_KEY_OFFSET + ML_KEM_PUBLIC_KEY_LEN),
        )
        val ikm = ByteArray(32 + 32 + ML_KEM_CT_LEN + EPH_KEY_LEN + recipient_point.size + pq_public_hash.size)
        System.arraycopy(ml_kem_shared, 0, ikm, 0, 32)
        System.arraycopy(ecdh_shared, 0, ikm, 32, 32)
        System.arraycopy(enc, 1 + EPH_KEY_LEN, ikm, 64, ML_KEM_CT_LEN)
        System.arraycopy(enc, 1, ikm, 64 + ML_KEM_CT_LEN, EPH_KEY_LEN)
        System.arraycopy(recipient_point, 0, ikm, 64 + ML_KEM_CT_LEN + EPH_KEY_LEN, recipient_point.size)
        System.arraycopy(pq_public_hash, 0, ikm, ikm.size - pq_public_hash.size, pq_public_hash.size)
        return ikm
    }

    private fun recipient_public_point(identity_jwk: String): ByteArray? {
        val jwk = org.json.JSONObject(identity_jwk)
        val has_x = jwk.has("x")
        val has_y = jwk.has("y")
        if (has_x != has_y) return null
        if (!has_x) return RatchetCrypto.p256_public_raw_from_private_jwk(identity_jwk)
        val x = RatchetCrypto.b64url_decode(jwk.getString("x"))
        val y = RatchetCrypto.b64url_decode(jwk.getString("y"))
        if (x.size != P256_COORDINATE_LEN || y.size != P256_COORDINATE_LEN) return null
        return byteArrayOf(0x04) + x + y
    }

    private fun inflate_zlib(compressed: ByteArray): ByteArray {
        val inflater = java.util.zip.Inflater()
        try {
            inflater.setInput(compressed)
            val out = java.io.ByteArrayOutputStream(compressed.size.coerceAtMost(1 shl 20))
            val buffer = ByteArray(1 shl 16)
            var total = 0L
            while (!inflater.finished()) {
                val produced = inflater.inflate(buffer)
                if (produced == 0 && !inflater.finished()) {
                    throw IllegalStateException("truncated zlib stream")
                }
                total += produced
                if (total > MAX_DECOMPRESSED_BYTES) {
                    throw IllegalStateException("decompressed envelope exceeds size limit")
                }
                out.write(buffer, 0, produced)
            }
            buffer.fill(0)
            return out.toByteArray()
        } finally {
            inflater.end()
        }
    }
}

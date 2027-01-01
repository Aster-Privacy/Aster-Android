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

import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.nio.ByteBuffer
import java.security.SecureRandom
import org.bouncycastle.asn1.x9.ECNamedCurveTable
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.digests.SHA3Digest
import org.bouncycastle.crypto.params.ECDomainParameters
import org.bouncycastle.crypto.params.ECPrivateKeyParameters
import org.bouncycastle.crypto.params.ECPublicKeyParameters
import org.bouncycastle.crypto.signers.ECDSASigner
import org.bouncycastle.crypto.signers.HMacDSAKCalculator

data class OwnLaneIdentity(
    val identity_jwk: String,
    val identity_public: String,
    val address_form: String?,
)

object RecoveryLaneKey {

    const val LABEL = "aster.ratchet.lane-key.v2"
    const val STORAGE_LABEL = "aster.ratchet.lane-key.storage.v2"
    const val SEALED_STORAGE_LABEL = "aster.ratchet.lane-key.storage.v3"
    const val STORAGE_SEAL_LABEL = "aster.ratchet.lane-key.storage-seal.pq.v1"
    const val SEALED_STORAGE_VERSION = 3
    const val ROTATE_AFTER_SECONDS = 7L * 24 * 60 * 60
    const val LIFETIME_SECONDS = 14L * 24 * 60 * 60
    const val MAX_AHEAD_SECONDS = 30L * 24 * 60 * 60

    private const val POINT_LEN = 65
    private const val SCALAR_LEN = 32
    private const val PQ_PUBLIC_LEN = 1184
    private const val PQ_SECRET_LEN = 2400
    private const val PQ_DK_PKE_LEN = 1152
    private const val SIGNATURE_LEN = 64
    private const val NONCE_LEN = 12
    private const val GCM_TAG_LEN = 16
    private const val SEAL_KEY_LEN = 32
    private const val SEALED_V3_VERSION: Byte = SEALED_STORAGE_VERSION.toByte()
    private const val SEALED_V3_LEN = 1 + NONCE_LEN + SCALAR_LEN + PQ_SECRET_LEN + GCM_TAG_LEN
    private const val MAX_U32 = 0xffffffffL
    private const val MAX_SAFE_INTEGER = 9_007_199_254_740_991L

    private val curve by lazy {
        val params = ECNamedCurveTable.getByName("P-256")
        ECDomainParameters(params.curve, params.g, params.n, params.h)
    }

    data class Public(
        val lane_key_id: Long,
        val not_after: Long,
        val identity_public: String,
        val ec_public: String,
        val pq_public: String,
    )

    class Secret(
        val key: Public,
        val ec_private: ByteArray,
        val pq_secret: ByteArray,
    ) {
        fun wipe() {
            ec_private.fill(0)
            pq_secret.fill(0)
        }
    }

    class Built(val record: String, val secret: Secret)

    class Parsed(val key: Public, val message: ByteArray, val signature: ByteArray)

    fun encode_message(key: Public): ByteArray {
        require(key.lane_key_id in 1..MAX_U32) { "bad lane key id" }
        val out = ByteArrayOutputStream()
        out.write(LABEL.toByteArray(Charsets.UTF_8))
        out.write(0)
        out.write(ByteBuffer.allocate(12).putInt(key.lane_key_id.toInt()).putLong(key.not_after).array())
        for (field in listOf(key.identity_public, key.ec_public, key.pq_public)) {
            val bytes = RatchetCrypto.b64_decode(field)
            out.write(byteArrayOf(((bytes.size ushr 8) and 0xff).toByte(), (bytes.size and 0xff).toByte()))
            out.write(bytes)
        }
        return out.toByteArray()
    }

    private fun read_field(bytes: ByteArray, offset: Int, length: Int): ByteArray? {
        if (offset + 2 > bytes.size) return null
        val declared = ((bytes[offset].toInt() and 0xff) shl 8) or (bytes[offset + 1].toInt() and 0xff)
        if (declared != length) return null
        if (offset + 2 + length > bytes.size) return null
        return bytes.copyOfRange(offset + 2, offset + 2 + length)
    }

    fun parse_record(record: String): Parsed? {
        val bytes = try {
            RatchetCrypto.b64_decode(record)
        } catch (_: Throwable) {
            return null
        }
        val label = LABEL.toByteArray(Charsets.UTF_8)
        val head_end = label.size + 1 + 12
        if (bytes.size < head_end + SIGNATURE_LEN) return null
        for (i in label.indices) if (bytes[i] != label[i]) return null
        if (bytes[label.size] != 0.toByte()) return null
        val head = ByteBuffer.wrap(bytes, label.size + 1, 12)
        val lane_key_id = head.int.toLong() and MAX_U32
        val not_after = head.long
        val identity = read_field(bytes, head_end, POINT_LEN)
        val ec = read_field(bytes, head_end + 2 + POINT_LEN, POINT_LEN)
        val pq_offset = head_end + 4 + 2 * POINT_LEN
        val pq = read_field(bytes, pq_offset, PQ_PUBLIC_LEN)
        val message_end = pq_offset + 2 + PQ_PUBLIC_LEN
        if (identity == null || ec == null || pq == null || lane_key_id == 0L) return null
        if (bytes.size != message_end + SIGNATURE_LEN) return null
        if (not_after < 0 || not_after > MAX_SAFE_INTEGER) return null
        return Parsed(
            Public(
                lane_key_id = lane_key_id,
                not_after = not_after,
                identity_public = RatchetCrypto.b64_encode(identity),
                ec_public = RatchetCrypto.b64_encode(ec),
                pq_public = RatchetCrypto.b64_encode(pq),
            ),
            bytes.copyOfRange(0, message_end),
            bytes.copyOfRange(message_end, bytes.size),
        )
    }

    fun verify_record(record: String, identity_public: String, now_seconds: Long): Public? {
        val key = verify_signature(record, identity_public) ?: return null
        if (key.not_after <= now_seconds) return null
        if (key.not_after > now_seconds + MAX_AHEAD_SECONDS) return null
        return key
    }

    fun verify_signature(record: String, identity_public: String): Public? {
        val parsed = parse_record(record) ?: return null
        if (parsed.key.identity_public != identity_public) return null
        return try {
            val point = curve.curve.decodePoint(RatchetCrypto.b64_decode(identity_public))
            val r = BigInteger(1, parsed.signature.copyOfRange(0, 32))
            val s = BigInteger(1, parsed.signature.copyOfRange(32, 64))
            if (r.signum() <= 0 || r >= curve.n) return null
            if (s.signum() <= 0 || s > curve.n.shiftRight(1)) return null
            val signer = ECDSASigner()
            signer.init(false, ECPublicKeyParameters(point, curve))
            if (signer.verifySignature(RatchetCrypto.sha256(parsed.message), r, s)) parsed.key else null
        } catch (_: Throwable) {
            null
        }
    }

    private fun pq_secret_matches(pq_secret: ByteArray, pq_public_b64: String): Boolean {
        if (pq_secret.size != PQ_SECRET_LEN) return false
        val pq_public = try {
            RatchetCrypto.b64_decode(pq_public_b64)
        } catch (_: Throwable) {
            return false
        }
        if (pq_public.size != PQ_PUBLIC_LEN) return false
        val embedded = pq_secret.copyOfRange(PQ_DK_PKE_LEN, PQ_DK_PKE_LEN + PQ_PUBLIC_LEN)
        val embedded_hash = pq_secret.copyOfRange(PQ_DK_PKE_LEN + PQ_PUBLIC_LEN, PQ_DK_PKE_LEN + PQ_PUBLIC_LEN + 32)
        val digest = SHA3Digest(256)
        digest.update(pq_public, 0, pq_public.size)
        val hash = ByteArray(32)
        digest.doFinal(hash, 0)
        return java.security.MessageDigest.isEqual(embedded, pq_public) &&
            java.security.MessageDigest.isEqual(embedded_hash, hash)
    }

    private fun identity_scalar(identity_jwk: String): ByteArray {
        val scalar = RatchetCrypto.jwk_extract_d_bytes(identity_jwk)
        if (scalar.size != SCALAR_LEN) {
            scalar.fill(0)
            throw IllegalArgumentException("bad identity key")
        }
        return scalar
    }

    private fun storage_key(
        identity_jwk: String,
        message: ByteArray,
        seal_key: ByteArray? = null,
    ): ByteArray {
        val scalar = identity_scalar(identity_jwk)
        val material = if (seal_key == null) scalar else scalar + seal_key
        val label = if (seal_key == null) STORAGE_LABEL else SEALED_STORAGE_LABEL
        return try {
            RatchetCrypto.hkdf_sha256(
                material,
                RatchetCrypto.sha256(label.toByteArray(Charsets.UTF_8)),
                RatchetCrypto.sha256(message),
                32,
            )
        } finally {
            material.fill(0)
            scalar.fill(0)
        }
    }

    fun derive_storage_seal_key(pq_identity_secret: ByteArray, record: String): ByteArray? {
        if (pq_identity_secret.size != PQ_SECRET_LEN) return null
        val message = parse_record(record)?.message ?: return null
        return RatchetCrypto.hkdf_sha256(
            pq_identity_secret,
            RatchetCrypto.sha256(STORAGE_SEAL_LABEL.toByteArray(Charsets.UTF_8)),
            RatchetCrypto.sha256(message),
            SEAL_KEY_LEN,
        )
    }

    private fun is_seal_key_sealed(sealed: ByteArray): Boolean =
        sealed.size == SEALED_V3_LEN && sealed[0] == SEALED_V3_VERSION

    fun is_seal_key_sealed_private(sealed_private: String): Boolean =
        runCatching { is_seal_key_sealed(RatchetCrypto.b64_decode(sealed_private)) }.getOrDefault(false)

    fun seal_private(
        identity_jwk: String,
        record: String,
        secret: Secret,
        nonce: ByteArray = RatchetCrypto.random_bytes(NONCE_LEN),
    ): String {
        val parsed = parse_record(record) ?: throw IllegalArgumentException("bad lane key record")
        require(nonce.size == NONCE_LEN) { "bad nonce" }
        val plaintext = secret.ec_private + secret.pq_secret
        val key = storage_key(identity_jwk, parsed.message)
        return try {
            val sealed = RatchetCrypto.aes_gcm_encrypt(plaintext, key, nonce, RatchetCrypto.sha256(parsed.message))
            RatchetCrypto.b64_encode(nonce + sealed)
        } finally {
            plaintext.fill(0)
            key.fill(0)
        }
    }

    fun open_private(
        identity_jwk: String,
        record: String,
        sealed_private: String,
        seal_key: ByteArray? = null,
    ): Secret? {
        val parsed = parse_record(record) ?: return null
        var key: ByteArray? = null
        var opened: ByteArray? = null
        return try {
            val sealed = RatchetCrypto.b64_decode(sealed_private)
            val keyed = is_seal_key_sealed(sealed)
            if (keyed && seal_key?.size != SEAL_KEY_LEN) return null
            val body = if (keyed) sealed.copyOfRange(1, sealed.size) else sealed
            if (body.size <= NONCE_LEN) return null
            val digest = RatchetCrypto.sha256(parsed.message)
            key = storage_key(identity_jwk, parsed.message, seal_key.takeIf { keyed })
            opened = RatchetCrypto.aes_gcm_decrypt(
                body.copyOfRange(NONCE_LEN, body.size),
                key,
                body.copyOfRange(0, NONCE_LEN),
                if (keyed) byteArrayOf(SEALED_V3_VERSION) + digest else digest,
            )
            if (opened.size != SCALAR_LEN + PQ_SECRET_LEN) return null
            val ec_private = opened.copyOfRange(0, SCALAR_LEN)
            val pq_secret = opened.copyOfRange(SCALAR_LEN, opened.size)
            val derived = try {
                RatchetCrypto.b64_encode(ec_public_raw(ec_private))
            } catch (_: Throwable) {
                null
            }
            if (derived != parsed.key.ec_public || !pq_secret_matches(pq_secret, parsed.key.pq_public)) {
                ec_private.fill(0)
                pq_secret.fill(0)
                return null
            }
            Secret(parsed.key, ec_private, pq_secret)
        } catch (_: Throwable) {
            null
        } finally {
            key?.fill(0)
            opened?.fill(0)
        }
    }

    fun ec_public_raw(ec_private: ByteArray): ByteArray {
        require(ec_private.size == SCALAR_LEN) { "bad lane scalar" }
        val d = BigInteger(1, ec_private)
        require(d.signum() > 0 && d < curve.n) { "bad lane scalar" }
        return curve.g.multiply(d).normalize().getEncoded(false)
    }

    private fun fixed32(value: BigInteger): ByteArray {
        val raw = value.toByteArray()
        return when {
            raw.size == 32 -> raw
            raw.size == 33 && raw[0] == 0.toByte() -> raw.copyOfRange(1, 33)
            raw.size < 32 -> ByteArray(32 - raw.size) + raw
            else -> throw IllegalStateException("bad integer length")
        }
    }

    private fun sign(message: ByteArray, scalar: ByteArray): ByteArray {
        val signer = ECDSASigner(HMacDSAKCalculator(SHA256Digest()))
        signer.init(true, ECPrivateKeyParameters(BigInteger(1, scalar), curve))
        val parts = signer.generateSignature(RatchetCrypto.sha256(message))
        val r = parts[0]
        var s = parts[1]
        if (s > curve.n.shiftRight(1)) s = curve.n.subtract(s)
        return fixed32(r) + fixed32(s)
    }

    fun build(
        identity_jwk: String,
        identity_public: String,
        lane_key_id: Long,
        not_after: Long,
        ec_private: ByteArray,
        kem_seed: ByteArray,
    ): Built {
        val kem = RatchetCrypto.ml_kem_768_keypair_from_seed(kem_seed)
        val key = Public(
            lane_key_id = lane_key_id,
            not_after = not_after,
            identity_public = identity_public,
            ec_public = RatchetCrypto.b64_encode(ec_public_raw(ec_private)),
            pq_public = RatchetCrypto.b64_encode(kem.public_key),
        )
        val message = encode_message(key)
        val scalar = identity_scalar(identity_jwk)
        return try {
            val signature = sign(message, scalar)
            Built(RatchetCrypto.b64_encode(message + signature), Secret(key, ec_private, kem.secret_key))
        } finally {
            scalar.fill(0)
        }
    }

    fun generate(identity_jwk: String, identity_public: String, now_seconds: Long): Built {
        val random = SecureRandom()
        var id: Long
        do {
            id = random.nextInt().toLong() and MAX_U32
        } while (id == 0L)
        var ec_private: ByteArray
        while (true) {
            ec_private = RatchetCrypto.random_bytes(SCALAR_LEN)
            val d = BigInteger(1, ec_private)
            if (d.signum() > 0 && d < curve.n) break
        }
        val seed = RatchetCrypto.random_bytes(64)
        return try {
            build(identity_jwk, identity_public, id, now_seconds + LIFETIME_SECONDS, ec_private, seed)
        } finally {
            seed.fill(0)
        }
    }

    fun agreement(ec_private: ByteArray, peer_public: ByteArray): ByteArray =
        RatchetCrypto.ecdh(
            RatchetCrypto.raw_d_to_private(ec_private),
            RatchetCrypto.parse_p256_public_raw(peer_public),
        )
}

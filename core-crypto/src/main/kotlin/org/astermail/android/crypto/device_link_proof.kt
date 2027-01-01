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

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

object DeviceLinkProof {

    const val CODE_LENGTH = 16

    private const val CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    private const val CODE_GROUP = 4
    private const val LINK_CODE_LENGTH = 8
    private const val KDF_ITERATIONS = 600_000
    private val LABEL = "astermail-device-link-proof-v1".toByteArray(Charsets.US_ASCII)

    private val secure_random = SecureRandom()

    fun generate_code(): String =
        String(CharArray(CODE_LENGTH) { CODE_ALPHABET[secure_random.nextInt(CODE_ALPHABET.length)] })
            .chunked(CODE_GROUP)
            .joinToString("-")

    fun derive_key(
        code: String,
        link_code: String,
        recipient: DeviceEnvelope.DeviceRecipient,
    ): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(LABEL)
        digest.update(0.toByte())
        digest.update(encode_link_code(link_code))
        digest.update(recipient.ed25519_pk)
        digest.update(recipient.mlkem_pk)
        digest.update(recipient.x25519_pk)
        val secret = encode_code(code)
        try {
            return CryptoNative.derive_pbkdf2_hash(secret, digest.digest(), KDF_ITERATIONS)
        } finally {
            zeroize(secret)
        }
    }

    fun nonce(
        key: ByteArray,
        link_code: String,
        transcript: ByteArray,
        shared_secrets: ByteArray,
        secret: ByteArray,
    ): ByteArray {
        val payload = hmac(shared_secrets)
        payload.update(LABEL)
        payload.update(2.toByte())
        payload.update(secret)
        val mac = hmac(key)
        mac.update(LABEL)
        mac.update(1.toByte())
        mac.update(encode_link_code(link_code))
        mac.update(transcript)
        mac.update(payload.doFinal())
        return mac.doFinal().copyOf(DeviceEnvelope.XNONCE_BYTES)
    }

    private fun hmac(key: ByteArray): Mac =
        Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }

    private fun encode_code(raw: String): ByteArray {
        val code = raw.filter { it != '-' && !it.isWhitespace() }.uppercase()
        require(code.length == CODE_LENGTH && code.all { it in CODE_ALPHABET }) {
            "proof code must be $CODE_LENGTH characters"
        }
        return code.toByteArray(Charsets.US_ASCII)
    }

    private fun encode_link_code(raw: String): ByteArray {
        val code = raw.filter { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' }.uppercase()
        require(code.length == LINK_CODE_LENGTH) { "link code must be $LINK_CODE_LENGTH characters" }
        return code.toByteArray(Charsets.US_ASCII)
    }
}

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

package org.astermail.android.mail.safety

import java.security.MessageDigest

class SafetyNumberInputException : IllegalArgumentException("safety_number_input")

object SafetyNumber {
    const val VERSION = 2
    const val ITERATIONS = 5200
    const val GROUPS = 12

    private const val domain_label = "aster-safety-number"
    private const val min_fingerprint_bytes = 20
    private const val max_fingerprint_bytes = 64
    private const val half_bytes = 30
    private const val chunk_bytes = 5
    private const val chunk_modulus = 100000L
    private const val group_digits = 5

    fun encode_party(fingerprint: ByteArray): ByteArray {
        if (fingerprint.size < min_fingerprint_bytes || fingerprint.size > max_fingerprint_bytes) {
            throw SafetyNumberInputException()
        }
        return domain_label.toByteArray(Charsets.UTF_8) +
            byteArrayOf(0, VERSION.toByte(), fingerprint.size.toByte()) +
            fingerprint
    }

    fun party_digits(fingerprint: ByteArray): String {
        val encoded = encode_party(fingerprint)
        val digest = MessageDigest.getInstance("SHA-512")
        var hash = ByteArray(0)
        repeat(ITERATIONS) {
            digest.update(hash)
            digest.update(encoded)
            hash = digest.digest()
        }
        val digits = StringBuilder(half_bytes)
        for (offset in 0 until half_bytes step chunk_bytes) {
            var chunk = 0L
            for (index in 0 until chunk_bytes) {
                chunk = (chunk shl 8) or (hash[offset + index].toLong() and 0xFF)
            }
            digits.append((chunk % chunk_modulus).toString().padStart(group_digits, '0'))
        }
        return digits.toString()
    }

    fun compute(local_fingerprint: ByteArray, remote_fingerprint: ByteArray): List<String> {
        val local_digits = party_digits(local_fingerprint)
        val remote_digits = party_digits(remote_fingerprint)
        val joined = if (local_digits <= remote_digits) {
            local_digits + remote_digits
        } else {
            remote_digits + local_digits
        }
        return (0 until GROUPS).map { joined.substring(it * group_digits, it * group_digits + group_digits) }
    }

    fun hex_fingerprint_bytes(hex: String?): ByteArray? {
        if (hex == null) return null
        val clean = hex.filterNot { it.isWhitespace() }.lowercase(java.util.Locale.ROOT)
        if (clean.isEmpty() || clean.length % 2 != 0) return null
        if (!clean.all { it in '0'..'9' || it in 'a'..'f' }) return null
        return ByteArray(clean.length / 2) { index ->
            clean.substring(index * 2, index * 2 + 2).toInt(16).toByte()
        }
    }
}

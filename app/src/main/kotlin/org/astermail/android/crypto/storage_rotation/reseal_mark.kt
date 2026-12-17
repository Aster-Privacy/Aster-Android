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

package org.astermail.android.crypto.storage_rotation

import java.security.MessageDigest
import java.security.SecureRandom

const val RESEAL_MARK_INFO = "astermail-reseal-mark-v1"
const val RESEAL_MARK_LENGTH = 6

private val mark_random = SecureRandom()

fun derive_reseal_mark_key(raw: ByteArray): ByteArray = sha256(raw + RESEAL_MARK_INFO.toByteArray(Charsets.UTF_8))

fun marked_nonce_with_salt(mark_key: ByteArray, plaintext: ByteArray, salt: ByteArray): ByteArray {
    require(salt.size == RESEAL_NONCE_LENGTH - RESEAL_MARK_LENGTH)
    val mark = hmac_sha256(mark_key, salt + plaintext)
    val nonce = ByteArray(RESEAL_NONCE_LENGTH)
    System.arraycopy(mark, 0, nonce, 0, RESEAL_MARK_LENGTH)
    System.arraycopy(salt, 0, nonce, RESEAL_MARK_LENGTH, salt.size)
    mark.fill(0)
    return nonce
}

fun marked_nonce(mark_key: ByteArray, plaintext: ByteArray): ByteArray {
    val salt = ByteArray(RESEAL_NONCE_LENGTH - RESEAL_MARK_LENGTH).also { mark_random.nextBytes(it) }
    return marked_nonce_with_salt(mark_key, plaintext, salt)
}

fun carries_reseal_mark(mark_key: ByteArray, plaintext: ByteArray, nonce: ByteArray): Boolean {
    if (nonce.size != RESEAL_NONCE_LENGTH) return false
    val expected = hmac_sha256(mark_key, nonce.copyOfRange(RESEAL_MARK_LENGTH, RESEAL_NONCE_LENGTH) + plaintext)
    try {
        return MessageDigest.isEqual(expected.copyOf(RESEAL_MARK_LENGTH), nonce.copyOf(RESEAL_MARK_LENGTH))
    } finally {
        expected.fill(0)
    }
}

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

import java.security.MessageDigest
import java.util.Base64
import org.astermail.android.api.ratchet.RatchetIdentityHistoryEntry
import org.astermail.android.crypto.ratchet.RatchetCrypto

object RatchetKeyCommitment {
    private val label = "aster-ratchet-key-commit-v1".toByteArray(Charsets.UTF_8)
    private const val commitment_length = 32
    private const val encoded_max_length = 48
    const val mismatch_error = "ratchet key commitment mismatch"
    const val required_from_us = 1_799_971_200_000_000L
    const val required_for_all_from_us = 1_807_747_200_000_000L

    fun is_missing_when_required(recipient: RatchetRecipientData): Boolean =
        DoubleRatchet.require_key_commitment && recipient.kc == null

    fun is_dated_from_requirement(identity_key: String, entries: List<RatchetIdentityHistoryEntry>): Boolean {
        val first_published = SenderKeyRetirement.first_published_at_us(identity_key, entries) ?: return false
        return first_published >= required_from_us
    }

    fun is_received_from_full_requirement(received_at_us: Long?): Boolean =
        received_at_us != null && received_at_us >= required_for_all_from_us

    fun derive(message_key: ByteArray): ByteArray =
        RatchetCrypto.hkdf_sha256(message_key, ByteArray(32), label, commitment_length)

    fun encode(message_key: ByteArray): String = Base64.getEncoder().encodeToString(derive(message_key))

    private fun decode(encoded: String): ByteArray? {
        if (encoded.length > encoded_max_length) return null
        val bytes = runCatching { Base64.getDecoder().decode(encoded) }.getOrNull() ?: return null
        if (bytes.size != commitment_length) return null
        return bytes.takeIf { Base64.getEncoder().encodeToString(it) == encoded }
    }

    fun holds(message_key: ByteArray, encoded: String?): Boolean {
        if (encoded == null) return true
        val claimed = decode(encoded) ?: return false
        val expected = derive(message_key)
        return try {
            MessageDigest.isEqual(expected, claimed)
        } finally {
            expected.fill(0)
        }
    }

    fun check(message_key: ByteArray, encoded: String?) {
        if (!holds(message_key, encoded)) throw IllegalStateException(mismatch_error)
    }
}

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

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.astermail.android.crypto.ratchet.RatchetCrypto

const val IDENTITY_ESCROW_PREFIX = "v4:"

private const val IDENTITY_ESCROW_AAD_PREFIX = "aster.escrow.v4\u0000"
private const val IDENTITY_ESCROW_SALT = "aster.escrow.identity.v1"
private const val IDENTITY_ESCROW_INFO = "plaintext_escrow_key"
private const val IDENTITY_SCALAR_LEN = 32

fun identity_escrow_row_id(dedupe_key: String): String = IDENTITY_ESCROW_PREFIX + dedupe_key

fun identity_escrow_aad(dedupe_key: String): ByteArray =
    (IDENTITY_ESCROW_AAD_PREFIX + dedupe_key).toByteArray(Charsets.UTF_8)

fun derive_identity_escrow_key(identity_jwk: String): ByteArray? {
    val scalar = identity_scalar_of(identity_jwk) ?: return null
    return try {
        RatchetCrypto.hkdf_sha256(
            ikm = scalar,
            salt = IDENTITY_ESCROW_SALT.toByteArray(Charsets.UTF_8),
            info = IDENTITY_ESCROW_INFO.toByteArray(Charsets.UTF_8),
            length = 32,
        )
    } finally {
        scalar.fill(0)
    }
}

private fun identity_scalar_of(identity_jwk: String): ByteArray? {
    val decoded = runCatching {
        val jwk = Json.parseToJsonElement(identity_jwk) as JsonObject
        java.util.Base64.getUrlDecoder().decode((jwk["d"] as JsonPrimitive).content)
    }.getOrNull() ?: return null
    if (decoded.isEmpty() || decoded.size > IDENTITY_SCALAR_LEN) {
        decoded.fill(0)
        return null
    }
    val padded = ByteArray(IDENTITY_SCALAR_LEN)
    decoded.copyInto(padded, IDENTITY_SCALAR_LEN - decoded.size)
    decoded.fill(0)
    return padded
}

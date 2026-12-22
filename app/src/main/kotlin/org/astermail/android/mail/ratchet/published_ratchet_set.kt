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

import org.astermail.android.crypto.ratchet.RatchetCrypto
import org.json.JSONArray
import org.json.JSONObject

internal fun public_b64_of_private_jwk(jwk: String?): String? {
    if (jwk.isNullOrBlank()) return null
    return runCatching { RatchetCrypto.b64_encode(RatchetCrypto.p256_public_raw_from_private_jwk(jwk)) }.getOrNull()
}

internal fun ratchet_sets_of(previous_keys_json: String?): List<JSONObject> {
    if (previous_keys_json.isNullOrBlank()) return emptyList()
    val entries = runCatching { JSONArray(previous_keys_json) }.getOrNull() ?: return emptyList()
    return (0 until entries.length()).mapNotNull { entries.optJSONObject(it) }
}

internal fun ratchet_sets_in(vault_json: JSONObject): List<JSONObject> =
    listOf(vault_json) + ratchet_sets_of(vault_json.optJSONArray("ratchet_previous_keys")?.toString())

internal fun ratchet_set_holding(published_identity_b64: String, candidates: List<JSONObject>): VaultRatchetKeys? {
    val matches = candidates.map { parse_vault_ratchet_keys(it) }
        .filter { public_b64_of_private_jwk(it.identity_jwk) == published_identity_b64 }
    return matches.firstOrNull { public_b64_of_private_jwk(it.signed_prekey_jwk) != null } ?: matches.firstOrNull()
}

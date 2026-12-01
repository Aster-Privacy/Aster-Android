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

package org.astermail.android.mail.ratchet

import java.util.concurrent.ConcurrentHashMap

const val OWNER_FINGERPRINT_TTL_MS: Long = 10 * 60 * 1000L

class OwnerFingerprintCache(
    private val ttl_ms: Long = OWNER_FINGERPRINT_TTL_MS,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private class Entry(val fingerprint: ByteArray, val fetched_at: Long)

    private val entries = ConcurrentHashMap<String, Entry>()

    suspend fun get(email: String, fresh: Boolean = false, fetch: suspend (String) -> ByteArray?): ByteArray? {
        val normalized = recipient_lookup_address(email)
        if (!normalized.contains('@')) return null
        val cached = entries[normalized]
        if (!fresh && cached != null && clock() - cached.fetched_at <= ttl_ms) return cached.fingerprint.copyOf()
        val fingerprint = fetch(normalized) ?: return null
        entries[normalized] = Entry(fingerprint.copyOf(), clock())
        return fingerprint.copyOf()
    }
}

fun local_owner_fingerprint(
    identity_key: String?,
    previous_keys: List<String>?,
    published: ByteArray?,
): ByteArray? {
    val candidates = PublishedSigningKey.candidates(identity_key, previous_keys)
    if (candidates.isEmpty()) return null
    val published_hex = published?.let { HandshakeV5.fingerprint_to_hex(it) }
    val chosen = when (val choice = PublishedSigningKey.choose(candidates, published_hex)) {
        is PublishedSigningKeyChoice.Selected -> choice.armored_secret_key
        else -> candidates.first()
    }
    return HandshakeV5.fingerprint_bytes(PublishedSigningKey.fingerprint_of(chosen))
}

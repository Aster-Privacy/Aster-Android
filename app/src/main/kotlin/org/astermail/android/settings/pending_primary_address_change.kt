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

package org.astermail.android.settings

import android.content.Context
import android.content.SharedPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Instant
import java.time.OffsetDateTime
import javax.inject.Inject

const val pending_primary_address_prefs = "pending_primary_address_change"

const val pending_primary_address_fallback_ms = 15L * 60L * 1000L

data class pending_primary_address_change(
    val current_address: String,
    val local_part: String,
    val domain: String,
    val expires_at_ms: Long,
) {
    val new_address: String
        get() = "$local_part@$domain"

    override fun toString(): String = "pending_primary_address_change(expires_at_ms=$expires_at_ms)"
}

interface pending_primary_address_storage {
    fun get(key: String): String?
    fun set(key: String, value: String)
    fun remove(key: String)
}

class shared_prefs_pending_primary_address_storage(
    open_prefs: () -> SharedPreferences,
) : pending_primary_address_storage {
    private val prefs by lazy(open_prefs)

    override fun get(key: String): String? = prefs.getString(key, null)

    override fun set(key: String, value: String) {
        prefs.edit().putString(key, value).apply()
    }

    override fun remove(key: String) {
        prefs.edit().remove(key).apply()
    }
}

fun parse_pending_expiry(expires_at: String, now_ms: Long): Long {
    val raw = expires_at.trim()
    if (raw.isEmpty()) return now_ms + pending_primary_address_fallback_ms
    val parsed = runCatching { Instant.parse(raw).toEpochMilli() }.getOrNull()
        ?: runCatching { OffsetDateTime.parse(raw).toInstant().toEpochMilli() }.getOrNull()
    return parsed ?: (now_ms + pending_primary_address_fallback_ms)
}

class pending_primary_address_store(
    private val storage: pending_primary_address_storage,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    @Inject
    constructor(@ApplicationContext context: Context) : this(
        shared_prefs_pending_primary_address_storage {
            context.getSharedPreferences(pending_primary_address_prefs, Context.MODE_PRIVATE)
        },
        System::currentTimeMillis,
    )

    fun now(): Long = clock()

    fun read(account: String?): pending_primary_address_change? {
        if (account.isNullOrBlank()) return null
        val current = storage.get(key(account, field_current)) ?: return null
        val local_part = storage.get(key(account, field_local_part))
        val domain = storage.get(key(account, field_domain))
        val expires = storage.get(key(account, field_expires))?.toLongOrNull()
        if (local_part.isNullOrBlank() || domain.isNullOrBlank() || expires == null || current.isBlank()) {
            clear(account)
            return null
        }
        if (expires <= clock()) {
            clear(account)
            return null
        }
        return pending_primary_address_change(current, local_part, domain, expires)
    }

    fun write(account: String?, change: pending_primary_address_change) {
        if (account.isNullOrBlank()) return
        storage.set(key(account, field_current), change.current_address)
        storage.set(key(account, field_local_part), change.local_part)
        storage.set(key(account, field_domain), change.domain)
        storage.set(key(account, field_expires), change.expires_at_ms.toString())
    }

    fun clear(account: String?) {
        if (account.isNullOrBlank()) return
        all_fields.forEach { storage.remove(key(account, it)) }
    }

    private fun key(account: String, field: String): String = "$account:$field"

    private companion object {
        const val field_current = "current_address"
        const val field_local_part = "local_part"
        const val field_domain = "domain"
        const val field_expires = "expires_at_ms"
        val all_fields = listOf(field_current, field_local_part, field_domain, field_expires)
    }
}

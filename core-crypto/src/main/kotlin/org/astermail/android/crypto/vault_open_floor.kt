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

import java.util.concurrent.ConcurrentHashMap
import org.json.JSONObject

open class VaultOpenRefusedException(message: String) : RuntimeException(message)

class UnboundVaultRefusedException : VaultOpenRefusedException("unbound vault refused")

class VaultKdfBelowFloorException : VaultOpenRefusedException("vault kdf below floor")

class UnboundVaultBelowBindingFloorException : javax.crypto.AEADBadTagException("unbound vault below binding floor")

interface VaultOpenFloorStore {
    fun iterations(account: String): Int?
    fun save_iterations(account: String, iterations: Int): Boolean
    fun unbound_retired(account: String): Boolean
    fun save_unbound_retired(account: String): Boolean
    fun forget(account: String): Boolean
    fun recovery_seen(account: String): Long? = null
    fun save_recovery_seen(account: String, count: Long): Boolean = false
    fun clear_unbound_retired(account: String): Boolean = false
}

object VaultOpenFloor {
    const val UNBOUND_FORMAT_CLASS = "vault_unbound"
    private const val FORMAT_RETIREMENTS_FIELD = "format_retirements"
    private const val FORMAT_RETIREMENTS_VERSION = 1

    @Volatile
    var enforced: Boolean = false

    @Volatile
    private var account_source: () -> String? = { null }

    private val current_iterations: ConcurrentHashMap<String, Int> = ConcurrentHashMap()

    private val unbound_retired: MutableSet<String> = ConcurrentHashMap.newKeySet()

    private val recovery_seen: ConcurrentHashMap<String, Long> = ConcurrentHashMap()

    @Volatile
    private var store: VaultOpenFloorStore? = null

    fun bind_account_source(source: () -> String?) {
        account_source = source
    }

    fun bind_store(floor_store: VaultOpenFloorStore?) {
        store = floor_store
    }

    fun refuses_unbound(recovered_write_count: Long? = null): Boolean {
        if (!enforced) return false
        val account = current_account() ?: return false
        if (reports_recovered_write(account, recovered_write_count)) return false
        if (account in unbound_retired) return true
        val persisted = runCatching { store?.unbound_retired(account) }.getOrNull() == true
        if (persisted) unbound_retired.add(account)
        return persisted
    }

    fun reports_new_recovery(recovered_write_count: Long?): Boolean {
        val account = current_account() ?: return false
        return reports_recovered_write(account, recovered_write_count)
    }

    fun refuses_iterations(
        iterations: Int,
        @Suppress("UNUSED_PARAMETER") reported_iterations: Int?,
        recovered_write_count: Long? = null,
    ): Boolean {
        if (!enforced) return false
        if (iterations >= VaultKdf.LEVEL2_ITERATIONS) return false
        val account = current_account() ?: return false
        val floor = floor_iterations(account) ?: return false
        if (floor < VaultKdf.LEVEL2_ITERATIONS) return false
        return !reports_recovered_write(account, recovered_write_count)
    }

    fun note_opened(
        iterations: Int,
        plaintext: ByteArray? = null,
        recovered_write_count: Long? = null,
        bound: Boolean = true,
    ) {
        val account = current_account() ?: return
        val known = if (enforced) floor_iterations(account) else current_iterations[account]
        val recovered = enforced && reports_recovered_write(account, recovered_write_count)
        if (iterations == VaultKdf.LEVEL2_ITERATIONS || known == null || recovered) {
            record_iterations(account, iterations)
        }
        if (recovered && !bound) clear_unbound_retired(account)
        if (recovered_write_count != null && recovered_write_count >= 0) {
            val seen = seen_recovery(account) ?: 0L
            if (recovered_write_count > seen || recovery_seen[account] == null) {
                record_recovery_seen(account, maxOf(seen, recovered_write_count))
            }
        }
        if (plaintext != null && enforced && bound) note_markers(account, plaintext)
    }

    fun note_written(iterations: Int, account: String? = null) {
        val target = account?.takeIf { it.isNotBlank() } ?: current_account() ?: return
        record_iterations(target, iterations)
    }

    fun note_format_retired(account: String? = null) {
        val target = account?.takeIf { it.isNotBlank() } ?: current_account() ?: return
        record_unbound_retired(target)
    }

    fun forget(account: String) {
        current_iterations.remove(account)
        unbound_retired.remove(account)
        recovery_seen.remove(account)
        if (enforced) runCatching { store?.forget(account) }
    }

    fun reset() {
        current_iterations.clear()
        unbound_retired.clear()
        recovery_seen.clear()
        store = null
        enforced = false
    }

    private fun floor_iterations(account: String): Int? {
        current_iterations[account]?.let { return it }
        val persisted = runCatching { store?.iterations(account) }.getOrNull() ?: return null
        current_iterations.putIfAbsent(account, persisted)
        return current_iterations[account]
    }

    private fun record_iterations(account: String, iterations: Int) {
        current_iterations[account] = iterations
        if (enforced) runCatching { store?.save_iterations(account, iterations) }
    }

    private fun reports_recovered_write(account: String, recovered_write_count: Long?): Boolean {
        if (recovered_write_count == null || recovered_write_count < 0) return false
        return recovered_write_count > (seen_recovery(account) ?: 0L)
    }

    private fun seen_recovery(account: String): Long? {
        recovery_seen[account]?.let { return it }
        val persisted = runCatching { store?.recovery_seen(account) }.getOrNull() ?: return null
        recovery_seen.putIfAbsent(account, persisted)
        return recovery_seen[account]
    }

    private fun record_recovery_seen(account: String, count: Long) {
        recovery_seen[account] = count
        runCatching { store?.save_recovery_seen(account, count) }
    }

    private fun clear_unbound_retired(account: String) {
        unbound_retired.remove(account)
        runCatching { store?.clear_unbound_retired(account) }
    }

    fun plaintext_retires_unbound(plaintext: ByteArray): Boolean {
        val vault = runCatching { JSONObject(String(plaintext, Charsets.UTF_8)) }.getOrNull() ?: return false
        return vault_retires_unbound(vault)
    }

    private fun record_unbound_retired(account: String) {
        unbound_retired.add(account)
        if (enforced) runCatching { store?.save_unbound_retired(account) }
    }

    fun vault_retires_unbound(vault: JSONObject): Boolean {
        val record = vault.optJSONObject(FORMAT_RETIREMENTS_FIELD) ?: return false
        val version = record.opt("v") as? Number ?: return false
        if (!is_whole(version) || version.toDouble() < FORMAT_RETIREMENTS_VERSION) return false
        val classes = record.optJSONObject("classes") ?: return false
        val marker = classes.optJSONObject(UNBOUND_FORMAT_CLASS) ?: return false
        val marker_version = marker.opt("v") as? Number ?: return false
        return is_whole(marker_version) &&
            marker_version.toDouble() >= FORMAT_RETIREMENTS_VERSION &&
            marker.opt("at") is String
    }

    private fun is_whole(value: Number): Boolean {
        val double = value.toDouble()
        return !double.isNaN() && !double.isInfinite() && double == Math.floor(double)
    }

    private fun note_markers(account: String, plaintext: ByteArray) {
        val vault = runCatching { JSONObject(String(plaintext, Charsets.UTF_8)) }.getOrNull() ?: return
        if (vault_retires_unbound(vault)) record_unbound_retired(account)
    }

    private fun current_account(): String? =
        runCatching { account_source() }.getOrNull()?.takeIf { it.isNotBlank() }
}

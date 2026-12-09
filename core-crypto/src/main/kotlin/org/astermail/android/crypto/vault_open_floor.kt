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

open class VaultOpenRefusedException(message: String) : IllegalStateException(message)

class UnboundVaultRefusedException : VaultOpenRefusedException("unbound vault refused")

class VaultKdfBelowFloorException : VaultOpenRefusedException("vault kdf below floor")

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

    fun bind_account_source(source: () -> String?) {
        account_source = source
    }

    fun refuses_unbound(): Boolean {
        if (!enforced) return false
        val account = current_account() ?: return false
        return account in unbound_retired
    }

    fun refuses_iterations(iterations: Int): Boolean {
        if (!enforced) return false
        val account = current_account() ?: return false
        return current_iterations[account] == VaultKdf.LEVEL2_ITERATIONS &&
            iterations != VaultKdf.LEVEL2_ITERATIONS
    }

    fun note_opened(iterations: Int, plaintext: ByteArray? = null) {
        val account = current_account() ?: return
        if (iterations == VaultKdf.LEVEL2_ITERATIONS || !current_iterations.containsKey(account)) {
            current_iterations[account] = iterations
        }
        if (plaintext != null && enforced) note_markers(account, plaintext)
    }

    fun note_written(iterations: Int, account: String? = null) {
        val target = account?.takeIf { it.isNotBlank() } ?: current_account() ?: return
        current_iterations[target] = iterations
    }

    fun note_format_retired(account: String? = null) {
        val target = account?.takeIf { it.isNotBlank() } ?: current_account() ?: return
        unbound_retired.add(target)
    }

    fun forget(account: String) {
        current_iterations.remove(account)
        unbound_retired.remove(account)
    }

    fun reset() {
        current_iterations.clear()
        unbound_retired.clear()
        enforced = false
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
        if (vault_retires_unbound(vault)) unbound_retired.add(account)
    }

    private fun current_account(): String? =
        runCatching { account_source() }.getOrNull()?.takeIf { it.isNotBlank() }
}

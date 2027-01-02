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

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json

private class AccountKeyUses : AbstractCoroutineContextElement(AccountKeyUses) {
    companion object Key : CoroutineContext.Key<AccountKeyUses>

    val used: MutableSet<Pair<String, String>> = java.util.Collections.synchronizedSet(linkedSetOf())
}

suspend fun note_account_key_use(recipient: String, fingerprint: String) {
    currentCoroutineContext()[AccountKeyUses]?.used?.add(recipient to fingerprint)
}

suspend fun <T> settling_account_keys(
    pins: RatchetIdentityPinStore?,
    account: String?,
    is_accepted: (T) -> Boolean,
    send: suspend () -> T,
): T {
    if (pins == null || account.isNullOrBlank()) return send()
    val uses = AccountKeyUses()
    val outcome = withContext(uses) { send() }
    if (is_accepted(outcome)) {
        uses.used.toList().forEach { (recipient, fingerprint) ->
            pins.settle_account_key(account, recipient, fingerprint)
        }
    }
    return outcome
}

private val sealed_body_json = Json { ignoreUnknownKeys = true }

fun sealed_body_versions(bodies: List<String>): Map<String, Int> = bodies.flatMap { body ->
    runCatching { sealed_body_json.decodeFromString<RatchetEnvelope>(body).recipients.entries.toList() }
        .getOrDefault(emptyList())
}.associate { (recipient, data) -> recipient.lowercase(java.util.Locale.ROOT) to (data.x3dh_v ?: X3dh.VERSION_LEGACY) }

fun body_lists_files(versions: Map<String, Int>, recipient: String): Boolean =
    (versions[recipient.lowercase(java.util.Locale.ROOT)] ?: 0) >= X3dh.VERSION_KEY_BOUND

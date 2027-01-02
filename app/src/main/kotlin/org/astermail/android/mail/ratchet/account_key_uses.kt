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
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext

private class AccountKeyUses : AbstractCoroutineContextElement(AccountKeyUses) {
    companion object Key : CoroutineContext.Key<AccountKeyUses>

    val used: MutableSet<Pair<String, String>> = java.util.Collections.synchronizedSet(linkedSetOf())
    val sent: MutableSet<Pair<String, String?>> = java.util.Collections.synchronizedSet(linkedSetOf())
}

suspend fun note_account_key_use(recipient: String, fingerprint: String) {
    currentCoroutineContext()[AccountKeyUses]?.used?.add(recipient to fingerprint)
}

suspend fun note_sent_contact(recipient: String, fingerprint: String?): Boolean {
    val uses = currentCoroutineContext()[AccountKeyUses] ?: return false
    uses.sent.add(recipient to fingerprint)
    return true
}

suspend fun <T> settling_account_keys(
    pins: RatchetIdentityPinStore?,
    account: String?,
    is_accepted: (T) -> Boolean,
    send: suspend () -> T,
): T {
    if (pins == null || account.isNullOrBlank()) return send()
    val uses = AccountKeyUses()
    return withContext(uses) {
        val outcome = send()
        if (is_accepted(outcome)) {
            withContext(NonCancellable) {
                uses.used.toList().forEach { (recipient, fingerprint) ->
                    pins.settle_account_key(account, recipient, fingerprint)
                }
                uses.sent.toList().forEach { (recipient, fingerprint) ->
                    pins.settle_sent_contact(account, recipient, fingerprint)
                }
            }
        }
        outcome
    }
}

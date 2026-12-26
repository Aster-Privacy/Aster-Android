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
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.currentCoroutineContext
import org.astermail.android.auth.same_account

class SavedCopyOwner(
    val user_id: String,
    private val current_owner: () -> String?,
) : AbstractCoroutineContextElement(SavedCopyOwner) {
    companion object Key : CoroutineContext.Key<SavedCopyOwner>

    fun holds(): Boolean = same_account(user_id, current_owner())
}

internal fun capture_saved_copy_owner(source: PublishOwnerSource): CoroutineContext {
    val vault_owner = source.vault_owner()?.takeIf { it.isNotBlank() }
    val user_id = vault_owner ?: source.token_owner() ?: return EmptyCoroutineContext
    return SavedCopyOwner(user_id) {
        if (source.vault_owner().isNullOrBlank()) source.token_owner() else source.current()
    }
}

internal suspend fun saved_copy_owner_holds(): Boolean =
    currentCoroutineContext()[SavedCopyOwner]?.holds() ?: true

internal suspend fun captured_session_owner(): String? =
    currentCoroutineContext()[SavedCopyOwner]?.user_id
        ?: currentCoroutineContext()[QueuedSendOwner]?.account?.trim()?.takeIf { it.isNotEmpty() }

internal suspend fun session_state_owner(live: String?): String? {
    val captured = captured_session_owner() ?: return live
    return if (same_account(captured, live)) live else captured
}

internal suspend fun session_owner_is(account: String?): Boolean {
    val captured = currentCoroutineContext()[SavedCopyOwner]?.user_id
    return queued_send_owner_is(account) && (captured == null || same_account(captured, account))
}

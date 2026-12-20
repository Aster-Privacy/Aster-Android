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

package org.astermail.android.crypto

import java.util.Base64
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
private data class SharedMailboxGrantPayload(
    val v: Int = 0,
    val mailbox_user_id: String = "",
    val email: String = "",
    val login_secret: String = "",
)

enum class SharedMailboxGrantFailure { UNREADABLE, UNVERIFIED, WRONG_MAILBOX }

sealed interface SharedMailboxGrantResult {
    data class Opened(val login_secret: String) : SharedMailboxGrantResult
    data class Failed(val reason: SharedMailboxGrantFailure) : SharedMailboxGrantResult
}

object SharedMailboxGrant {

    private val json = Json { ignoreUnknownKeys = true }

    fun open(
        wrapped_grant: String,
        mailbox_email: String,
        mailbox_user_id: String,
        own_private_keys: List<String>,
        passphrase: CharArray,
        granter_public_key: String?,
        is_self_grant: Boolean,
    ): SharedMailboxGrantResult {
        val armored = runCatching {
            String(Base64.getDecoder().decode(wrapped_grant.trim()), Charsets.UTF_8)
        }.getOrNull() ?: return failed(SharedMailboxGrantFailure.UNREADABLE)
        val decrypted = runCatching {
            PgpDecryptor.decrypt_with_own_keys_verified_by(
                armored,
                own_private_keys,
                passphrase,
                if (is_self_grant) emptyList() else listOfNotNull(granter_public_key),
                trust_own_keys = is_self_grant,
            )
        }.getOrNull() ?: return failed(SharedMailboxGrantFailure.UNREADABLE)
        val plaintext = decrypted.plaintext ?: return failed(SharedMailboxGrantFailure.UNREADABLE)
        val verified = decrypted.signature == PgpSignatureStatus.VALID
        if (!verified) return failed(SharedMailboxGrantFailure.UNVERIFIED)
        val payload = runCatching {
            json.decodeFromString<SharedMailboxGrantPayload>(plaintext)
        }.getOrNull() ?: return failed(SharedMailboxGrantFailure.UNREADABLE)
        if (payload.v != 1 || payload.login_secret.isBlank()) {
            return failed(SharedMailboxGrantFailure.UNREADABLE)
        }
        if (!payload.email.equals(mailbox_email, ignoreCase = true)) {
            return failed(SharedMailboxGrantFailure.WRONG_MAILBOX)
        }
        val pending_for_this_mailbox = payload.mailbox_user_id == "pending"
        if (!pending_for_this_mailbox && !payload.mailbox_user_id.equals(mailbox_user_id, ignoreCase = true)) {
            return failed(SharedMailboxGrantFailure.WRONG_MAILBOX)
        }
        return SharedMailboxGrantResult.Opened(payload.login_secret)
    }

    private fun failed(reason: SharedMailboxGrantFailure): SharedMailboxGrantResult =
        SharedMailboxGrantResult.Failed(reason)
}

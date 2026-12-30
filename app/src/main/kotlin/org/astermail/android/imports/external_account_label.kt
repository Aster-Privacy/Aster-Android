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

package org.astermail.android.imports

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import org.astermail.android.api.external_accounts.ExternalAccount
import org.astermail.android.api.external_accounts.ExternalAccountsApi
import org.astermail.android.api.external_accounts.UpdateAccountRequest
import org.astermail.android.api.tags.CreateTagRequest
import org.astermail.android.api.tags.TagItem
import org.astermail.android.api.tags.TagsApi
import org.astermail.android.crypto.AesGcm
import org.astermail.android.mail.readable_identity_keys
import org.astermail.android.storage.SessionKeyStore

private const val tag_key_version = "astermail-tags-v1"
private const val account_label_icon = "envelope"
internal const val account_label_color = "#3B82F6"

data class account_label(val tag_token: String, val is_defined: Boolean)

class ExternalAccountLabelException(message: String) : Exception(message)

private fun tag_field_key(identity_key: String): ByteArray {
    val material = (identity_key + tag_key_version).toByteArray(Charsets.UTF_8)
    val key = MessageDigest.getInstance("SHA-256").digest(material)
    material.fill(0)
    return key
}

internal fun seal_tag_field(value: String, identity_key: String): Pair<String, String> {
    val nonce = ByteArray(12).also { SecureRandom().nextBytes(it) }
    val key = tag_field_key(identity_key)
    try {
        val sealed = AesGcm.encrypt(key, nonce, value.toByteArray(Charsets.UTF_8))
        return Base64.getEncoder().encodeToString(sealed) to Base64.getEncoder().encodeToString(nonce)
    } finally {
        key.fill(0)
    }
}

internal fun open_tag_field(ciphertext: String, nonce: String, identity_keys: List<String>): String? =
    identity_keys.firstNotNullOfOrNull { identity_key ->
        val key = tag_field_key(identity_key)
        try {
            String(
                AesGcm.decrypt(key, Base64.getDecoder().decode(nonce), Base64.getDecoder().decode(ciphertext)),
                Charsets.UTF_8,
            )
        } catch (_: Exception) {
            null
        } finally {
            key.fill(0)
        }
    }

internal fun normalized_tag_token(stored: String): String {
    if (!stored.startsWith("\\x")) return stored
    val digits = stored.drop(2)
    if (digits.length % 2 != 0) return stored
    val bytes = digits.chunked(2).map { it.toIntOrNull(16)?.toByte() ?: return stored }
    return Base64.getEncoder().encodeToString(bytes.toByteArray())
}

class ExternalAccountLabels @Inject constructor(
    private val api: ExternalAccountsApi,
    private val tags_api: TagsApi,
    private val session_keys: SessionKeyStore,
) {
    fun new_token(): String =
        Base64.getEncoder().encodeToString(ByteArray(32).also { SecureRandom().nextBytes(it) })

    private fun find_by_name(tags: List<TagItem>, name: String): String? {
        val keys = readable_identity_keys(
            listOfNotNull(session_keys.get_identity_key()) + session_keys.get_previous_keys().orEmpty(),
            session_keys.public_constants_retired(),
        )
        return tags.firstOrNull { tag ->
            open_tag_field(tag.encrypted_name, tag.name_nonce, keys)?.trim().equals(name.trim(), ignoreCase = true)
        }?.tag_token
    }

    suspend fun choose(name: String): account_label {
        val existing = try {
            find_by_name(tags_api.list_tags(include_counts = false).tags, name)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
        return account_label(existing ?: new_token(), is_defined = existing != null)
    }

    suspend fun define(tag_token: String, name: String) {
        val identity_key = session_keys.get_identity_key()
            ?: throw ExternalAccountLabelException("no identity key")
        val (encrypted_name, name_nonce) = seal_tag_field(name.trim(), identity_key)
        val (encrypted_color, color_nonce) = seal_tag_field(account_label_color, identity_key)
        val (encrypted_icon, icon_nonce) = seal_tag_field(account_label_icon, identity_key)
        val created = tags_api.create_tag(
            CreateTagRequest(
                tag_token = normalized_tag_token(tag_token),
                encrypted_name = encrypted_name,
                name_nonce = name_nonce,
                encrypted_color = encrypted_color,
                color_nonce = color_nonce,
                encrypted_icon = encrypted_icon,
                icon_nonce = icon_nonce,
            ),
        )
        if (!created.success) throw ExternalAccountLabelException("label was not created")
    }

    suspend fun current_token(account_token: String): String? =
        api.list_sources().sources
            .firstOrNull { it.account_token == account_token }
            ?.tag_token
            ?.takeIf { it.isNotBlank() }

    suspend fun accounts_without_label(accounts: List<ExternalAccount>): Set<String> {
        val linked = api.list_sources().sources
            .filter { it.account_token != null }
            .associate { it.account_token to it.tag_token?.takeIf { token -> token.isNotBlank() } }
        val defined = tags_api.list_tags(include_counts = false).tags.map { it.tag_token }.toSet()
        return accounts.map { it.account_token }
            .filter { token -> token in linked && linked[token]?.let(::normalized_tag_token) !in defined }
            .toSet()
    }

    suspend fun ensure(account: ExternalAccount, name: String) {
        val tags = tags_api.list_tags(include_counts = false).tags
        val current = current_token(account.account_token)
        if (current != null && tags.any { it.tag_token == normalized_tag_token(current) }) return
        val existing = find_by_name(tags, name)
        val target = existing ?: current ?: new_token()
        if (target != current) assign(account, target)
        if (existing == null) define(target, name)
    }

    private suspend fun assign(account: ExternalAccount, tag_token: String) {
        api.update_account(
            UpdateAccountRequest(
                account_token = account.account_token,
                encrypted_account_data = account.encrypted_account_data,
                account_data_nonce = account.account_data_nonce,
                integrity_hash = account.integrity_hash,
                is_enabled = account.is_enabled,
                tag_token = tag_token,
            ),
        )
    }
}

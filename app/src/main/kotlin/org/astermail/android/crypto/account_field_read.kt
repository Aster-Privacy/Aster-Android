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

import org.astermail.android.storage.SessionKeyStore

internal enum class AccountField(val kind: String, val field: String) {
    LOCAL_PART("alias", "local_part"),
    DISPLAY_NAME("alias", "display_name"),
    DATA("contact", "data"),
}

internal class AccountFieldRead(private val store: SessionKeyStore, private val id: String) {
    private val epoch = store.account_session_epoch()
    private val owner = store.get_user_id()

    fun current(): Boolean = owner == store.get_user_id() && epoch == store.account_session_epoch()

    fun open(field: AccountField, key: ByteArray, nonce: ByteArray, data: ByteArray): ByteArray {
        check(current())
        val opened = if (framed(data)) {
            open_stored(key, nonce, data)
        } else {
            try {
                AesGcm.decrypt(key, nonce, data)
            } catch (error: javax.crypto.BadPaddingException) {
                if (!valid_id(owner) || !valid_id(id) || StorageWriteKey.is_public_mail_kek(key)) throw error
                val aad = FieldFormat.aad(field.kind, field.field, "$owner/$id")
                AesGcm.decrypt(key, nonce, data, aad)
            }
        }
        if (!current()) {
            opened.fill(0)
            error("Account changed")
        }
        return opened
    }

    companion object {
        private val prefix = "ASTERR02".toByteArray()
        private val resealed = "aster-resealed-field-v2:ASTERR02".toByteArray()

        fun framed(data: ByteArray): Boolean =
            data.size >= prefix.size && prefix.indices.all { data[it] == prefix[it] }

        fun open_stored(key: ByteArray, nonce: ByteArray, data: ByteArray): ByteArray {
            if (!framed(data)) return AesGcm.decrypt(key, nonce, data)
            require(data.size >= prefix.size + 16)
            require(!StorageWriteKey.is_public_mail_kek(key))
            return AesGcm.decrypt(key, nonce, data.copyOfRange(prefix.size, data.size), resealed)
        }

        private fun valid_id(value: String?): Boolean =
            !value.isNullOrBlank() && '/' !in value && '|' !in value
    }
}

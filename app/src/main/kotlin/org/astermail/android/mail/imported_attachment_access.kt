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

package org.astermail.android.mail

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.util.Base64
import javax.inject.Inject
import org.astermail.android.api.mail.AttachmentMetaItem

enum class ImportedRowKey { CARRIED, MISSING, UNKNOWN }

interface ImportedAttachmentAccess {
    fun opens_row(row: AttachmentMetaItem): Boolean
    suspend fun message_key(row: AttachmentMetaItem, refresh_keys: Boolean = false): ImportedRowKey
}

object NoImportedAttachmentAccess : ImportedAttachmentAccess {
    override fun opens_row(row: AttachmentMetaItem): Boolean = false
    override suspend fun message_key(row: AttachmentMetaItem, refresh_keys: Boolean): ImportedRowKey =
        ImportedRowKey.MISSING
}

fun is_plain_imported_row(row: AttachmentMetaItem): Boolean {
    val nonce = runCatching { Base64.getDecoder().decode(row.meta_nonce.orEmpty().trim()) }.getOrNull() ?: return false
    return MailRepository.is_placeholder_meta_nonce(nonce) &&
        MailRepository.read_imported_attachment_meta(row.encrypted_meta) != null
}

class RepositoryImportedAttachmentAccess @Inject constructor(
    private val mail_repository: dagger.Lazy<MailRepository>,
) : ImportedAttachmentAccess {
    override fun opens_row(row: AttachmentMetaItem): Boolean = mail_repository.get().opens_imported_row(row)

    override suspend fun message_key(row: AttachmentMetaItem, refresh_keys: Boolean): ImportedRowKey =
        mail_repository.get().imported_row_message_key(row, refresh_keys)
}

@Module
@InstallIn(SingletonComponent::class)
abstract class ImportedAttachmentAccessModule {

    @Binds
    abstract fun bind_imported_attachment_access(
        access: RepositoryImportedAttachmentAccess,
    ): ImportedAttachmentAccess
}

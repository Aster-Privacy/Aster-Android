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

package org.astermail.android.folders

import kotlinx.coroutines.CancellationException
import org.astermail.android.api.labels.LabelsApi
import org.astermail.android.api.mail.MailItem

class folder_list_unavailable_exception(cause: Throwable? = null) : Exception(cause)

suspend fun refresh_folder_locks(labels_api: LabelsApi) {
    val response = try {
        labels_api.list_labels(include_counts = false, folder_type = null)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        throw folder_list_unavailable_exception(failure)
    }
    if (response.has_more) throw folder_list_unavailable_exception()
    folder_lock_store.set_folders(response.labels)
}

fun is_mail_item_in_folders(item: MailItem, tokens: Set<String>): Boolean =
    tokens.isNotEmpty() && raw_item_folder_tokens(item).any { it in tokens }

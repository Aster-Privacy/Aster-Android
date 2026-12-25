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

package org.astermail.android.subscriptions

import java.util.concurrent.ConcurrentHashMap
import org.astermail.android.storage.subscriptions.UnsubscribeInfoDao
import org.astermail.android.storage.subscriptions.UnsubscribeInfoEntity

internal class memory_unsubscribe_info_dao : UnsubscribeInfoDao {
    private val rows = ConcurrentHashMap<Pair<String, String>, UnsubscribeInfoEntity>()
    var after_write: () -> Unit = {}

    fun all(): List<UnsubscribeInfoEntity> = rows.values.toList()

    fun seed(account_id: String) {
        rows[account_id to "token"] = UnsubscribeInfoEntity(account_id, "token", "{}")
    }

    override suspend fun upsert_all(rows: List<UnsubscribeInfoEntity>) {
        rows.forEach { this.rows[it.account_id to it.sender_token] = it }
        after_write()
    }

    override suspend fun get_for_account(account_id: String): List<UnsubscribeInfoEntity> =
        rows.values.filter { it.account_id == account_id }

    override suspend fun get(account_id: String, sender_token: String): UnsubscribeInfoEntity? =
        rows[account_id to sender_token]

    override suspend fun clear_for_account(account_id: String) {
        rows.keys.removeAll { it.first == account_id }
    }

    override suspend fun clear_all() {
        rows.clear()
    }
}

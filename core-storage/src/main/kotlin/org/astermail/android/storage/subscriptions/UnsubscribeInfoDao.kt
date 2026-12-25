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

package org.astermail.android.storage.subscriptions

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface UnsubscribeInfoDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert_all(rows: List<UnsubscribeInfoEntity>)

    @Query("SELECT * FROM unsubscribe_info_cache WHERE account_id = :account_id")
    suspend fun get_for_account(account_id: String): List<UnsubscribeInfoEntity>

    @Query("SELECT * FROM unsubscribe_info_cache WHERE account_id = :account_id AND sender_token = :sender_token")
    suspend fun get(account_id: String, sender_token: String): UnsubscribeInfoEntity?

    @Query("DELETE FROM unsubscribe_info_cache WHERE account_id = :account_id")
    suspend fun clear_for_account(account_id: String)

    @Query("DELETE FROM unsubscribe_info_cache")
    suspend fun clear_all()
}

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

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.json.Json
import org.astermail.android.api.network.low_network_state
import org.astermail.android.api.preferences.UserPreferences
import org.astermail.android.security.LockdownStore
import org.astermail.android.storage.AccountStore
import org.astermail.android.storage.PreferencesCacheStore
import org.astermail.android.storage.SessionKeyStore

@Singleton
class SenderLookupSettings @Inject constructor(
    @ApplicationContext private val context: Context,
    private val session_key_store: SessionKeyStore,
    private val account_store: AccountStore,
    private val preferences_cache: PreferencesCacheStore,
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun lookups_allowed(): Boolean? {
        if (LockdownStore.is_enabled(context) || low_network_state.active()) return false
        return pictures_shown()
    }

    private fun pictures_shown(): Boolean? = runCatching {
        val account_key = session_key_store.get_user_id()?.takeIf { it.isNotBlank() }
            ?: account_store.get_current_id()?.takeIf { it.isNotBlank() }
        preferences_cache.read(account_key)
            ?.let { json.decodeFromString(UserPreferences.serializer(), it).show_profile_pictures }
    }.getOrNull()
}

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

package org.astermail.android.di

import android.content.Context
import dagger.Lazy
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.astermail.android.api.family.FamilyApi
import org.astermail.android.auth.same_account
import org.astermail.android.auth.session_token_owner
import org.astermail.android.family.FamilyAnswersController
import org.astermail.android.family.FamilyInvitesController
import org.astermail.android.family.family_stored_dismissals
import org.astermail.android.storage.AccountStore
import org.astermail.android.storage.FamilyInviteStore
import org.astermail.android.storage.TokenStore

@Module
@InstallIn(SingletonComponent::class)
object FamilyInviteModule {

    @Provides
    @Singleton
    fun provide_family_invites_controller(
        api: Lazy<FamilyApi>,
        store: FamilyInviteStore,
        accounts: Lazy<AccountStore>,
        tokens: Lazy<TokenStore>,
    ): FamilyInvitesController = FamilyInvitesController(
        api = { api.get() },
        store = store,
        current_account = { current_account_id(accounts, tokens) },
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    )

    @Provides
    @Singleton
    fun provide_family_answers_controller(
        api: Lazy<FamilyApi>,
        accounts: Lazy<AccountStore>,
        tokens: Lazy<TokenStore>,
        @ApplicationContext context: Context,
    ): FamilyAnswersController = FamilyAnswersController(
        dismissals = family_stored_dismissals(context),
        api = { api.get() },
        current_account = { current_account_id(accounts, tokens) },
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    )

    private fun current_account_id(accounts: Lazy<AccountStore>, tokens: Lazy<TokenStore>): String? {
        val stored = tokens.get()
        return signed_in_account(
            current_id = accounts.get().get_current_id(),
            session_owner = session_token_owner(stored.refresh_token, stored.access_token),
        )
    }

    fun signed_in_account(current_id: String?, session_owner: String?): String? =
        current_id?.takeIf { session_owner == null || same_account(session_owner, it) }
}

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
package org.astermail.android.accountlink

import javax.inject.Inject
import org.astermail.android.api.auth.AuthApiImpl
import org.astermail.android.api.auth.WebAuthnAssertionOptions
import org.astermail.android.api.security.SecurityApi
import org.astermail.android.api.security.SecurityApiImpl
import org.astermail.android.auth.AuthRepository

class AccountLinkReauth @Inject constructor(
    private val linker: AccountLinker,
    private val auth_repository: AuthRepository,
    private val security_api: SecurityApi,
) {
    suspend fun password_hash(account_id: String, password: String): String? {
        if (linker.is_current(account_id)) return auth_repository.derive_password_hash_b64(password)
        return linker.with_account_client(account_id) { snapshot, client ->
            snapshot.passphrase?.fill(0)
            auth_repository.derive_account_password_hash_b64(
                password,
                snapshot.copy(user_email = snapshot.user_email ?: linker.email_of(account_id)),
                AuthApiImpl(client),
            )
        }
    }

    suspend fun key_options(account_id: String): WebAuthnAssertionOptions {
        if (linker.is_current(account_id)) return security_api.step_up_assertion_options()
        return linker.with_account_client(account_id) { snapshot, client ->
            snapshot.passphrase?.fill(0)
            SecurityApiImpl(client).step_up_assertion_options()
        }
    }
}

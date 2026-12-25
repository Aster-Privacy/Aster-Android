//
// Aster Communications Inc.
//
// Copyright (c) 2026 Aster Communications Inc.
//
// This file is part of this project.
//
// This program is free software: you can redistribute it and/or modify
// it under the terms of the AGPLv3 as published by
// the Free Software Foundation, either version 3 of the License, or
// (at your option) any later version.
//
// This program is distributed in the hope that it will be useful,
// but WITHOUT ANY WARRANTY; without even the implied warranty of
// MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
// AGPLv3 for more details.
//
// You should have received a copy of the AGPLv3
// along with this program. If not, see <https://www.gnu.org/licenses/>.
//
package org.astermail.android.accountlink

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.runBlocking
import org.astermail.android.api.ApiClient
import org.astermail.android.auth.AuthRepository
import org.astermail.android.storage.SessionSnapshot
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class AccountLinkReauthTest {
    private val linker = mockk<AccountLinker>()
    private val auth_repository = mockk<AuthRepository>()
    private val reauth = AccountLinkReauth(linker, auth_repository, mockk(relaxed = true))

    @Test
    fun the_open_account_uses_the_session() = runBlocking {
        every { linker.is_current("acct-1") } returns true
        coEvery { auth_repository.derive_password_hash_b64("secret") } returns "session-hash"
        assertEquals("session-hash", reauth.password_hash("acct-1", "secret"))
    }

    @Test
    fun another_account_uses_its_own_snapshot() = runBlocking {
        val snapshot = SessionSnapshot(
            token_access = "access",
            token_refresh = "refresh",
            csrf_token = null,
            session_key = null,
            passphrase = ByteArray(4) { 7 },
            identity_key = null,
            encrypted_vault = null,
            vault_nonce = null,
            password_salt = ByteArray(32) { 5 },
            user_id = "acct-2",
            user_email = null,
            recovery_codes = null,
            previous_keys = null,
            legacy_keks = null,
        )
        every { linker.is_current("acct-2") } returns false
        every { linker.email_of("acct-2") } returns "kim@example.org"
        coEvery { linker.with_account_client<String?>("acct-2", any()) } coAnswers {
            secondArg<suspend (SessionSnapshot, ApiClient) -> String?>().invoke(snapshot, mockk(relaxed = true))
        }
        val used = slot<SessionSnapshot>()
        coEvery { auth_repository.derive_account_password_hash_b64("secret", capture(used), any()) } returns "own-hash"

        assertEquals("own-hash", reauth.password_hash("acct-2", "secret"))

        assertEquals("kim@example.org", used.captured.user_email)
        assertArrayEquals(ByteArray(32) { 5 }, used.captured.password_salt)
        assertArrayEquals(ByteArray(4), snapshot.passphrase)
        coVerify(exactly = 0) { auth_repository.derive_password_hash_b64(any()) }
    }
}

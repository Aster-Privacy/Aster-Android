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

package org.astermail.android.mail.ratchet

import io.mockk.every
import io.mockk.mockk
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.astermail.android.storage.SessionKeyStore
import org.astermail.android.storage.TokenStore
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SavedCopyOwnerTest {

    private var vault_user: String? = "user-a"
    private var token_user: String? = "user-a"

    private fun jwt(subject: String): String {
        val payload = java.util.Base64.getUrlEncoder().withoutPadding()
            .encodeToString("{\"sub\":\"$subject\"}".toByteArray(Charsets.UTF_8))
        return "header.$payload.signature"
    }

    private fun source(): PublishOwnerSource {
        val session_key_store = mockk<SessionKeyStore>()
        val token_store = mockk<TokenStore>()
        every { session_key_store.get_user_id() } answers { vault_user }
        every { token_store.refresh_token } answers { token_user?.let { jwt(it) } }
        every { token_store.access_token } answers { token_user?.let { jwt(it) } }
        return PublishOwnerSource(session_key_store, token_store)
    }

    @Test
    fun `the owner stops holding at every step of an account switch`() = runTest {
        withContext(capture_saved_copy_owner(source())) {
            assertTrue(saved_copy_owner_holds())
            token_user = "user-b"
            assertFalse(saved_copy_owner_holds())
            vault_user = null
            assertFalse(saved_copy_owner_holds())
            vault_user = "user-b"
            assertFalse(saved_copy_owner_holds())
        }
    }

    @Test
    fun `an owner captured while the session token has already moved does not hold`() = runTest {
        token_user = "user-b"
        withContext(capture_saved_copy_owner(source())) {
            assertFalse(saved_copy_owner_holds())
            vault_user = "user-b"
            assertFalse(saved_copy_owner_holds())
        }
    }

    @Test
    fun `a missing vault id falls back to the session token owner`() = runTest {
        vault_user = null
        withContext(capture_saved_copy_owner(source())) {
            assertTrue(saved_copy_owner_holds())
            vault_user = "user-a"
            assertTrue(saved_copy_owner_holds())
            vault_user = null
            token_user = "user-b"
            assertFalse(saved_copy_owner_holds())
        }
    }

    @Test
    fun `an unknown owner keeps saving copies`() = runTest {
        vault_user = null
        token_user = null
        val captured = capture_saved_copy_owner(source())

        assertSame(EmptyCoroutineContext, captured)
        withContext(captured) { assertTrue(saved_copy_owner_holds()) }
    }

    @Test
    fun `locking and unlocking the same account keeps the owner`() = runTest {
        val session_key_store = SessionKeyStore(null)
        session_key_store.put_user_id("user-a")
        withContext(capture_saved_copy_owner(PublishOwnerSource(session_key_store, null))) {
            session_key_store.clear_locked_keys()
            assertTrue(saved_copy_owner_holds())
        }
    }
}

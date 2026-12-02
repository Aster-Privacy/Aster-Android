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

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.astermail.android.api.ratchet.OwnRatchetIdentityLookup
import org.astermail.android.api.ratchet.RatchetApi
import org.astermail.android.api.ratchet.RatchetIdentityResponse
import org.astermail.android.storage.SessionKeyStore
import org.junit.Assert.assertEquals
import org.junit.Test

class RatchetBootstrapOwnBundleTest {

    private val session_key_store = mockk<SessionKeyStore>(relaxed = true)
    private val ratchet_api = mockk<RatchetApi>(relaxed = true).also { api ->
        coEvery { api.fetch_own_ratchet_identity(any(), any()) } returns
            OwnRatchetIdentityLookup.Found(RatchetIdentityResponse(kem_identity_key = "ik", signed_prekey = "spk"))
    }

    private fun service(): RatchetBootstrapService = RatchetBootstrapService(
        session_key_store,
        ratchet_api,
        mockk(relaxed = true),
        mockk(relaxed = true),
        mockk(relaxed = true),
        mockk(relaxed = true),
        mockk(relaxed = true),
        mockk(relaxed = true),
    )

    private suspend fun own_bundle_read(email: String): String {
        every { session_key_store.get_user_email() } returns email
        val read = call_private_suspend(service(), "lookup_own_published_bundle")
        return checkNotNull(read).javaClass.simpleName
    }

    @Test
    fun `an own address with no lookup username reads as unavailable without a request`() = runTest {
        assertEquals("Unavailable", own_bundle_read("+tag@astermail.org"))
        coVerify(exactly = 0) { ratchet_api.fetch_own_ratchet_identity(any(), any()) }

        assertEquals("Found", own_bundle_read("hello+tag@astermail.org"))
        coVerify(exactly = 1) { ratchet_api.fetch_own_ratchet_identity("hello", "hello+tag@astermail.org") }
    }
}

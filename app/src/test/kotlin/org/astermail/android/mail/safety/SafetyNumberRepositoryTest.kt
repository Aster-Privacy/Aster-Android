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

package org.astermail.android.mail.safety

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.astermail.android.api.keys.KeysApi
import org.astermail.android.api.keys.PublicKeyResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SafetyNumberRepositoryTest {

    private fun repository(keys_api: KeysApi) =
        SafetyNumberRepository(
            mockk(relaxed = true),
            keys_api,
            mockk(relaxed = true),
            mockk(relaxed = true),
            mockk(relaxed = true),
        )

    @Test
    fun `a tagged contact reads the primary address key`() = runTest {
        val keys_api = mockk<KeysApi>()
        coEvery { keys_api.get_recipient_public_key(any(), any()) } returns
            PublicKeyResponse(username = "amy", public_key = "amy_key", internal = true)

        val published = repository(keys_api).published_key("Amy+News@astermail.org")

        assertEquals(SafetyNumberPublishedKey("amy_key", true), published)
        coVerify(exactly = 1) { keys_api.get_recipient_public_key("amy", "amy@astermail.org") }
    }

    @Test
    fun `an untagged contact is looked up by its canonical address`() = runTest {
        val keys_api = mockk<KeysApi>()
        coEvery { keys_api.get_recipient_public_key(any(), any()) } returns
            PublicKeyResponse(username = "amy", public_key = "amy_key")

        repository(keys_api).published_key("Amy@astermail.org")

        coVerify(exactly = 1) { keys_api.get_recipient_public_key("amy", "amy@astermail.org") }
    }

    @Test
    fun `a contact without a local part is never looked up`() = runTest {
        val keys_api = mockk<KeysApi>()

        assertNull(repository(keys_api).published_key("+news@astermail.org"))
        coVerify(exactly = 0) { keys_api.get_recipient_public_key(any(), any()) }
    }
}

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

import io.mockk.every
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.astermail.android.api.mail.MailItem
import org.astermail.android.storage.SessionKeyStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class BatchDecryptKeyLookupTest {

    private lateinit var session_key_store: SessionKeyStore
    private lateinit var repo: MailRepository

    @Before
    fun setup() {
        session_key_store = pending_test_key_store()
        every { session_key_store.keys_settled() } returns true
        repo = build_repository(session_key_store)
    }

    @After
    fun teardown() {
        unmockkAll()
    }

    private fun sealed_page(count: Int): List<MailItem> = (0 until count).map { index ->
        val envelope = ByteArray(96).also { java.security.SecureRandom().nextBytes(it) }
        envelope[0] = 0
        MailItem(
            id = "m$index",
            item_type = "received",
            encrypted_envelope = java.util.Base64.getEncoder().encodeToString(envelope),
            envelope_nonce = random_b64(12),
        )
    }

    @Test
    fun a_page_reads_the_retirement_pin_once_instead_of_once_per_message() = runTest {
        val page = sealed_page(60)

        val decrypted = repo.decrypt_items_for_cache(page)

        assertEquals(page.size, decrypted.size)
        verify(exactly = 1) { session_key_store.mail_legacy_retired() }
    }

    @Test
    fun a_retired_account_stays_retired_for_the_whole_page() = runTest {
        every { session_key_store.mail_legacy_retired() } returns true

        repo.decrypt_items_for_cache(sealed_page(20))

        verify(exactly = 1) { session_key_store.mail_legacy_retired() }
    }
}

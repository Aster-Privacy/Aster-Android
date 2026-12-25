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

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.astermail.android.api.labels.LabelItem
import org.astermail.android.api.labels.LabelsApi
import org.astermail.android.api.labels.LabelsListResponse
import org.astermail.android.api.mail.MailApi
import org.astermail.android.api.mail.MailItem
import org.astermail.android.api.mail.MailItemsListResponse
import org.astermail.android.folders.folder_list_unavailable_exception
import org.astermail.android.folders.folder_lock_store
import org.astermail.android.mail.DecryptedEnvelope
import org.astermail.android.mail.MailRepository
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class SubscriptionScannerFoldersTest {
    private val mail_api = mockk<MailApi>()
    private val labels_api = mockk<LabelsApi>()
    private val repository = mockk<MailRepository>()
    private val scanner = SubscriptionScanner(
        mail_api,
        labels_api,
        repository,
        ApplicationProvider.getApplicationContext(),
    )

    private val inbox_item = MailItem(
        id = "scan-1",
        encrypted_envelope = "inbox",
        envelope_nonce = "nonce",
        created_at = "2026-12-21T10:00:00Z",
    )
    private val folder_item = MailItem(
        id = "scan-2",
        encrypted_envelope = "folder",
        envelope_nonce = "nonce",
        created_at = "2026-12-20T10:00:00Z",
        folder_token = "scan-token",
    )

    private fun folder(protected: Boolean) = LabelItem(
        id = "scan-folder",
        label_token = "scan-token",
        is_password_protected = protected,
        password_set = protected,
    )

    private fun newsletter(address: String) = MailRepository.HealingEnvelopeResult(
        envelope = DecryptedEnvelope(
            subject = "Weekly",
            body_text = "Body",
            body_html = null,
            from_name = "Weekly digest",
            from_email = address,
            to = emptyList(),
            cc = emptyList(),
            sent_at = null,
            list_unsubscribe = "<https://list.example/leave>",
        ),
        heal_pending = false,
    )

    private fun answer_folders(protected: Boolean) {
        coEvery { labels_api.list_labels(any(), any()) } returns
            LabelsListResponse(labels = listOf(folder(protected)), total = 1)
    }

    @Before
    fun set_up() {
        clear_folders()
        val response = mockk<MailItemsListResponse>(relaxed = true)
        every { response.items } returns listOf(inbox_item, folder_item)
        every { response.has_more } returns false
        every { response.next_cursor } returns null
        coEvery { mail_api.list_messages(limit = any(), cursor = any(), item_type = "received") } returns response
        coEvery {
            repository.decrypt_envelope_with_heal("inbox", any(), any(), any(), any())
        } returns newsletter("inbox@list.example")
        coEvery {
            repository.decrypt_envelope_with_heal("folder", any(), any(), any(), any())
        } returns newsletter("folder@list.example")
    }

    @After
    fun tear_down() = clear_folders()

    private fun clear_folders() {
        folder_lock_store.set_folders(listOf(folder(protected = false)))
        folder_lock_store.reset()
    }

    @Test
    fun messages_in_a_protected_folder_are_not_scanned() = runBlocking {
        answer_folders(protected = true)

        val result = scanner.scan(force_full = true)

        assertEquals(listOf("inbox@list.example"), result.senders.map { it.sender_email })
        assertTrue(result.left_out_protected)
        coVerify(exactly = 0) { repository.decrypt_envelope_with_heal("folder", any(), any(), any(), any()) }
    }

    @Test
    fun messages_in_an_open_folder_are_scanned() = runBlocking {
        answer_folders(protected = false)

        val result = scanner.scan(force_full = true)

        assertEquals(
            listOf("inbox@list.example", "folder@list.example"),
            result.senders.map { it.sender_email },
        )
        assertFalse(result.left_out_protected)
    }

    @Test
    fun the_scan_waits_for_the_folder_list() = runBlocking {
        coEvery { labels_api.list_labels(any(), any()) } throws IOException("offline")

        val failure = runCatching { scanner.scan(force_full = true) }.exceptionOrNull()

        assertTrue(failure is folder_list_unavailable_exception)
        coVerify(exactly = 0) { mail_api.list_messages(limit = any(), cursor = any(), item_type = any()) }
    }
}

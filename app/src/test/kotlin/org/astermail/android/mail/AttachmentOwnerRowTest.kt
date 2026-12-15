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

import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import kotlinx.coroutines.runBlocking
import org.astermail.android.api.mail.AttachmentListResponse
import org.astermail.android.api.mail.AttachmentMetaItem
import org.astermail.android.api.mail.AttachmentResponse
import org.astermail.android.api.mail.MailApi
import org.astermail.android.auth.AuthRepository
import org.astermail.android.storage.SessionKeyStore
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AttachmentOwnerRowTest {

    private lateinit var mail_api: MailApi
    private lateinit var repo: MailRepository
    private val shown_id = "11111111-2222-3333-4444-555555555555"
    private val other_id = "99999999-8888-7777-6666-555555555555"

    private fun b64(bytes: ByteArray) = java.util.Base64.getEncoder().encodeToString(bytes)

    private val plain_meta = b64(
        JSONObject().put("filename", "report.pdf").put("content_type", "application/pdf")
            .put("session_key", "").toString().toByteArray(),
    )

    @Before
    fun setup() {
        mockkStatic(android.util.Base64::class)
        every { android.util.Base64.decode(any<String>(), any()) } answers {
            java.util.Base64.getMimeDecoder().decode(firstArg<String>())
        }
        every { android.util.Base64.encodeToString(any(), any()) } answers {
            java.util.Base64.getEncoder().encodeToString(firstArg<ByteArray>())
        }
        InboundAttachmentKeyStore.clear()
        val keys = mockk<SessionKeyStore>(relaxed = true)
        every { keys.get_data_kek() } returns null
        every { keys.get_decrypt_keks() } returns emptyList()
        every { keys.get_passphrase() } returns null
        mail_api = mockk(relaxed = true)
        repo = MailRepository(
            mail_api = mail_api,
            send_api = mockk(relaxed = true),
            snooze_api = mockk(relaxed = true),
            labels_api = mockk(relaxed = true),
            keys_api = mockk(relaxed = true),
            session_key_store = keys,
            scheduled_api = mockk(relaxed = true),
            ratchet_decryptor = mockk(relaxed = true),
            ratchet_encryptor = mockk(relaxed = true),
            ratchet_plaintext_cache = mockk(relaxed = true),
            system_folder_bootstrap = mockk(relaxed = true),
            pending_send_dao_provider = dagger.Lazy { mockk(relaxed = true) },
            message_body_dao_provider = dagger.Lazy { mockk(relaxed = true) },
            thread_snapshot_dao_provider = dagger.Lazy { mockk(relaxed = true) },
            context = mockk(relaxed = true),
            auth_repository = dagger.Lazy { mockk<AuthRepository>(relaxed = true) },
        )
    }

    @After
    fun teardown() {
        InboundAttachmentKeyStore.attach_seal_marks(null, null)
        InboundAttachmentKeyStore.clear()
        unmockkAll()
    }

    private fun row(owner: String, seq: Int, id: String = "att-$owner-$seq") = AttachmentResponse(
        id = id,
        mail_item_id = owner,
        encrypted_data = b64("payload".toByteArray()),
        data_nonce = b64(ByteArray(12)),
        encrypted_meta = plain_meta,
        meta_nonce = null,
        size_bytes = 7,
        seq_num = seq,
    )

    private fun meta_row(owner: String, seq: Int) = AttachmentMetaItem(
        id = "att-$owner-$seq",
        mail_item_id = owner,
        encrypted_meta = plain_meta,
        meta_nonce = null,
        size_bytes = 7,
        seq_num = seq,
    )

    @Test
    fun a_sealed_message_drops_a_row_that_names_another_message() = runBlocking {
        assertTrue(InboundAttachmentKeyStore.register_sealed_manifest(shown_id, JSONArray()))
        coEvery { mail_api.list_attachments(shown_id) } returns AttachmentListResponse(
            attachments = listOf(row(shown_id, 0), row(other_id, 0)),
        )

        val shown = repo.fetch_attachments_for_message(shown_id).getOrThrow()

        assertEquals(emptyList<String>(), shown.map { it.id })
    }

    @Test
    fun a_message_without_a_list_keeps_its_own_files_and_drops_others() = runBlocking {
        coEvery { mail_api.list_attachments(shown_id) } returns AttachmentListResponse(
            attachments = listOf(row(shown_id, 0), row(other_id, 0)),
        )

        val shown = repo.fetch_attachments_for_message(shown_id).getOrThrow()

        assertEquals(listOf(shown_id), shown.map { it.mail_item_id })
    }

    @Test
    fun the_batch_path_keeps_only_rows_of_the_requested_message() = runBlocking {
        val shown = repo.decrypt_attachment_metas(
            mapOf(shown_id to listOf(meta_row(shown_id, 0), meta_row(other_id, 1))),
            listOf(shown_id),
        )

        assertEquals(listOf(shown_id), shown[shown_id].orEmpty().map { it.mail_item_id })
    }

    @Test
    fun the_batch_path_drops_another_message_under_a_sealed_message() = runBlocking {
        assertTrue(InboundAttachmentKeyStore.register_sealed_manifest(shown_id, JSONArray()))

        val shown = repo.decrypt_attachment_metas(
            mapOf(shown_id to listOf(meta_row(other_id, 0))),
            listOf(shown_id),
        )

        assertTrue(shown[shown_id].isNullOrEmpty())
    }

    @Test
    fun a_single_attachment_for_another_message_is_refused() = runBlocking {
        coEvery { mail_api.get_attachment("att-x") } returns row(other_id, 0, id = "att-x")

        assertTrue(repo.fetch_attachment("att-x", shown_id).isFailure)
        assertTrue(repo.download_attachment("att-x", shown_id).isFailure)
    }

    @Test
    fun a_single_attachment_missing_from_the_sealed_list_is_refused() = runBlocking {
        assertTrue(InboundAttachmentKeyStore.register_sealed_manifest(shown_id, JSONArray()))
        coEvery { mail_api.get_attachment("att-y") } returns row(shown_id, 1, id = "att-y")

        assertTrue(repo.fetch_attachment("att-y", shown_id).isFailure)
        assertTrue(repo.download_attachment("att-y", shown_id).isFailure)
    }

    @Test
    fun a_single_attachment_of_old_mail_still_opens() = runBlocking {
        coEvery { mail_api.get_attachment("att-z") } returns row(shown_id, 0, id = "att-z")

        val fetched = repo.fetch_attachment("att-z", shown_id).getOrThrow()

        assertEquals(shown_id, fetched.mail_item_id)
    }

    @Test
    fun a_single_attachment_answered_with_another_part_id_is_refused() = runBlocking {
        coEvery { mail_api.get_attachment("att-a") } returns row(shown_id, 1, id = "att-b")

        assertTrue(repo.fetch_attachment("att-a", shown_id, 0).isFailure)
        assertTrue(repo.download_attachment("att-a", shown_id, 0).isFailure)
    }

    @Test
    fun a_single_attachment_answered_with_another_part_under_the_same_id_is_refused() = runBlocking {
        coEvery { mail_api.get_attachment("att-a") } returns row(shown_id, 1, id = "att-a")

        assertTrue(repo.fetch_attachment("att-a", shown_id, 0).isFailure)
        assertTrue(repo.download_attachment("att-a", shown_id, 0).isFailure)
    }

    @Test
    fun a_single_attachment_that_matches_the_tapped_part_opens() = runBlocking {
        coEvery { mail_api.get_attachment("att-a") } returns row(shown_id, 1, id = "att-a")

        val fetched = repo.fetch_attachment("att-a", shown_id, 1).getOrThrow()

        assertEquals("att-a", fetched.id)
        assertEquals(1, fetched.seq_num)
    }
}


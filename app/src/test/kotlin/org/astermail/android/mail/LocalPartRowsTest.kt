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
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import kotlinx.coroutines.runBlocking
import org.astermail.android.auth.AuthRepository
import org.astermail.android.storage.SessionKeyStore
import org.astermail.android.ui.mail.MessageAttachment
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class LocalPartRowsTest {

    private val shown_id = "shown-message"
    private val other_id = "other-message"
    private val other_bytes = "other file".toByteArray()
    private lateinit var repo: MailRepository

    private fun part(name: String, data: ByteArray) = MimeAttachmentPart(
        filename = name,
        content_type = "application/pdf",
        content_id = null,
        is_inline = false,
        data = data,
    )

    private fun forged_row(owner: String? = shown_id, seq: Int? = 0) = MessageAttachment(
        id = DecryptedMimeAttachments.ID_PREFIX + "$other_id:0",
        filename = "contract.pdf",
        content_type = "application/pdf",
        size_bytes = other_bytes.size.toLong(),
        mail_item_id = owner,
        seq_num = seq,
    )

    private fun server_row(id: String) = MessageAttachment(
        id = id,
        filename = "$id.pdf",
        content_type = "application/pdf",
        size_bytes = 4,
        mail_item_id = shown_id,
        seq_num = 0,
    )

    @Before
    fun setup() {
        mockkStatic(android.util.Base64::class)
        every { android.util.Base64.decode(any<String>(), any()) } answers {
            java.util.Base64.getMimeDecoder().decode(firstArg<String>())
        }
        InboundAttachmentKeyStore.attach_seal_marks(null, null)
        InboundAttachmentKeyStore.clear()
        DecryptedMimeAttachments.clear()
        DecryptedMimeAttachments.put(other_id, listOf(part("other.pdf", other_bytes)))
        val keys = mockk<SessionKeyStore>(relaxed = true)
        every { keys.get_data_kek() } returns null
        every { keys.get_decrypt_keks() } returns emptyList()
        every { keys.get_passphrase() } returns null
        repo = MailRepository(
            mail_api = mockk(relaxed = true),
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
        DecryptedMimeAttachments.clear()
        InboundAttachmentKeyStore.attach_seal_marks(null, null)
        InboundAttachmentKeyStore.clear()
        unmockkAll()
    }

    @Test
    fun a_server_row_with_a_local_part_id_is_dropped_when_the_message_has_no_parts() {
        val shown = DecryptedMimeAttachments.merge_into(shown_id, listOf(server_row("srv-1"), forged_row()))

        assertEquals(listOf("srv-1"), shown.map { it.id })
    }

    @Test
    fun a_server_row_with_a_local_part_id_is_dropped_after_a_read_without_files() {
        DecryptedMimeAttachments.keep_from_plaintext(shown_id, "Content-Type: text/plain\r\n\r\nhello")

        val shown = DecryptedMimeAttachments.merge_into(shown_id, listOf(forged_row()))

        assertEquals(emptyList<String>(), shown.map { it.id })
    }

    @Test
    fun a_held_local_part_id_of_another_message_leaves_once_the_list_arrives() {
        InboundAttachmentKeyStore.register_sealed_manifest(
            shown_id,
            JSONArray().put(JSONObject().put("seq", 0).put("key", "a2V5")),
        )

        val shown = drop_unlisted_attachments(mapOf(shown_id to listOf(forged_row())), setOf(shown_id))

        assertEquals(emptyList<String>(), shown[shown_id].orEmpty().map { it.id })
    }

    @Test
    fun a_held_local_part_of_the_message_itself_stays() {
        DecryptedMimeAttachments.put(shown_id, listOf(part("own.pdf", "own".toByteArray())))
        val own = DecryptedMimeAttachments.attachments_for(shown_id)
        InboundAttachmentKeyStore.register_sealed_manifest(shown_id, JSONArray())

        val shown = drop_unlisted_attachments(mapOf(shown_id to own), setOf(shown_id))

        assertEquals(own, shown[shown_id])
    }

    @Test
    fun a_local_part_of_another_message_is_not_opened_under_the_shown_message() = runBlocking {
        val id = forged_row().id

        assertTrue(repo.download_attachment(id, shown_id).isFailure)
        assertTrue(repo.fetch_attachment(id, shown_id).isFailure)
        assertTrue(repo.download_attachment(id, null).isFailure)
    }

    @Test
    fun a_local_part_opens_under_its_own_message() = runBlocking {
        val id = forged_row().id

        assertArrayEquals(other_bytes, repo.download_attachment(id, other_id).getOrThrow().second)
        assertEquals(id, repo.fetch_attachment(id, other_id).getOrThrow().id)
    }
}

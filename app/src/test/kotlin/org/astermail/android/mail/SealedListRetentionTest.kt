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
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkAll
import kotlinx.coroutines.runBlocking
import org.astermail.android.api.mail.AttachmentListResponse
import org.astermail.android.api.mail.AttachmentResponse
import org.astermail.android.api.mail.MailApi
import org.astermail.android.auth.AuthRepository
import org.astermail.android.storage.SessionKeyStore
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class SealedListRetentionTest {

    private lateinit var mail_api: MailApi
    private lateinit var repo: MailRepository
    private val saved = HashMap<String, Any?>()
    private val target = "target-item"
    private val server_bytes = "server chosen payload".toByteArray()

    private fun b64(bytes: ByteArray) = java.util.Base64.getEncoder().encodeToString(bytes)

    private fun fake_prefs(): android.content.SharedPreferences {
        val prefs = mockk<android.content.SharedPreferences>(relaxed = true)
        val editor = mockk<android.content.SharedPreferences.Editor>(relaxed = true)
        every { prefs.contains(any()) } answers { saved.containsKey(firstArg()) }
        every { prefs.all } answers { HashMap(saved) }
        every { prefs.getLong(any(), any()) } answers { (saved[firstArg()] as? Long) ?: secondArg() }
        every { prefs.edit() } returns editor
        every { editor.putLong(any(), any()) } answers {
            saved[firstArg()] = secondArg<Long>()
            editor
        }
        every { editor.remove(any()) } answers {
            saved.remove(firstArg<String>())
            editor
        }
        return prefs
    }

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
        saved.clear()
        val keys = mockk<SessionKeyStore>(relaxed = true)
        every { keys.get_data_kek() } returns null
        every { keys.get_decrypt_keks() } returns emptyList()
        every { keys.get_passphrase() } returns null
        every { keys.get_user_id() } returns "user-a"
        val context = mockk<android.content.Context>(relaxed = true)
        val prefs = fake_prefs()
        every { context.getSharedPreferences(any(), any()) } returns prefs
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
            context = context,
            auth_repository = dagger.Lazy { mockk<AuthRepository>(relaxed = true) },
        )
    }

    @After
    fun teardown() {
        InboundAttachmentKeyStore.attach_seal_marks(null, null)
        InboundAttachmentKeyStore.clear()
        unmockkAll()
    }

    private fun assert_refused(item: String) {
        try {
            MailRepository.decrypt_attachment_bytes(b64(server_bytes), b64(ByteArray(12)), "", item, 0)
            fail("bytes for a sealed message opened without its list")
        } catch (expected: AttachmentKeyUnavailableException) {
        }
    }

    private fun fill_other_lists() {
        for (index in 0 until 1100) {
            InboundAttachmentKeyStore.register_sealed_manifest("filler-$index", JSONArray())
        }
    }

    @Test
    fun the_seal_outlives_many_other_sealed_messages() {
        assertTrue(InboundAttachmentKeyStore.register_sealed_manifest(target, JSONArray()))
        fill_other_lists()

        assertTrue(InboundAttachmentKeyStore.is_sealed(target))
        assertFalse(InboundAttachmentKeyStore.is_row_listed(target, 0))
        assert_refused(target)
    }

    @Test
    fun envelope_keys_stay_ignored_after_the_list_is_dropped() {
        assertTrue(InboundAttachmentKeyStore.register_sealed_manifest(target, JSONArray()))
        fill_other_lists()

        InboundAttachmentKeyStore.register(target, 0, b64(ByteArray(32) { 1 }))

        assertNull(InboundAttachmentKeyStore.key(target, 0))
        assertNull(InboundAttachmentKeyStore.entry(target, 0))
        assertTrue(InboundAttachmentKeyStore.filenames(target).isEmpty())
    }

    @Test
    fun the_seal_survives_a_restart() {
        assertTrue(InboundAttachmentKeyStore.register_sealed_manifest(target, JSONArray()))

        InboundAttachmentKeyStore.clear()

        assertTrue(InboundAttachmentKeyStore.is_sealed(target))
        assertTrue(InboundAttachmentKeyStore.needs_sealed_list(target))
        assertFalse(InboundAttachmentKeyStore.is_row_listed(target, 0))
        assert_refused(target)
    }

    @Test
    fun a_missing_list_is_fetched_again_before_files_are_listed() = runBlocking {
        assertTrue(InboundAttachmentKeyStore.register_sealed_manifest(target, JSONArray()))
        InboundAttachmentKeyStore.clear()
        coEvery { mail_api.list_attachments(target) } returns AttachmentListResponse(
            attachments = listOf(
                AttachmentResponse(
                    id = "att-1",
                    mail_item_id = target,
                    encrypted_data = b64(server_bytes),
                    data_nonce = b64(ByteArray(12)),
                    encrypted_meta = b64(JSONObject().put("filename", "a.txt").toString().toByteArray()),
                    size_bytes = server_bytes.size.toLong(),
                ),
            ),
        )

        val shown = repo.fetch_attachments_for_message(target).getOrThrow()

        coVerify { mail_api.get_message(target) }
        assertTrue(shown.isEmpty())
    }

    @Test
    fun signing_out_forgets_the_saved_seals() {
        assertTrue(InboundAttachmentKeyStore.register_sealed_manifest(target, JSONArray()))
        InboundAttachmentKeyStore.clear()
        repo.forget_seal_marks("user-a")

        assertTrue(saved.keys.none { it.startsWith("user-a:") })
        InboundAttachmentKeyStore.note_body_checked(target)
        assertFalse(InboundAttachmentKeyStore.is_sealed(target))
    }

    @Test
    fun old_mail_without_a_list_opens_only_after_its_message() {
        fill_other_lists()
        assert_refused("legacy-item")
        InboundAttachmentKeyStore.note_body_checked("legacy-item")

        assertFalse(InboundAttachmentKeyStore.is_sealed("legacy-item"))
        assertTrue(InboundAttachmentKeyStore.is_row_listed("legacy-item", 0))
        org.junit.Assert.assertArrayEquals(
            server_bytes,
            MailRepository.decrypt_attachment_bytes(b64(server_bytes), b64(ByteArray(12)), "", "legacy-item", 0),
        )
        org.junit.Assert.assertThrows(AttachmentKeyUnavailableException::class.java) {
            MailRepository.decrypt_attachment_bytes(b64(server_bytes), b64(ByteArray(12) { 3 }), "", "legacy-item", 0)
        }
        assertEquals(0, saved.keys.count { it.endsWith(":legacy-item") })
    }

    private fun push_out_the_oldest_saved_seal() {
        saved["user-a:$target"] = 0L
        for (index in 0 until 50_000) saved["user-a:old-$index"] = 1L + index
        for (index in 0 until 256) {
            InboundAttachmentKeyStore.register_sealed_manifest("recent-$index", JSONArray())
        }
        assertFalse(saved.containsKey("user-a:$target"))
        InboundAttachmentKeyStore.clear()
    }

    @Test
    fun a_seal_dropped_by_the_cap_still_refuses_server_keys() {
        push_out_the_oldest_saved_seal()

        InboundAttachmentKeyStore.register(target, 0, b64(ByteArray(32) { 1 }))

        assertTrue(InboundAttachmentKeyStore.needs_sealed_list(target))
        assertFalse(InboundAttachmentKeyStore.is_row_listed(target, 0))
        assertNull(InboundAttachmentKeyStore.key(target, 0))
        assert_refused(target)
    }

    @Test
    fun after_the_cap_a_checked_message_without_a_list_keeps_its_files() {
        push_out_the_oldest_saved_seal()
        val key = b64(ByteArray(32) { 2 })

        InboundAttachmentKeyStore.register("legacy-item", 0, key)
        InboundAttachmentKeyStore.note_body_checked("legacy-item")

        assertFalse(InboundAttachmentKeyStore.is_sealed("legacy-item"))
        assertTrue(InboundAttachmentKeyStore.is_row_listed("legacy-item", 0))
        assertEquals(key, InboundAttachmentKeyStore.key("legacy-item", 0))
    }

    @Test
    fun after_the_cap_a_sealed_message_uses_its_list_once_decrypted_again() {
        push_out_the_oldest_saved_seal()
        val listed_key = b64(ByteArray(32) { 3 })
        InboundAttachmentKeyStore.register(target, 0, b64(ByteArray(32) { 1 }))

        InboundAttachmentKeyStore.note_body_checked(target)
        assertTrue(
            InboundAttachmentKeyStore.register_sealed_manifest(
                target,
                JSONArray().put(JSONObject().put("seq", 1).put("key", listed_key)),
            ),
        )

        assertFalse(InboundAttachmentKeyStore.is_row_listed(target, 0))
        assertTrue(InboundAttachmentKeyStore.is_row_listed(target, 1))
        assertEquals(listed_key, InboundAttachmentKeyStore.key(target, 1))
        assertTrue(saved.containsKey("user-a:$target"))
    }

    @Test
    fun sealed_mail_opened_before_the_update_refuses_server_keys() {
        InboundAttachmentKeyStore.register(target, 0, b64(ByteArray(32) { 1 }))

        assertTrue(InboundAttachmentKeyStore.needs_sealed_list(target))
        assertFalse(InboundAttachmentKeyStore.is_row_listed(target, 0))
        assertNull(InboundAttachmentKeyStore.key(target, 0))
        assertNull(InboundAttachmentKeyStore.entry(target, 0))
        assert_refused(target)
        assertTrue(saved.containsKey("marks_since"))
    }

    @Test
    fun the_first_run_state_outlives_a_restart() {
        assertTrue(InboundAttachmentKeyStore.is_sealed(target))
        val since = saved["marks_since"]
        InboundAttachmentKeyStore.clear()
        MailRepository(
            mail_api = mail_api,
            send_api = mockk(relaxed = true),
            snooze_api = mockk(relaxed = true),
            labels_api = mockk(relaxed = true),
            keys_api = mockk(relaxed = true),
            session_key_store = mockk<SessionKeyStore>(relaxed = true).also {
                every { it.get_user_id() } returns "user-a"
            },
            scheduled_api = mockk(relaxed = true),
            ratchet_decryptor = mockk(relaxed = true),
            ratchet_encryptor = mockk(relaxed = true),
            ratchet_plaintext_cache = mockk(relaxed = true),
            system_folder_bootstrap = mockk(relaxed = true),
            pending_send_dao_provider = dagger.Lazy { mockk(relaxed = true) },
            message_body_dao_provider = dagger.Lazy { mockk(relaxed = true) },
            thread_snapshot_dao_provider = dagger.Lazy { mockk(relaxed = true) },
            context = mockk<android.content.Context>(relaxed = true).also {
                val prefs = fake_prefs()
                every { it.getSharedPreferences(any(), any()) } returns prefs
            },
            auth_repository = dagger.Lazy { mockk<AuthRepository>(relaxed = true) },
        )

        InboundAttachmentKeyStore.register(target, 0, b64(ByteArray(32) { 1 }))

        assertTrue(InboundAttachmentKeyStore.is_sealed(target))
        assertNull(InboundAttachmentKeyStore.key(target, 0))
        assertEquals(since, saved["marks_since"])
    }

    @Test
    fun old_mail_keeps_its_files_once_its_body_is_read() {
        val key = b64(ByteArray(32) { 4 })
        InboundAttachmentKeyStore.register("legacy-item", 0, key)
        assertNull(InboundAttachmentKeyStore.key("legacy-item", 0))

        InboundAttachmentKeyStore.note_body_checked("legacy-item")

        assertFalse(InboundAttachmentKeyStore.is_sealed("legacy-item"))
        assertTrue(InboundAttachmentKeyStore.is_row_listed("legacy-item", 0))
        assertEquals(key, InboundAttachmentKeyStore.key("legacy-item", 0))
    }
}

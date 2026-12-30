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

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.test.runTest
import org.astermail.android.api.mail.CreateDraftResponse
import org.astermail.android.api.mail.MailApi
import org.astermail.android.api.mail.UpdateDraftResponse
import org.astermail.android.storage.SessionKeyStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class DraftConflictTest {

    private val server_id = "11111111-2222-3333-4444-555555555555"
    private val server = linkedMapOf<String, org.astermail.android.api.mail.DraftItem>()
    private val deleted = mutableListOf<String>()
    private var created = 0
    private var lose_reply = false
    private lateinit var mail_api: MailApi
    private lateinit var queue: PendingMailActionQueue
    private lateinit var repo: MailRepository
    private val rows = mutableListOf<PendingMailAction>()
    private val prefs_store = mutableMapOf<String, String>()
    private var online = false
    private var next_row = 1L
    private var live_user = "account_a"
    private val outbox = mutableListOf<org.astermail.android.storage.outbox.PendingSendEntity>()
    private val outbox_moves = mutableListOf<Pair<String, String?>>()
    private val files_dir = java.nio.file.Files.createTempDirectory("drafts").toFile()

    private fun fake_prefs(): SharedPreferences {
        val prefs: SharedPreferences = mockk(relaxed = true)
        val editor: SharedPreferences.Editor = mockk(relaxed = true)
        val staged = mutableMapOf<String, String?>()
        var clear = false
        every { prefs.getString(any(), any()) } answers { prefs_store[firstArg()] ?: secondArg() }
        every { prefs.all } answers { prefs_store.toMap() }
        every { prefs.edit() } answers {
            staged.clear()
            clear = false
            editor
        }
        every { editor.putString(any(), any()) } answers {
            staged[firstArg()] = secondArg()
            editor
        }
        every { editor.remove(any()) } answers {
            staged[firstArg()] = null
            editor
        }
        every { editor.clear() } answers {
            clear = true
            editor
        }
        every { editor.apply() } answers {
            if (clear) prefs_store.clear()
            staged.forEach { (key, value) -> if (value == null) prefs_store.remove(key) else prefs_store[key] = value }
        }
        return prefs
    }

    @Before
    fun setup() {
        mockkStatic(Base64::class)
        every { Base64.encodeToString(any(), any()) } answers {
            java.util.Base64.getEncoder().encodeToString(firstArg())
        }
        every { Base64.decode(any<String>(), any()) } answers {
            java.util.Base64.getDecoder().decode(firstArg<String>())
        }
        mail_api = mockk(relaxed = true)
        val session_key_store: SessionKeyStore = mockk(relaxed = true)
        every { session_key_store.get_identity_key() } returns "test_identity_key"
        every { session_key_store.get_passphrase() } returns null
        every { session_key_store.get_user_id() } answers { live_user }
        every { session_key_store.get_user_email() } returns "me@astermail.org"
        every { session_key_store.has_ratchet_keys() } returns false
        queue = mockk(relaxed = true)
        every { queue.is_network_available() } answers { online }
        every { queue.for_account(any()) } answers { rows.filter { it.account_id == firstArg<String?>() } }
        every { queue.has_pending(any()) } answers { rows.any { it.account_id == firstArg<String?>() } }
        every { queue.is_queued(any()) } answers { rows.any { it.id == firstArg<Long>() } }
        coEvery { queue.replace_draft(any(), any(), any()) } answers {
            val account = firstArg<String>()
            val key = secondArg<String>()
            rows.removeAll { it.account_id == account && it.payload.key == key }
            rows.add(
                PendingMailAction(next_row++, account, PendingActionKind.save_draft, thirdArg(), System.currentTimeMillis(), 0),
            )
        }
        coEvery { queue.remove_drafts(any()) } answers {
            val key = firstArg<String>()
            rows.removeAll { it.kind == PendingActionKind.save_draft && it.payload.key == key }
        }
        coEvery { queue.complete(any()) } answers {
            val id = firstArg<Long>()
            rows.removeAll { it.id == id }
        }
        val context: Context = mockk(relaxed = true)
        val prefs = fake_prefs()
        every { context.filesDir } returns files_dir
        every { context.cacheDir } returns files_dir
        val send_dao: org.astermail.android.storage.outbox.PendingSendDao = mockk(relaxed = true)
        coEvery { send_dao.get_for_account(any()) } answers { outbox.toList() }
        coEvery { send_dao.update_draft_id(any(), any()) } answers {
            outbox_moves.add(firstArg<String>() to secondArg<String?>())
        }
        every { context.getSharedPreferences(any(), any()) } returns prefs
        val system_folder_bootstrap: SystemFolderBootstrap = mockk(relaxed = true)
        coEvery { system_folder_bootstrap.ensure_system_folders(any()) } returns emptyMap()
        online = true
        coEvery { mail_api.create_draft(any()) } answers {
            val body = firstArg<org.astermail.android.api.mail.CreateDraftRequestBody>()
            created++
            val id = if (created == 1) server_id else "22222222-2222-3333-4444-55555555555$created"
            server[id] = org.astermail.android.api.mail.DraftItem(
                id = id,
                version = 1,
                encrypted_content = body.encrypted_content,
                content_hash = body.content_hash,
            )
            CreateDraftResponse(id = id, version = 1)
        }
        coEvery { mail_api.update_draft(any(), any()) } answers {
            val id = firstArg<String>()
            val body = secondArg<org.astermail.android.api.mail.UpdateDraftRequestBody>()
            val current = server.getValue(id)
            if (body.version != current.version) {
                UpdateDraftResponse(success = false, current_version = current.version)
            } else {
                server[id] = current.copy(
                    version = current.version + 1,
                    encrypted_content = body.encrypted_content,
                    content_hash = body.content_hash,
                )
                if (lose_reply) {
                    lose_reply = false
                    throw java.io.IOException("reply lost")
                }
                UpdateDraftResponse(success = true, version = current.version + 1)
            }
        }
        coEvery { mail_api.get_draft(any()) } answers { server.getValue(firstArg()) }
        coEvery { mail_api.delete_draft(any()) } answers {
            server.remove(firstArg<String>())
            deleted.add(firstArg())
            mockk(relaxed = true)
        }
        repo = MailRepository(
            mail_api = mail_api,
            send_api = mockk(relaxed = true),
            snooze_api = mockk(relaxed = true),
            labels_api = mockk(relaxed = true),
            keys_api = mockk(relaxed = true),
            session_key_store = session_key_store,
            scheduled_api = mockk(relaxed = true),
            ratchet_decryptor = mockk(relaxed = true),
            ratchet_encryptor = mockk(relaxed = true),
            ratchet_plaintext_cache = mockk(relaxed = true),
            system_folder_bootstrap = system_folder_bootstrap,
            pending_send_dao_provider = dagger.Lazy { send_dao },
            message_body_dao_provider = dagger.Lazy { mockk(relaxed = true) },
            thread_snapshot_dao_provider = dagger.Lazy { mockk(relaxed = true) },
            context = context,
            auth_repository = dagger.Lazy { mockk(relaxed = true) },
            pending_action_queue_provider = dagger.Lazy { queue },
        )
    }

    @After
    fun teardown() {
        unmockkStatic(Base64::class)
        files_dir.deleteRecursively()
    }

    private suspend fun save(body: String, queue_offline: Boolean = false) =
        repo.save_draft(subject = "Hi", body_html = body, session_id = "s1", queue_offline = queue_offline)

    private fun edit_elsewhere(content: String = "other device"): String {
        val current = server.getValue(server_id)
        server[server_id] = current.copy(version = current.version + 1, encrypted_content = content, content_hash = "other")
        return content
    }

    @Test
    fun a_save_after_another_device_edited_keeps_both_drafts() = runTest {
        save("<p>1</p>").getOrThrow()
        val other = edit_elsewhere()

        val id = save("<p>mine</p>").getOrThrow()

        assertTrue(id != server_id)
        assertEquals(other, server.getValue(server_id).encrypted_content)
        assertEquals(2, server.size)
        assertTrue(deleted.isEmpty())
        assertTrue(repo.take_draft_copy_notice(id))
        assertTrue(!repo.take_draft_copy_notice(id))
    }

    @Test
    fun a_lost_reply_updates_the_same_draft() = runTest {
        save("<p>1</p>").getOrThrow()
        lose_reply = true
        assertTrue(save("<p>12</p>").isFailure)

        val id = save("<p>123</p>").getOrThrow()

        assertEquals(server_id, id)
        assertEquals(1, created)
        assertEquals(3, server.getValue(server_id).version)
    }

    @Test
    fun autosaves_after_a_conflict_stay_on_one_copy() = runTest {
        save("<p>1</p>").getOrThrow()
        val other = edit_elsewhere()

        val first = save("<p>a</p>").getOrThrow()
        val second = save("<p>ab</p>").getOrThrow()
        val third = save("<p>abc</p>").getOrThrow()

        assertEquals(first, second)
        assertEquals(first, third)
        assertEquals(2, created)
        assertEquals(other, server.getValue(server_id).encrypted_content)
    }

    @Test
    fun an_unreadable_server_draft_is_never_overwritten() = runTest {
        save("<p>1</p>").getOrThrow()
        edit_elsewhere("")

        val id = save("<p>mine</p>").getOrThrow()

        assertTrue(id != server_id)
        assertEquals("", server.getValue(server_id).encrypted_content)
        assertTrue(deleted.isEmpty())
    }

    @Test
    fun deleting_the_copy_keeps_the_other_draft() = runTest {
        save("<p>1</p>").getOrThrow()
        edit_elsewhere()
        val id = save("<p>mine</p>").getOrThrow()

        repo.delete_draft(id).getOrThrow()

        assertEquals(listOf(id), deleted)
        assertEquals(setOf(server_id), server.keys)
    }

    @Test
    fun a_held_save_without_a_known_version_is_kept_as_a_copy() = runTest {
        created = 1
        server[server_id] = org.astermail.android.api.mail.DraftItem(
            id = server_id,
            version = 9,
            encrypted_content = "other device",
        )
        live_user = "account_b"
        repo.save_draft(
            subject = "Hi",
            body_html = "<p>held</p>",
            existing_draft_id = server_id,
            send_owner = "account_a",
        )
        live_user = "account_a"

        repo.on_account_restored("account_a")

        assertEquals("other device", server.getValue(server_id).encrypted_content)
        assertEquals(2, server.size)
    }

    @Test
    fun sending_does_not_delete_a_draft_that_changed_elsewhere() = runTest {
        save("<p>one</p>")
        val other = edit_elsewhere()

        repo.delete_sent_draft(server_id)

        assertEquals(other, server.getValue(server_id).encrypted_content)
        assertTrue(server_id !in deleted)
    }

    @Test
    fun a_queued_send_follows_the_copy_and_leaves_the_other_draft() = runTest {
        save("<p>one</p>")
        outbox.add(
            org.astermail.android.storage.outbox.PendingSendEntity(
                id = "send_1",
                to_json = "[]",
                cc_json = "[]",
                bcc_json = "[]",
                subject = "",
                body_html = "",
                sender_email = null,
                sender_display_name = null,
                thread_token = null,
                expires_at = null,
                expiry_password = null,
                attachments_json = "[]",
                sender_alias_hash = null,
                suppress_branding = null,
                draft_id = server_id,
                fire_at_ms = 0,
                status = "pending",
                created_at_ms = 0,
                account_id = "account_a",
            ),
        )
        val other = edit_elsewhere()

        val copy = save("<p>two</p>").getOrThrow()
        repo.delete_sent_draft(server_id)

        assertEquals(listOf<Pair<String, String?>>("send_1" to copy), outbox_moves)
        assertEquals(other, server.getValue(server_id).encrypted_content)
        assertEquals(listOf(copy), deleted)
    }

    @Test
    fun a_copy_keeps_what_the_draft_replied_to() = runTest {
        save("<p>one</p>")
        edit_elsewhere()
        server[server_id] = server.getValue(server_id).copy(draft_type = "forward", forward_from_id = "source")

        save("<p>two</p>")

        coVerify { mail_api.create_draft(match { it.draft_type == "forward" && it.forward_from_id == "source" }) }
    }

    @Test
    fun reopening_a_draft_edited_offline_shows_the_queued_edit() = runTest {
        save("<p>one</p>")
        online = false
        save("<p>offline edit</p>", queue_offline = true)

        val opened = repo.fetch_draft_for_compose(server_id).getOrThrow()

        assertTrue(opened.second?.body_html.orEmpty().contains("offline edit"))
    }

    @Test
    fun discarding_after_send_keeps_a_draft_that_changed_elsewhere() = runTest {
        save("<p>one</p>")
        val other = edit_elsewhere()

        repo.discard_sent_draft(server_id, null).await()

        assertEquals(other, server.getValue(server_id).encrypted_content)
        assertTrue(deleted.isEmpty())
    }

    @Test
    fun a_held_save_older_than_the_stored_draft_is_kept_as_a_copy() = runTest {
        save("<p>one</p>")
        live_user = "account_b"
        repo.save_draft(subject = "Hi", body_html = "<p>held</p>", existing_draft_id = server_id, send_owner = "account_a")
        live_user = "account_a"
        save("<p>newer</p>").getOrThrow()
        val newer = server.getValue(server_id).encrypted_content

        repo.on_account_restored("account_a")

        assertEquals(newer, server.getValue(server_id).encrypted_content)
        assertEquals(2, server.size)
    }

    @Test
    fun a_later_save_of_the_old_draft_goes_to_the_copy() = runTest {
        save("<p>one</p>")
        val other = edit_elsewhere()
        val copy = save("<p>two</p>").getOrThrow()

        val id = repo.save_draft(subject = "Hi", body_html = "<p>three</p>", existing_draft_id = server_id).getOrThrow()

        assertEquals(copy, id)
        assertEquals(2, created)
        assertEquals(other, server.getValue(server_id).encrypted_content)
    }

    @Test
    fun opening_without_a_server_read_keeps_the_link_to_the_copy() = runTest {
        save("<p>one</p>")
        edit_elsewhere()
        val copy = save("<p>two</p>").getOrThrow()

        repo.note_draft_opened(server_id)
        val id = repo.save_draft(subject = "Hi", body_html = "<p>three</p>", existing_draft_id = server_id).getOrThrow()

        assertEquals(copy, id)
        assertEquals(2, created)
    }

    @Test
    fun a_draft_without_a_known_version_is_copied_not_replaced() = runTest {
        created = 1
        server[server_id] = org.astermail.android.api.mail.DraftItem(
            id = server_id,
            version = 9,
            encrypted_content = "other device",
        )

        val id = repo.save_draft(subject = "Hi", body_html = "<p>x</p>", existing_draft_id = server_id).getOrThrow()

        assertTrue(id != server_id)
        assertEquals("other device", server.getValue(server_id).encrypted_content)
    }
}

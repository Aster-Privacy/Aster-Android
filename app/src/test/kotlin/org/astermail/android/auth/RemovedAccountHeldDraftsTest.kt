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

package org.astermail.android.auth

import android.app.Application
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import org.astermail.android.api.mail.MailApi
import org.astermail.android.mail.MailRepository
import org.astermail.android.mail.OutboxFileCipher
import org.astermail.android.mail.PendingMailActionQueue
import org.astermail.android.storage.LockKeyHolder
import org.astermail.android.storage.SessionKeyStore
import org.astermail.android.storage.TokenStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class RemovedAccountHeldDraftsTest {

    private lateinit var store: SessionKeyStore
    private lateinit var mail_api: MailApi
    private lateinit var queue: PendingMailActionQueue
    private val key = ByteArray(32) { 5 }

    @Before
    fun set_up() {
        store = SessionKeyStore(null)
        mail_api = mockk(relaxed = true)
        queue = mockk(relaxed = true)
        coEvery { mail_api.create_draft(any()) } returns
            org.astermail.android.api.mail.CreateDraftResponse(id = "saved_draft", success = true)
    }

    @After
    fun tear_down() {
        listOf("open_listeners", "close_listeners").forEach { name ->
            val field = LockKeyHolder::class.java.getDeclaredField(name).apply { isAccessible = true }
            (field.get(LockKeyHolder) as CopyOnWriteArrayList<*>).clear()
        }
        org.astermail.android.crypto.storage_rotation.StorageRekeyService.install_backup_builder(null)
        java.io.File(RuntimeEnvironment.getApplication().filesDir, "held_drafts").deleteRecursively()
    }

    private fun mail_repository(): MailRepository = MailRepository(
        mail_api = mail_api,
        send_api = mockk(relaxed = true),
        snooze_api = mockk(relaxed = true),
        labels_api = mockk(relaxed = true),
        keys_api = mockk(relaxed = true),
        session_key_store = store,
        scheduled_api = mockk(relaxed = true),
        ratchet_decryptor = mockk(relaxed = true),
        ratchet_encryptor = mockk(relaxed = true),
        ratchet_plaintext_cache = mockk(relaxed = true),
        system_folder_bootstrap = mockk(relaxed = true),
        pending_send_dao_provider = dagger.Lazy { mockk(relaxed = true) },
        message_body_dao_provider = dagger.Lazy { mockk(relaxed = true) },
        thread_snapshot_dao_provider = dagger.Lazy { mockk(relaxed = true) },
        context = RuntimeEnvironment.getApplication(),
        auth_repository = dagger.Lazy { mockk(relaxed = true) },
        pending_action_queue_provider = dagger.Lazy { queue },
    ).also { it.outbox_file_cipher_override = OutboxFileCipher { key.copyOf() } }

    private fun auth_repository(mail: MailRepository): AuthRepository {
        val token_store = mockk<TokenStore>(relaxed = true)
        every { token_store.access_token } returns "access-token"
        return AuthRepository(
            auth_api = mockk(relaxed = true),
            recovery_api = mockk(relaxed = true),
            keys_api = mockk(relaxed = true),
            recovery_email_api = mockk(relaxed = true),
            settings_api = mockk(relaxed = true),
            encryption_api = mockk(relaxed = true),
            api_client = mockk(relaxed = true),
            session_refresher = mockk(relaxed = true),
            token_store = token_store,
            session_key_store = store,
            account_store = mockk(relaxed = true),
            database_provider = mockk(relaxed = true),
            session_snapshot_store = mockk(relaxed = true),
            trusted_device_store = mockk(relaxed = true),
            mail_repository = mail,
            theme_store = mockk(relaxed = true),
            ratchet_bootstrap_service = mockk(relaxed = true),
            system_folder_bootstrap = mockk(relaxed = true),
            password_change_sent_mail = mockk(relaxed = true),
            identity_pins = mockk(relaxed = true),
            offer_preferences_store = mockk(relaxed = true),
            login_pins = mockk(relaxed = true),
            external_pgp_key_store = mockk(relaxed = true),
            guard_device_store = mockk(relaxed = true),
            app_lock_store = mockk(relaxed = true),
            family_invites = dagger.Lazy { mockk(relaxed = true) },
            context = RuntimeEnvironment.getApplication(),
        )
    }

    @Test
    fun `adding a removed account again does not bring back its held drafts`() = runBlocking {
        store.put_user_id("user_a")
        val mail = mail_repository()
        val auth = auth_repository(mail)
        mail.save_draft(
            subject = "Held",
            body_html = "<p>held for the removed account</p>",
            sender_email = "b@astermail.org",
            to = listOf("friend@astermail.org"),
            session_id = "held_session",
            send_owner = "user_b",
        )
        assertEquals(1, mail.held_draft_count("user_b"))

        auth.remove_stored_account("user_b")

        coVerify(exactly = 1) { queue.clear_account("user_b") }
        assertEquals(0, mail_repository().held_draft_count("user_b"))
        store.put_user_id("user_b")
        mail.on_account_restored("user_b")
        coVerify(exactly = 0) { mail_api.create_draft(any()) }
        coVerify(exactly = 0) { mail_api.update_draft(any(), any()) }
        assertEquals(0, mail.held_draft_count("user_b"))
        val held_dir = java.io.File(RuntimeEnvironment.getApplication().filesDir, "held_drafts")
        assertTrue(held_dir.walkTopDown().none { it.isFile })
    }
}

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
import org.astermail.android.R
import org.astermail.android.api.mail.MailApi
import org.astermail.android.api.mail.MailItem
import org.astermail.android.auth.AuthRepository
import org.astermail.android.storage.SessionKeyStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class PgpRowBeforeKeysTest {

    private val loading_label = "Loading"
    private val pgp_subject = "Encrypted message"
    private val item_id = "pgp-row"
    private val armored = "-----BEGIN PGP MESSAGE-----\n\nwcBMA0hlbGxvIHdvcmxk\n-----END PGP MESSAGE-----\n"

    private lateinit var keys: SessionKeyStore
    private lateinit var mail_api: MailApi
    private lateinit var repo: MailRepository
    private val outside_keys = mockk<org.astermail.android.crypto.ExternalPgpKeyStore>(relaxed = true)

    private val ready = DecryptReadiness(keys_settled = true, key_epoch = 2L, failure_epoch = 0L)

    @Before
    fun setup() {
        mockkStatic(android.util.Base64::class)
        every { android.util.Base64.decode(any<String>(), any()) } answers {
            java.util.Base64.getMimeDecoder().decode(firstArg<String>())
        }
        every { android.util.Base64.encodeToString(any(), any()) } answers {
            java.util.Base64.getEncoder().encodeToString(firstArg<ByteArray>())
        }
        keys = mockk(relaxed = true)
        every { keys.get_user_id() } returns "user-a"
        every { keys.get_data_kek() } returns null
        every { keys.get_decrypt_keks() } returns emptyList()
        every { keys.keys_settled() } returns true
        every { keys.key_readiness_epoch() } returns 0L
        every { keys.get_identity_key() } returns null
        every { keys.get_previous_keys() } returns emptyList()
        every { keys.get_passphrase() } returns null
        val context = mockk<android.content.Context>(relaxed = true)
        every { context.getString(R.string.loading) } returns loading_label
        every { context.getString(R.string.pgp_encrypted_subject) } returns pgp_subject
        mail_api = mockk(relaxed = true)
        coEvery { mail_api.get_message(item_id) } returns MailItem(
            id = item_id,
            item_type = "received",
            encrypted_envelope = java.util.Base64.getEncoder().encodeToString(armored.toByteArray()),
            envelope_nonce = null,
            created_at = "2026-12-18T09:00:00Z",
        )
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
            external_pgp_key_store_provider = dagger.Lazy { outside_keys },
        )
    }

    @After
    fun teardown() {
        unmockkAll()
    }

    @Test
    fun a_pgp_row_read_before_the_account_keys_load_waits_instead_of_showing_the_placeholder() {
        val row = runBlocking { repo.fetch_single_message(item_id) }.getOrThrow()

        assertFalse(row.subject == pgp_subject)
        assertFalse(row.is_pgp_placeholder)
        assertEquals(loading_label, row.subject)
        assertEquals(loading_label, row.sender_name)
        assertTrue(row.is_decrypt_pending)
        assertTrue(is_envelope_pending_row(row))
    }

    @Test
    fun a_pgp_row_the_loaded_keys_cannot_open_keeps_the_placeholder() {
        every { keys.get_identity_key() } returns "unusable"
        every { keys.get_passphrase() } answers { "passphrase".toByteArray() }

        val row = runBlocking { repo.fetch_single_message(item_id) }.getOrThrow()

        assertEquals(pgp_subject, row.subject)
        assertTrue(row.is_pgp_placeholder)
        assertFalse(row.is_decrypt_pending)
    }

    @Test
    fun a_pgp_row_waits_while_an_added_key_is_still_loading() {
        every { keys.get_identity_key() } returns "unusable"
        every { keys.get_passphrase() } answers { "passphrase".toByteArray() }
        every { outside_keys.is_loading() } returns true

        val waiting = runBlocking { repo.fetch_single_message(item_id) }.getOrThrow()
        assertFalse(waiting.is_pgp_placeholder)
        assertTrue(waiting.is_decrypt_pending)

        every { outside_keys.is_loading() } returns false
        val settled = runBlocking { repo.fetch_single_message(item_id) }.getOrThrow()
        assertTrue(settled.is_pgp_placeholder)
    }

    @Test
    fun the_placeholder_is_held_while_own_keys_are_missing() {
        val placeholder = pgp_placeholder_envelope_of(pgp_subject, "", is_encrypted_armor = true)

        assertNull(hold_unready_pgp_placeholder(placeholder, own_keys_loaded = false, ready, ready))
    }

    @Test
    fun the_placeholder_is_held_while_keys_are_still_settling() {
        val placeholder = pgp_placeholder_envelope_of(pgp_subject, "", is_encrypted_armor = true)

        assertNull(hold_unready_pgp_placeholder(placeholder, true, ready.copy(keys_settled = false), ready))
        assertNull(hold_unready_pgp_placeholder(placeholder, true, ready, ready.copy(key_epoch = 3L)))
    }

    @Test
    fun the_placeholder_is_kept_once_loaded_and_settled_keys_cannot_open_it() {
        val placeholder = pgp_placeholder_envelope_of(pgp_subject, "", is_encrypted_armor = true)

        assertSame(placeholder, hold_unready_pgp_placeholder(placeholder, true, ready, ready))
    }

    @Test
    fun an_opened_envelope_is_never_held() {
        val opened = pgp_placeholder_envelope_of("Hello", "", is_encrypted_armor = false)

        assertNotNull(hold_unready_pgp_placeholder(opened, own_keys_loaded = false, ready, ready))
        assertNull(hold_unready_pgp_placeholder(null, own_keys_loaded = false, ready, ready))
    }
}

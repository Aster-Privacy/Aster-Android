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

import org.astermail.android.api.ApiError
import android.util.Base64
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.astermail.android.api.mail.BulkLabelRequest
import org.astermail.android.api.mail.BulkLabelResponse
import org.astermail.android.api.mail.BulkPatchMetadataRequest
import org.astermail.android.api.mail.BulkPatchMetadataResponse
import org.astermail.android.api.mail.BulkScopeFilter
import org.astermail.android.api.mail.BulkScopeRequest
import org.astermail.android.api.mail.BulkScopeResponse
import org.astermail.android.api.mail.MailApi
import org.astermail.android.api.mail.MailItem
import org.astermail.android.api.mail.MailItemMetadata
import org.astermail.android.api.mail.MailItemsListResponse
import org.astermail.android.api.mail.MailUserStatsResponse
import org.astermail.android.api.mail.PatchMetadataRequest
import org.astermail.android.api.mail.ThreadMessageItem
import org.astermail.android.api.mail.ThreadWithMessages
import org.astermail.android.api.mail.CreateAttachmentRequestBody
import org.astermail.android.api.mail.CreateAttachmentResponse
import org.astermail.android.api.send.ExternalAttachmentPayload
import org.astermail.android.api.send.SendApi
import org.astermail.android.api.send.SimpleSendResponse
import io.mockk.slot
import org.astermail.android.api.mail.CreateMailItemResponse
import org.astermail.android.api.mail.DeleteResponse
import org.astermail.android.storage.SessionKeyStore
import org.astermail.android.mail.ratchet.RatchetEncryptionException
import org.astermail.android.storage.outbox.PendingSendDao
import org.astermail.android.storage.outbox.PendingSendEntity
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test

class MailRepositoryTest {

    private lateinit var mail_api: MailApi
    private lateinit var send_api: SendApi
    private lateinit var snooze_api: org.astermail.android.api.snooze.SnoozeApi
    private lateinit var labels_api: org.astermail.android.api.labels.LabelsApi
    private lateinit var keys_api: org.astermail.android.api.keys.KeysApi
    private lateinit var session_key_store: SessionKeyStore
    private lateinit var scheduled_api: org.astermail.android.api.scheduled.ScheduledApi
    private lateinit var ratchet_decryptor: org.astermail.android.mail.ratchet.RatchetDecryptor
    private lateinit var ratchet_encryptor: org.astermail.android.mail.ratchet.RatchetEncryptor
    private lateinit var ratchet_plaintext_cache: org.astermail.android.mail.ratchet.RatchetPlaintextCache
    private lateinit var context: android.content.Context
    private lateinit var system_folder_bootstrap: SystemFolderBootstrap
    private lateinit var pending_send_dao: FakePendingSendDao
    private lateinit var repo: MailRepository
    private lateinit var send_failure_editor: android.content.SharedPreferences.Editor
    private lateinit var send_failure_store: android.content.SharedPreferences

    private class FakePendingSendDao : PendingSendDao {
        val rows = java.util.concurrent.ConcurrentHashMap<String, PendingSendEntity>()
        var after_upsert: (PendingSendEntity) -> Unit = {}
        override suspend fun upsert(row: PendingSendEntity) {
            rows[row.id] = row
            after_upsert(row)
        }
        override suspend fun get_by_id(id: String): PendingSendEntity? = rows[id]
        override suspend fun get_all(): List<PendingSendEntity> = rows.values.toList()
        override suspend fun active_draft_ids(): List<String> =
            rows.values.filter { it.status != "failed" && it.status != "undone" }.mapNotNull { it.draft_id }.filter { it.isNotBlank() }
        override suspend fun update_draft_id(id: String, draft_id: String?) {
            rows[id]?.let { rows[id] = it.copy(draft_id = draft_id) }
        }
        override suspend fun adopt_owner(id: String, account_id: String): Int {
            val row = rows[id] ?: return 0
            if (row.account_id != null) return 0
            rows[id] = row.copy(account_id = account_id)
            return 1
        }
        override suspend fun mark_sending(id: String, now: Long): Int {
            val row = rows[id] ?: return 0
            if (row.status != "pending") return 0
            rows[id] = row.copy(status = "sending", sending_started_at_ms = now)
            return 1
        }
        override suspend fun claim_stale_sending(id: String, now: Long, stale_before: Long): Int {
            val row = rows[id] ?: return 0
            if (row.status != "sending" || row.sending_started_at_ms >= stale_before) return 0
            rows[id] = row.copy(sending_started_at_ms = now)
            return 1
        }
        override suspend fun mark_pending(id: String) {
            rows[id]?.let { rows[id] = it.copy(status = "pending") }
        }
        override suspend fun mark_failed(id: String) {
            rows[id]?.let { rows[id] = it.copy(status = "failed") }
        }
        override suspend fun delete_by_id(id: String) { rows.remove(id) }
        override suspend fun delete_if_pending(id: String): Int =
            if (rows[id]?.status == "pending" && rows.remove(id) != null) 1 else 0
        override suspend fun mark_undone(id: String): Int {
            val row = rows[id] ?: return 0
            if (row.status != "pending") return 0
            rows[id] = row.copy(status = "undone")
            return 1
        }
        override suspend fun clear_all() { rows.clear() }
        override suspend fun clear_for_account(account_id: String) {
            rows.values.filter { it.account_id == account_id }.forEach { rows.remove(it.id) }
        }
        override suspend fun get_for_account(account_id: String): List<PendingSendEntity> =
            rows.values.filter { it.account_id == account_id || it.account_id == null }
        override suspend fun get_owned_by(account_id: String): List<PendingSendEntity> =
            rows.values.filter { it.account_id == account_id }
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
        send_api = mockk(relaxed = true)
        snooze_api = mockk(relaxed = true)
        labels_api = mockk(relaxed = true)
        keys_api = mockk(relaxed = true)
        session_key_store = mockk(relaxed = true)
        scheduled_api = mockk(relaxed = true)
        ratchet_decryptor = mockk(relaxed = true)
        ratchet_encryptor = mockk(relaxed = true)
        ratchet_plaintext_cache = mockk(relaxed = true)
        context = mockk(relaxed = true)
        send_failure_editor = mockk(relaxed = true)
        send_failure_store = mockk(relaxed = true)
        every { context.getSharedPreferences("outbox_send_failures", any()) } returns send_failure_store
        every { send_failure_store.edit() } returns send_failure_editor
        every { send_failure_editor.putString(any(), any()) } returns send_failure_editor
        every { send_failure_editor.putStringSet(any(), any()) } returns send_failure_editor
        every { send_failure_editor.remove(any()) } returns send_failure_editor
        system_folder_bootstrap = mockk(relaxed = true)
        coEvery { system_folder_bootstrap.ensure_system_folders(any()) } returns emptyMap()
        every { session_key_store.get_identity_key() } returns "test_identity_key"
        every { session_key_store.get_passphrase() } returns null
        every { session_key_store.get_user_email() } returns "me@astermail.org"
        every { session_key_store.get_user_id() } returns "user_1"
        every { session_key_store.has_ratchet_keys() } returns false
        coEvery { mail_api.get_message(any()) } answers { fake_mail_item(firstArg()) }
        coEvery { labels_api.list_labels(include_counts = false) } returns
            org.astermail.android.api.labels.LabelsListResponse(
                labels = listOf(
                    org.astermail.android.api.labels.LabelItem(
                        id = "l_sent",
                        label_token = "sent_token",
                        is_system = true,
                        folder_type = "sent",
                    ),
                ),
            )
        pending_send_dao = FakePendingSendDao()
        repo = create_repo()
    }

    private fun create_repo(): MailRepository {
        val created = MailRepository(
            mail_api = mail_api,
            send_api = send_api,
            snooze_api = snooze_api,
            labels_api = labels_api,
            keys_api = keys_api,
            session_key_store = session_key_store,
            scheduled_api = scheduled_api,
            ratchet_decryptor = ratchet_decryptor,
            ratchet_encryptor = ratchet_encryptor,
            ratchet_plaintext_cache = ratchet_plaintext_cache,
            system_folder_bootstrap = system_folder_bootstrap,
            pending_send_dao_provider = dagger.Lazy { pending_send_dao },
            message_body_dao_provider = dagger.Lazy { mockk(relaxed = true) },
            thread_snapshot_dao_provider = dagger.Lazy { thread_dao },
            context = context,
            auth_repository = dagger.Lazy { mockk(relaxed = true) },
            encryption_api_provider = dagger.Lazy { encryption_api },
            identity_pins_provider = dagger.Lazy { first_seen_sender_pins() },
        )
        created.outbox_file_cipher_override = OutboxFileCipher { outbox_row_key.copyOf() }
        return created
    }

    private val thread_dao: org.astermail.android.storage.search.ThreadSnapshotDao = mockk(relaxed = true)

    private val outbox_row_key = ByteArray(32) { 11 }

    private val encryption_api: org.astermail.android.api.encryption.EncryptionApi = mockk {
        coEvery { get_encryption_settings() } returns
            org.astermail.android.api.encryption.EncryptionSettings(auto_discover_keys = true)
    }

    private var pins_override: org.astermail.android.mail.ratchet.RatchetIdentityPinStore? = null

    private fun first_seen_sender_pins(): org.astermail.android.mail.ratchet.RatchetIdentityPinStore {
        pins_override?.let { return it }
        val pins = mockk<org.astermail.android.mail.ratchet.RatchetIdentityPinStore>(relaxed = true)
        coEvery { pins.check_sender_key(any(), any(), any()) } returns
            org.astermail.android.mail.ratchet.SavedKeyCheck.FIRST
        every { pins.is_external_route_held(any()) } answers { firstArg<String>() in held_routes }
        coEvery { pins.accept_external_route(any()) } answers { held_routes.remove(firstArg<String>()) }
        every { pins.owner_key_pin(any()) } answers { owner_pins[firstArg<String>()] }
        every { pins.file_key_standing(any(), any()) } returns
            org.astermail.android.mail.ratchet.AccountKeyStanding.PROVEN
        every { pins.account_key_standing(any(), any()) } returns
            org.astermail.android.mail.ratchet.AccountKeyStanding.PROVEN
        coEvery { pins.flag_owner_key_change(any(), any(), any()) } answers {
            flagged_owner_keys.add(firstArg<String>() to secondArg<String>())
            mockk(relaxed = true)
        }
        return pins
    }

    private val owner_pins = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val flagged_owner_keys = java.util.concurrent.CopyOnWriteArrayList<Pair<String, String>>()

    private fun serve_new_recipient_key(): Pair<String, String> {
        val keys = org.astermail.android.crypto.PgpKeyGenerator.generate("Friend", "friend@astermail.org", "pw".toCharArray())
        coEvery { keys_api.get_recipient_public_key(any(), any()) } returns
            org.astermail.android.api.keys.PublicKeyResponse(username = "friend", public_key = keys.armored_public_key)
        val fingerprint = org.astermail.android.mail.ratchet.PrekeyBindingVerifier
            .owner_fingerprint(keys.armored_public_key)!!
        return keys.armored_public_key to fingerprint
    }

    private val held_routes = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    private fun require_encryption_repo(
        pins: ExternalKeyPinSource? = null,
        settings: suspend () -> org.astermail.android.api.encryption.EncryptionSettings,
    ): MailRepository {
        val api = mockk<org.astermail.android.api.encryption.EncryptionApi>()
        coEvery { api.get_encryption_settings() } coAnswers { settings() }
        return MailRepository(
            mail_api = mail_api,
            send_api = send_api,
            snooze_api = snooze_api,
            labels_api = labels_api,
            keys_api = keys_api,
            session_key_store = session_key_store,
            scheduled_api = scheduled_api,
            ratchet_decryptor = ratchet_decryptor,
            ratchet_encryptor = ratchet_encryptor,
            ratchet_plaintext_cache = ratchet_plaintext_cache,
            system_folder_bootstrap = system_folder_bootstrap,
            pending_send_dao_provider = dagger.Lazy { pending_send_dao },
            message_body_dao_provider = dagger.Lazy { mockk(relaxed = true) },
            thread_snapshot_dao_provider = dagger.Lazy { mockk(relaxed = true) },
            context = context,
            auth_repository = dagger.Lazy { mockk(relaxed = true) },
            encryption_api_provider = dagger.Lazy { api },
            identity_pins_provider = dagger.Lazy { first_seen_sender_pins() },
            external_key_pins_provider = pins?.let { source -> dagger.Lazy { source } },
        )
    }

    @Test
    fun `require encryption blocks external reactions and scheduled sends`() = runTest {
        every { session_key_store.get_user_id() } returns "user_1"
        val guarded = require_encryption_repo {
            org.astermail.android.api.encryption.EncryptionSettings(require_encryption = true)
        }
        val reaction = guarded.send_reaction("msg_1", null, null, "friend@outside.example", "x")
        assertTrue(reaction.exceptionOrNull() is EncryptionRequiredException)
        val scheduled = guarded.schedule_email(
            subject = "Later",
            body_html = "<p>later</p>",
            to = listOf("to@astermail.org"),
            bcc = listOf("friend@outside.example"),
            scheduled_at = java.time.Instant.now().plus(java.time.Duration.ofDays(1)).toString(),
        )
        assertTrue(scheduled.exceptionOrNull() is EncryptionRequiredException)
        coVerify(exactly = 0) { send_api.react(any()) }
        coVerify(exactly = 0) { scheduled_api.create_scheduled(any()) }
    }

    @Test
    fun `an unreadable encryption setting while offline is a connection failure`() = runTest {
        every { session_key_store.get_user_id() } returns "user_1"
        val guarded = require_encryption_repo { throw java.net.UnknownHostException("offline") }
        val err = guarded.send_email(
            to = listOf("friend@outside.example"),
            subject = "Hi",
            body_html = "<p>hi</p>",
        ).exceptionOrNull()
        assertTrue(err is EncryptionSettingUnavailableException)
        assertFalse(is_permanent_send_failure_cause(err))
        assertTrue(is_connectivity_failure(err))
        assertEquals(SendFailureReason.CONNECTION, send_failure_reason_for(err))
        assertTrue(should_wait_for_network(err, false, 0L, 1L))
    }

    @Test
    fun `the cached encryption setting belongs to one account`() = runTest {
        var account = "user_1"
        var online = true
        every { session_key_store.get_user_id() } answers { account }
        val guarded = require_encryption_repo {
            if (!online) throw java.net.UnknownHostException("offline")
            org.astermail.android.api.encryption.EncryptionSettings(require_encryption = account == "user_1")
        }
        assertTrue(
            guarded.send_reaction("msg_1", null, null, "friend@outside.example", "x")
                .exceptionOrNull() is EncryptionRequiredException,
        )
        online = false
        assertTrue(
            guarded.send_reaction("msg_1", null, null, "friend@outside.example", "x")
                .exceptionOrNull() is EncryptionRequiredException,
        )
        account = "user_2"
        assertTrue(
            guarded.send_reaction("msg_1", null, null, "friend@outside.example", "x")
                .exceptionOrNull() is EncryptionSettingUnavailableException,
        )
        coVerify(exactly = 0) { send_api.react(any()) }
    }

    @Test
    fun `an earlier off reading does not count while the setting is unreachable`() = runTest {
        var online = true
        every { session_key_store.get_user_id() } returns "user_1"
        val guarded = require_encryption_repo {
            if (!online) throw java.net.UnknownHostException("offline")
            org.astermail.android.api.encryption.EncryptionSettings(require_encryption = false)
        }
        assertEquals(false, guarded.require_encryption_setting())
        online = false
        assertEquals(null, guarded.require_encryption_setting())
        val sent = guarded.send_email(
            to = listOf("friend@outside.example"),
            subject = "Hi",
            body_html = "<p>hi</p>",
        )
        val reaction = guarded.send_reaction("msg_1", null, null, "friend@outside.example", "x")
        val scheduled = guarded.schedule_email(
            subject = "Hi",
            body_html = "<p>hi</p>",
            to = listOf("to@astermail.org"),
            bcc = listOf("friend@outside.example"),
            scheduled_at = java.time.Instant.now().plus(java.time.Duration.ofDays(1)).toString(),
        )
        assertTrue(sent.exceptionOrNull() is EncryptionSettingUnavailableException)
        assertTrue(reaction.exceptionOrNull() is EncryptionSettingUnavailableException)
        assertTrue(scheduled.exceptionOrNull() is EncryptionSettingUnavailableException)
        coVerify(exactly = 0) { send_api.react(any()) }
        coVerify(exactly = 0) { scheduled_api.create_scheduled(any()) }
    }

    @Test
    fun `a server false does not lower the local require encryption choice`() = runTest {
        every { session_key_store.get_user_id() } returns "user_1"
        val guarded = require_encryption_repo {
            org.astermail.android.api.encryption.EncryptionSettings(require_encryption = false)
        }
        guarded.local_require_encryption_override = { true }

        assertTrue(
            guarded.send_reaction("msg_1", null, null, "friend@outside.example", "x")
                .exceptionOrNull() is EncryptionRequiredException,
        )
        assertEquals(true, guarded.require_encryption_setting())
        coVerify(exactly = 0) { send_api.react(any()) }
    }

    @Test
    fun `a local require encryption choice holds while the setting is unreachable`() = runTest {
        every { session_key_store.get_user_id() } returns "user_1"
        val guarded = require_encryption_repo { throw java.net.UnknownHostException("offline") }
        guarded.local_require_encryption_override = { true }

        assertTrue(
            guarded.send_reaction("msg_1", null, null, "friend@outside.example", "x")
                .exceptionOrNull() is EncryptionRequiredException,
        )
    }

    @Test
    fun `the server can still raise the requirement over a local false`() = runTest {
        every { session_key_store.get_user_id() } returns "user_1"
        val guarded = require_encryption_repo {
            org.astermail.android.api.encryption.EncryptionSettings(require_encryption = true)
        }
        guarded.local_require_encryption_override = { false }

        assertEquals(true, guarded.require_encryption_setting())
        guarded.local_require_encryption_override = { null }
        assertEquals(true, guarded.require_encryption_setting())
    }

    @Test
    fun `both sides off leaves the requirement off`() = runTest {
        every { session_key_store.get_user_id() } returns "user_1"
        val guarded = require_encryption_repo {
            org.astermail.android.api.encryption.EncryptionSettings(require_encryption = false)
        }
        guarded.local_require_encryption_override = { false }

        assertEquals(false, guarded.require_encryption_setting())
    }

    @Test
    fun `reaction to an Aster recipient without post-quantum keys asks for consent`() = runTest {
        every { session_key_store.has_ratchet_keys() } returns true
        coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any(), false) } throws
            org.astermail.android.mail.ratchet.PostQuantumUnavailableException(listOf("friend@astermail.org"))

        val err = repo.send_reaction("msg_1", "group_1", null, "friend@astermail.org", "x").exceptionOrNull()

        assertTrue(err.toString(), err is org.astermail.android.mail.ratchet.PostQuantumUnavailableException)
        assertEquals(
            listOf("friend@astermail.org"),
            (err as org.astermail.android.mail.ratchet.PostQuantumUnavailableException).recipients,
        )
        coVerify(exactly = 0) { send_api.react(any()) }
    }

    @Test
    fun `reaction sent after consent is sealed without post-quantum keys`() = runTest {
        every { session_key_store.has_ratchet_keys() } returns true
        coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any(), true) } returns "sealed_reaction"
        coEvery { send_api.react(any()) } returns
            org.astermail.android.api.send.ReactResponse(success = true, own_reaction_mail_item_id = "r1")

        val result = repo.send_reaction(
            "msg_1", "group_1", null, "friend@astermail.org", "x",
            allow_non_post_quantum = true,
        )

        assertEquals("r1", result.getOrNull())
        coVerify(exactly = 1) {
            ratchet_encryptor.encrypt_envelope("me@astermail.org", listOf("friend@astermail.org"), any(), true)
        }
        val request = slot<org.astermail.android.api.send.ReactRequest>()
        coVerify(exactly = 1) { send_api.react(capture(request)) }
        assertEquals("sealed_reaction", request.captured.body)
        assertTrue(request.captured.is_e2e_encrypted)
    }

    @Test
    fun `reaction sealed for one account is not sent by the next account`() = runTest {
        var account = "user_1"
        every { session_key_store.get_user_id() } answers { account }
        every { session_key_store.has_ratchet_keys() } returns true
        coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any(), any(), any()) } coAnswers {
            account = "user_2"
            "sealed_reaction"
        }

        val err = repo.send_reaction("msg_1", "group_1", null, "friend@astermail.org", "x").exceptionOrNull()

        assertTrue(err.toString(), err is org.astermail.android.mail.ratchet.QueuedSendOwnerChangedException)
        coVerify(exactly = 0) { send_api.react(any()) }
    }

    @Test
    fun `reaction sent after consent is sealed with the identity shown in the prompt`() = runTest {
        every { session_key_store.has_ratchet_keys() } returns true
        val sealed_with = mutableListOf<Map<String, String>?>()
        coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any(), true, any()) } coAnswers {
            sealed_with += kotlinx.coroutines.currentCoroutineContext()[org.astermail.android.mail.ratchet.PostQuantumConsent]?.granted_identities
            "sealed_reaction"
        }
        coEvery { send_api.react(any()) } returns
            org.astermail.android.api.send.ReactResponse(success = true, own_reaction_mail_item_id = "r1")

        repo.send_reaction(
            "msg_1", "group_1", null, "friend@astermail.org", "x",
            allow_non_post_quantum = true,
            post_quantum_consent = mapOf("friend@astermail.org" to "identity_seen"),
        )

        assertEquals(listOf(mapOf("friend@astermail.org" to "identity_seen")), sealed_with)
    }

    @Test
    fun `reaction without consent is sealed with no grant in scope`() = runTest {
        every { session_key_store.has_ratchet_keys() } returns true
        val sealed_with = mutableListOf<Map<String, String>?>()
        coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any(), false, any()) } coAnswers {
            sealed_with += kotlinx.coroutines.currentCoroutineContext()[org.astermail.android.mail.ratchet.PostQuantumConsent]?.granted_identities
            "sealed_reaction"
        }
        coEvery { send_api.react(any()) } returns
            org.astermail.android.api.send.ReactResponse(success = true, own_reaction_mail_item_id = "r1")

        repo.send_reaction("msg_1", "group_1", null, "friend@astermail.org", "x")

        assertEquals(listOf<Map<String, String>?>(null), sealed_with)
    }

    @Test
    fun `reaction to an Aster recipient is never sent unsealed`() = runTest {
        every { session_key_store.has_ratchet_keys() } returns true
        every { context.getString(org.astermail.android.R.string.e2e_identity_changed_blocked) } returns "identity changed"
        coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any(), any()) } throws
            org.astermail.android.mail.ratchet.RatchetIdentityPinException("friend@astermail.org", "pin")

        val pinned = repo.send_reaction("msg_1", "group_1", null, "friend@astermail.org", "x").exceptionOrNull()
        assertEquals("identity changed", pinned?.message)

        coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any(), any()) } returns null
        val empty = repo.send_reaction("msg_1", "group_1", null, "friend@astermail.org", "x").exceptionOrNull()
        assertTrue(empty.toString(), empty is E2eEncryptionException)

        coVerify(exactly = 0) { send_api.react(any()) }
    }

    private fun required_encryption_send_repo(
        pins: ExternalKeyPinSource = EmptyExternalKeyPins(),
        required: Boolean = true,
        encrypt_by_default: Boolean = false,
    ): MailRepository {
        every { session_key_store.get_user_id() } returns "user_1"
        every { session_key_store.has_ratchet_keys() } returns true
        coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any()) } returns "enc_ratchet_body"
        coEvery { send_api.send_external(any()) } returns
            org.astermail.android.api.send.ExternalSendResponse(success = true, mail_item_id = "m1")
        return require_encryption_repo(pins) {
            org.astermail.android.api.encryption.EncryptionSettings(
                require_encryption = required,
                encrypt_by_default = encrypt_by_default,
            )
        }
    }

    private class EmptyExternalKeyPins : ExternalKeyPinSource {
        private val pins = HashMap<String, String>()

        override fun read(account_id: String, email: String): ExternalKeyPinRead =
            ExternalKeyPinRead(readable = true, fingerprint = pins[ExternalKeyPinRule.entry_key(account_id, email)])

        override fun pin(account_id: String, email: String, fingerprint: String): Boolean {
            pins[ExternalKeyPinRule.entry_key(account_id, email)] = fingerprint
            return true
        }
    }

    private class UnreadableExternalKeyPins : ExternalKeyPinSource {
        var pin_attempts = 0

        override fun read(account_id: String, email: String): ExternalKeyPinRead =
            ExternalKeyPinRead(readable = false, fingerprint = null)

        override fun pin(account_id: String, email: String, fingerprint: String): Boolean {
            pin_attempts++
            return false
        }
    }

    private class WriteFailingExternalKeyPins(private val failures: Int = Int.MAX_VALUE) : ExternalKeyPinSource {
        var pin_attempts = 0
        private var saved: String? = null

        override fun read(account_id: String, email: String): ExternalKeyPinRead =
            ExternalKeyPinRead(readable = true, fingerprint = saved)

        override fun pin(account_id: String, email: String, fingerprint: String): Boolean {
            pin_attempts++
            if (pin_attempts <= failures) return false
            saved = fingerprint
            return true
        }
    }

    private fun outside_key(passphrase: CharArray): org.astermail.android.crypto.PgpKeyPairResult {
        val key = org.astermail.android.crypto.PgpKeyGenerator.generate("Pin", "pin@outside.example", passphrase)
        coEvery { keys_api.discover_external_keys_batch(any()) } returns listOf(
            org.astermail.android.api.keys.ExternalKeyInfo(
                email = "pin@outside.example",
                found = true,
                public_key = key.armored_public_key,
                source = "wkd",
                will_encrypt = true,
            ),
        )
        return key
    }

    private suspend fun send_to_pinned_recipient(repo: MailRepository, ack_scope: String? = null): Result<*> =
        repo.send_email(
            to = listOf("pin@outside.example"),
            subject = "Pin check",
            body_html = "<p>pin</p>",
            sender_email = "me@astermail.org",
            ack_scope = ack_scope,
        )

    private class PartlyUnreadableExternalKeyPins(private val unreadable: String) : ExternalKeyPinSource {
        private val pins = HashMap<String, String>()

        override fun read(account_id: String, email: String): ExternalKeyPinRead =
            if (email.equals(unreadable, ignoreCase = true)) {
                ExternalKeyPinRead(readable = false, fingerprint = null)
            } else {
                ExternalKeyPinRead(readable = true, fingerprint = pins[ExternalKeyPinRule.entry_key(account_id, email)])
            }

        override fun pin(account_id: String, email: String, fingerprint: String): Boolean {
            if (email.equals(unreadable, ignoreCase = true)) return false
            pins[ExternalKeyPinRule.entry_key(account_id, email)] = fingerprint
            return true
        }
    }

    private fun two_outside_keys(passphrase: CharArray) {
        val listed = org.astermail.android.crypto.PgpKeyGenerator.generate("Listed", "listed@outside.example", passphrase)
        val other = org.astermail.android.crypto.PgpKeyGenerator.generate("Other", "other@outside.example", passphrase)
        coEvery { keys_api.discover_external_keys_batch(any()) } returns listOf(
            org.astermail.android.api.keys.ExternalKeyInfo(
                email = "listed@outside.example",
                found = true,
                public_key = listed.armored_public_key,
                source = "wkd",
                will_encrypt = true,
            ),
            org.astermail.android.api.keys.ExternalKeyInfo(
                email = "other@outside.example",
                found = true,
                public_key = other.armored_public_key,
                source = "wkd",
                will_encrypt = true,
            ),
        )
    }

    @Test
    fun `a recipient that cannot get a copy never drops the copy of a listed recipient in either order`() = runTest {
        two_outside_keys("two key passphrase".toCharArray())
        val orders = listOf(
            listOf("listed@outside.example", "other@outside.example"),
            listOf("other@outside.example", "listed@outside.example"),
        )
        for (order in orders) {
            val guarded = required_encryption_send_repo(
                PartlyUnreadableExternalKeyPins("other@outside.example"),
                required = false,
            )
            val err = guarded.send_email(
                to = order,
                subject = "Order check",
                body_html = "<p>order</p>",
                sender_email = "me@astermail.org",
                pgp_recipients = listOf("listed@outside.example"),
            ).exceptionOrNull()
            assertTrue("$order $err", err is EncryptionRequiredException)
        }
        coVerify(exactly = 0) { send_api.send_external(any()) }
    }

    @Test
    fun `unlisted recipients that cannot get a copy send without copies in either order`() = runTest {
        two_outside_keys("two key plain passphrase".toCharArray())
        val orders = listOf(
            listOf("listed@outside.example", "other@outside.example"),
            listOf("other@outside.example", "listed@outside.example"),
        )
        for (order in orders) {
            val guarded = required_encryption_send_repo(
                PartlyUnreadableExternalKeyPins("other@outside.example"),
                required = false,
            )
            val result = guarded.send_email(
                to = order,
                subject = "Order check",
                body_html = "<p>order</p>",
                sender_email = "me@astermail.org",
            )
            assertTrue("$order ${result.exceptionOrNull()}", result.isSuccess)
        }
        val requests = mutableListOf<org.astermail.android.api.send.ExternalSendRequest>()
        coVerify(exactly = 2) { send_api.send_external(capture(requests)) }
        assertTrue(requests.all { it.external_pgp_bodies.isNullOrEmpty() })
    }

    @Test
    fun `a key confirmation belongs to one send and survives that send failing`() = runTest {
        outside_key("scoped pin passphrase".toCharArray())
        val guarded = required_encryption_send_repo(UnreadableExternalKeyPins())
        var attempts = 0
        coEvery { send_api.send_external(any()) } answers {
            attempts++
            if (attempts == 1) throw java.io.IOException("offline")
            org.astermail.android.api.send.ExternalSendResponse(success = true, mail_item_id = "m1")
        }
        val change = guarded.verified_external_key_fingerprint_changes(
            listOf("pin@outside.example"),
            ack_scope = "draft-1",
        ).getOrNull()!!.single()
        assertTrue(guarded.acknowledge_external_key_fingerprint_change(change, "draft-1"))

        assertEquals(
            listOf(change),
            guarded.verified_external_key_fingerprint_changes(listOf("pin@outside.example"), ack_scope = "draft-2").getOrNull(),
        )
        val other_send = send_to_pinned_recipient(guarded, "draft-2").exceptionOrNull()
        assertTrue(other_send.toString(), other_send is ExternalKeyPinUnavailableException)
        val unscoped = send_to_pinned_recipient(guarded).exceptionOrNull()
        assertTrue(unscoped.toString(), unscoped is ExternalKeyPinUnavailableException)

        val failed = send_to_pinned_recipient(guarded, "draft-1")
        assertTrue(failed.isFailure)
        val retried = send_to_pinned_recipient(guarded, "draft-1")
        assertTrue(retried.exceptionOrNull()?.toString(), retried.isSuccess)
        val again = send_to_pinned_recipient(guarded, "draft-1").exceptionOrNull()
        assertTrue(again.toString(), again is ExternalKeyPinUnavailableException)
        assertEquals(2, attempts)
    }

    @Test
    fun `a changed outside key keeps the message for review instead of retrying`() = runTest {
        val passphrase = "changed key passphrase".toCharArray()
        outside_key(passphrase)
        val pins = EmptyExternalKeyPins()
        pins.pin("user_1", "pin@outside.example", "0123456789ABCDEF0123456789ABCDEF01234567")
        val guarded = required_encryption_send_repo(pins)

        val err = send_to_pinned_recipient(guarded).exceptionOrNull()

        assertTrue(err.toString(), err is ExternalKeyChangedException)
        assertTrue(is_permanent_send_failure_cause(err))
        assertEquals(SendFailureReason.KEY_CHANGED, send_failure_reason_for(err))
        coVerify(exactly = 0) { send_api.send_external(any()) }
    }

    @Test
    fun `a send refused for an account change is retried, not failed`() {
        val err = IllegalStateException(
            "wrapped",
            org.astermail.android.mail.ratchet.QueuedSendOwnerChangedException("kchaos@aster.cx"),
        )
        assertFalse(is_permanent_send_failure_cause(err))
    }

    @Test
    fun `an unreadable pin store makes a required send retry later`() = runTest {
        val passphrase = "unreadable pin passphrase".toCharArray()
        outside_key(passphrase)
        val guarded = required_encryption_send_repo(UnreadableExternalKeyPins())

        val err = send_to_pinned_recipient(guarded).exceptionOrNull()

        assertTrue(err.toString(), err is ExternalKeyPinUnavailableException)
        assertFalse(is_permanent_send_failure_cause(err))
        assertEquals(SendFailureReason.ENCRYPTION, send_failure_reason_for(err))
        coVerify(exactly = 0) { send_api.send_external(any()) }
    }

    @Test
    fun `an unreadable pin store never blocks an opportunistic send`() = runTest {
        val passphrase = "opportunistic pin passphrase".toCharArray()
        outside_key(passphrase)
        val guarded = required_encryption_send_repo(UnreadableExternalKeyPins(), required = false)

        val changes = guarded.verified_external_key_fingerprint_changes(listOf("pin@outside.example"))
        val result = send_to_pinned_recipient(guarded)

        assertEquals(emptyList<RecipientKeyChange>(), changes.getOrNull())
        assertTrue(result.exceptionOrNull()?.toString(), result.isSuccess)
        val request = slot<org.astermail.android.api.send.ExternalSendRequest>()
        coVerify(exactly = 1) { send_api.send_external(capture(request)) }
        assertTrue(request.captured.external_pgp_bodies.isNullOrEmpty())
    }

    @Test
    fun `a first use pin that fails to save makes a required send retry later`() = runTest {
        val passphrase = "unsaved pin passphrase".toCharArray()
        outside_key(passphrase)
        val pins = WriteFailingExternalKeyPins()
        val guarded = required_encryption_send_repo(pins)

        val err = send_to_pinned_recipient(guarded).exceptionOrNull()

        assertTrue(err.toString(), err is ExternalKeyPinUnavailableException)
        assertEquals(1, pins.pin_attempts)
        coVerify(exactly = 0) { send_api.send_external(any()) }
    }

    @Test
    fun `an opportunistic send with no saved key sends without a copy and saves nothing`() = runTest {
        val passphrase = "unsaved opportunistic passphrase".toCharArray()
        outside_key(passphrase)
        val pins = WriteFailingExternalKeyPins()
        val guarded = required_encryption_send_repo(pins, required = false)

        val result = send_to_pinned_recipient(guarded)

        assertTrue(result.exceptionOrNull()?.toString(), result.isSuccess)
        assertEquals(0, pins.pin_attempts)
        val request = slot<org.astermail.android.api.send.ExternalSendRequest>()
        coVerify(exactly = 1) { send_api.send_external(capture(request)) }
        assertTrue(request.captured.external_pgp_bodies.isNullOrEmpty())
    }

    @Test
    fun `an opportunistic send encrypts only after the key is saved`() = runTest {
        val passphrase = "retried pin passphrase".toCharArray()
        val key = outside_key(passphrase)
        val pins = WriteFailingExternalKeyPins(failures = 0)
        val guarded = required_encryption_send_repo(pins, required = false, encrypt_by_default = true)
        val fingerprint = org.astermail.android.crypto.ExternalPgpKeyCodec.normalize_fingerprint(
            org.astermail.android.crypto.pgp_key_fingerprint(key.armored_public_key)!!,
        )

        val first = send_to_pinned_recipient(guarded)
        assertEquals(0, pins.pin_attempts)
        assertTrue(pins.pin("user_1", "pin@outside.example", fingerprint))
        val second = send_to_pinned_recipient(guarded)

        assertTrue(first.exceptionOrNull()?.toString(), first.isSuccess)
        assertTrue(second.exceptionOrNull()?.toString(), second.isSuccess)
        assertEquals(1, pins.pin_attempts)
        val requests = mutableListOf<org.astermail.android.api.send.ExternalSendRequest>()
        coVerify(exactly = 2) { send_api.send_external(capture(requests)) }
        assertTrue(requests[0].external_pgp_bodies.isNullOrEmpty())
        assertTrue(requests[1].external_pgp_bodies.orEmpty().containsKey("pin@outside.example"))
    }

    @Test
    fun `a required send after a failed first pin tries the pin again`() = runTest {
        val passphrase = "required retry passphrase".toCharArray()
        outside_key(passphrase)
        val pins = WriteFailingExternalKeyPins(failures = 1)
        val guarded = required_encryption_send_repo(pins)

        val first = send_to_pinned_recipient(guarded).exceptionOrNull()
        val second = send_to_pinned_recipient(guarded)

        assertTrue(first.toString(), first is ExternalKeyPinUnavailableException)
        assertTrue(second.exceptionOrNull()?.toString(), second.isSuccess)
        assertEquals(2, pins.pin_attempts)
        val request = slot<org.astermail.android.api.send.ExternalSendRequest>()
        coVerify(exactly = 1) { send_api.send_external(capture(request)) }
        assertTrue(request.captured.external_pgp_bodies.orEmpty().containsKey("pin@outside.example"))
    }

    @Test
    fun `a required retry pins the key served on the retry and refuses a later change`() = runTest {
        val first_key = outside_key("required first key passphrase".toCharArray())
        val pins = WriteFailingExternalKeyPins(failures = 1)
        val guarded = required_encryption_send_repo(pins)

        val first = send_to_pinned_recipient(guarded).exceptionOrNull()
        val second_key = outside_key("required second key passphrase".toCharArray())
        val second = send_to_pinned_recipient(guarded)

        assertTrue(first.toString(), first is ExternalKeyPinUnavailableException)
        assertTrue(second.exceptionOrNull()?.toString(), second.isSuccess)
        assertEquals(
            org.astermail.android.crypto.ExternalPgpKeyCodec.normalize_fingerprint(
                org.astermail.android.crypto.pgp_key_fingerprint(second_key.armored_public_key)!!,
            ),
            pins.read("user_1", "pin@outside.example").fingerprint,
        )

        coEvery { keys_api.discover_external_keys_batch(any()) } returns listOf(
            org.astermail.android.api.keys.ExternalKeyInfo(
                email = "pin@outside.example",
                found = true,
                public_key = first_key.armored_public_key,
                source = "wkd",
                will_encrypt = true,
            ),
        )
        val third = send_to_pinned_recipient(guarded).exceptionOrNull()

        assertTrue(third.toString(), third is ExternalKeyChangedException)
        coVerify(exactly = 1) { send_api.send_external(any()) }
    }

    @Test
    fun `confirming a key after its pin failed to save allows the required send`() = runTest {
        val passphrase = "confirmed unsaved passphrase".toCharArray()
        val key = outside_key(passphrase)
        val guarded = required_encryption_send_repo(WriteFailingExternalKeyPins())
        val fingerprint = org.astermail.android.crypto.ExternalPgpKeyCodec.normalize_fingerprint(
            org.astermail.android.crypto.pgp_key_fingerprint(key.armored_public_key)!!,
        )

        val failed = send_to_pinned_recipient(guarded).exceptionOrNull()
        assertTrue(failed.toString(), failed is ExternalKeyPinUnavailableException)
        val changes = guarded.verified_external_key_fingerprint_changes(listOf("pin@outside.example")).getOrNull()
        assertEquals(
            listOf(RecipientKeyChange("pin@outside.example", ExternalKeyPinRule.UNREADABLE_PRIOR, fingerprint)),
            changes,
        )
        assertTrue(guarded.acknowledge_external_key_fingerprint_change(changes!!.single(), "draft-2"))

        val sent = send_to_pinned_recipient(guarded, "draft-2")

        assertTrue(sent.exceptionOrNull()?.toString(), sent.isSuccess)
        val request = slot<org.astermail.android.api.send.ExternalSendRequest>()
        coVerify(exactly = 1) { send_api.send_external(capture(request)) }
        assertTrue(request.captured.external_pgp_bodies.orEmpty().containsKey("pin@outside.example"))
    }

    @Test
    fun `confirming a key while the pin store is unreadable allows exactly one required send`() = runTest {
        val passphrase = "acknowledged pin passphrase".toCharArray()
        val key = outside_key(passphrase)
        val pins = UnreadableExternalKeyPins()
        val guarded = required_encryption_send_repo(pins)
        val fingerprint = org.astermail.android.crypto.ExternalPgpKeyCodec.normalize_fingerprint(
            org.astermail.android.crypto.pgp_key_fingerprint(key.armored_public_key)!!,
        )

        val before = guarded.verified_external_key_fingerprint_changes(listOf("pin@outside.example")).getOrNull()
        assertEquals(
            listOf(RecipientKeyChange("pin@outside.example", ExternalKeyPinRule.UNREADABLE_PRIOR, fingerprint)),
            before,
        )
        assertTrue(guarded.acknowledge_external_key_fingerprint_change(before!!.single(), "draft-1"))
        assertEquals(1, pins.pin_attempts)
        val after = guarded.verified_external_key_fingerprint_changes(
            listOf("pin@outside.example"),
            ack_scope = "draft-1",
        ).getOrNull()
        assertEquals(emptyList<RecipientKeyChange>(), after)

        val first = send_to_pinned_recipient(guarded, "draft-1")
        val second = send_to_pinned_recipient(guarded, "draft-1").exceptionOrNull()

        assertTrue(first.exceptionOrNull()?.toString(), first.isSuccess)
        val request = slot<org.astermail.android.api.send.ExternalSendRequest>()
        coVerify(exactly = 1) { send_api.send_external(capture(request)) }
        val plain = org.astermail.android.crypto.PgpDecryptor.decrypt(
            request.captured.external_pgp_bodies!!.getValue("pin@outside.example"),
            key.armored_private_key,
            passphrase,
        )
        assertTrue(plain.orEmpty().contains("Pin check"))
        assertTrue(second.toString(), second is ExternalKeyPinUnavailableException)
    }

    @Test
    fun `required encryption sends outside mail encrypted to every discovered key`() = runTest {
        val passphrase = "key check passphrase".toCharArray()
        val curve = org.astermail.android.crypto.PgpKeyGenerator.generate("Wkd", "wkd@outside.example", passphrase)
        val rsa = org.astermail.android.crypto.TestRsaKeys.generate("Keyserver <rsa@outside.example>", passphrase)
        coEvery { keys_api.discover_external_keys_batch(any()) } returns listOf(
            org.astermail.android.api.keys.ExternalKeyInfo(
                email = "wkd@outside.example",
                found = true,
                public_key = curve.armored_public_key,
                source = "wkd",
                will_encrypt = true,
            ),
            org.astermail.android.api.keys.ExternalKeyInfo(
                email = "rsa@outside.example",
                found = true,
                public_key = rsa.armored_public_key,
                source = "keyserver",
                will_encrypt = true,
            ),
        )
        val guarded = required_encryption_send_repo()

        val result = guarded.send_email(
            to = listOf("wkd@outside.example"),
            cc = listOf("rsa@outside.example"),
            subject = "Key check",
            body_html = "<p>Hello over PGP</p>",
            sender_email = "me@astermail.org",
        )

        assertTrue(result.exceptionOrNull()?.toString(), result.isSuccess)
        val request = slot<org.astermail.android.api.send.ExternalSendRequest>()
        coVerify(exactly = 1) { send_api.send_external(capture(request)) }
        val copies = request.captured.external_pgp_bodies
        assertEquals(setOf("wkd@outside.example", "rsa@outside.example"), copies?.keys)
        val curve_plain = org.astermail.android.crypto.PgpDecryptor.decrypt(
            copies!!.getValue("wkd@outside.example"),
            curve.armored_private_key,
            passphrase,
        )
        val rsa_plain = org.astermail.android.crypto.PgpDecryptor.decrypt(
            copies.getValue("rsa@outside.example"),
            rsa.armored_private_key,
            passphrase,
        )
        assertTrue(curve_plain.orEmpty().contains("Key check"))
        assertTrue(rsa_plain.orEmpty().contains("Key check"))
        assertTrue(request.captured.attachments.isEmpty())
    }

    private fun open_sent_envelope(ciphertext: String, nonce: String): org.json.JSONObject {
        val key = java.security.MessageDigest.getInstance("SHA-256")
            .digest("test_identity_keyastermail-envelope-v1".toByteArray(Charsets.UTF_8))
        val plain = org.astermail.android.crypto.AesGcm.decrypt(
            key,
            java.util.Base64.getDecoder().decode(nonce),
            java.util.Base64.getDecoder().decode(ciphertext),
        )
        return org.json.JSONObject(String(plain, Charsets.UTF_8))
    }

    @Test
    fun `an outside send keeps the file list with the sent copy`() = runTest {
        val passphrase = "pw".toCharArray()
        outside_key(passphrase)
        val guarded = required_encryption_send_repo()
        val uploaded = mutableListOf<org.astermail.android.api.mail.CreateAttachmentRequestBody>()
        coEvery { mail_api.create_attachment("m1", capture(uploaded)) } returns mockk(relaxed = true)
        val request = slot<org.astermail.android.api.send.ExternalSendRequest>()

        val result = guarded.send_email(
            to = listOf("pin@outside.example"),
            subject = "Files",
            body_html = "<p>files</p>",
            sender_email = "me@astermail.org",
            attachments = listOf(
                org.astermail.android.api.send.ExternalAttachmentPayload(
                    data = java.util.Base64.getEncoder().encodeToString("contents".toByteArray()),
                    filename = "report.pdf",
                    content_type = "application/pdf",
                    size_bytes = 8,
                ),
            ),
        )

        assertTrue(result.exceptionOrNull()?.toString(), result.isSuccess)
        coVerify(exactly = 1) { send_api.send_external(capture(request)) }
        val envelope = open_sent_envelope(request.captured.encrypted_envelope!!, request.captured.envelope_nonce!!)
        val listed = envelope.getJSONArray("attachment_manifest")
        assertEquals(1, listed.length())
        assertEquals("report.pdf", listed.getJSONObject(0).getString("filename"))
        val meta = uploaded.single().encrypted_meta
        val stored = open_sent_envelope(meta, uploaded.single().meta_nonce)
        assertEquals(stored.getString("session_key"), listed.getJSONObject(0).getString("key"))
    }

    @Test
    fun `sending again with the same id repeats the file keys of the sent copy`() = runTest {
        outside_key("pw".toCharArray())
        val guarded = required_encryption_send_repo()
        guarded.outbox_file_cipher_override = OutboxFileCipher { outbox_row_key.copyOf() }
        val uploaded = mutableListOf<org.astermail.android.api.mail.CreateAttachmentRequestBody>()
        coEvery { mail_api.create_attachment("m1", capture(uploaded)) } returns mockk(relaxed = true)
        val requests = mutableListOf<org.astermail.android.api.send.ExternalSendRequest>()
        var attempts = 0
        coEvery { send_api.send_external(capture(requests)) } answers {
            attempts++
            if (attempts == 1) throw java.io.IOException("offline")
            org.astermail.android.api.send.ExternalSendResponse(success = true, mail_item_id = "m1")
        }

        suspend fun send(client_send_id: String, contents: String = "contents") = guarded.send_email(
            to = listOf("pin@outside.example"),
            subject = "Files",
            body_html = "<p>files</p>",
            sender_email = "me@astermail.org",
            client_send_id = client_send_id,
            attachments = listOf(
                org.astermail.android.api.send.ExternalAttachmentPayload(
                    data = java.util.Base64.getEncoder().encodeToString(contents.toByteArray()),
                    filename = "report.pdf",
                    content_type = "application/pdf",
                    size_bytes = contents.length.toLong(),
                ),
            ),
        )

        val first_id = "11111111-1111-4111-8111-111111111111"
        val second_id = "22222222-2222-4222-8222-222222222222"
        assertTrue(send(first_id).isFailure)
        val results = listOf(send(first_id), send(second_id), send(first_id, "edited"))

        for (result in results) assertTrue(result.exceptionOrNull()?.toString(), result.isSuccess)
        val listed = requests.map { request ->
            open_sent_envelope(request.encrypted_envelope!!, request.envelope_nonce!!)
                .getJSONArray("attachment_manifest").getJSONObject(0).getString("key")
        }
        val stored = uploaded.map { open_sent_envelope(it.encrypted_meta, it.meta_nonce).getString("session_key") }
        assertEquals(4, listed.size)
        assertEquals(listed.drop(1), stored)
        assertEquals(listed[0], stored[0])
        assertEquals(3, listed.toSet().size)
    }

    @Test
    fun `required encryption refuses outside mail when a recipient has no key`() = runTest {
        coEvery { keys_api.discover_external_keys_batch(any()) } returns listOf(
            org.astermail.android.api.keys.ExternalKeyInfo(
                email = "keyed@outside.example",
                found = true,
                public_key = "-----BEGIN PGP PUBLIC KEY BLOCK-----",
                will_encrypt = true,
            ),
            org.astermail.android.api.keys.ExternalKeyInfo(email = "bare@outside.example", found = false),
        )
        val guarded = required_encryption_send_repo()

        val outside_only = guarded.send_email(
            to = listOf("keyed@outside.example", "bare@outside.example"),
            subject = "Hi",
            body_html = "<p>hi</p>",
        )
        val mixed = guarded.send_email(
            to = listOf("friend@astermail.org"),
            bcc = listOf("bare@outside.example"),
            subject = "Hi",
            body_html = "<p>hi</p>",
        )

        assertTrue(outside_only.exceptionOrNull() is EncryptionRequiredException)
        assertTrue(mixed.exceptionOrNull() is EncryptionRequiredException)
        verify { context.getString(org.astermail.android.R.string.send_requires_encryption_missing_key, "bare@outside.example") }
        coVerify(exactly = 0) { send_api.send_external(any()) }
        coVerify(exactly = 0) { send_api.queue_email(any()) }
    }

    @Test
    fun `required encryption still refuses an expiring outside message`() = runTest {
        val guarded = required_encryption_send_repo()

        val result = guarded.send_email(
            to = listOf("friend@outside.example"),
            subject = "Hi",
            body_html = "<p>hi</p>",
            expires_at = "2030-01-01T00:00:00Z",
        )

        assertTrue(result.exceptionOrNull() is EncryptionRequiredException)
        coVerify(exactly = 0) { keys_api.discover_external_keys_batch(any()) }
        coVerify(exactly = 0) { send_api.send_external(any()) }
    }

    @After
    fun teardown() {
        unmockkStatic(Base64::class)
        io.mockk.unmockkObject(org.astermail.android.storage.SecurePrefs)
    }

    private fun fake_mail_item(
        id: String = "item_1",
        thread_token: String? = "thread_1",
        encrypted_envelope: String? = null,
        envelope_nonce: String? = null,
    ): MailItem = MailItem(
        id = id,
        item_type = "received",
        thread_token = thread_token,
        thread_message_count = 1,
        encrypted_envelope = encrypted_envelope,
        envelope_nonce = envelope_nonce,
        message_ts = "2026-04-26T10:00:00Z",
        created_at = "2026-04-26T10:00:00Z",
    )

    @Test
    fun `fetch_inbox returns decrypted inbox page`() = runTest {
        val items = listOf(fake_mail_item("i1"), fake_mail_item("i2"))
        coEvery { mail_api.list_messages(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns
            MailItemsListResponse(items = items, has_more = false, next_cursor = null, total = 2)

        val result = repo.fetch_inbox()
        assertTrue(result.isSuccess)

        val page = result.getOrThrow()
        assertEquals(2, page.items.size)
        assertFalse(page.has_more)
        assertNull(page.next_cursor)
    }

    @Test
    fun `fetch_inbox shows rows without an envelope at once and leaves the refill for later`() = runTest {
        coEvery { mail_api.list_messages(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns
            MailItemsListResponse(items = listOf(fake_mail_item("i1"), fake_mail_item("i2")), has_more = false, next_cursor = null, total = 2)

        val page = repo.fetch_inbox().getOrThrow()

        assertEquals(2, page.items.size)
        assertTrue(page.items.all { it.is_envelope_missing })
        coVerify(exactly = 0) { mail_api.batch_messages(any()) }
    }

    @Test
    fun `fetch_inbox fills missing envelopes inline only when asked`() = runTest {
        coEvery { mail_api.list_messages(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns
            MailItemsListResponse(items = listOf(fake_mail_item("i1")), has_more = false, next_cursor = null, total = 1)
        coEvery { mail_api.batch_messages(any()) } returns MailItemsListResponse()

        repo.fetch_inbox(backfill_envelopes = true).getOrThrow()

        coVerify(atLeast = 1) { mail_api.batch_messages(listOf("i1")) }
    }

    private val sent_moves_store = mockk<android.content.SharedPreferences>(relaxed = true)

    private fun support_sent_moves(supported: Boolean) {
        every { context.getSharedPreferences("aster_sent_moves", any()) } returns sent_moves_store
        every { sent_moves_store.getBoolean("user_1", false) } returns supported
    }

    private fun answer_lists(items: List<MailItem>) {
        coEvery { mail_api.list_messages(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns
            MailItemsListResponse(items = items, has_more = false, next_cursor = null, total = items.size)
    }

    @Test
    fun `the sent listing excludes moved mail only when the server supports it`() = runTest {
        answer_lists(emptyList())

        support_sent_moves(false)
        repo.fetch_sent().getOrThrow()
        assertNull(repo.folder_to_bulk_scope("sent").exclude_moved_sent)
        coVerify(exactly = 0) { mail_api.list_messages(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), exclude_moved_sent = true) }

        support_sent_moves(true)
        repo.fetch_sent().getOrThrow()
        assertEquals(true, repo.folder_to_bulk_scope("sent").exclude_moved_sent)
        coVerify(exactly = 1) { mail_api.list_messages(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), exclude_moved_sent = true) }
    }

    @Test
    fun `a refreshed sent page drops moved mail and keeps older foldered mail`() = runTest {
        support_sent_moves(true)
        val folder = listOf(org.astermail.android.api.mail.MailItemLabel(folder_token = "work"))
        answer_lists(
            listOf(
                MailItem(id = "moved", item_type = "sent", labels = folder, moved_from_sent = true),
                MailItem(id = "older", item_type = "sent", labels = folder),
                MailItem(id = "removed", item_type = "sent", moved_from_sent = true),
            ),
        )

        val page = repo.fetch_sent().getOrThrow()

        assertEquals(listOf("older", "removed"), page.items.map { it.id })
    }

    @Test
    fun `the stats response sets and clears the sent move support flag`() = runTest {
        val prefs = mockk<android.content.SharedPreferences>(relaxed = true)
        val editor = mockk<android.content.SharedPreferences.Editor>(relaxed = true)
        every { context.getSharedPreferences("aster_sent_moves", any()) } returns prefs
        every { prefs.edit() } returns editor
        every { editor.putBoolean(any(), any()) } returns editor

        coEvery { mail_api.get_stats() } returns MailUserStatsResponse(sent_not_moved = 0)
        repo.get_stats().getOrThrow()
        verify { editor.putBoolean("user_1", true) }

        coEvery { mail_api.get_stats() } returns MailUserStatsResponse()
        repo.get_stats().getOrThrow()
        verify { editor.putBoolean("user_1", false) }
    }

    @Test
    fun `fetch_inbox plain inbox excludes archived trashed spam server-side`() = runTest {
        coEvery { mail_api.list_messages(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns
            MailItemsListResponse(items = emptyList(), has_more = false, next_cursor = null, total = 0)

        repo.fetch_inbox()

        coVerify {
            mail_api.list_messages(
                limit = any(),
                cursor = any(),
                offset = any(),
                item_type = any(),
                is_starred = any(),
                is_trashed = false,
                is_archived = false,
                is_spam = false,
                label_token = null,
                tag_token = null,
                group_by_thread = any(),
                is_snoozed = any(),
                routing_token = any(),
                order = any(),
                skip_total = any(),
                include_envelope = any(),
                pinned_first = true,
            )
        }
    }

    @Test
    fun `a list fetch without envelopes skips envelope backfill and marks rows for refill`() = runTest {
        coEvery { mail_api.list_messages(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns
            MailItemsListResponse(items = listOf(MailItem(id = "m1", item_type = "received")), has_more = false, next_cursor = null, total = 1)

        val page = repo.fetch_inbox(include_envelope = false).getOrThrow()

        assertTrue(page.items.single().is_envelope_missing)
        coVerify(exactly = 1) {
            mail_api.list_messages(
                limit = any(),
                cursor = any(),
                offset = any(),
                item_type = any(),
                is_starred = any(),
                is_trashed = any(),
                is_archived = any(),
                is_spam = any(),
                label_token = any(),
                tag_token = any(),
                group_by_thread = any(),
                is_snoozed = any(),
                routing_token = any(),
                order = any(),
                skip_total = any(),
                include_envelope = false,
                pinned_first = any(),
            )
        }
        coVerify(exactly = 0) { mail_api.batch_messages(any()) }
    }

    @Test
    fun `fetch_inbox for label does not force archived filter`() = runTest {
        coEvery { mail_api.list_messages(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns
            MailItemsListResponse(items = emptyList(), has_more = false, next_cursor = null, total = 0)

        repo.fetch_inbox(label_token = "work")

        coVerify {
            mail_api.list_messages(
                limit = any(),
                cursor = any(),
                offset = any(),
                item_type = any(),
                is_starred = any(),
                is_trashed = false,
                is_archived = null,
                is_spam = null,
                label_token = "work",
                tag_token = any(),
                group_by_thread = any(),
                is_snoozed = any(),
                routing_token = any(),
                order = any(),
                skip_total = any(),
                include_envelope = any(),
                pinned_first = true,
            )
        }
    }

    @Test
    fun `fetch_inbox label scope paginates by offset and synthesizes next cursor`() = runTest {
        val items = listOf(fake_mail_item("i1"), fake_mail_item("i2"))
        coEvery { mail_api.list_messages(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns
            MailItemsListResponse(items = items, has_more = true, next_cursor = null, total = 185)

        val page = repo.fetch_inbox(label_token = "work", offset = 50).getOrThrow()

        assertTrue(page.has_more)
        assertEquals("52", page.next_cursor)
        coVerify {
            mail_api.list_messages(
                limit = any(),
                cursor = null,
                offset = 50,
                item_type = any(),
                is_starred = any(),
                is_trashed = any(),
                is_archived = any(),
                is_spam = any(),
                label_token = "work",
                tag_token = any(),
                group_by_thread = any(),
                is_snoozed = any(),
                routing_token = any(),
                order = any(),
                skip_total = any(),
                include_envelope = any(),
                pinned_first = true,
            )
        }
    }

    @Test
    fun `fetch_inbox with null envelope yields empty sender`() = runTest {
        val items = listOf(fake_mail_item("i1", encrypted_envelope = null))
        coEvery { mail_api.list_messages(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns
            MailItemsListResponse(items = items, has_more = false, next_cursor = null, total = 1)

        val result = repo.fetch_inbox()
        val item = result.getOrThrow().items[0]

        assertEquals("", item.sender_name)
        assertEquals("", item.sender_email)
        assertEquals("", item.subject)
    }

    @Test
    fun `fetch_inbox propagates api errors`() = runTest {
        coEvery { mail_api.list_messages(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } throws
            RuntimeException("api down")

        val result = repo.fetch_inbox()
        assertTrue(result.isFailure)
        assertEquals("api down", result.exceptionOrNull()?.message)
    }

    @Test
    fun `fetch_sent delegates to list_messages with sent type`() = runTest {
        coEvery { mail_api.list_messages(any(), any(), any(), item_type = eq("sent"), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns
            MailItemsListResponse(items = emptyList(), has_more = false, next_cursor = null, total = 0)

        repo.fetch_sent()
        coVerify { mail_api.list_messages(any(), any(), any(), item_type = "sent", any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `fetch_drafts delegates with draft type`() = runTest {
        coEvery { mail_api.list_drafts(any(), any()) } returns
            org.astermail.android.api.mail.DraftsListResponse(items = emptyList(), next_cursor = null, has_more = false)

        repo.fetch_drafts()
        coVerify { mail_api.list_drafts(any(), any()) }
    }

    @Test
    fun `fetch_starred passes is_starred flag`() = runTest {
        coEvery { mail_api.list_messages(any(), any(), any(), any(), is_starred = eq(true), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns
            MailItemsListResponse(items = emptyList(), has_more = false, next_cursor = null, total = 0)

        repo.fetch_starred()
        coVerify { mail_api.list_messages(any(), any(), any(), any(), is_starred = true, any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `fetch_trash passes is_trashed flag`() = runTest {
        coEvery { mail_api.list_messages(any(), any(), any(), any(), any(), is_trashed = eq(true), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns
            MailItemsListResponse(items = emptyList(), has_more = false, next_cursor = null, total = 0)

        repo.fetch_trash()
        coVerify { mail_api.list_messages(any(), any(), any(), any(), any(), is_trashed = true, any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `fetch_spam passes is_spam flag`() = runTest {
        coEvery { mail_api.list_messages(any(), any(), any(), any(), any(), any(), any(), is_spam = eq(true), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns
            MailItemsListResponse(items = emptyList(), has_more = false, next_cursor = null, total = 0)

        repo.fetch_spam()
        coVerify { mail_api.list_messages(any(), any(), any(), any(), any(), any(), any(), is_spam = true, any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `fetch_archive passes is_archived flag`() = runTest {
        coEvery { mail_api.list_messages(any(), any(), any(), any(), any(), any(), is_archived = eq(true), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns
            MailItemsListResponse(items = emptyList(), has_more = false, next_cursor = null, total = 0)

        repo.fetch_archive()
        coVerify { mail_api.list_messages(any(), any(), any(), any(), any(), any(), is_archived = true, any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `folder fetches ask the server for pinned mail first`() = runTest {
        coEvery { mail_api.list_messages(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns
            MailItemsListResponse(items = emptyList(), has_more = false, next_cursor = null, total = 0)

        repo.fetch_starred()
        repo.fetch_trash()
        repo.fetch_spam()
        repo.fetch_archive()
        repo.fetch_snoozed()
        repo.fetch_sent()

        coVerify(exactly = 6) {
            mail_api.list_messages(
                limit = any(),
                cursor = any(),
                offset = any(),
                item_type = any(),
                is_starred = any(),
                is_trashed = any(),
                is_archived = any(),
                is_spam = any(),
                include_spam = any(),
                include_trash = any(),
                label_token = any(),
                tag_token = any(),
                group_by_thread = any(),
                is_snoozed = any(),
                routing_token = any(),
                order = any(),
                skip_total = any(),
                include_envelope = any(),
                direction = any(),
                pinned_first = true,
            )
        }
    }

    @Test
    fun `snooze_bulk sends 300 ids as three requests of at most 100`() = runTest {
        val sent = mutableListOf<List<String>>()
        coEvery { snooze_api.bulk_snooze(any()) } answers {
            val request = firstArg<org.astermail.android.api.snooze.BulkSnoozeRequest>()
            sent.add(request.mail_item_ids)
            org.astermail.android.api.snooze.BulkSnoozeResponse(snoozed_count = request.mail_item_ids.size)
        }
        val ids = (1..300).map { "id_$it" }

        val outcome = repo.snooze_bulk(ids, "2026-10-10T09:00:00Z").getOrThrow()

        assertEquals(listOf(100, 100, 100), sent.map { it.size })
        assertEquals(ids, sent.flatten())
        assertTrue(outcome.failed_ids.isEmpty())
        assertEquals(0, outcome.skipped)
        coVerify(exactly = 0) { snooze_api.snooze(any()) }
    }

    @Test
    fun `snooze_bulk reports the ids of a rejected chunk and keeps going`() = runTest {
        var call = 0
        coEvery { snooze_api.bulk_snooze(any()) } answers {
            call += 1
            if (call == 2) throw org.astermail.android.api.ApiError.PlanLimitExceeded("limit", "snoozed emails")
            val request = firstArg<org.astermail.android.api.snooze.BulkSnoozeRequest>()
            org.astermail.android.api.snooze.BulkSnoozeResponse(snoozed_count = request.mail_item_ids.size - 1)
        }
        val ids = (1..250).map { "id_$it" }

        val outcome = repo.snooze_bulk(ids, "2026-10-10T09:00:00Z").getOrThrow()

        assertEquals(3, call)
        assertEquals(ids.subList(100, 200).toSet(), outcome.failed_ids)
        assertEquals(2, outcome.skipped)
    }

    @Test
    fun `snooze_bulk fails on a transient error so the action can be retried`() = runTest {
        coEvery { snooze_api.bulk_snooze(any()) } throws java.io.IOException("offline")

        val result = repo.snooze_bulk(listOf("a", "b"), "2026-10-10T09:00:00Z")

        assertTrue(result.isFailure)
    }

    @Test
    fun `unsnooze_bulk sends 300 ids as three requests of at most 100`() = runTest {
        val sent = mutableListOf<List<String>>()
        coEvery { snooze_api.bulk_unsnooze(any()) } answers {
            val request = firstArg<org.astermail.android.api.snooze.BulkUnsnoozeRequest>()
            sent.add(request.mail_item_ids)
            org.astermail.android.api.snooze.BulkUnsnoozeResponse(unsnoozed_count = request.mail_item_ids.size)
        }
        var single_calls = 0
        coEvery { snooze_api.unsnooze_by_mail_item(any()) } answers { single_calls += 1 }
        val ids = (1..300).map { "id_$it" }

        val failed = repo.unsnooze_bulk(ids).getOrThrow()

        assertEquals(listOf(100, 100, 100), sent.map { it.size })
        assertEquals(ids, sent.flatten())
        assertTrue(failed.isEmpty())
        assertEquals(0, single_calls)
    }

    @Test
    fun `unsnooze_bulk falls back to one request per message when the server has no bulk route`() = runTest {
        var bulk_calls = 0
        coEvery { snooze_api.bulk_unsnooze(any()) } answers {
            bulk_calls += 1
            throw org.astermail.android.api.ApiError.NotFoundError
        }
        val single = mutableListOf<String>()
        coEvery { snooze_api.unsnooze_by_mail_item(any()) } answers {
            val id = firstArg<String>()
            if (id == "id_150") throw org.astermail.android.api.ApiError.ForbiddenError("locked", null)
            single.add(id)
        }
        val ids = (1..250).map { "id_$it" }

        val failed = repo.unsnooze_bulk(ids).getOrThrow()

        assertEquals(1, bulk_calls)
        assertEquals(ids - "id_150", single)
        assertEquals(setOf("id_150"), failed)
    }

    @Test
    fun `unsnooze_bulk reports the ids of a rejected chunk and keeps going`() = runTest {
        var call = 0
        coEvery { snooze_api.bulk_unsnooze(any()) } answers {
            call += 1
            if (call == 2) throw org.astermail.android.api.ApiError.ForbiddenError("locked", null)
            org.astermail.android.api.snooze.BulkUnsnoozeResponse(unsnoozed_count = 100)
        }
        val ids = (1..250).map { "id_$it" }

        val failed = repo.unsnooze_bulk(ids).getOrThrow()

        assertEquals(3, call)
        assertEquals(ids.subList(100, 200).toSet(), failed)
    }

    @Test
    fun `unsnooze_bulk fails on a transient error so the action can be retried`() = runTest {
        coEvery { snooze_api.bulk_unsnooze(any()) } throws java.io.IOException("offline")

        val result = repo.unsnooze_bulk(listOf("a", "b"))

        assertTrue(result.isFailure)
    }

    @Test
    fun `mark_read calls patch_metadata with is_read true`() = runTest {
        repo.mark_read("item_1", true)
        coVerify { mail_api.patch_metadata("item_1", PatchMetadataRequest(is_read = true)) }
    }

    @Test
    fun `mark_read false calls patch_metadata with is_read false`() = runTest {
        repo.mark_read("item_1", false)
        coVerify { mail_api.patch_metadata("item_1", PatchMetadataRequest(is_read = false)) }
    }

    @Test
    fun `toggle_star calls patch_metadata`() = runTest {
        repo.toggle_star("item_1", true)
        coVerify { mail_api.patch_metadata("item_1", PatchMetadataRequest(is_starred = true)) }
    }

    @Test
    fun `move_to_folder_bulk adds the destination label and drops the source label`() = runTest {
        coEvery { mail_api.bulk_add_label(any()) } returns BulkLabelResponse(status = "ok", affected = 1)
        coEvery { mail_api.bulk_remove_label(any()) } returns BulkLabelResponse(status = "ok", affected = 1)

        val failed = repo.move_to_folder_bulk(listOf("m1"), "bills", "myfeed")

        assertTrue(failed.isEmpty())
        coVerify { mail_api.bulk_add_label(BulkLabelRequest(ids = listOf("m1"), label_token = "bills", include_thread = true)) }
        coVerify { mail_api.bulk_remove_label(BulkLabelRequest(ids = listOf("m1"), label_token = "myfeed", include_thread = true)) }
    }

    @Test
    fun `move_to_folder_bulk from the inbox only adds the destination label`() = runTest {
        coEvery { mail_api.bulk_add_label(any()) } returns BulkLabelResponse(status = "ok", affected = 1)

        val failed = repo.move_to_folder_bulk(listOf("m1"), "bills", null)

        assertTrue(failed.isEmpty())
        coVerify { mail_api.bulk_add_label(BulkLabelRequest(ids = listOf("m1"), label_token = "bills", include_thread = true)) }
        coVerify(exactly = 0) { mail_api.bulk_remove_label(any()) }
    }

    @Test
    fun `move_to_folder_bulk keeps the source label when the destination fails`() = runTest {
        coEvery { mail_api.bulk_add_label(any()) } throws RuntimeException("boom")
        coEvery { mail_api.add_label_to_item(any(), any()) } throws RuntimeException("boom")

        val failed = repo.move_to_folder_bulk(listOf("m1"), "bills", "myfeed")

        assertEquals(setOf("m1"), failed)
        coVerify(exactly = 0) { mail_api.bulk_remove_label(any()) }
        coVerify(exactly = 0) { mail_api.remove_label_from_item(any(), any()) }
    }

    @Test
    fun `archive calls bulk_action with archive action`() = runTest {
        coEvery { mail_api.bulk_action(any()) } returns BulkScopeResponse(affected_count = 3)

        val result = repo.archive(listOf("a", "b", "c"))
        assertTrue(result.isSuccess)
        coVerify { mail_api.bulk_action(BulkScopeRequest(action = "archive", ids = listOf("a", "b", "c"))) }
    }

    @Test
    fun `trash calls bulk_action with trash action`() = runTest {
        coEvery { mail_api.bulk_action(any()) } returns BulkScopeResponse(affected_count = 2)

        repo.trash(listOf("x", "y"))
        coVerify { mail_api.bulk_action(BulkScopeRequest(action = "trash", ids = listOf("x", "y"))) }
    }

    @Test
    fun `custom label folder supports bulk scope`() {
        assertTrue(repo.folder_supports_bulk_scope("label:work_token"))
        assertTrue(repo.folder_supports_bulk_scope("inbox"))
        assertFalse(repo.folder_supports_bulk_scope("label:"))
        assertFalse(repo.folder_supports_bulk_scope("drafts"))
        assertFalse(repo.folder_supports_bulk_scope("scheduled"))
    }

    @Test
    fun `custom folder opened by its bare token supports bulk scope`() {
        assertTrue(repo.folder_supports_bulk_scope("4JB5b0fX1K/XLf+Q3RpcSg=="))
        assertEquals("4JB5b0fX1K/XLf+Q3RpcSg==", repo.folder_to_bulk_scope("4JB5b0fX1K/XLf+Q3RpcSg==").label_token)
        assertFalse(repo.folder_supports_bulk_scope("all"))
        assertFalse(repo.folder_supports_bulk_scope("all+spam"))
        assertFalse(repo.folder_supports_bulk_scope("not a token"))
        assertEquals(null, repo.folder_to_bulk_scope("spam").label_token)
        assertEquals(null, repo.folder_to_bulk_scope("sent").label_token)
    }

    @Test
    fun `unknown folders never fall back to an unscoped bulk filter`() {
        listOf("all", "all+spam", "drafts", "scheduled", "routing:alias_token", "label:", "tag:").forEach { folder ->
            assertTrue(folder, runCatching { repo.folder_to_bulk_scope(folder) }.isFailure)
        }
    }

    @Test
    fun `bulk_scope_action on a bare folder token scopes by that folder`() = runTest {
        coEvery { mail_api.bulk_action(any()) } returns BulkScopeResponse(affected_count = 306)

        val result = repo.bulk_scope_action("4JB5b0fX1K/XLf+Q3RpcSg==", "archive")

        assertEquals(306, result.getOrThrow().affected_count)
        coVerify {
            mail_api.bulk_action(
                BulkScopeRequest(
                    action = "archive",
                    scope = BulkScopeFilter(label_token = "4JB5b0fX1K/XLf+Q3RpcSg==", is_trashed = false, is_spam = false),
                ),
            )
        }
    }

    @Test
    fun `custom tag folder supports bulk scope`() {
        assertTrue(repo.folder_supports_bulk_scope("tag:work_token"))
        assertFalse(repo.folder_supports_bulk_scope("tag:"))
        assertFalse(repo.folder_supports_bulk_scope("routing:alias_token"))
    }

    @Test
    fun `bulk_scope_action on a tag folder scopes by tag token and excludes trash`() = runTest {
        coEvery { mail_api.bulk_action(any()) } returns BulkScopeResponse(affected_count = 86)

        val result = repo.bulk_scope_action("tag:work_token", "archive")

        assertEquals(86, result.getOrThrow().affected_count)
        coVerify {
            mail_api.bulk_action(
                BulkScopeRequest(
                    action = "archive",
                    scope = BulkScopeFilter(tag_token = "work_token", is_trashed = false, is_spam = false),
                ),
            )
        }
    }

    @Test
    fun `archive sends one batched metadata request instead of one per item`() = runTest {
        coEvery { mail_api.bulk_action(any()) } returns BulkScopeResponse(affected_count = 3)
        val captured = slot<BulkPatchMetadataRequest>()
        coEvery { mail_api.bulk_patch_metadata(capture(captured)) } returns
            BulkPatchMetadataResponse(success = true, updated_count = 3)

        repo.archive(listOf("a", "b", "c"))

        coVerify(exactly = 1) { mail_api.bulk_patch_metadata(any()) }
        coVerify(exactly = 0) { mail_api.patch_metadata(any(), any()) }
        assertEquals(listOf("a", "b", "c"), captured.captured.items.map { it.id })
        assertTrue(captured.captured.items.all { it.is_archived == true })
    }

    @Test
    fun `batched metadata splits into chunks of one hundred`() = runTest {
        coEvery { mail_api.bulk_action(any()) } returns BulkScopeResponse(affected_count = 250)
        val captured = mutableListOf<BulkPatchMetadataRequest>()
        coEvery { mail_api.bulk_patch_metadata(capture(captured)) } returns
            BulkPatchMetadataResponse(success = true, updated_count = 100)

        repo.archive((1..250).map { "item_$it" })

        assertEquals(listOf(100, 100, 50), captured.map { it.items.size })
    }

    @Test
    fun `a failed metadata batch falls back to per item patches`() = runTest {
        coEvery { mail_api.bulk_action(any()) } returns BulkScopeResponse(affected_count = 2)
        coEvery { mail_api.bulk_patch_metadata(any()) } throws RuntimeException("batch rejected")

        val result = repo.unarchive(listOf("a", "b"))

        assertTrue(result.isSuccess)
        coVerify(exactly = 1) { mail_api.patch_metadata("a", any()) }
        coVerify(exactly = 1) { mail_api.patch_metadata("b", any()) }
    }

    @Test
    fun `unarchive succeeds when the action lands and only the metadata mirror fails`() = runTest {
        coEvery { mail_api.bulk_action(any()) } returns BulkScopeResponse(affected_count = 2)
        coEvery { mail_api.bulk_patch_metadata(any()) } throws RuntimeException("batch rejected")
        coEvery { mail_api.patch_metadata(any(), any()) } throws RuntimeException("patch rejected")

        val result = repo.unarchive(listOf("a", "b"))

        assertTrue(result.isSuccess)
    }

    @Test
    fun `star_bulk batches the metadata patch for every selected item`() = runTest {
        val captured = slot<BulkPatchMetadataRequest>()
        coEvery { mail_api.bulk_patch_metadata(capture(captured)) } returns
            BulkPatchMetadataResponse(success = true, updated_count = 2)

        val result = repo.star_bulk(listOf("a", "b"), true)

        assertTrue(result.isSuccess)
        coVerify(exactly = 0) { mail_api.patch_metadata(any(), any()) }
        assertTrue(captured.captured.items.all { it.is_starred == true })
    }

    @Test
    fun `star_scope sends the star action scoped to the folder`() = runTest {
        coEvery { mail_api.bulk_action(any()) } returns BulkScopeResponse(affected_count = 4200)

        val result = repo.star_scope("inbox", true)

        assertEquals(4200, result.getOrThrow().affected_count)
        coVerify {
            mail_api.bulk_action(
                BulkScopeRequest(
                    action = "star",
                    scope = BulkScopeFilter(
                        item_type = "received",
                        is_archived = false,
                        is_trashed = false,
                        is_spam = false,
                        is_snoozed = false,
                    ),
                ),
            )
        }
    }

    @Test
    fun `inbox scope leaves archived spam trashed snoozed and filed mail alone`() = runTest {
        coEvery { mail_api.bulk_action(any()) } returns BulkScopeResponse(affected_count = 7)

        repo.bulk_scope_action("inbox", "trash")

        coVerify {
            mail_api.bulk_action(
                BulkScopeRequest(
                    action = "trash",
                    scope = BulkScopeFilter(
                        item_type = "received",
                        is_archived = false,
                        is_trashed = false,
                        is_spam = false,
                        is_snoozed = false,
                    ),
                ),
            )
        }
    }

    @Test
    fun `every scoped folder except trash and spam excludes trashed and spam mail`() {
        listOf("inbox", "sent", "starred", "archive", "snoozed", "label:a", "tag:b", "4JB5b0fX1K/XLf+Q3RpcSg==").forEach { folder ->
            val scope = repo.folder_to_bulk_scope(folder)
            assertEquals(folder, false, scope.is_trashed)
            assertEquals(folder, false, scope.is_spam)
        }
        assertEquals(true, repo.folder_to_bulk_scope("trash").is_trashed)
        assertEquals(true, repo.folder_to_bulk_scope("spam").is_spam)
    }

    @Test
    fun `id based scope actions split large selections under the request body limit`() = runTest {
        val captured = mutableListOf<BulkScopeRequest>()
        coEvery { mail_api.bulk_action(capture(captured)) } answers {
            BulkScopeResponse(affected_count = firstArg<BulkScopeRequest>().ids!!.size)
        }
        coEvery { mail_api.bulk_patch_metadata(any()) } returns
            BulkPatchMetadataResponse(success = true, updated_count = 0)

        val result = repo.restore_trash((1..2_500).map { "item_$it" })

        assertEquals(2_500, result.getOrThrow().affected_count)
        assertEquals(listOf(1_000, 1_000, 500), captured.map { it.ids!!.size })
        assertTrue(captured.all { it.action == "restore_trash" })
    }

    @Test
    fun `star_scope sends the unstar action when clearing stars`() = runTest {
        coEvery { mail_api.bulk_action(any()) } returns BulkScopeResponse(affected_count = 12)

        repo.star_scope("starred", false)

        coVerify {
            mail_api.bulk_action(
                BulkScopeRequest(
                    action = "unstar",
                    scope = BulkScopeFilter(is_starred = true, is_trashed = false, is_spam = false),
                ),
            )
        }
    }

    @Test
    fun `add_label_bulk chunks ids and reports no failures on success`() = runTest {
        val captured = mutableListOf<BulkLabelRequest>()
        coEvery { mail_api.bulk_add_label(capture(captured)) } returns BulkLabelResponse("ok", 100)

        val failed = repo.add_label_bulk((1..150).map { "item_$it" }, "work_token")

        assertTrue(failed.isEmpty())
        assertEquals(listOf(100, 50), captured.map { it.ids.size })
        assertTrue(captured.all { it.label_token == "work_token" })
        assertTrue(captured.all { it.include_thread })
    }

    @Test
    fun `move_to_folder_bulk moves single messages when conversations are off`() = runTest {
        coEvery { mail_api.bulk_add_label(any()) } returns BulkLabelResponse(status = "ok", affected = 1)
        coEvery { mail_api.bulk_remove_label(any()) } returns BulkLabelResponse(status = "ok", affected = 1)
        repo.set_conversation_grouping(false)

        val failed = repo.move_to_folder_bulk(listOf("m1"), "bills", "myfeed")

        assertTrue(failed.isEmpty())
        coVerify { mail_api.bulk_add_label(BulkLabelRequest(ids = listOf("m1"), label_token = "bills", include_thread = false)) }
        coVerify { mail_api.bulk_remove_label(BulkLabelRequest(ids = listOf("m1"), label_token = "myfeed", include_thread = false)) }
    }

    @Test
    fun `add_label_bulk can name single messages while conversations are on`() = runTest {
        coEvery { mail_api.bulk_add_label(any()) } returns BulkLabelResponse(status = "ok", affected = 1)

        repo.add_label_bulk(listOf("m1"), "bills", true, false)

        coVerify { mail_api.bulk_add_label(BulkLabelRequest(ids = listOf("m1"), label_token = "bills", include_thread = false, moved_from_sent = true)) }
    }

    @Test
    fun `remove_label_bulk covers the whole conversation by default`() = runTest {
        val captured = mutableListOf<BulkLabelRequest>()
        coEvery { mail_api.bulk_remove_label(capture(captured)) } returns BulkLabelResponse("ok", 1)

        val failed = repo.remove_label_bulk(listOf("m1"), "bills")

        assertTrue(failed.isEmpty())
        assertEquals(listOf(true), captured.map { it.include_thread })
    }

    @Test
    fun `add_label_bulk falls back per item and reports the ids that failed`() = runTest {
        coEvery { mail_api.bulk_add_label(any()) } throws RuntimeException("bulk unavailable")
        coEvery { mail_api.add_label_to_item("b", any()) } throws RuntimeException("nope")

        val failed = repo.add_label_bulk(listOf("a", "b"), "work_token")

        assertEquals(setOf("b"), failed)
        coVerify(exactly = 1) { mail_api.add_label_to_item("a", "work_token") }
    }

    @Test
    fun `add_tag_bulk falls back per item and reports the ids that failed`() = runTest {
        coEvery { mail_api.bulk_add_tag(any()) } throws RuntimeException("bulk unavailable")
        coEvery { mail_api.add_tag_to_item("y", any()) } throws RuntimeException("nope")

        val failed = repo.add_tag_bulk(listOf("x", "y"), "tag_token")

        assertEquals(setOf("y"), failed)
        coVerify(exactly = 1) { mail_api.add_tag_to_item("x", "tag_token") }
    }

    @Test
    fun `mark_all_read_scope on a tag folder scopes by tag token`() = runTest {
        coEvery { mail_api.bulk_action(any()) } returns BulkScopeResponse(affected_count = 9)

        repo.mark_all_read_scope("tag:work_token")

        coVerify {
            mail_api.bulk_action(
                BulkScopeRequest(
                    action = "mark_read",
                    scope = BulkScopeFilter(tag_token = "work_token", is_trashed = false, is_spam = false),
                ),
            )
        }
    }

    @Test
    fun `bulk_scope_action on a label folder scopes by label token and excludes trash`() = runTest {
        coEvery { mail_api.bulk_action(any()) } returns BulkScopeResponse(affected_count = 180)

        val result = repo.bulk_scope_action("label:work_token", "trash")

        assertEquals(180, result.getOrThrow().affected_count)
        coVerify {
            mail_api.bulk_action(
                BulkScopeRequest(
                    action = "trash",
                    scope = BulkScopeFilter(label_token = "work_token", is_trashed = false, is_spam = false),
                ),
            )
        }
    }

    @Test
    fun `mark_all_read_scope on a label folder scopes by label token`() = runTest {
        coEvery { mail_api.bulk_action(any()) } returns BulkScopeResponse(affected_count = 12)

        repo.mark_all_read_scope("label:work_token")

        coVerify {
            mail_api.bulk_action(
                BulkScopeRequest(
                    action = "mark_read",
                    scope = BulkScopeFilter(label_token = "work_token", is_trashed = false, is_spam = false),
                ),
            )
        }
    }

    @Test
    fun `mark_spam calls bulk_action with mark_spam action`() = runTest {
        coEvery { mail_api.bulk_action(any()) } returns BulkScopeResponse(affected_count = 1)

        repo.mark_spam(listOf("s1"))
        coVerify { mail_api.bulk_action(BulkScopeRequest(action = "mark_spam", ids = listOf("s1"))) }
    }

    @Test
    fun `mark_read_bulk calls bulk_action with mark_read action`() = runTest {
        coEvery { mail_api.bulk_action(any()) } returns BulkScopeResponse(affected_count = 5)

        repo.mark_read_bulk(listOf("a", "b", "c", "d", "e"))
        coVerify { mail_api.bulk_action(BulkScopeRequest(action = "mark_read", ids = listOf("a", "b", "c", "d", "e"))) }
    }

    @Test
    fun `delete_permanent calls api delete`() = runTest {
        repo.delete_permanent("item_1")
        coVerify { mail_api.delete_permanent("item_1") }
    }

    @Test
    fun `get_stats returns stats`() = runTest {
        val stats = MailUserStatsResponse(
            total_items = 100,
            unread = 17,
            starred = 5,
        )
        coEvery { mail_api.get_stats() } returns stats

        val result = repo.get_stats()
        assertTrue(result.isSuccess)
        assertEquals(17, result.getOrThrow().unread)
    }

    @Test
    fun `fetch_all_for_search pages through results`() = runTest {
        val page1_items = (1..50).map { fake_mail_item("page1_$it") }
        val page2_items = (1..10).map { fake_mail_item("page2_$it") }

        coEvery {
            mail_api.list_messages(limit = 200, cursor = isNull(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
        } returns MailItemsListResponse(page1_items, has_more = true, next_cursor = "c1", total = 60)

        coEvery {
            mail_api.list_messages(limit = 200, cursor = eq("c1"), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
        } returns MailItemsListResponse(page2_items, has_more = false, next_cursor = null, total = 60)

        val result = repo.fetch_all_for_search()
        assertTrue(result.isSuccess)
        assertEquals(60, result.getOrThrow().size)
    }

    @Test
    fun `fetch_all_for_search reads every folder and keeps received mail only`() = runTest {
        coEvery {
            mail_api.list_messages(
                limit = any(),
                cursor = any(),
                item_type = any(),
                is_trashed = any(),
                is_archived = any(),
                is_spam = any(),
                skip_total = any(),
            )
        } returns MailItemsListResponse(emptyList(), has_more = false, next_cursor = null, total = 0)
        coEvery {
            mail_api.list_messages(
                limit = any(),
                cursor = any(),
                item_type = "all",
                is_trashed = any(),
                is_archived = any(),
                is_spam = any(),
                skip_total = any(),
            )
        } returns MailItemsListResponse(
            listOf(fake_mail_item("filed_1"), fake_mail_item("sent_1").copy(item_type = "sent")),
            has_more = false,
            next_cursor = null,
            total = 2,
        )

        val result = repo.fetch_all_for_search()

        assertEquals(listOf("filed_1"), result.getOrThrow().map { it.id })
    }

    @Test
    fun `fetch_all_for_search stops at max_pages`() = runTest {
        val page1_items = (1..50).map { fake_mail_item("p1_$it") }
        val page2_items = (1..50).map { fake_mail_item("p2_$it") }
        coEvery {
            mail_api.list_messages(any(), cursor = isNull(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
        } returns MailItemsListResponse(page1_items, has_more = true, next_cursor = "next", total = 1000)
        coEvery {
            mail_api.list_messages(any(), cursor = eq("next"), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
        } returns MailItemsListResponse(page2_items, has_more = true, next_cursor = "next2", total = 1000)

        val result = repo.fetch_all_for_search(max_pages = 2)
        assertTrue(result.isSuccess)
        assertEquals(100, result.getOrThrow().size)
    }

    @Test
    fun `fetch_inbox with cursor passes cursor to api`() = runTest {
        coEvery { mail_api.list_messages(any(), cursor = eq("my_cursor"), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns
            MailItemsListResponse(items = emptyList(), has_more = false, next_cursor = null, total = 0)

        repo.fetch_inbox(cursor = "my_cursor")
        coVerify { mail_api.list_messages(any(), cursor = "my_cursor", any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `fetch_inbox with label_token passes it to api`() = runTest {
        coEvery { mail_api.list_messages(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), label_token = eq("lbl_abc"), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns
            MailItemsListResponse(items = emptyList(), has_more = false, next_cursor = null, total = 0)

        repo.fetch_inbox(label_token = "lbl_abc")
        coVerify { mail_api.list_messages(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), label_token = "lbl_abc", any(), any(), any(), any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `inbox item with metadata extracts flags`() = runTest {
        val item = MailItem(
            id = "flagged",
            item_type = "received",
            encrypted_envelope = null,
            envelope_nonce = null,
            message_ts = "2026-04-26T10:00:00Z",
            created_at = "2026-04-26T10:00:00Z",
            metadata = MailItemMetadata(
                is_read = true,
                is_starred = true,
                is_trashed = false,
                is_archived = true,
                is_spam = false,
                has_attachments = true,
            ),
        )
        coEvery { mail_api.list_messages(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns
            MailItemsListResponse(items = listOf(item), has_more = false, next_cursor = null, total = 1)

        val result = repo.fetch_inbox()
        val inbox_item = result.getOrThrow().items[0]

        assertTrue(inbox_item.is_read)
        assertTrue(inbox_item.is_starred)
        assertFalse(inbox_item.is_trashed)
        assertTrue(inbox_item.is_archived)
        assertFalse(inbox_item.is_spam)
        assertTrue(inbox_item.has_attachments)
    }

    @Test
    fun `fetch_thread success returns decrypted messages`() = runTest {
        val thread_messages = listOf(
            ThreadMessageItem(
                id = "msg_1",
                item_type = "received",
                message_ts = "2026-04-26T10:00:00Z",
                created_at = "2026-04-26T10:00:00Z",
            ),
            ThreadMessageItem(
                id = "msg_2",
                item_type = "sent",
                message_ts = "2026-04-26T10:05:00Z",
                created_at = "2026-04-26T10:05:00Z",
            ),
        )
        coEvery { mail_api.get_thread_page("thread_abc", any()) } returns
            ThreadWithMessages(messages = thread_messages)

        val result = repo.fetch_thread("thread_abc")

        assertTrue(result.isSuccess)
        assertEquals(2, result.getOrThrow().size)
        assertEquals("msg_1", result.getOrThrow()[0].id)
        assertEquals("msg_2", result.getOrThrow()[1].id)
    }

    @Test
    fun `fetch_thread with multiple messages preserves order`() = runTest {
        val messages = (1..5).map { i ->
            ThreadMessageItem(
                id = "msg_$i",
                item_type = "received",
                message_ts = "2026-04-26T10:0${i}:00Z",
                created_at = "2026-04-26T10:0${i}:00Z",
            )
        }
        coEvery { mail_api.get_thread_page("thread_multi", any()) } returns
            ThreadWithMessages(messages = messages)

        val result = repo.fetch_thread("thread_multi")

        assertTrue(result.isSuccess)
        val decrypted = result.getOrThrow()
        assertEquals(5, decrypted.size)
        assertEquals("msg_1", decrypted[0].id)
        assertEquals("msg_5", decrypted[4].id)
    }

    @Test
    fun `fetch_thread error propagates`() = runTest {
        coEvery { mail_api.get_thread_page("bad_thread", any()) } throws
            RuntimeException("thread not found")

        val result = repo.fetch_thread("bad_thread")

        assertTrue(result.isFailure)
        assertEquals("thread not found", result.exceptionOrNull()?.message)
    }

    private fun paged_thread_item(n: Int) = ThreadMessageItem(
        id = "m_$n",
        item_type = "received",
        message_ts = java.time.Instant.ofEpochSecond(1_700_000_000L + n * 60L).toString(),
        created_at = java.time.Instant.ofEpochSecond(1_700_000_000L + n * 60L).toString(),
    )

    private fun paged_thread(total: Int) = org.astermail.android.api.mail.MailThread(
        thread_token = "long_thread",
        message_count = total,
        created_at = java.time.Instant.ofEpochSecond(1_700_000_000L + 60L).toString(),
        latest_ts = java.time.Instant.ofEpochSecond(1_700_000_000L + total * 60L).toString(),
    )

    private fun newest_page(total: Int, newest: Int, size: Int) = ThreadWithMessages(
        thread = paged_thread(total),
        messages = ((newest - size + 1).coerceAtLeast(1)..newest).map { paged_thread_item(it) },
        has_more = newest - size >= 1,
        next_cursor = if (newest - size >= 1) "before_${newest - size + 1}" else null,
    )

    @Test
    fun `opening a long thread requests only the newest page`() = runTest {
        coEvery { mail_api.get_thread_page("long_thread", 50, null, null) } returns newest_page(9366, 9366, 50)

        val result = repo.fetch_thread("long_thread").getOrThrow()

        assertEquals(50, result.size)
        assertEquals("m_9317", result.first().id)
        assertEquals("m_9366", result.last().id)
        assertTrue(repo.thread_has_more_messages("long_thread"))
        assertFalse(repo.thread_loads_newer_messages("long_thread"))
        coVerify(exactly = 1) { mail_api.get_thread_page(any(), any(), any(), any()) }
        coVerify(exactly = 0) { mail_api.get_thread_messages(any()) }
    }

    @Test
    fun `loading older passes the cursor and skips known messages`() = runTest {
        coEvery { mail_api.get_thread_page("long_thread", 50, null, null) } returns newest_page(9366, 9366, 50)
        coEvery { mail_api.get_thread_page("long_thread", 50, "before_9317", null) } returns newest_page(9366, 9317, 50)
        val opened = repo.fetch_thread("long_thread").getOrThrow()

        val older = repo.fetch_more_thread_messages("long_thread", opened.map { it.id }.toSet()).getOrThrow()

        assertEquals(49, older.size)
        assertEquals("m_9268", older.first().id)
        assertEquals("m_9316", older.last().id)
        val merged = merge_paged_messages(opened, older, loads_newer = false)
        assertEquals(99, merged.size)
        assertEquals(merged.map { it.id }.distinct(), merged.map { it.id })
        assertEquals("m_9268", merged.first().id)
        assertEquals("m_9366", merged.last().id)
        coVerify(exactly = 1) { mail_api.get_thread_page("long_thread", 50, "before_9317", null) }
    }

    @Test
    fun `the same older cursor is never fetched twice`() = runTest {
        coEvery { mail_api.get_thread_page("long_thread", 50, null, null) } returns newest_page(9366, 9366, 50)
        coEvery { mail_api.get_thread_page("long_thread", 50, "before_9317", null) } returns
            newest_page(9366, 9316, 50).copy(next_cursor = "before_9317")
        val opened = repo.fetch_thread("long_thread").getOrThrow()
        val known = opened.map { it.id }.toMutableSet()

        repeat(4) {
            known += repo.fetch_more_thread_messages("long_thread", known).getOrThrow().map { it.id }
        }

        assertFalse(repo.thread_has_more_messages("long_thread"))
        coVerify(exactly = 1) { mail_api.get_thread_page("long_thread", 50, "before_9317", null) }
        coVerify(exactly = 2) { mail_api.get_thread_page(any(), any(), any(), any()) }
    }

    @Test
    fun `a failed older page can be retried once more`() = runTest {
        coEvery { mail_api.get_thread_page("long_thread", 50, null, null) } returns newest_page(9366, 9366, 50)
        coEvery { mail_api.get_thread_page("long_thread", 50, "before_9317", null) } throws
            java.io.IOException("offline") andThen newest_page(9366, 9316, 50)
        val opened = repo.fetch_thread("long_thread").getOrThrow()
        val known = opened.map { it.id }.toSet()

        assertTrue(repo.fetch_more_thread_messages("long_thread", known).isFailure)
        assertEquals(50, repo.fetch_more_thread_messages("long_thread", known).getOrThrow().size)
        coVerify(exactly = 2) { mail_api.get_thread_page("long_thread", 50, "before_9317", null) }
    }

    @Test
    fun `a backend that ignores newest first pages forward without looping`() = runTest {
        val oldest = ThreadWithMessages(
            thread = paged_thread(9366),
            messages = (1..50).map { paged_thread_item(it) },
            has_more = true,
            next_cursor = "after_50",
        )
        coEvery { mail_api.get_thread_page("long_thread", 50, null, null) } returns oldest
        coEvery { mail_api.get_thread_page("long_thread", 50, null, "after_50") } returns oldest
        val opened = repo.fetch_thread("long_thread").getOrThrow()
        assertEquals("m_1", opened.first().id)
        assertTrue(repo.thread_loads_newer_messages("long_thread"))
        assertTrue(repo.thread_has_more_messages("long_thread"))
        val known = opened.map { it.id }.toSet()

        repeat(5) {
            assertTrue(repo.fetch_more_thread_messages("long_thread", known).getOrThrow().isEmpty())
        }

        assertFalse(repo.thread_has_more_messages("long_thread"))
        coVerify(exactly = 1) { mail_api.get_thread_page("long_thread", 50, null, "after_50") }
        coVerify(exactly = 0) { mail_api.get_thread_page("long_thread", any(), "after_50", any()) }
        coVerify(exactly = 2) { mail_api.get_thread_page(any(), any(), any(), any()) }
        coVerify(exactly = 0) { mail_api.get_thread_messages(any()) }
    }

    @Test
    fun `reopening a thread keeps a paged cursor only until it is reset`() = runTest {
        coEvery { mail_api.get_thread_page("long_thread", 50, null, null) } returns newest_page(9366, 9366, 50)
        coEvery { mail_api.get_thread_page("long_thread", 50, "before_9317", null) } returns newest_page(9366, 9316, 50)
        val opened = repo.fetch_thread("long_thread").getOrThrow()
        repo.fetch_more_thread_messages("long_thread", opened.map { it.id }.toSet()).getOrThrow()

        repo.fetch_thread("long_thread").getOrThrow()
        assertTrue(repo.thread_has_more_messages("long_thread"))
        repo.reset_thread_paging("long_thread")
        assertFalse(repo.thread_has_more_messages("long_thread"))
        repo.fetch_thread("long_thread").getOrThrow()
        assertTrue(repo.thread_has_more_messages("long_thread"))
    }

    @Test
    fun `fetch_single_message success returns decrypted item`() = runTest {
        val item = fake_mail_item("single_1", thread_token = "t_single")
        coEvery { mail_api.get_message("single_1") } returns item

        val result = repo.fetch_single_message("single_1")

        assertTrue(result.isSuccess)
        val inbox_item = result.getOrThrow()
        assertEquals("single_1", inbox_item.id)
        assertEquals("t_single", inbox_item.thread_token)
    }

    @Test
    fun `fetch_single_message error propagates`() = runTest {
        coEvery { mail_api.get_message("missing") } throws RuntimeException("404 not found")

        val result = repo.fetch_single_message("missing")

        assertTrue(result.isFailure)
        assertEquals("404 not found", result.exceptionOrNull()?.message)
    }

    @Test
    fun `send_email delegates to send_api`() = runTest {
        coEvery { send_api.send_simple(any()) } returns
            SimpleSendResponse(success = true, message = "ok", mail_item_id = "sent_1")
        every { session_key_store.get_identity_key() } returns "test_identity_key"
        every { session_key_store.has_ratchet_keys() } returns true
        coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any()) } returns "enc_ratchet_body"

        val result = repo.send_email(
            to = listOf("recipient@astermail.org"),
            subject = "Test",
            body_html = "<p>Hello</p>",
        )

        assertTrue(result.isSuccess)
        coVerify { send_api.send_simple(any()) }
    }

    @Test
    fun `client send id is the pending id only when it is a uuid`() {
        assertEquals(
            "7d4f2c1a-9b3e-4f6a-8c2d-1e5b7a9c3f80",
            client_send_id_for("7d4f2c1a-9b3e-4f6a-8c2d-1e5b7a9c3f80"),
        )
        assertEquals(null, client_send_id_for("pend_1"))
        assertEquals(null, client_send_id_for("1-1-1-1-1"))
    }

    @Test
    fun `send_email passes the client send id to an internal send`() = runTest {
        coEvery { send_api.send_simple(any()) } returns
            SimpleSendResponse(success = true, message = "ok", mail_item_id = "sent_1")
        every { session_key_store.get_identity_key() } returns "test_identity_key"
        every { session_key_store.has_ratchet_keys() } returns true
        coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any()) } returns "enc_ratchet_body"

        repo.send_email(
            to = listOf("recipient@astermail.org"),
            subject = "Test",
            body_html = "<p>Hello</p>",
            client_send_id = "7d4f2c1a-9b3e-4f6a-8c2d-1e5b7a9c3f80",
        )

        val request = slot<org.astermail.android.api.send.SimpleSendRequest>()
        coVerify(exactly = 1) { send_api.send_simple(capture(request)) }
        assertEquals("7d4f2c1a-9b3e-4f6a-8c2d-1e5b7a9c3f80", request.captured.client_send_id)
        assertNull(request.captured.priority)
    }

    @Test
    fun `send_email passes a chosen priority to an internal send`() = runTest {
        coEvery { send_api.send_simple(any()) } returns
            SimpleSendResponse(success = true, message = "ok", mail_item_id = "sent_1")
        every { session_key_store.get_identity_key() } returns "test_identity_key"
        every { session_key_store.has_ratchet_keys() } returns true
        coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any()) } returns "enc_ratchet_body"

        repo.send_email(
            to = listOf("recipient@astermail.org"),
            subject = "Test",
            body_html = "<p>Hello</p>",
            priority = "high",
        )

        val request = slot<org.astermail.android.api.send.SimpleSendRequest>()
        coVerify(exactly = 1) { send_api.send_simple(capture(request)) }
        assertEquals("high", request.captured.priority)
    }

    @Test
    fun `send_email sends no priority for normal`() = runTest {
        coEvery { send_api.send_simple(any()) } returns
            SimpleSendResponse(success = true, message = "ok", mail_item_id = "sent_1")
        every { session_key_store.get_identity_key() } returns "test_identity_key"
        every { session_key_store.has_ratchet_keys() } returns true
        coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any()) } returns "enc_ratchet_body"

        repo.send_email(
            to = listOf("recipient@astermail.org"),
            subject = "Test",
            body_html = "<p>Hello</p>",
            priority = "normal",
        )

        val request = slot<org.astermail.android.api.send.SimpleSendRequest>()
        coVerify(exactly = 1) { send_api.send_simple(capture(request)) }
        assertNull(request.captured.priority)
    }

    @Test
    fun `run_pending_send keeps the queued priority`() = runTest {
        pending_send_dao.upsert(pending_row("pend_priority", priority = "low"))
        every { session_key_store.has_ratchet_keys() } returns true
        coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any()) } returns "enc_ratchet_body"
        coEvery { send_api.send_simple(any()) } returns
            SimpleSendResponse(success = true, message = "ok", mail_item_id = "sent_priority")

        assertEquals(PendingSendOutcome.SENT, repo.run_pending_send("pend_priority"))

        val request = slot<org.astermail.android.api.send.SimpleSendRequest>()
        coVerify(exactly = 1) { send_api.send_simple(capture(request)) }
        assertEquals("low", request.captured.priority)
    }

    private fun load_own_pgp_key() {
        val pair = org.astermail.android.crypto.PgpKeyGenerator.generate(
            "me",
            "me@astermail.org",
            "correct horse battery".toCharArray(),
        )
        every { session_key_store.get_identity_key() } returns pair.armored_private_key
        every { session_key_store.has_ratchet_keys() } returns true
        coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any()) } returns "enc_ratchet_body"
        coEvery { send_api.send_simple(any()) } returns
            SimpleSendResponse(success = true, message = "ok", mail_item_id = "sent_key")
        val friend = org.astermail.android.crypto.PgpKeyGenerator.generate(
            "friend",
            "friend@astermail.org",
            "friend".toCharArray(),
        )
        coEvery { keys_api.get_recipient_public_key(any(), any()) } returns
            org.astermail.android.api.keys.PublicKeyResponse(
                username = "friend",
                public_key = friend.armored_public_key,
                internal = true,
            )
    }

    private fun queued_json(vararg addresses: String): String =
        org.json.JSONArray(addresses.toList()).toString()

    @Test
    fun `queued send to a hosted domain classified only at send time carries the public key`() = runTest {
        load_own_pgp_key()
        HostedRecipientDirectory.clear()
        pending_send_dao.upsert(
            pending_row("pend_hosted").copy(
                to_json = queued_json("friend@hosted-key.example"),
                attach_public_key = true,
            ),
        )

        assertEquals(PendingSendOutcome.SENT, repo.run_pending_send("pend_hosted"))

        val request = slot<org.astermail.android.api.send.SimpleSendRequest>()
        coVerify(exactly = 1) { send_api.send_simple(capture(request)) }
        assertEquals(listOf("friend@hosted-key.example"), request.captured.hosted_recipients)
        assertTrue(request.captured.is_e2e_encrypted)
        assertEquals(1, request.captured.attachments.size)
    }

    @Test
    fun `queued send to hosted and outside recipients carries the public key in every copy`() = runTest {
        load_own_pgp_key()
        HostedRecipientDirectory.clear()
        coEvery { keys_api.get_recipient_public_key("outsider", any()) } throws
            org.astermail.android.api.ApiError.NotFoundError
        coEvery { send_api.queue_email(any()) } returns
            org.astermail.android.api.send.QueueEmailResponse(queue_id = "q_key", delay_seconds = 1)
        coEvery { send_api.queue_status("q_key") } returns
            org.astermail.android.api.send.QueueStatusResponse(queue_id = "q_key", status = "sent")
        pending_send_dao.upsert(
            pending_row("pend_mixed").copy(
                to_json = queued_json("friend@hosted-key.example", "outsider@outside-key.example"),
                attach_public_key = true,
            ),
        )

        assertEquals(PendingSendOutcome.SENT, repo.run_pending_send("pend_mixed"))

        val request = slot<org.astermail.android.api.send.QueueEmailRequest>()
        coVerify(exactly = 1) { send_api.queue_email(capture(request)) }
        assertEquals(listOf("friend@hosted-key.example"), request.captured.hosted_recipients)
        assertEquals(1, request.captured.attachments.size)
    }

    @Test
    fun `run_pending_send attaches the public key when the queued row asks for it`() = runTest {
        load_own_pgp_key()
        pending_send_dao.upsert(pending_row("pend_key").copy(attach_public_key = true))

        assertEquals(PendingSendOutcome.SENT, repo.run_pending_send("pend_key"))

        val request = slot<org.astermail.android.api.send.SimpleSendRequest>()
        coVerify(exactly = 1) { send_api.send_simple(capture(request)) }
        assertEquals(1, request.captured.attachments.size)
    }

    @Test
    fun `run_pending_send sends no public key when the queued row does not ask for it`() = runTest {
        load_own_pgp_key()
        pending_send_dao.upsert(pending_row("pend_no_key").copy(attach_public_key = false))

        assertEquals(PendingSendOutcome.SENT, repo.run_pending_send("pend_no_key"))

        val request = slot<org.astermail.android.api.send.SimpleSendRequest>()
        coVerify(exactly = 1) { send_api.send_simple(capture(request)) }
        assertTrue(request.captured.attachments.isEmpty())
    }

    @Test
    fun `the public key stays off alias mail when PGP with aliases is off`() = runTest {
        val pair = org.astermail.android.crypto.PgpKeyGenerator.generate(
            "work",
            "work@astermail.org",
            "correct horse battery".toCharArray(),
        )
        every { session_key_store.get_identity_key() } returns pair.armored_private_key

        coEvery { encryption_api.get_encryption_settings() } returns
            org.astermail.android.api.encryption.EncryptionSettings(alias_pgp_enabled = false)
        assertNull(repo.public_key_export_for("work@astermail.org"))

        coEvery { encryption_api.get_encryption_settings() } returns
            org.astermail.android.api.encryption.EncryptionSettings(alias_pgp_enabled = true)
        assertNotNull(repo.public_key_export_for("work@astermail.org"))
    }

    @Test
    fun `send_email passes the client send id to an external send`() = runTest {
        coEvery { labels_api.list_labels(include_counts = false) } returns
            org.astermail.android.api.labels.LabelsListResponse(labels = emptyList())
        coEvery { system_folder_bootstrap.ensure_system_folders(any()) } returns mapOf("sent" to "healed_sent_token")
        every { session_key_store.has_ratchet_keys() } returns true
        coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any()) } returns "enc_ratchet_body"
        coEvery { send_api.send_external(any()) } returns
            org.astermail.android.api.send.ExternalSendResponse(success = true, mail_item_id = "m1")

        repo.send_email(
            to = listOf("someone@example.com"),
            subject = "Test",
            body_html = "<p>Hello</p>",
            client_send_id = "7d4f2c1a-9b3e-4f6a-8c2d-1e5b7a9c3f80",
        )

        val request = slot<org.astermail.android.api.send.ExternalSendRequest>()
        coVerify(exactly = 1) { send_api.send_external(capture(request)) }
        assertEquals("7d4f2c1a-9b3e-4f6a-8c2d-1e5b7a9c3f80", request.captured.client_send_id)
    }

    @Test
    fun `an external send is not posted after a switch away from its account`() = runTest {
        coEvery { labels_api.list_labels(include_counts = false) } returns
            org.astermail.android.api.labels.LabelsListResponse(labels = emptyList())
        coEvery { system_folder_bootstrap.ensure_system_folders(any()) } returns mapOf("sent" to "healed_sent_token")
        every { session_key_store.get_user_id() } returns "user_b"
        every { session_key_store.has_ratchet_keys() } returns true
        coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any()) } returns "enc_ratchet_body"
        coEvery { send_api.send_external(any()) } returns
            org.astermail.android.api.send.ExternalSendResponse(success = true, mail_item_id = "m1")

        val result = org.astermail.android.mail.ratchet.with_queued_send_owner("user_a") {
            repo.send_email(
                to = listOf("someone@example.com"),
                subject = "Test",
                body_html = "<p>Hello</p>",
            )
        }

        assertTrue(result.isFailure)
        coVerify(exactly = 0) { send_api.send_external(any()) }
        coVerify(exactly = 0) { send_api.queue_email(any()) }
    }

    @Test
    fun `a draft save for one account is refused after a switch to another`() = runTest {
        every { session_key_store.get_user_id() } returns "user_b"
        coEvery { mail_api.create_draft(any()) } returns
            org.astermail.android.api.mail.CreateDraftResponse(id = "crossed_draft", success = true)

        val result = repo.save_draft(
            subject = "Hi",
            body_html = "<p>draft</p>",
            sender_email = "me@astermail.org",
            to = listOf("friend@astermail.org"),
            send_owner = "user_a",
        )

        assertTrue(result.exceptionOrNull() is org.astermail.android.mail.ratchet.QueuedSendOwnerChangedException)
        coVerify(exactly = 0) { mail_api.create_draft(any()) }
        coVerify(exactly = 0) { mail_api.update_draft(any(), any()) }
    }

    @Test
    fun `a draft save reports files that do not fit`() = runTest {
        coEvery { mail_api.create_draft(any()) } returns
            org.astermail.android.api.mail.CreateDraftResponse(id = "text_only", success = true)
        val files = List(org.astermail.android.mail.DRAFT_MAX_ATTACHMENT_COUNT + 1) {
            ExternalAttachmentPayload(
                data = "YQ==",
                filename = "file_$it.txt",
                content_type = "text/plain",
                size_bytes = 1L,
            )
        }
        var left_out = 0

        val result = repo.save_draft(
            subject = "Hi",
            body_html = "<p>draft</p>",
            sender_email = "me@astermail.org",
            to = listOf("friend@astermail.org"),
            attachments = files,
            on_attachments_left_out = { left_out++ },
        )

        assertTrue(result.isSuccess)
        assertEquals(1, left_out)
    }

    @Test
    fun `a refused draft save keeps the edits and saves them once its account is back`() = runTest {
        var live = "user_b"
        every { session_key_store.get_user_id() } answers { live }
        coEvery { mail_api.create_draft(any()) } returns
            org.astermail.android.api.mail.CreateDraftResponse(id = "kept_draft", success = true)

        val result = repo.save_draft(
            subject = "Kept",
            body_html = "<p>edits</p>",
            sender_email = "me@astermail.org",
            to = listOf("friend@astermail.org"),
            send_owner = "user_a",
        )

        assertTrue(result.exceptionOrNull() is org.astermail.android.mail.ratchet.QueuedSendOwnerChangedException)
        assertEquals(1, repo.held_draft_count("user_a"))
        await_real { repo.on_account_restored("user_b") }
        coVerify(exactly = 0) { mail_api.create_draft(any()) }
        assertEquals(1, repo.held_draft_count("user_a"))

        live = "user_a"
        await_real { repo.on_account_restored("user_a") }

        coVerify(exactly = 1) { mail_api.create_draft(any()) }
        assertEquals(0, repo.held_draft_count("user_a"))
    }

    @Test
    fun `a draft save is not posted when the account switches during its network calls`() = runTest {
        var live = "user_a"
        every { session_key_store.get_user_id() } answers { live }
        coEvery { mail_api.get_draft(draft_uuid) } answers {
            live = "user_b"
            org.astermail.android.api.mail.DraftItem(id = draft_uuid, version = 3)
        }
        coEvery { mail_api.update_draft(any(), any()) } returns
            org.astermail.android.api.mail.UpdateDraftResponse(success = true, version = 4)
        coEvery { mail_api.create_draft(any()) } returns
            org.astermail.android.api.mail.CreateDraftResponse(id = "crossed_draft", success = true)

        val result = repo.save_draft(
            subject = "Hi",
            body_html = "<p>draft</p>",
            sender_email = "me@astermail.org",
            to = listOf("friend@astermail.org"),
            existing_draft_id = draft_uuid,
            send_owner = "user_a",
        )

        assertTrue(result.exceptionOrNull() is org.astermail.android.mail.ratchet.QueuedSendOwnerChangedException)
        coVerify(exactly = 0) { mail_api.update_draft(any(), any()) }
        coVerify(exactly = 0) { mail_api.create_draft(any()) }
        assertEquals(1, repo.held_draft_count("user_a"))
    }

    @Test
    fun `a held undo is restored when you switch back to its account`() = runTest {
        val pending_id = schedule_threaded_reply()
        var live = "user_2"
        every { session_key_store.get_user_id() } answers { live }

        val undone = await_real { repo.undo_pending_send_now(pending_id) }

        assertFalse(undone)
        assertEquals("undone", pending_send_dao.get_by_id(pending_id)?.status)
        coVerify(exactly = 1) { mail_api.create_draft(any()) }

        live = "user_1"
        await_real { repo.on_account_restored("user_1") }

        assertNull(pending_send_dao.get_by_id(pending_id))
        coVerify(exactly = 2) { mail_api.create_draft(any()) }
    }

    private fun in_memory_prefs(name: String): android.content.SharedPreferences {
        val values = java.util.concurrent.ConcurrentHashMap<String, String>()
        val prefs = mockk<android.content.SharedPreferences>(relaxed = true)
        val editor = mockk<android.content.SharedPreferences.Editor>(relaxed = true)
        every { context.getSharedPreferences(name, any()) } returns prefs
        every { prefs.edit() } returns editor
        every { prefs.getString(any(), any()) } answers { values[firstArg<String>()] ?: secondArg<String?>() }
        every { editor.putString(any(), any()) } answers {
            values[firstArg<String>()] = secondArg<String>()
            editor
        }
        every { editor.remove(any()) } answers {
            values.remove(firstArg<String>())
            editor
        }
        return prefs
    }

    private suspend fun held_undo_row(id: String, draft_id: String?, recorded_version: Int? = null): PendingSendEntity {
        every { session_key_store.get_user_id() } returns "user_1"
        in_memory_prefs("outbox_undo_draft_versions")
        val row = pending_row(id, status = "undone", draft_id = draft_id)
            .copy(account_id = "user_1", created_at_ms = 1_000L)
        pending_send_dao.upsert(row)
        recorded_version?.let { repo.remember_undo_draft_version(id, it) }
        coEvery { mail_api.create_draft(any()) } returns
            org.astermail.android.api.mail.CreateDraftResponse(id = "restored_copy", success = true)
        coEvery { mail_api.update_draft(any(), any()) } returns
            org.astermail.android.api.mail.UpdateDraftResponse(success = true, version = 9)
        return row
    }

    @Test
    fun `undo keeps the message when the draft cannot be saved`() = runTest {
        val pending_id = schedule_threaded_reply()
        coEvery { mail_api.create_draft(any()) } throws org.astermail.android.api.ApiError.ServerError(503)
        coEvery { mail_api.update_draft(any(), any()) } throws org.astermail.android.api.ApiError.ServerError(503)

        val undone = await_real { repo.undo_pending_send_now(pending_id) }

        assertFalse(undone)
        assertEquals("undone", pending_send_dao.get_by_id(pending_id)?.status)
    }

    @Test
    fun `a held undo never overwrites a draft edited after the undo`() = runTest {
        held_undo_row("held_newer", draft_uuid, recorded_version = 5)
        coEvery { mail_api.get_draft(draft_uuid) } returns org.astermail.android.api.mail.DraftItem(
            id = draft_uuid,
            version = 6,
            updated_at = java.time.Instant.ofEpochMilli(500L).toString(),
        )

        await_real { repo.reconcile_pending_sends() }

        coVerify(exactly = 0) { mail_api.update_draft(any(), any()) }
        coVerify(exactly = 0) { mail_api.delete_draft(any()) }
        coVerify(exactly = 1) { mail_api.create_draft(any()) }
        assertNull(pending_send_dao.get_by_id("held_newer"))
    }

    @Test
    fun `a held undo restores the sent content when the draft is unchanged since the undo`() = runTest {
        held_undo_row("held_older", draft_uuid, recorded_version = 5)
        coEvery { mail_api.get_draft(draft_uuid) } returns org.astermail.android.api.mail.DraftItem(
            id = draft_uuid,
            version = 5,
            updated_at = java.time.Instant.ofEpochMilli(5_000L).toString(),
        )

        await_real { repo.reconcile_pending_sends() }

        val body = slot<org.astermail.android.api.mail.UpdateDraftRequestBody>()
        coVerify(exactly = 1) { mail_api.update_draft(draft_uuid, capture(body)) }
        assertEquals(5, body.captured.version)
        coVerify(exactly = 0) { mail_api.create_draft(any()) }
        assertNull(pending_send_dao.get_by_id("held_older"))
    }

    @Test
    fun `a held undo without a known draft version restores the sent content into a new draft`() = runTest {
        held_undo_row("held_unknown", draft_uuid)
        coEvery { mail_api.get_draft(draft_uuid) } returns org.astermail.android.api.mail.DraftItem(
            id = draft_uuid,
            version = 5,
            updated_at = java.time.Instant.ofEpochMilli(500L).toString(),
        )

        await_real { repo.reconcile_pending_sends() }

        coVerify(exactly = 0) { mail_api.update_draft(any(), any()) }
        coVerify(exactly = 1) { mail_api.create_draft(any()) }
        assertNull(pending_send_dao.get_by_id("held_unknown"))
    }

    @Test
    fun `a held undo of a draft opened from the list restores into that draft`() = runTest {
        var live = "user_1"
        every { session_key_store.get_user_id() } answers { live }
        in_memory_prefs("outbox_undo_draft_versions")
        coEvery { mail_api.list_drafts(any(), any()) } returns org.astermail.android.api.mail.DraftsListResponse(
            items = listOf(org.astermail.android.api.mail.DraftItem(id = draft_uuid, version = 7)),
            next_cursor = null,
            has_more = false,
        )
        repo.fetch_drafts()
        await_real {
            repo.persist_and_schedule_undo_send(
                pending_id = "pend_listed",
                to = listOf("friend@astermail.org"),
                cc = emptyList(),
                bcc = emptyList(),
                subject = "Hi",
                body_html = "<p>final edits</p>",
                sender_email = "me@astermail.org",
                sender_display_name = null,
                thread_token = null,
                expires_at = null,
                expiry_password = null,
                attachments = emptyList(),
                sender_alias_hash = null,
                suppress_branding = null,
                delay_ms = 600_000L,
                draft_id = draft_uuid,
                send_owner = "user_1",
            )
        }
        live = "user_2"
        assertFalse(await_real { repo.undo_pending_send_now("pend_listed") })
        coEvery { mail_api.get_draft(draft_uuid) } returns
            org.astermail.android.api.mail.DraftItem(id = draft_uuid, version = 7)
        coEvery { mail_api.update_draft(any(), any()) } returns
            org.astermail.android.api.mail.UpdateDraftResponse(success = true, version = 8)

        live = "user_1"
        await_real { repo.on_account_restored("user_1") }

        val body = slot<org.astermail.android.api.mail.UpdateDraftRequestBody>()
        coVerify(exactly = 1) { mail_api.update_draft(draft_uuid, capture(body)) }
        assertEquals(7, body.captured.version)
        assertNull(pending_send_dao.get_by_id("pend_listed"))
    }

    @Test
    fun `refused draft edits survive the app being closed`() = runTest {
        val files_dir = java.nio.file.Files.createTempDirectory("held_drafts_test").toFile()
        every { context.filesDir } returns files_dir
        var live = "user_b"
        every { session_key_store.get_user_id() } answers { live }
        coEvery { mail_api.create_draft(any()) } returns
            org.astermail.android.api.mail.CreateDraftResponse(id = "kept_draft", success = true)

        val result = repo.save_draft(
            subject = "Kept",
            body_html = "<p>unsaved edits</p>",
            sender_email = "me@astermail.org",
            to = listOf("friend@astermail.org"),
            send_owner = "user_a",
        )
        assertTrue(result.exceptionOrNull() is org.astermail.android.mail.ratchet.QueuedSendOwnerChangedException)
        val stored = files_dir.walkTopDown().filter { it.isFile }.toList()
        assertTrue(stored.isNotEmpty())
        assertTrue(stored.none { String(it.readBytes(), Charsets.ISO_8859_1).contains("unsaved edits") })

        val restarted = MailRepository(
            mail_api = mail_api,
            send_api = send_api,
            snooze_api = snooze_api,
            labels_api = labels_api,
            keys_api = keys_api,
            session_key_store = session_key_store,
            scheduled_api = scheduled_api,
            ratchet_decryptor = ratchet_decryptor,
            ratchet_encryptor = ratchet_encryptor,
            ratchet_plaintext_cache = ratchet_plaintext_cache,
            system_folder_bootstrap = system_folder_bootstrap,
            pending_send_dao_provider = dagger.Lazy { pending_send_dao },
            message_body_dao_provider = dagger.Lazy { mockk(relaxed = true) },
            thread_snapshot_dao_provider = dagger.Lazy { mockk(relaxed = true) },
            context = context,
            auth_repository = dagger.Lazy { mockk(relaxed = true) },
            encryption_api_provider = dagger.Lazy { encryption_api },
            identity_pins_provider = dagger.Lazy { first_seen_sender_pins() },
        )
        restarted.outbox_file_cipher_override = OutboxFileCipher { outbox_row_key.copyOf() }
        await_real { restarted.on_account_restored("user_b") }
        coVerify(exactly = 0) { mail_api.create_draft(any()) }

        live = "user_a"
        await_real { restarted.on_account_restored("user_a") }

        coVerify(exactly = 1) { mail_api.create_draft(any()) }
        assertEquals(0, restarted.held_draft_count("user_a"))
        assertTrue(files_dir.walkTopDown().none { it.isFile })
    }

    @Test
    fun `a refused undo safety draft is not kept for a message that still sends`() = runTest {
        var live = "user_1"
        every { session_key_store.get_user_id() } answers { live }
        pending_send_dao.after_upsert = { row -> if (row.id == "pend_safety") live = "user_2" }
        coEvery { mail_api.create_draft(any()) } returns
            org.astermail.android.api.mail.CreateDraftResponse(id = "stray_safety", success = true)

        await_real {
            repo.persist_and_schedule_undo_send(
                pending_id = "pend_safety",
                to = listOf("friend@astermail.org"),
                cc = emptyList(),
                bcc = emptyList(),
                subject = "Hi",
                body_html = "<p>hello</p>",
                sender_email = "me@astermail.org",
                sender_display_name = null,
                thread_token = null,
                expires_at = null,
                expiry_password = null,
                attachments = emptyList(),
                sender_alias_hash = null,
                suppress_branding = null,
                delay_ms = 600_000L,
                draft_id = null,
                send_owner = "user_1",
            )
        }
        pending_send_dao.after_upsert = {}

        assertEquals(0, repo.held_draft_count("user_1"))
        live = "user_1"
        await_real { repo.on_account_restored("user_1") }
        coVerify(exactly = 0) { mail_api.create_draft(any()) }
    }

    @Test
    fun `held edits of a message that is still sending are not saved as a draft`() = runTest {
        var live = "user_2"
        every { session_key_store.get_user_id() } answers { live }
        repo.save_draft(
            subject = "Hi",
            body_html = "<p>last edits</p>",
            sender_email = "me@astermail.org",
            to = listOf("friend@astermail.org"),
            existing_draft_id = draft_uuid,
            send_owner = "user_1",
        )
        assertEquals(1, repo.held_draft_count("user_1"))
        pending_send_dao.upsert(
            pending_row("pend_sending", status = "pending", draft_id = draft_uuid, fire_at_ms = Long.MAX_VALUE / 2)
                .copy(account_id = "user_1"),
        )

        live = "user_1"
        await_real { repo.on_account_restored("user_1") }

        coVerify(exactly = 0) { mail_api.update_draft(any(), any()) }
        coVerify(exactly = 0) { mail_api.create_draft(any()) }
        assertEquals(0, repo.held_draft_count("user_1"))
    }

    @Test
    fun `a held undo of a draft deleted elsewhere saves the message as a new draft`() = runTest {
        held_undo_row("held_gone", draft_uuid)
        coEvery { mail_api.get_draft(draft_uuid) } throws org.astermail.android.api.ApiError.NotFoundError

        await_real { repo.reconcile_pending_sends() }

        coVerify(exactly = 0) { mail_api.update_draft(any(), any()) }
        coVerify(exactly = 1) { mail_api.create_draft(any()) }
        assertNull(pending_send_dao.get_by_id("held_gone"))
    }

    @Test
    fun `two restores of one held undo create a single draft`() = runTest {
        held_undo_row("held_twice", null)
        coEvery { mail_api.create_draft(any()) } coAnswers {
            kotlinx.coroutines.delay(150)
            org.astermail.android.api.mail.CreateDraftResponse(id = "restored_once", success = true)
        }

        await_real {
            kotlinx.coroutines.coroutineScope {
                val first = async(kotlinx.coroutines.Dispatchers.Default) { repo.reconcile_pending_sends() }
                val second = async(kotlinx.coroutines.Dispatchers.Default) { repo.reconcile_pending_sends() }
                first.await()
                second.await()
            }
        }

        coVerify(exactly = 1) { mail_api.create_draft(any()) }
        assertNull(pending_send_dao.get_by_id("held_twice"))
    }

    @Test
    fun `an account that signs back in keeps a draft typed before its first save`() = runTest {
        val files_dir = java.nio.file.Files.createTempDirectory("held_drafts_test").toFile()
        every { context.filesDir } returns files_dir
        var live = "user_a"
        every { session_key_store.get_user_id() } answers { live }
        repo.clear_pending_actions("user_a")
        repo.mark_account_live("user_a")

        live = "user_b"
        val refused = repo.save_draft(
            subject = "Typed",
            body_html = "<p>typed after signing back in</p>",
            sender_email = "me@astermail.org",
            to = listOf("friend@astermail.org"),
            session_id = "typed_session",
            send_owner = "user_a",
        )
        assertTrue(refused.exceptionOrNull() is org.astermail.android.mail.ratchet.QueuedSendOwnerChangedException)
        assertEquals(1, repo.held_draft_count("user_a"))
        assertEquals(1, restarted_repo(outbox_row_key).held_draft_count("user_a"))

        coEvery { mail_api.create_draft(any()) } returns
            org.astermail.android.api.mail.CreateDraftResponse(id = "saved_draft", success = true)
        live = "user_a"
        await_real { repo.on_account_restored("user_a") }

        coVerify(exactly = 1) { mail_api.create_draft(any()) }
        assertEquals(0, repo.held_draft_count("user_a"))
    }

    private fun restarted_repo(key: ByteArray): MailRepository = MailRepository(
        mail_api = mail_api,
        send_api = send_api,
        snooze_api = snooze_api,
        labels_api = labels_api,
        keys_api = keys_api,
        session_key_store = session_key_store,
        scheduled_api = scheduled_api,
        ratchet_decryptor = ratchet_decryptor,
        ratchet_encryptor = ratchet_encryptor,
        ratchet_plaintext_cache = ratchet_plaintext_cache,
        system_folder_bootstrap = system_folder_bootstrap,
        pending_send_dao_provider = dagger.Lazy { pending_send_dao },
        message_body_dao_provider = dagger.Lazy { mockk(relaxed = true) },
        thread_snapshot_dao_provider = dagger.Lazy { mockk(relaxed = true) },
        context = context,
        auth_repository = dagger.Lazy { mockk(relaxed = true) },
        encryption_api_provider = dagger.Lazy { encryption_api },
        identity_pins_provider = dagger.Lazy { first_seen_sender_pins() },
    ).also { it.outbox_file_cipher_override = OutboxFileCipher { key.copyOf() } }

    private suspend fun hold_drafts_for_user_a(vararg bodies: String): java.io.File {
        val files_dir = java.nio.file.Files.createTempDirectory("held_drafts_test").toFile()
        every { context.filesDir } returns files_dir
        every { session_key_store.get_user_id() } returns "user_b"
        for (body in bodies) {
            repo.save_draft(
                subject = "Held",
                body_html = body,
                sender_email = "me@astermail.org",
                to = listOf("friend@astermail.org"),
                send_owner = "user_a",
            )
        }
        assertEquals(bodies.size, repo.held_draft_count("user_a"))
        return files_dir
    }

    @Test
    fun `held drafts stay on disk while they are being saved`() = runTest {
        val files_dir = hold_drafts_for_user_a("<p>first</p>")
        var on_disk_during_save = false
        coEvery { mail_api.create_draft(any()) } answers {
            on_disk_during_save = files_dir.walkTopDown().any { it.isFile && !it.name.endsWith(".tmp") }
            org.astermail.android.api.mail.CreateDraftResponse(id = "saved_draft", success = true)
        }
        every { session_key_store.get_user_id() } returns "user_a"

        await_real { repo.on_account_restored("user_a") }

        assertTrue(on_disk_during_save)
        assertEquals(0, repo.held_draft_count("user_a"))
        assertTrue(files_dir.walkTopDown().none { it.isFile })
    }

    @Test
    fun `a held draft that fails to save is kept for the next restore`() = runTest {
        val files_dir = hold_drafts_for_user_a("<p>first</p>", "<p>second</p>")
        var calls = 0
        coEvery { mail_api.create_draft(any()) } answers {
            calls += 1
            if (calls == 2) throw IllegalStateException("rejected")
            org.astermail.android.api.mail.CreateDraftResponse(id = "saved_$calls", success = true)
        }
        every { session_key_store.get_user_id() } returns "user_a"

        await_real { repo.on_account_restored("user_a") }

        assertEquals(1, repo.held_draft_count("user_a"))
        assertEquals(1, restarted_repo(outbox_row_key).held_draft_count("user_a"))
        assertTrue(files_dir.walkTopDown().any { it.isFile })
    }

    @Test
    fun `a held draft is kept when its file cannot be read`() = runTest {
        val files_dir = hold_drafts_for_user_a("<p>kept</p>")
        coEvery { mail_api.create_draft(any()) } returns
            org.astermail.android.api.mail.CreateDraftResponse(id = "saved_draft", success = true)
        every { session_key_store.get_user_id() } returns "user_a"
        val unreadable = restarted_repo(ByteArray(32) { 7 })

        await_real { unreadable.on_account_restored("user_a") }

        coVerify(exactly = 0) { mail_api.create_draft(any()) }
        assertTrue(files_dir.walkTopDown().any { it.isFile })
        assertEquals(1, restarted_repo(outbox_row_key).held_draft_count("user_a"))
    }

    @Test
    fun `a held draft whose message starts sending during the flush is not saved`() = runTest {
        hold_drafts_for_user_a("<p>new one</p>")
        repo.save_draft(
            subject = "Held",
            body_html = "<p>edits of the sent draft</p>",
            sender_email = "me@astermail.org",
            to = listOf("friend@astermail.org"),
            existing_draft_id = draft_uuid,
            send_owner = "user_a",
        )
        assertEquals(2, repo.held_draft_count("user_a"))
        coEvery { mail_api.create_draft(any()) } coAnswers {
            pending_send_dao.upsert(
                pending_row("pend_started", status = "pending", draft_id = draft_uuid, fire_at_ms = Long.MAX_VALUE / 2)
                    .copy(account_id = "user_a"),
            )
            org.astermail.android.api.mail.CreateDraftResponse(id = "saved_new", success = true)
        }
        coEvery { mail_api.get_draft(draft_uuid) } returns
            org.astermail.android.api.mail.DraftItem(id = draft_uuid, version = 3)
        coEvery { mail_api.update_draft(any(), any()) } returns
            org.astermail.android.api.mail.UpdateDraftResponse(success = true, version = 4)
        every { session_key_store.get_user_id() } returns "user_a"

        await_real { repo.on_account_restored("user_a") }

        coVerify(exactly = 1) { mail_api.create_draft(any()) }
        coVerify(exactly = 0) { mail_api.update_draft(any(), any()) }
        assertEquals(0, repo.held_draft_count("user_a"))
    }

    @Test
    fun `a draft save refused by a sign-out never writes the account's draft back`() = runTest {
        val files_dir = java.nio.file.Files.createTempDirectory("held_drafts_test").toFile()
        every { context.filesDir } returns files_dir
        var live = "user_a"
        every { session_key_store.get_user_id() } answers { live }
        coEvery { mail_api.get_draft(draft_uuid) } answers {
            live = "user_b"
            repo.forget_held_drafts("user_a")
            org.astermail.android.api.mail.DraftItem(id = draft_uuid, version = 3)
        }

        val in_flight = repo.save_draft(
            subject = "Held",
            body_html = "<p>in flight at sign-out</p>",
            sender_email = "me@astermail.org",
            to = listOf("friend@astermail.org"),
            existing_draft_id = draft_uuid,
            send_owner = "user_a",
        )
        val after = repo.save_draft(
            subject = "Held",
            body_html = "<p>after sign-out</p>",
            sender_email = "me@astermail.org",
            to = listOf("friend@astermail.org"),
            existing_draft_id = draft_uuid,
            send_owner = "user_a",
        )

        assertTrue(in_flight.exceptionOrNull() is org.astermail.android.mail.ratchet.QueuedSendOwnerChangedException)
        assertTrue(after.exceptionOrNull() is org.astermail.android.mail.ratchet.QueuedSendOwnerChangedException)
        assertEquals(0, repo.held_draft_count("user_a"))
        assertTrue(files_dir.walkTopDown().none { it.isFile })
        assertEquals(0, restarted_repo(outbox_row_key).held_draft_count("user_a"))
    }

    @Test
    fun `a held undo restored into a new draft updates that draft on the next restore`() = runTest {
        held_undo_row("held_repeat", draft_uuid)
        val restored_id = java.util.UUID.randomUUID().toString()
        var live = "user_1"
        every { session_key_store.get_user_id() } answers { live }
        coEvery { mail_api.get_draft(draft_uuid) } returns
            org.astermail.android.api.mail.DraftItem(id = draft_uuid, version = 5)
        coEvery { mail_api.get_draft(restored_id) } returns
            org.astermail.android.api.mail.DraftItem(id = restored_id, version = 2)
        coEvery { mail_api.create_draft(any()) } answers {
            live = "user_2"
            org.astermail.android.api.mail.CreateDraftResponse(id = restored_id, version = 2)
        }

        await_real { repo.reconcile_pending_sends() }
        assertTrue(pending_send_dao.get_by_id("held_repeat") != null)
        live = "user_1"
        await_real { repo.reconcile_pending_sends() }

        coVerify(exactly = 1) { mail_api.create_draft(any()) }
        coVerify(exactly = 1) { mail_api.update_draft(restored_id, any()) }
        assertNull(pending_send_dao.get_by_id("held_repeat"))
    }

    @Test
    fun `an older held copy on disk does not replace a newer hold saved while the file was unreadable`() = runTest {
        val files_dir = java.nio.file.Files.createTempDirectory("held_drafts_test").toFile()
        every { context.filesDir } returns files_dir
        var live = "user_b"
        every { session_key_store.get_user_id() } answers { live }
        repo.save_draft(
            subject = "Held",
            body_html = "<p>older</p>",
            sender_email = "me@astermail.org",
            to = listOf("friend@astermail.org"),
            session_id = "held_session",
            send_owner = "user_a",
        )
        val restarted = restarted_repo(ByteArray(32) { 7 })
        restarted.save_draft(
            subject = "Held",
            body_html = "<p>newer</p>",
            sender_email = "me@astermail.org",
            to = listOf("friend@astermail.org"),
            session_id = "held_session",
            send_owner = "user_a",
        )
        coEvery { mail_api.create_draft(any()) } returns
            org.astermail.android.api.mail.CreateDraftResponse(id = "saved_draft", success = true)

        live = "user_a"
        await_real { restarted.on_account_restored("user_a") }
        coVerify(exactly = 1) { mail_api.create_draft(any()) }
        restarted.outbox_file_cipher_override = OutboxFileCipher { outbox_row_key.copyOf() }
        await_real { restarted.on_account_restored("user_a") }

        coVerify(exactly = 1) { mail_api.create_draft(any()) }
        assertEquals(0, restarted.held_draft_count("user_a"))
        assertTrue(files_dir.walkTopDown().none { it.isFile })
    }

    @Test
    fun `a held draft that keeps failing never overwrites later edits of that draft`() = runTest {
        val files_dir = java.nio.file.Files.createTempDirectory("held_drafts_test").toFile()
        every { context.filesDir } returns files_dir
        var live = "user_a"
        every { session_key_store.get_user_id() } answers { live }
        coEvery { mail_api.create_draft(any()) } returnsMany listOf(
            org.astermail.android.api.mail.CreateDraftResponse(id = draft_uuid, version = 3),
            org.astermail.android.api.mail.CreateDraftResponse(id = "99999999-2222-3333-4444-555555555555", version = 1),
        )
        repo.save_draft(subject = "Held", body_html = "<p>first</p>", send_owner = "user_a")
        live = "user_b"
        repo.save_draft(
            subject = "Held",
            body_html = "<p>held edits</p>",
            sender_email = "me@astermail.org",
            to = listOf("friend@astermail.org"),
            existing_draft_id = draft_uuid,
            send_owner = "user_a",
        )
        assertEquals(1, repo.held_draft_count("user_a"))
        var server_version = 3
        coEvery { mail_api.get_draft(draft_uuid) } answers {
            org.astermail.android.api.mail.DraftItem(id = draft_uuid, version = server_version)
        }
        val seen = java.util.concurrent.CopyOnWriteArrayList<Int>()
        coEvery { mail_api.update_draft(draft_uuid, any()) } answers {
            val body = secondArg<org.astermail.android.api.mail.UpdateDraftRequestBody>()
            seen.add(body.version)
            when {
                seen.size == 1 -> throw IllegalStateException("rejected")
                body.version == server_version -> org.astermail.android.api.mail.UpdateDraftResponse(success = true, version = server_version + 1)
                else -> org.astermail.android.api.mail.UpdateDraftResponse(success = false, current_version = server_version)
            }
        }

        live = "user_a"
        await_real { repo.on_account_restored("user_a") }
        assertEquals(1, repo.held_draft_count("user_a"))
        server_version = 4
        await_real { repo.on_account_restored("user_a") }

        assertTrue(seen.none { it == 4 })
        coVerify(exactly = 2) { mail_api.create_draft(any()) }
        coVerify(exactly = 0) { mail_api.delete_draft(any()) }
        assertEquals(0, repo.held_draft_count("user_a"))
    }

    @Test
    fun `held draft edits are written off the calling thread`() = runTest {
        val files_dir = java.nio.file.Files.createTempDirectory("held_drafts_test").toFile()
        every { context.filesDir } returns files_dir
        every { session_key_store.get_user_id() } returns "user_b"
        val sealing_threads = java.util.concurrent.CopyOnWriteArrayList<Thread>()
        repo.outbox_file_cipher_override = OutboxFileCipher {
            sealing_threads.add(Thread.currentThread())
            outbox_row_key.copyOf()
        }
        val caller = Thread.currentThread()

        repo.save_draft(
            subject = "Held",
            body_html = "<p>edits</p>",
            sender_email = "me@astermail.org",
            to = listOf("friend@astermail.org"),
            send_owner = "user_a",
        )

        assertTrue(sealing_threads.isNotEmpty())
        assertTrue(sealing_threads.none { it === caller })
    }

    @Test
    fun `discard and retry leave failed sends the account does not own`() = runTest {
        every { session_key_store.get_user_id() } returns "user_1"
        pending_send_dao.upsert(
            pending_row("orphan_failed", status = "failed").copy(sender_email = "someone@elsewhere.example"),
        )
        pending_send_dao.upsert(pending_row("own_failed", status = "failed").copy(account_id = "user_1"))

        await_real { repo.retry_failed_sends() }

        assertEquals("failed", pending_send_dao.get_by_id("orphan_failed")?.status)
        assertEquals("pending", pending_send_dao.get_by_id("own_failed")?.status)

        pending_send_dao.upsert(pending_row("own_failed", status = "failed").copy(account_id = "user_1"))
        await_real { repo.retry_failed_send("orphan_failed") }
        assertEquals("failed", pending_send_dao.get_by_id("orphan_failed")?.status)

        await_real { repo.discard_failed_sends() }

        assertNotNull(pending_send_dao.get_by_id("orphan_failed"))
        assertNull(pending_send_dao.get_by_id("own_failed"))
    }

    @Test
    fun `an unowned failed send from another address is never shown to the signed in account`() = runTest {
        every { session_key_store.get_user_id() } returns "user_1"
        pending_send_dao.upsert(
            pending_row("orphan_failed", status = "failed").copy(sender_email = "someone@elsewhere.example"),
        )

        await_real { repo.reconcile_pending_sends() }

        assertEquals(0, repo.failed_send_count.value)
        assertNull(repo.failed_send_notice.value)
        assertNull(pending_send_dao.get_by_id("orphan_failed")?.account_id)
    }

    @Test
    fun `a password protected external send keeps the password and the content on the device`() = runTest {
        coEvery { labels_api.list_labels(include_counts = false) } returns
            org.astermail.android.api.labels.LabelsListResponse(labels = emptyList())
        coEvery { system_folder_bootstrap.ensure_system_folders(any()) } returns mapOf("sent" to "healed_sent_token")
        every { session_key_store.has_ratchet_keys() } returns true
        coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any()) } returns "enc_ratchet_body"
        coEvery { send_api.send_external(any()) } returns
            org.astermail.android.api.send.ExternalSendResponse(success = true, mail_item_id = "m1")
        val password = "Tr0ub4dor&3-horse-Battery!"
        val file_bytes = "attachment secret".toByteArray()

        val result = repo.send_email(
            to = listOf("someone@example.com"),
            subject = "Launch plan",
            body_html = "<p>The launch is on Tuesday</p>",
            attachments = listOf(
                ExternalAttachmentPayload(
                    data = java.util.Base64.getEncoder().encodeToString(file_bytes),
                    filename = "plan.txt",
                    content_type = "text/plain",
                    size_bytes = file_bytes.size.toLong(),
                ),
            ),
            expires_at = java.time.Instant.now().plus(java.time.Duration.ofDays(1)).toString(),
            expiry_password = password,
        )

        assertTrue(result.exceptionOrNull()?.toString(), result.isSuccess)
        val request = slot<org.astermail.android.api.send.ExternalSendRequest>()
        coVerify(exactly = 1) { send_api.send_external(capture(request)) }
        val sent = request.captured
        assertNull(sent.expiry_password)
        assertTrue(sent.attachments.isEmpty())
        assertNull(sent.signed_mime)
        assertNull(sent.external_pgp_bodies)
        assertNull(sent.force_pgp)
        assertNull(sent.pgp_recipients)
        val wire = kotlinx.serialization.json.Json.encodeToString(
            org.astermail.android.api.send.ExternalSendRequest.serializer(),
            sent,
        )
        assertFalse(wire.contains(password))
        assertFalse(wire.contains("Launch plan"))
        assertFalse(wire.contains("Tuesday"))
        assertFalse(wire.contains("plan.txt"))

        val decoder = java.util.Base64.getDecoder()
        val relay_key = decoder.decode(sent.ephemeral_key)
        fun relay_field(ciphertext: String, xor_byte: Int): String {
            val nonce = decoder.decode(sent.nonce)
            nonce[11] = (nonce[11].toInt() xor xor_byte).toByte()
            return String(
                org.astermail.android.crypto.AesGcm.decrypt(relay_key, nonce, decoder.decode(ciphertext)),
                Charsets.UTF_8,
            )
        }
        assertEquals("[secure message]", relay_field(sent.encrypted_subject, 0x02))
        assertEquals("[secure message]", relay_field(sent.encrypted_body, 0x03))

        val secure = checkNotNull(sent.secure_message)
        val material = org.astermail.android.crypto.SecureMessage.derive_password_material(
            password,
            decoder.decode(secure.kdf_salt),
        )
        val seed = org.astermail.android.crypto.AesGcm.decrypt(
            material.kdf_key,
            decoder.decode(secure.kem_seed_nonce),
            decoder.decode(secure.encrypted_kem_seed),
        )
        val shared = org.astermail.android.crypto.ratchet.RatchetCrypto.ml_kem_768_decapsulate(
            decoder.decode(secure.kem_ciphertext),
            org.astermail.android.crypto.ratchet.RatchetCrypto.ml_kem_768_keypair_from_seed(seed).secret_key,
        )
        val content_key = org.astermail.android.crypto.SecureMessage.derive_content_key(shared, material.kdf_key)
        val opened_subject = org.astermail.android.crypto.AesGcm.decrypt(
            content_key,
            decoder.decode(secure.encrypted_subject.nonce),
            decoder.decode(secure.encrypted_subject.ciphertext),
            org.astermail.android.crypto.SecureMessage.field_aad("subject"),
        )
        val opened_body = org.astermail.android.crypto.AesGcm.decrypt(
            content_key,
            decoder.decode(secure.encrypted_body.nonce),
            decoder.decode(secure.encrypted_body.ciphertext),
            org.astermail.android.crypto.SecureMessage.field_aad("body"),
        )
        assertEquals("Launch plan", String(opened_subject, Charsets.UTF_8))
        assertTrue(String(opened_body, Charsets.UTF_8).contains("The launch is on Tuesday"))
        assertNotNull(secure.attachments_bundle)
    }

    @Test
    fun `send_email seals a password protected external message on the device`() = runTest {
        coEvery { labels_api.list_labels(include_counts = false) } returns
            org.astermail.android.api.labels.LabelsListResponse(labels = emptyList())
        coEvery { system_folder_bootstrap.ensure_system_folders(any()) } returns mapOf("sent" to "healed_sent_token")
        every { session_key_store.has_ratchet_keys() } returns true
        coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any()) } returns "enc_ratchet_body"
        coEvery { send_api.send_external(any()) } returns
            org.astermail.android.api.send.ExternalSendResponse(success = true, mail_item_id = "m1")
        val password = "Tr0ub4dor-and-3"

        val result = repo.send_email(
            to = listOf("someone@example.com"),
            subject = "Test",
            body_html = "<p>Hello</p>",
            expires_at = "2030-01-01T00:00:00Z",
            expiry_password = password,
            attachments = listOf(
                org.astermail.android.api.send.ExternalAttachmentPayload(
                    filename = "a.txt",
                    content_type = "text/plain",
                    data = "aGVsbG8=",
                    size_bytes = 5,
                ),
            ),
        )

        assertTrue(result.isSuccess)
        val request = slot<org.astermail.android.api.send.ExternalSendRequest>()
        coVerify(exactly = 1) { send_api.send_external(capture(request)) }
        val sealed = request.captured.secure_message
        assertNotNull(sealed)
        assertNull(request.captured.expiry_password)
        assertTrue(request.captured.attachments.isEmpty())
        assertNull(request.captured.signed_mime)
        assertNull(request.captured.external_pgp_bodies)
        assertNotNull(sealed!!.attachments_bundle)
        assertEquals(
            org.astermail.android.crypto.SecureMessageCrypto.derive_auth_proof(password, sealed.kdf_salt),
            sealed.auth_proof,
        )
    }

    @Test
    fun `send_email without a message password sends no sealed message`() = runTest {
        coEvery { labels_api.list_labels(include_counts = false) } returns
            org.astermail.android.api.labels.LabelsListResponse(labels = emptyList())
        coEvery { system_folder_bootstrap.ensure_system_folders(any()) } returns mapOf("sent" to "healed_sent_token")
        every { session_key_store.has_ratchet_keys() } returns true
        coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any()) } returns "enc_ratchet_body"
        coEvery { send_api.send_external(any()) } returns
            org.astermail.android.api.send.ExternalSendResponse(success = true, mail_item_id = "m1")

        repo.send_email(
            to = listOf("someone@example.com"),
            subject = "Test",
            body_html = "<p>Hello</p>",
        )

        val request = slot<org.astermail.android.api.send.ExternalSendRequest>()
        coVerify(exactly = 1) { send_api.send_external(capture(request)) }
        assertNull(request.captured.secure_message)
        assertNull(request.captured.expiry_password)
    }

    @Test
    fun `send_email refuses to relay when the sent folder cannot be resolved`() = runTest {
        coEvery { labels_api.list_labels(include_counts = false) } throws RuntimeException("network error")
        every { session_key_store.has_ratchet_keys() } returns true
        coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any()) } returns "enc_ratchet_body"

        val result = repo.send_email(
            to = listOf("someone@example.com"),
            subject = "Test",
            body_html = "<p>Hello</p>",
        )

        assertTrue(result.isFailure)
        coVerify(exactly = 0) { send_api.send_external(any()) }
    }

    @Test
    fun `send_email creates the missing sent folder before relaying`() = runTest {
        coEvery { labels_api.list_labels(include_counts = false) } returns
            org.astermail.android.api.labels.LabelsListResponse(labels = emptyList())
        coEvery { system_folder_bootstrap.ensure_system_folders(any()) } returns mapOf("sent" to "healed_sent_token")
        every { session_key_store.has_ratchet_keys() } returns true
        coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any()) } returns "enc_ratchet_body"
        coEvery { send_api.send_external(any()) } returns
            org.astermail.android.api.send.ExternalSendResponse(success = true, mail_item_id = "m1")

        val result = repo.send_email(
            to = listOf("someone@example.com"),
            subject = "Test",
            body_html = "<p>Hello</p>",
        )

        assertTrue(result.isSuccess)
        val request = slot<org.astermail.android.api.send.ExternalSendRequest>()
        coVerify(exactly = 1) { send_api.send_external(capture(request)) }
        assertEquals("healed_sent_token", request.captured.folder_token)
        coVerify(exactly = 1) { system_folder_bootstrap.ensure_system_folders(any()) }
    }

    @Test
    fun `send_email derives the sent folder token when the folder cannot be created`() = runTest {
        coEvery { labels_api.list_labels(include_counts = false) } returns
            org.astermail.android.api.labels.LabelsListResponse(labels = emptyList())
        coEvery { system_folder_bootstrap.ensure_system_folders(any()) } returns emptyMap()
        every { session_key_store.has_ratchet_keys() } returns true
        coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any()) } returns "enc_ratchet_body"
        coEvery { send_api.send_external(any()) } returns
            org.astermail.android.api.send.ExternalSendResponse(success = true, mail_item_id = "m1")

        val result = repo.send_email(
            to = listOf("someone@example.com"),
            subject = "Test",
            body_html = "<p>Hello</p>",
        )

        assertTrue(result.isSuccess)
        val expected = java.util.Base64.getEncoder().encodeToString(
            java.security.MessageDigest.getInstance("SHA-256")
                .digest("test_identity_keyfolder:sent".toByteArray(Charsets.UTF_8)),
        )
        val request = slot<org.astermail.android.api.send.ExternalSendRequest>()
        coVerify(exactly = 1) { send_api.send_external(capture(request)) }
        assertEquals(expected, request.captured.folder_token)
    }

    @Test
    fun `send_email does not create folders when the label list cannot be fetched`() = runTest {
        coEvery { labels_api.list_labels(include_counts = false) } throws RuntimeException("network error")
        every { session_key_store.has_ratchet_keys() } returns true
        coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any()) } returns "enc_ratchet_body"

        val result = repo.send_email(
            to = listOf("someone@example.com"),
            subject = "Test",
            body_html = "<p>Hello</p>",
        )

        assertTrue(result.isFailure)
        coVerify(exactly = 0) { system_folder_bootstrap.ensure_system_folders(any()) }
        coVerify(exactly = 0) { send_api.send_external(any()) }
    }

    @Test
    fun `send_email fails closed for internal recipient without ratchet keys`() = runTest {
        every { session_key_store.has_ratchet_keys() } returns false

        val result = repo.send_email(
            to = listOf("recipient@astermail.org"),
            subject = "Test",
            body_html = "<p>Hello</p>",
        )

        assertTrue(result.isFailure)
        coVerify(exactly = 0) { send_api.send_simple(any()) }
    }

    @Test
    fun `save_draft delegates to mail_api create_draft`() = runTest {
        every { session_key_store.get_identity_key() } returns "test_identity_key"
        coEvery { mail_api.create_draft(any()) } returns
            org.astermail.android.api.mail.CreateDraftResponse(id = "draft_99", success = true)

        val result = repo.save_draft(
            subject = "Draft subject",
            body_html = "<p>draft</p>",
        )

        assertTrue(result.isSuccess)
        assertEquals("draft_99", result.getOrThrow())
        coVerify { mail_api.create_draft(any()) }
        coVerify(exactly = 0) { mail_api.create_message(any()) }
    }

    @Test
    fun `save_draft forwards reply metadata and replaces previous draft`() = runTest {
        every { session_key_store.get_identity_key() } returns "test_identity_key"
        val captured = slot<org.astermail.android.api.mail.CreateDraftRequestBody>()
        coEvery { mail_api.create_draft(capture(captured)) } returns
            org.astermail.android.api.mail.CreateDraftResponse(id = "draft_new", success = true)
        coEvery { mail_api.delete_draft(any()) } returns
            org.astermail.android.api.mail.DeleteResponse(success = true, deleted_count = 1)

        val result = repo.save_draft(
            subject = "Reply draft",
            body_html = "<p>reply</p>",
            existing_draft_id = "draft_old",
            draft_type = "reply_all",
            reply_to_id = "550e8400-e29b-41d4-a716-446655440000",
            thread_token = "thread_abc",
        )

        assertTrue(result.isSuccess)
        assertEquals("reply", captured.captured.draft_type)
        assertEquals("550e8400-e29b-41d4-a716-446655440000", captured.captured.reply_to_id)
        assertEquals("thread_abc", captured.captured.thread_token)
        coVerify { mail_api.delete_draft("draft_old") }
    }

    @Test
    fun `save_draft drops non uuid reply_to_id`() = runTest {
        every { session_key_store.get_identity_key() } returns "test_identity_key"
        val captured = slot<org.astermail.android.api.mail.CreateDraftRequestBody>()
        coEvery { mail_api.create_draft(capture(captured)) } returns
            org.astermail.android.api.mail.CreateDraftResponse(id = "draft_new", success = true)

        val result = repo.save_draft(
            subject = "Draft",
            body_html = "<p>x</p>",
            draft_type = "forward",
            reply_to_id = "not-a-uuid",
        )

        assertTrue(result.isSuccess)
        assertEquals("forward", captured.captured.draft_type)
        assertEquals(null, captured.captured.reply_to_id)
    }

    @Test
    fun `save_draft fails when no identity key`() = runTest {
        every { session_key_store.get_identity_key() } returns null

        val result = repo.save_draft(
            subject = "Draft",
            body_html = "<p>body</p>",
        )

        assertTrue(result.isFailure)
    }

    private val draft_uuid = "11111111-2222-3333-4444-555555555555"

    @Test
    fun `save_draft updates the same draft instead of creating another`() = runTest {
        every { session_key_store.get_identity_key() } returns "test_identity_key"
        coEvery { mail_api.create_draft(any()) } returns
            org.astermail.android.api.mail.CreateDraftResponse(id = draft_uuid, version = 1)
        val update_versions = mutableListOf<Int>()
        coEvery { mail_api.update_draft(draft_uuid, any()) } answers {
            update_versions.add(
                secondArg<org.astermail.android.api.mail.UpdateDraftRequestBody>().version,
            )
            org.astermail.android.api.mail.UpdateDraftResponse(
                success = true,
                version = update_versions.size + 1,
            )
        }

        val first = repo.save_draft(subject = "Hello", body_html = "<p>1</p>", session_id = "compose_1")
        val second = repo.save_draft(subject = "Hello", body_html = "<p>12</p>", session_id = "compose_1")
        val third = repo.save_draft(subject = "Hello", body_html = "<p>123</p>", session_id = "compose_1")

        assertEquals(draft_uuid, first.getOrThrow())
        assertEquals(draft_uuid, second.getOrThrow())
        assertEquals(draft_uuid, third.getOrThrow())
        assertEquals(listOf(1, 2), update_versions)
        coVerify(exactly = 1) { mail_api.create_draft(any()) }
        coVerify(exactly = 2) { mail_api.update_draft(draft_uuid, any()) }
        coVerify(exactly = 0) { mail_api.delete_draft(any()) }
    }

    @Test
    fun `save_draft reuses the session draft when the caller passes a stale id`() = runTest {
        every { session_key_store.get_identity_key() } returns "test_identity_key"
        coEvery { mail_api.create_draft(any()) } returns
            org.astermail.android.api.mail.CreateDraftResponse(id = draft_uuid, version = 1)
        coEvery { mail_api.update_draft(draft_uuid, any()) } returns
            org.astermail.android.api.mail.UpdateDraftResponse(success = true, version = 2)

        repo.save_draft(subject = "Hello", body_html = "<p>1</p>", session_id = "compose_2")
        val second = repo.save_draft(
            subject = "Hello",
            body_html = "<p>12</p>",
            existing_draft_id = null,
            session_id = "compose_2",
        )

        assertEquals(draft_uuid, second.getOrThrow())
        coVerify(exactly = 1) { mail_api.create_draft(any()) }
    }

    @Test
    fun `save_draft retries the update once after a version conflict`() = runTest {
        every { session_key_store.get_identity_key() } returns "test_identity_key"
        var sent = ""
        coEvery { mail_api.create_draft(any()) } answers {
            sent = firstArg<org.astermail.android.api.mail.CreateDraftRequestBody>().encrypted_content
            org.astermail.android.api.mail.CreateDraftResponse(id = draft_uuid, version = 1)
        }
        coEvery { mail_api.get_draft(draft_uuid) } answers {
            org.astermail.android.api.mail.DraftItem(id = draft_uuid, version = 7, encrypted_content = sent)
        }
        val versions = mutableListOf<Int>()
        coEvery { mail_api.update_draft(draft_uuid, any()) } answers {
            val body = secondArg<org.astermail.android.api.mail.UpdateDraftRequestBody>()
            versions.add(body.version)
            if (body.version == 1) {
                org.astermail.android.api.mail.UpdateDraftResponse(
                    success = false,
                    version = 1,
                    current_version = 7,
                )
            } else {
                org.astermail.android.api.mail.UpdateDraftResponse(success = true, version = 8)
            }
        }

        repo.save_draft(subject = "Hello", body_html = "<p>1</p>", session_id = "compose_3")
        val second = repo.save_draft(subject = "Hello", body_html = "<p>12</p>", session_id = "compose_3")

        assertEquals(draft_uuid, second.getOrThrow())
        assertEquals(listOf(1, 7), versions)
        coVerify(exactly = 1) { mail_api.create_draft(any()) }
    }

    @Test
    fun `save_draft recreates the draft when the server no longer has it`() = runTest {
        every { session_key_store.get_identity_key() } returns "test_identity_key"
        val second_uuid = "99999999-2222-3333-4444-555555555555"
        var created = 0
        coEvery { mail_api.create_draft(any()) } answers {
            created += 1
            org.astermail.android.api.mail.CreateDraftResponse(
                id = if (created == 1) draft_uuid else second_uuid,
                version = 1,
            )
        }
        coEvery { mail_api.update_draft(draft_uuid, any()) } throws
            org.astermail.android.api.ApiError.NotFoundError

        repo.save_draft(subject = "Hello", body_html = "<p>1</p>", session_id = "compose_4")
        val second = repo.save_draft(subject = "Hello", body_html = "<p>12</p>", session_id = "compose_4")

        assertEquals(second_uuid, second.getOrThrow())
        assertEquals(2, created)
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun `save_draft keeps a single draft when the caller is cancelled mid save`() = runTest {
        every { session_key_store.get_identity_key() } returns "test_identity_key"
        val gate = CompletableDeferred<Unit>()
        val create_started = CompletableDeferred<Unit>()
        coEvery { mail_api.create_draft(any()) } coAnswers {
            create_started.complete(Unit)
            gate.await()
            org.astermail.android.api.mail.CreateDraftResponse(id = draft_uuid, version = 1)
        }
        coEvery { mail_api.update_draft(draft_uuid, any()) } returns
            org.astermail.android.api.mail.UpdateDraftResponse(success = true, version = 2)

        var assigned: String? = null
        val job = launch {
            repo.save_draft(
                subject = "Hello",
                body_html = "<p>1</p>",
                session_id = "compose_5",
                on_id_assigned = { assigned = it },
            )
        }
        await_real { create_started.await() }
        job.cancel()
        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(draft_uuid, assigned)

        val second = repo.save_draft(subject = "Hello", body_html = "<p>12</p>", session_id = "compose_5")

        assertEquals(draft_uuid, second.getOrThrow())
        coVerify(exactly = 1) { mail_api.create_draft(any()) }
        coVerify(exactly = 1) { mail_api.update_draft(draft_uuid, any()) }
    }

    @Test
    fun `release_draft_session drops the session mapping`() = runTest {
        every { session_key_store.get_identity_key() } returns "test_identity_key"
        val second_uuid = "88888888-2222-3333-4444-555555555555"
        var created = 0
        coEvery { mail_api.create_draft(any()) } answers {
            created += 1
            org.astermail.android.api.mail.CreateDraftResponse(
                id = if (created == 1) draft_uuid else second_uuid,
                version = 1,
            )
        }

        repo.save_draft(subject = "Hello", body_html = "<p>1</p>", session_id = "compose_6")
        repo.release_draft_session("compose_6")
        val second = repo.save_draft(subject = "Hello", body_html = "<p>12</p>", session_id = "compose_6")

        assertEquals(second_uuid, second.getOrThrow())
        coVerify(exactly = 0) { mail_api.update_draft(any(), any()) }
    }

    private suspend fun <T> await_real(block: suspend () -> T): T =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            kotlinx.coroutines.withTimeout(5_000) { block() }
        }

    private fun stub_thread_draft(thread_token: String) {
        coEvery { mail_api.get_thread_draft(thread_token) } returns
            org.astermail.android.api.mail.DraftItem(id = draft_uuid, thread_token = thread_token)
    }

    @Test
    fun `thread draft stays hidden while the sent draft delete is in flight`() = runTest {
        stub_thread_draft("thread_a")
        val delete_started = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        coEvery { mail_api.delete_draft(draft_uuid) } coAnswers {
            delete_started.complete(Unit)
            gate.await()
            DeleteResponse(success = true, deleted_count = 1)
        }

        assertNotNull(repo.fetch_thread_draft("thread_a"))

        val pending = repo.discard_sent_draft(draft_uuid, "compose_send_1")
        await_real { delete_started.await() }

        assertNull(repo.fetch_thread_draft("thread_a"))

        gate.complete(Unit)
        assertTrue(await_real { pending.await() })
    }

    @Test
    fun `sent draft is deleted even when compose never learned its id`() = runTest {
        every { session_key_store.get_identity_key() } returns "test_identity_key"
        coEvery { mail_api.create_draft(any()) } returns
            org.astermail.android.api.mail.CreateDraftResponse(id = draft_uuid, version = 1)
        coEvery { mail_api.delete_draft(draft_uuid) } returns DeleteResponse(success = true, deleted_count = 1)

        repo.save_draft(subject = "Hello", body_html = "<p>1</p>", session_id = "compose_send_2")
        val deleted = await_real { repo.discard_sent_draft("", "compose_send_2").await() }

        assertTrue(deleted)
        coVerify(exactly = 1) { mail_api.delete_draft(draft_uuid) }
    }

    @Test
    fun `autosave landing after send cannot recreate the draft`() = runTest {
        every { session_key_store.get_identity_key() } returns "test_identity_key"
        coEvery { mail_api.create_draft(any()) } returns
            org.astermail.android.api.mail.CreateDraftResponse(id = draft_uuid, version = 1)
        coEvery { mail_api.delete_draft(draft_uuid) } returns DeleteResponse(success = true, deleted_count = 1)

        repo.save_draft(subject = "Hello", body_html = "<p>1</p>", session_id = "compose_send_3")
        await_real { repo.discard_sent_draft(draft_uuid, "compose_send_3").await() }
        val late = repo.save_draft(subject = "Hello", body_html = "<p>12</p>", session_id = "compose_send_3")

        assertTrue(late.isFailure)
        coVerify(exactly = 1) { mail_api.create_draft(any()) }
        coVerify(exactly = 0) { mail_api.update_draft(any(), any()) }
    }

    @Test
    fun `autosave that lands after send starts cannot create a second draft`() = runTest {
        every { session_key_store.get_identity_key() } returns "test_identity_key"
        coEvery { mail_api.create_draft(any()) } returns
            org.astermail.android.api.mail.CreateDraftResponse(id = draft_uuid, version = 1)

        val claimed = repo.claim_draft_session_for_send("compose_send_5", "")
        val late = repo.save_draft(subject = "Hello", body_html = "<p>1</p>", session_id = "compose_send_5")

        assertNull(claimed)
        assertTrue(late.exceptionOrNull() is DraftSessionClosedException)
        coVerify(exactly = 0) { mail_api.create_draft(any()) }
    }

    @Test
    fun `send claims the draft that an in flight autosave just created`() = runTest {
        every { session_key_store.get_identity_key() } returns "test_identity_key"
        coEvery { mail_api.create_draft(any()) } returns
            org.astermail.android.api.mail.CreateDraftResponse(id = draft_uuid, version = 1)

        repo.save_draft(subject = "Hello", body_html = "<p>1</p>", session_id = "compose_send_6")
        val claimed = repo.claim_draft_session_for_send("compose_send_6", "")

        assertEquals(draft_uuid, claimed)
    }

    @Test
    fun `failed send reopens the session on the same draft`() = runTest {
        every { session_key_store.get_identity_key() } returns "test_identity_key"
        coEvery { mail_api.create_draft(any()) } returns
            org.astermail.android.api.mail.CreateDraftResponse(id = draft_uuid, version = 1)
        coEvery { mail_api.update_draft(draft_uuid, any()) } returns
            org.astermail.android.api.mail.UpdateDraftResponse(success = true, version = 2)

        repo.save_draft(subject = "Hello", body_html = "<p>1</p>", session_id = "compose_send_7")
        val claimed = repo.claim_draft_session_for_send("compose_send_7", "")
        repo.reopen_draft_session("compose_send_7", claimed)
        val resumed = repo.save_draft(subject = "Hello", body_html = "<p>12</p>", session_id = "compose_send_7")

        assertEquals(draft_uuid, resumed.getOrThrow())
        coVerify(exactly = 1) { mail_api.create_draft(any()) }
        coVerify(exactly = 1) { mail_api.update_draft(draft_uuid, any()) }
    }

    @Test
    fun `claimed draft is deleted after the send and stays closed`() = runTest {
        every { session_key_store.get_identity_key() } returns "test_identity_key"
        coEvery { mail_api.create_draft(any()) } returns
            org.astermail.android.api.mail.CreateDraftResponse(id = draft_uuid, version = 1)
        coEvery { mail_api.delete_draft(draft_uuid) } returns DeleteResponse(success = true, deleted_count = 1)

        repo.save_draft(subject = "Hello", body_html = "<p>1</p>", session_id = "compose_send_8")
        val claimed = repo.claim_draft_session_for_send("compose_send_8", "")
        val deleted = await_real { repo.discard_sent_draft(claimed, "compose_send_8").await() }
        val late = repo.save_draft(subject = "Hello", body_html = "<p>12</p>", session_id = "compose_send_8")

        assertTrue(deleted)
        assertTrue(late.isFailure)
        coVerify(exactly = 1) { mail_api.delete_draft(draft_uuid) }
        coVerify(exactly = 1) { mail_api.create_draft(any()) }
    }

    @Test
    fun `thread draft is hidden while its undo send is queued`() = runTest {
        stub_thread_draft("thread_b")

        pending_send_dao.upsert(pending_row(id = "pending_1", status = "pending", draft_id = draft_uuid))
        assertNull(repo.fetch_thread_draft("thread_b"))

        pending_send_dao.upsert(pending_row(id = "pending_1", status = "failed", draft_id = draft_uuid))
        assertNotNull(repo.fetch_thread_draft("thread_b"))
    }

    @Test
    fun `draft_changes emits when the sent draft is deleted`() = runTest {
        coEvery { mail_api.delete_draft(draft_uuid) } returns DeleteResponse(success = true, deleted_count = 1)
        val signal = CompletableDeferred<Unit>()
        val watcher = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default).launch(
            start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED,
        ) {
            repo.draft_changes.first()
            signal.complete(Unit)
        }

        await_real { repo.discard_sent_draft(draft_uuid, "compose_send_4").await() }
        await_real { signal.await() }
        watcher.cancel()
    }

    @Test
    fun `decrypt_single_thread_message with null envelope returns empty fields`() {
        val item = ThreadMessageItem(
            id = "msg_null",
            item_type = "received",
            encrypted_envelope = null,
            envelope_nonce = null,
            message_ts = "2026-04-26T10:00:00Z",
            created_at = "2026-04-26T10:00:00Z",
        )

        val result = kotlinx.coroutines.runBlocking { repo.decrypt_single_thread_message(item) }

        assertEquals("msg_null", result.id)
        assertEquals("", result.sender_name)
        assertEquals("", result.sender_email)
        assertEquals("", result.body_text)
        assertNull(result.body_html)
        assertFalse(result.is_encrypted)
    }

    @Test
    fun `decrypt_single_thread_message with encrypted envelope falls back gracefully`() {
        every { session_key_store.get_identity_key() } returns null
        every { session_key_store.get_passphrase() } returns null

        val item = ThreadMessageItem(
            id = "msg_enc",
            item_type = "received",
            encrypted_envelope = "c29tZV9lbmNyeXB0ZWRfZGF0YQ==",
            envelope_nonce = "c29tZV9ub25jZQ==",
            message_ts = "2026-04-26T10:00:00Z",
            created_at = "2026-04-26T10:00:00Z",
        )

        val result = kotlinx.coroutines.runBlocking { repo.decrypt_single_thread_message(item) }

        assertEquals("msg_enc", result.id)
        assertTrue(result.is_encrypted)
        assertEquals("", result.sender_name)
        assertEquals("", result.body_text)
    }

    @Test
    fun `fetch_inbox with custom limit passes limit to api`() = runTest {
        coEvery { mail_api.list_messages(limit = eq(25), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns
            MailItemsListResponse(items = emptyList(), has_more = false, next_cursor = null, total = 0)

        repo.fetch_inbox(limit = 25)
        coVerify { mail_api.list_messages(limit = 25, any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `fetch_inbox with default limit uses 50`() = runTest {
        coEvery { mail_api.list_messages(limit = eq(50), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns
            MailItemsListResponse(items = emptyList(), has_more = false, next_cursor = null, total = 0)

        repo.fetch_inbox()
        coVerify { mail_api.list_messages(limit = 50, any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `fetch_sent routes to list_messages with sent type`() = runTest {
        coEvery { mail_api.list_messages(any(), any(), any(), item_type = eq("sent"), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns
            MailItemsListResponse(items = emptyList(), has_more = false, next_cursor = null, total = 0)

        val result = repo.fetch_sent()
        assertTrue(result.isSuccess)
        coVerify { mail_api.list_messages(any(), any(), any(), item_type = "sent", any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun `fetch_drafts routes to list_messages with draft type`() = runTest {
        coEvery { mail_api.list_drafts(any(), any()) } returns
            org.astermail.android.api.mail.DraftsListResponse(items = emptyList(), next_cursor = null, has_more = false)

        val result = repo.fetch_drafts()
        assertTrue(result.isSuccess)
        coVerify { mail_api.list_drafts(any(), any()) }
    }

    @Test
    fun `fetch_starred routes with is_starred true`() = runTest {
        coEvery { mail_api.list_messages(any(), any(), any(), any(), is_starred = eq(true), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns
            MailItemsListResponse(items = emptyList(), has_more = false, next_cursor = null, total = 0)

        val result = repo.fetch_starred()
        assertTrue(result.isSuccess)
    }

    @Test
    fun `fetch_trash routes with is_trashed true`() = runTest {
        coEvery { mail_api.list_messages(any(), any(), any(), any(), any(), is_trashed = eq(true), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns
            MailItemsListResponse(items = emptyList(), has_more = false, next_cursor = null, total = 0)

        val result = repo.fetch_trash()
        assertTrue(result.isSuccess)
    }

    @Test
    fun `fetch_spam routes with is_spam true`() = runTest {
        coEvery { mail_api.list_messages(any(), any(), any(), any(), any(), any(), any(), is_spam = eq(true), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns
            MailItemsListResponse(items = emptyList(), has_more = false, next_cursor = null, total = 0)

        val result = repo.fetch_spam()
        assertTrue(result.isSuccess)
    }

    @Test
    fun `fetch_archive routes with is_archived true`() = runTest {
        coEvery { mail_api.list_messages(any(), any(), any(), any(), any(), any(), is_archived = eq(true), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns
            MailItemsListResponse(items = emptyList(), has_more = false, next_cursor = null, total = 0)

        val result = repo.fetch_archive()
        assertTrue(result.isSuccess)
    }

    @Test
    fun `fetch_all_for_search error on page 2 propagates`() = runTest {
        val page1_items = (1..50).map { fake_mail_item("p1_$it") }
        coEvery {
            mail_api.list_messages(limit = 200, cursor = isNull(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
        } returns MailItemsListResponse(page1_items, has_more = true, next_cursor = "c1", total = 100)

        coEvery {
            mail_api.list_messages(limit = 200, cursor = eq("c1"), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any())
        } throws RuntimeException("page 2 error")

        val result = repo.fetch_all_for_search()

        assertTrue(result.isFailure)
        assertEquals("page 2 error", result.exceptionOrNull()?.message)
    }

    @Test
    fun `fetch_all_for_search with empty first page returns empty list`() = runTest {
        coEvery { mail_api.list_messages(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns
            MailItemsListResponse(items = emptyList(), has_more = false, next_cursor = null, total = 0)

        val result = repo.fetch_all_for_search()

        assertTrue(result.isSuccess)
        assertTrue(result.getOrThrow().isEmpty())
    }

    @Test
    fun `get_stats error propagates`() = runTest {
        coEvery { mail_api.get_stats() } throws RuntimeException("stats unavailable")

        val result = repo.get_stats()

        assertTrue(result.isFailure)
        assertEquals("stats unavailable", result.exceptionOrNull()?.message)
    }

    @Test
    fun `mark_read error propagates`() = runTest {
        coEvery { mail_api.patch_metadata(any(), any()) } throws RuntimeException("patch error")

        val result = repo.mark_read("item_1", true)

        assertTrue(result.isFailure)
    }

    @Test
    fun `toggle_star error propagates`() = runTest {
        coEvery { mail_api.patch_metadata(any(), any()) } throws RuntimeException("star error")

        val result = repo.toggle_star("item_1", true)

        assertTrue(result.isFailure)
    }

    @Test
    fun `archive error propagates`() = runTest {
        coEvery { mail_api.bulk_action(any()) } throws RuntimeException("archive error")

        val result = repo.archive(listOf("a", "b"))

        assertTrue(result.isFailure)
        assertEquals("archive error", result.exceptionOrNull()?.message)
    }

    @Test
    fun `trash error propagates`() = runTest {
        coEvery { mail_api.bulk_action(any()) } throws RuntimeException("trash error")

        val result = repo.trash(listOf("x"))

        assertTrue(result.isFailure)
    }

    @Test
    fun `mark_spam error propagates`() = runTest {
        coEvery { mail_api.bulk_action(any()) } throws RuntimeException("spam error")

        val result = repo.mark_spam(listOf("s"))

        assertTrue(result.isFailure)
    }

    @Test
    fun `delete_permanent error propagates`() = runTest {
        coEvery { mail_api.delete_permanent(any()) } throws RuntimeException("delete error")

        val result = repo.delete_permanent("item_1")

        assertTrue(result.isFailure)
    }

    @Test
    fun `delete_permanent treats an already deleted item as done`() = runTest {
        coEvery { mail_api.delete_permanent(any()) } throws org.astermail.android.api.ApiError.NotFoundError

        val result = repo.delete_permanent("item_1")

        assertTrue(result.isSuccess)
    }

    @Test
    fun `delete_draft treats an already deleted draft as done`() = runTest {
        coEvery { mail_api.delete_draft(any()) } throws org.astermail.android.api.ApiError.NotFoundError

        val result = repo.delete_draft("5b0c7c3e-2a41-4f6e-9d7a-1c2b3d4e5f60")

        assertTrue(result.isSuccess)
    }

    @Test
    fun `trash treats items and conversations that are already gone as done`() = runTest {
        coEvery { mail_api.bulk_action(any()) } returns BulkScopeResponse(affected_count = 1)
        coEvery { mail_api.get_message("gone") } throws org.astermail.android.api.ApiError.NotFoundError
        coEvery { mail_api.get_message("kept") } returns fake_mail_item("kept").copy(is_trashed = true)
        coEvery { mail_api.trash_thread("thread_gone", true) } throws org.astermail.android.api.ApiError.NotFoundError

        val result = repo.trash(listOf("kept", "gone"), thread_tokens = listOf("thread_gone"))

        assertTrue(result.isSuccess)
    }

    @Test
    fun `trash still fails when an item exists but was not trashed`() = runTest {
        coEvery { mail_api.bulk_action(any()) } returns BulkScopeResponse(affected_count = 0)
        coEvery { mail_api.get_message("kept") } returns fake_mail_item("kept").copy(is_trashed = false)

        val result = repo.trash(listOf("kept"))

        assertTrue(result.isFailure)
    }

    @Test
    fun `fetch_inbox has_more and next_cursor are preserved`() = runTest {
        val items = listOf(fake_mail_item("i1"))
        coEvery { mail_api.list_messages(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns
            MailItemsListResponse(items = items, has_more = true, next_cursor = "cursor_abc", total = 100)

        val result = repo.fetch_inbox()
        val page = result.getOrThrow()

        assertTrue(page.has_more)
        assertEquals("cursor_abc", page.next_cursor)
        assertEquals(100, page.total)
    }

    @Test
    fun `decrypt_single_thread_message with metadata extracts is_read`() {
        val item = ThreadMessageItem(
            id = "msg_meta",
            item_type = "received",
            message_ts = "2026-04-26T10:00:00Z",
            created_at = "2026-04-26T10:00:00Z",
            metadata = MailItemMetadata(is_read = false),
        )

        val result = kotlinx.coroutines.runBlocking { repo.decrypt_single_thread_message(item) }

        assertFalse(result.is_read)
    }

    @Test
    fun `decrypt_single_thread_message without metadata defaults received to unread`() {
        val item = ThreadMessageItem(
            id = "msg_no_meta",
            item_type = "received",
            message_ts = "2026-04-26T10:00:00Z",
            created_at = "2026-04-26T10:00:00Z",
            metadata = null,
        )

        val result = kotlinx.coroutines.runBlocking { repo.decrypt_single_thread_message(item) }

        assertFalse(result.is_read)
    }

    @Test
    fun `fetch_inbox item without thread_token has null thread_token`() = runTest {
        val item = fake_mail_item("no_thread", thread_token = null)
        coEvery { mail_api.list_messages(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns
            MailItemsListResponse(items = listOf(item), has_more = false, next_cursor = null, total = 1)

        val result = repo.fetch_inbox()
        val inbox_item = result.getOrThrow().items[0]

        assertNull(inbox_item.thread_token)
    }

    @Test
    fun `server is_read true overrides stale metadata is_read false`() = runTest {
        val item = MailItem(
            id = "stuck_unread",
            item_type = "received",
            encrypted_envelope = null,
            envelope_nonce = null,
            message_ts = "2026-04-26T10:00:00Z",
            created_at = "2026-04-26T10:00:00Z",
            is_read = true,
            metadata = MailItemMetadata(is_read = false),
        )
        coEvery { mail_api.list_messages(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns
            MailItemsListResponse(items = listOf(item), has_more = false, next_cursor = null, total = 1)

        val inbox_item = repo.fetch_inbox().getOrThrow().items[0]

        assertTrue(inbox_item.is_read)
    }

    @Test
    fun `unread when both server and metadata are unread`() = runTest {
        val item = MailItem(
            id = "genuinely_unread",
            item_type = "received",
            encrypted_envelope = null,
            envelope_nonce = null,
            message_ts = "2026-04-26T10:00:00Z",
            created_at = "2026-04-26T10:00:00Z",
            is_read = false,
            metadata = MailItemMetadata(is_read = false),
        )
        coEvery { mail_api.list_messages(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns
            MailItemsListResponse(items = listOf(item), has_more = false, next_cursor = null, total = 1)

        val inbox_item = repo.fetch_inbox().getOrThrow().items[0]

        assertFalse(inbox_item.is_read)
    }

    @Test
    fun `server unread flag wins over stale read metadata`() = runTest {
        val item = MailItem(
            id = "meta_read",
            item_type = "received",
            encrypted_envelope = null,
            envelope_nonce = null,
            message_ts = "2026-04-26T10:00:00Z",
            created_at = "2026-04-26T10:00:00Z",
            is_read = false,
            metadata = MailItemMetadata(is_read = true),
        )
        coEvery { mail_api.list_messages(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns
            MailItemsListResponse(items = listOf(item), has_more = false, next_cursor = null, total = 1)

        val inbox_item = repo.fetch_inbox().getOrThrow().items[0]

        assertFalse(inbox_item.is_read)
    }

    @Test
    fun `fresh delivered item with no metadata uses server unread flag`() = runTest {
        val item = MailItem(
            id = "fresh",
            item_type = "received",
            encrypted_envelope = null,
            envelope_nonce = null,
            message_ts = "2026-04-26T10:00:00Z",
            created_at = "2026-04-26T10:00:00Z",
            is_read = false,
            metadata = null,
        )
        coEvery { mail_api.list_messages(any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns
            MailItemsListResponse(items = listOf(item), has_more = false, next_cursor = null, total = 1)

        val inbox_item = repo.fetch_inbox().getOrThrow().items[0]

        assertFalse(inbox_item.is_read)
    }

    @Test
    fun `fetch_single_message with metadata preserves flags`() = runTest {
        val item = MailItem(
            id = "flagged_single",
            item_type = "received",
            message_ts = "2026-04-26T10:00:00Z",
            created_at = "2026-04-26T10:00:00Z",
            metadata = MailItemMetadata(
                is_read = true,
                is_starred = true,
                has_attachments = true,
            ),
        )
        coEvery { mail_api.get_message("flagged_single") } returns item

        val result = repo.fetch_single_message("flagged_single")
        val inbox_item = result.getOrThrow()

        assertTrue(inbox_item.is_read)
        assertTrue(inbox_item.is_starred)
        assertTrue(inbox_item.has_attachments)
    }

    private fun pending_row(
        id: String,
        status: String = "pending",
        draft_id: String? = null,
        to: String = "friend@astermail.org",
        fire_at_ms: Long = 0L,
        priority: String? = null,
    ): PendingSendEntity = PendingSendEntity(
        id = id,
        to_json = "[\"$to\"]",
        cc_json = "[]",
        bcc_json = "[]",
        subject = "Subject",
        body_html = "<p>body</p>",
        sender_email = "me@astermail.org",
        sender_display_name = null,
        thread_token = null,
        expires_at = null,
        expiry_password = null,
        attachments_json = "[]",
        sender_alias_hash = null,
        suppress_branding = null,
        draft_id = draft_id,
        fire_at_ms = fire_at_ms,
        status = status,
        created_at_ms = 0L,
        priority = priority,
    )

    private fun wait_until(timeout_ms: Long = 2000L, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeout_ms
        while (System.currentTimeMillis() < deadline) {
            if (predicate()) return
            Thread.sleep(10)
        }
    }

    @Test
    fun `persist_and_schedule_undo_send stores a pending row and writes a safety draft`() = runTest {
        coEvery { mail_api.create_draft(any()) } returns
            org.astermail.android.api.mail.CreateDraftResponse(id = "safety_draft_1", success = true)

        await_real {
            repo.persist_and_schedule_undo_send(
                pending_id = "pend_1",
                to = listOf("friend@astermail.org"),
                cc = emptyList(),
                bcc = emptyList(),
                subject = "Hi",
                body_html = "<p>hello</p>",
                sender_email = "me@astermail.org",
                sender_display_name = null,
                thread_token = null,
                expires_at = null,
                expiry_password = null,
                attachments = emptyList(),
                sender_alias_hash = null,
                suppress_branding = null,
                delay_ms = 10_000L,
                draft_id = null,
            )
        }

        val row = pending_send_dao.get_by_id("pend_1")
        assertNotNull(row)
        assertEquals("pending", row!!.status)
        assertEquals("safety_draft_1", row.draft_id)
        coVerify { mail_api.create_draft(any()) }
    }

    @Test
    fun `the queued row keeps the subject body and message password sealed at rest`() = runTest {
        coEvery { mail_api.create_draft(any()) } returns
            org.astermail.android.api.mail.CreateDraftResponse(id = "safety_draft_s", success = true)

        await_real {
            repo.persist_and_schedule_undo_send(
                pending_id = "pend_sealed",
                to = listOf("pal@outside.example"),
                cc = emptyList(),
                bcc = emptyList(),
                subject = "Quarterly plans",
                body_html = "<p>hello there</p>",
                sender_email = "me@astermail.org",
                sender_display_name = null,
                thread_token = null,
                expires_at = null,
                expiry_password = "correct horse battery 42",
                attachments = emptyList(),
                sender_alias_hash = null,
                suppress_branding = null,
                delay_ms = 10_000L,
                draft_id = null,
            )
        }

        val stored = pending_send_dao.rows["pend_sealed"]!!
        assertTrue(OutboxRowSeal.is_sealed(stored.subject))
        assertTrue(OutboxRowSeal.is_sealed(stored.body_html))
        assertTrue(OutboxRowSeal.is_sealed(stored.expiry_password!!))
        val at_rest = stored.toString()
        assertFalse(at_rest.contains("Quarterly plans"))
        assertFalse(at_rest.contains("hello there"))
        assertFalse(at_rest.contains("correct horse battery 42"))
        val opened = OutboxRowSeal.open(OutboxFileCipher { outbox_row_key.copyOf() }, stored)
        assertEquals("Quarterly plans", opened.subject)
        assertEquals("<p>hello there</p>", opened.body_html)
        assertEquals("correct horse battery 42", opened.expiry_password)
    }

    @Test
    fun `run_pending_send delivers a sealed row`() = runTest {
        pending_send_dao.upsert(
            OutboxRowSeal.seal(
                OutboxFileCipher { outbox_row_key.copyOf() },
                pending_row("pend_seal_ok", draft_id = "draft_seal"),
            ),
        )
        every { session_key_store.has_ratchet_keys() } returns true
        coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any()) } returns "enc_ratchet_body"
        coEvery { send_api.send_simple(any()) } returns
            SimpleSendResponse(success = true, message = "ok", mail_item_id = "sent_seal")
        coEvery { mail_api.delete_draft(any()) } returns DeleteResponse(success = true, deleted_count = 1)

        assertEquals(PendingSendOutcome.SENT, repo.run_pending_send("pend_seal_ok"))
        coVerify(exactly = 1) { send_api.send_simple(any()) }
    }

    @Test
    fun `run_pending_send fails a row it cannot open and sends nothing`() = runTest {
        pending_send_dao.upsert(
            OutboxRowSeal.seal(OutboxFileCipher { ByteArray(32) { 99 } }, pending_row("pend_seal_bad")),
        )
        every { session_key_store.has_ratchet_keys() } returns true

        assertEquals(PendingSendOutcome.FAILED, repo.run_pending_send("pend_seal_bad"))
        assertEquals("failed", pending_send_dao.rows["pend_seal_bad"]?.status)
        coVerify(exactly = 0) { send_api.send_simple(any()) }
        coVerify(exactly = 0) { send_api.send_external(any()) }
    }

    @Test
    fun `run_pending_send delivers once and reports gone on a second run`() = runTest {
        pending_send_dao.upsert(pending_row("pend_2", draft_id = "draft_2"))
        every { session_key_store.has_ratchet_keys() } returns true
        coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any()) } returns "enc_ratchet_body"
        coEvery { send_api.send_simple(any()) } returns SimpleSendResponse(success = true, message = "ok", mail_item_id = "sent_2")
        coEvery { mail_api.delete_draft(any()) } returns DeleteResponse(success = true, deleted_count = 1)

        val first = repo.run_pending_send("pend_2")

        assertEquals(PendingSendOutcome.SENT, first)
        assertNull(pending_send_dao.get_by_id("pend_2"))
        coVerify(exactly = 1) { send_api.send_simple(any()) }
        coVerify { mail_api.delete_draft("draft_2") }

        val second = repo.run_pending_send("pend_2")

        assertEquals(PendingSendOutcome.GONE, second)
        coVerify(exactly = 1) { send_api.send_simple(any()) }
    }

    @Test
    fun `run_pending_send keeps the row and draft when the send throws`() = runTest {
        pending_send_dao.upsert(pending_row("pend_3", draft_id = "draft_3"))
        coEvery { send_api.send_simple(any()) } throws RuntimeException("network down")

        val outcome = repo.run_pending_send("pend_3")

        assertEquals(PendingSendOutcome.RETRY, outcome)
        assertEquals("pending", pending_send_dao.get_by_id("pend_3")?.status)
        coVerify(exactly = 0) { mail_api.delete_draft(any()) }
    }

    @Test
    fun `run_pending_send keeps the row and draft when the server rejects the send`() = runTest {
        pending_send_dao.upsert(pending_row("pend_4", draft_id = "draft_4"))
        coEvery { send_api.send_simple(any()) } returns SimpleSendResponse(success = false, message = "rejected", mail_item_id = null)

        val outcome = repo.run_pending_send("pend_4")

        assertEquals(PendingSendOutcome.RETRY, outcome)
        assertEquals("pending", pending_send_dao.get_by_id("pend_4")?.status)
        coVerify(exactly = 0) { mail_api.delete_draft(any()) }
    }

    @Test
    fun `run_pending_send marks failed when recipient prekey bundle is missing`() = runTest {
        every { session_key_store.has_ratchet_keys() } returns true
        every { session_key_store.get_user_email() } returns "me@astermail.org"
        coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any()) } throws
            RatchetEncryptionException("friend@astermail.org", "no prekey bundle available for recipient")
        pending_send_dao.upsert(pending_row("pend_perm", draft_id = "draft_perm"))

        val outcome = repo.run_pending_send("pend_perm")

        assertEquals(PendingSendOutcome.FAILED, outcome)
        assertEquals("failed", pending_send_dao.get_by_id("pend_perm")?.status)
        coVerify(exactly = 0) { mail_api.delete_draft(any()) }
    }

    @Test
    fun `run_pending_send does nothing for an already-undone send`() = runTest {
        val outcome = repo.run_pending_send("never_persisted")

        assertEquals(PendingSendOutcome.GONE, outcome)
        coVerify(exactly = 0) { send_api.send_simple(any()) }
        coVerify(exactly = 0) { mail_api.delete_draft(any()) }
    }

    @Test
    fun `an undo send safety draft of a forward keeps its source`() = runTest {
        every { session_key_store.get_identity_key() } returns "test_identity_key"
        val captured = slot<org.astermail.android.api.mail.CreateDraftRequestBody>()
        coEvery { mail_api.create_draft(capture(captured)) } returns
            org.astermail.android.api.mail.CreateDraftResponse(id = "safety_draft_fwd", success = true)

        repo.schedule_send_with_undo(
            to = listOf("friend@astermail.org"),
            cc = emptyList(),
            bcc = emptyList(),
            subject = "Fwd: Hi",
            body_html = "<p>hello</p>",
            sender_email = "me@astermail.org",
            sender_display_name = null,
            undo_seconds = 10,
            forward_source_id = "550e8400-e29b-41d4-a716-446655440000",
        )

        assertEquals("forward", captured.captured.draft_type)
        assertEquals("550e8400-e29b-41d4-a716-446655440000", captured.captured.reply_to_id)
        repo.pending_undo_send.value!!.undo()
        wait_until { pending_send_dao.rows.isEmpty() }
    }

    @Test
    fun `undo cancels a scheduled send without deleting the draft`() = runTest {
        coEvery { mail_api.create_message(any()) } returns CreateMailItemResponse(id = "safety_draft_6", success = true)
        coEvery { mail_api.create_draft(any()) } returns
            org.astermail.android.api.mail.CreateDraftResponse(id = "undone_copy", success = true)

        repo.schedule_send_with_undo(
            to = listOf("friend@astermail.org"),
            cc = emptyList(),
            bcc = emptyList(),
            subject = "Hi",
            body_html = "<p>hello</p>",
            sender_email = "me@astermail.org",
            sender_display_name = null,
            undo_seconds = 10,
            draft_id = null,
        )

        val pending = repo.pending_undo_send.value
        assertNotNull(pending)
        pending!!.undo()

        wait_until { pending_send_dao.rows.isEmpty() }

        assertNull(repo.pending_undo_send.value)
        assertTrue(pending_send_dao.rows.isEmpty())
        coVerify(exactly = 0) { send_api.send_simple(any()) }
        coVerify(exactly = 0) { send_api.send_external(any()) }
        coVerify(exactly = 0) { mail_api.delete_draft(any()) }
    }

    @Test
    fun `undo cancels the send that was already queued for the draft`() = runTest {
        every { session_key_store.get_user_id() } returns "user_1"
        pending_send_dao.upsert(pending_row("pend_queued", draft_id = "draft_q"))
        coEvery { mail_api.create_draft(any()) } returns
            org.astermail.android.api.mail.CreateDraftResponse(id = "undone_copy", success = true)

        val result = repo.schedule_send_with_undo(
            to = listOf("friend@astermail.org"),
            cc = emptyList(),
            bcc = emptyList(),
            subject = "Hi",
            body_html = "<p>hello</p>",
            sender_email = "me@astermail.org",
            sender_display_name = null,
            undo_seconds = 10,
            draft_id = "draft_q",
        )

        assertEquals("pend_queued", result.getOrNull())
        val pending = repo.pending_undo_send.value
        assertNotNull(pending)
        pending!!.undo()

        wait_until { pending_send_dao.rows.isEmpty() }

        assertNull(pending_send_dao.get_by_id("pend_queued"))
        coVerify(exactly = 0) { send_api.send_simple(any()) }
    }

    private suspend fun schedule_threaded_reply(): String {
        every { session_key_store.get_user_id() } returns "user_1"
        coEvery { mail_api.create_draft(any()) } returns
            org.astermail.android.api.mail.CreateDraftResponse(id = "safety_reply", success = true)
        val pending_id = repo.schedule_send_with_undo(
            to = listOf("friend@astermail.org"),
            cc = emptyList(),
            bcc = emptyList(),
            subject = "Re: Hi",
            body_html = "<p>thanks</p>",
            sender_email = "me@astermail.org",
            sender_display_name = "Me",
            thread_token = "thread_1",
            undo_seconds = 10,
            draft_id = null,
            reply_to_id = "msg_1",
        ).getOrThrow()
        wait_until(5000L) { runBlocking { pending_send_dao.get_by_id(pending_id)?.draft_id } != null }
        return pending_id
    }

    @Test
    fun `undo send adds the reply to the thread at once for its pending id`() = runTest {
        val pending_id = schedule_threaded_reply()

        val sends = repo.optimistic_sends.value
        assertEquals(1, sends.size)
        val send = sends.single()
        assertEquals(pending_id, send.pending_id)
        assertEquals("user_1", send.account_id)
        assertEquals("thread_1", send.thread_token)
        assertEquals("msg_1", send.reply_to_id)
        assertEquals(optimistic_send_message_id(pending_id), send.message.id)
        assertEquals("thanks", send.message.body_text)
        assertFalse(send.committed)
    }

    @Test
    fun `undo send without a thread adds nothing to any thread`() = runTest {
        coEvery { mail_api.create_message(any()) } returns CreateMailItemResponse(id = "safety_new", success = true)

        repo.schedule_send_with_undo(
            to = listOf("friend@astermail.org"),
            cc = emptyList(),
            bcc = emptyList(),
            subject = "Hi",
            body_html = "<p>hello</p>",
            sender_email = "me@astermail.org",
            sender_display_name = null,
            undo_seconds = 10,
            draft_id = null,
        )

        assertTrue(repo.optimistic_sends.value.isEmpty())
    }

    @Test
    fun `undo removes the optimistic reply and restores the draft`() = runTest {
        val pending_id = schedule_threaded_reply()
        val restored = CompletableDeferred<String>()
        val collector = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default).launch {
            restored.complete(repo.undo_restored_drafts.first())
        }
        wait_until { collector.isActive }
        Thread.sleep(50)
        val safety_draft = pending_send_dao.get_by_id(pending_id)?.draft_id

        val undone = await_real { repo.undo_pending_send_now(pending_id) }

        assertTrue(undone)
        assertTrue(repo.optimistic_sends.value.isEmpty())
        assertNull(pending_send_dao.get_by_id(pending_id))
        wait_until { restored.isCompleted }
        val restored_id = restored.await()
        assertTrue(restored_id.isNotBlank())
        if (!safety_draft.isNullOrBlank()) assertEquals(safety_draft, restored_id)
        collector.cancel()
        coVerify(exactly = 0) { send_api.send_simple(any()) }
    }

    @Test
    fun `undo writes the sent content into the open draft`() = runTest {
        every { session_key_store.get_identity_key() } returns "test_identity_key"
        in_memory_prefs("draft_bases").edit().putString(draft_uuid, "3|")
        coEvery { mail_api.get_draft(draft_uuid) } returns mockk(relaxed = true) {
            every { version } returns 3
        }
        coEvery { mail_api.update_draft(draft_uuid, any()) } returns
            org.astermail.android.api.mail.UpdateDraftResponse(success = true, version = 4)
        val pending_id = repo.schedule_send_with_undo(
            to = listOf("friend@astermail.org"),
            cc = emptyList(),
            bcc = emptyList(),
            subject = "Re: Hi",
            body_html = "<p>final words</p>",
            sender_email = "me@astermail.org",
            sender_display_name = "Me",
            thread_token = "thread_1",
            undo_seconds = 10,
            draft_id = draft_uuid,
            reply_to_id = "msg_1",
        ).getOrThrow()

        val undone = await_real { repo.undo_pending_send_now(pending_id) }

        assertTrue(undone)
        coVerify(exactly = 1) { mail_api.update_draft(draft_uuid, any()) }
        coVerify(exactly = 0) { mail_api.create_draft(any()) }
        coVerify(exactly = 0) { send_api.send_simple(any()) }
    }

    @Test
    fun `undo after the worker claimed the send keeps the reply in the thread`() = runTest {
        val pending_id = schedule_threaded_reply()
        assertEquals(1, pending_send_dao.mark_sending(pending_id, System.currentTimeMillis()))

        val undone = await_real { repo.undo_pending_send_now(pending_id) }

        assertFalse(undone)
        assertEquals(1, repo.optimistic_sends.value.size)
        assertNotNull(pending_send_dao.get_by_id(pending_id))
    }

    @Test
    fun `undo after an account switch keeps the message out of the other account`() = runTest {
        val pending_id = schedule_threaded_reply()
        var live = "user_2"
        every { session_key_store.get_user_id() } answers { live }
        val held = CompletableDeferred<Unit>()
        val collector = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default).launch {
            repo.undo_send_held.first()
            held.complete(Unit)
        }
        wait_until { collector.isActive }
        Thread.sleep(50)

        val undone = await_real { repo.undo_pending_send_now(pending_id) }

        assertFalse(undone)
        coVerify(exactly = 1) { mail_api.create_draft(any()) }
        coVerify(exactly = 0) { mail_api.update_draft(any(), any()) }
        assertEquals("undone", pending_send_dao.get_by_id(pending_id)?.status)
        wait_until { held.isCompleted }
        assertTrue(held.isCompleted)
        collector.cancel()
        coVerify(exactly = 0) { send_api.send_simple(any()) }
        assertEquals(PendingSendOutcome.GONE, await_real { repo.run_pending_send(pending_id) })
        coVerify(exactly = 0) { send_api.send_simple(any()) }

        live = "user_1"
        await_real { repo.reconcile_pending_sends() }

        assertNull(pending_send_dao.get_by_id(pending_id))
        coVerify(exactly = 2) { mail_api.create_draft(any()) }
    }

    @Test
    fun `undo keeps the message when the account switches while the draft is restored`() = runTest {
        val pending_id = schedule_threaded_reply()
        var live = "user_1"
        every { session_key_store.get_user_id() } answers { live }
        coEvery { mail_api.create_draft(any()) } answers {
            live = "user_2"
            org.astermail.android.api.mail.CreateDraftResponse(id = "restored_reply", success = true)
        }

        val undone = await_real { repo.undo_pending_send_now(pending_id) }

        assertFalse(undone)
        val row = pending_send_dao.get_by_id(pending_id)
        assertNotNull(row)
        assertEquals("undone", row!!.status)
    }

    @Test
    fun `commit keeps the reply until the server copy arrives and never duplicates it`() = runTest {
        val pending_id = schedule_threaded_reply()
        every { session_key_store.has_ratchet_keys() } returns true
        coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any()) } returns "enc_ratchet_body"
        coEvery { send_api.send_simple(any()) } returns
            SimpleSendResponse(success = true, message = "ok", mail_item_id = "server_sent_1")

        val outcome = await_real { repo.run_pending_send(pending_id) }

        assertEquals(PendingSendOutcome.SENT, outcome)
        val send = repo.optimistic_sends.value.single()
        assertTrue(send.committed)
        assertEquals("server_sent_1", send.mail_item_id)
        val before = optimistic_sends_for_thread(
            sends = repo.optimistic_sends.value,
            account_id = "user_1",
            thread_token = "thread_1",
            item_id = "msg_1",
            server_messages = emptyList(),
        )
        assertEquals(listOf(optimistic_send_message_id(pending_id)), before.map { it.id })
        val server_copy = send.message.copy(
            id = "server_sent_1",
            raw_item = send.message.raw_item.copy(id = "server_sent_1", send_status = null),
        )
        val after = optimistic_sends_for_thread(
            sends = repo.optimistic_sends.value,
            account_id = "user_1",
            thread_token = "thread_1",
            item_id = "msg_1",
            server_messages = listOf(server_copy),
        )
        assertTrue(after.isEmpty())
    }

    @Test
    fun `a failed send keeps the reply in its thread as failed`() = runTest {
        val pending_id = schedule_threaded_reply()
        every { session_key_store.has_ratchet_keys() } returns true
        every { session_key_store.get_user_email() } returns "me@astermail.org"
        coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any()) } throws
            RatchetEncryptionException("friend@astermail.org", "no prekey bundle available for recipient")

        val outcome = await_real { repo.run_pending_send(pending_id) }

        assertEquals(PendingSendOutcome.FAILED, outcome)
        val send = repo.optimistic_sends.value.single()
        assertEquals(OptimisticSendPhase.FAILED, send.phase)
        val shown = optimistic_sends_for_thread(
            sends = repo.optimistic_sends.value,
            account_id = "user_1",
            thread_token = "thread_1",
            item_id = "msg_1",
            server_messages = emptyList(),
        )
        assertEquals(listOf(OPTIMISTIC_FAILED_STATUS), shown.map { it.raw_item.send_status })
    }

    @Test
    fun `retrying a failed reply shows it as sending again`() = runTest {
        val pending_id = schedule_threaded_reply()
        every { session_key_store.has_ratchet_keys() } returns true
        every { session_key_store.get_user_email() } returns "me@astermail.org"
        coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any()) } throws
            RatchetEncryptionException("friend@astermail.org", "no prekey bundle available for recipient")
        await_real { repo.run_pending_send(pending_id) }

        repo.retry_failed_send(pending_id)

        assertEquals(OptimisticSendPhase.SENDING, repo.optimistic_sends.value.single().phase)
        assertEquals("pending", pending_send_dao.rows[pending_id]?.status)
    }

    @Test
    fun `discarding a failed reply removes it from the thread`() = runTest {
        val pending_id = schedule_threaded_reply()
        every { session_key_store.has_ratchet_keys() } returns true
        every { session_key_store.get_user_email() } returns "me@astermail.org"
        coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any()) } throws
            RatchetEncryptionException("friend@astermail.org", "no prekey bundle available for recipient")
        await_real { repo.run_pending_send(pending_id) }

        repo.discard_failed_send(pending_id)

        assertTrue(repo.optimistic_sends.value.isEmpty())
    }

    @Test
    fun `reconcile shows queued and failed replies in their threads after a restart`() = runTest {
        every { session_key_store.get_user_id() } returns "user_1"
        pending_send_dao.rows["p_wait"] = pending_row("p_wait", fire_at_ms = 5_000L).copy(thread_token = "thread_1")
        pending_send_dao.rows["p_fail"] = pending_row("p_fail", status = "failed")
            .copy(thread_token = "thread_1", created_at_ms = 10L)
        pending_send_dao.rows["p_loose"] = pending_row("p_loose")

        repo.reconcile_pending_sends()

        val sends = repo.optimistic_sends.value.associateBy { it.pending_id }
        assertEquals(setOf("p_wait", "p_fail"), sends.keys)
        assertEquals(OptimisticSendPhase.FAILED, sends.getValue("p_fail").phase)
        assertEquals("user_1", sends.getValue("p_wait").account_id)
        assertEquals("thread_1", sends.getValue("p_wait").thread_token)
        val shown = optimistic_sends_for_thread(
            sends = repo.optimistic_sends.value,
            account_id = "user_1",
            thread_token = "thread_1",
            item_id = "msg_1",
            server_messages = emptyList(),
        )
        assertEquals(
            listOf(optimistic_send_message_id("p_wait"), optimistic_send_message_id("p_fail")),
            shown.map { it.id },
        )
    }

    @Test
    fun `reconcile restores a reply that only knows its parent message after a restart`() = runTest {
        every { session_key_store.get_user_id() } returns "user_1"
        pending_send_dao.rows["p_parent"] = pending_row("p_parent", fire_at_ms = 5_000L)
            .copy(thread_token = null, reply_to_id = "msg_1")

        repo.reconcile_pending_sends()

        val send = repo.optimistic_sends.value.single()
        assertEquals("p_parent", send.pending_id)
        assertNull(send.thread_token)
        assertEquals("msg_1", send.reply_to_id)
        val shown = optimistic_sends_for_thread(
            sends = repo.optimistic_sends.value,
            account_id = "user_1",
            thread_token = null,
            item_id = "msg_1",
            server_messages = emptyList(),
        )
        assertEquals(listOf(optimistic_send_message_id("p_parent")), shown.map { it.id })
    }

    @Test
    fun `reconcile keeps the parent message on a restored threaded reply`() = runTest {
        every { session_key_store.get_user_id() } returns "user_1"
        pending_send_dao.rows["p_both"] = pending_row("p_both")
            .copy(thread_token = "thread_1", reply_to_id = "msg_1")

        repo.reconcile_pending_sends()

        assertEquals("msg_1", repo.optimistic_sends.value.single().reply_to_id)
    }

    @Test
    fun `a reply without a thread token stores its parent message in the outbox`() = runTest {
        every { session_key_store.get_user_id() } returns "user_1"
        coEvery { mail_api.create_draft(any()) } returns
            org.astermail.android.api.mail.CreateDraftResponse(id = "safety_parent", success = true)
        val pending_id = repo.schedule_send_with_undo(
            to = listOf("friend@astermail.org"),
            cc = emptyList(),
            bcc = emptyList(),
            subject = "Re: Hi",
            body_html = "<p>thanks</p>",
            sender_email = "me@astermail.org",
            sender_display_name = "Me",
            thread_token = null,
            undo_seconds = 10,
            draft_id = null,
            reply_to_id = "msg_1",
        ).getOrThrow()
        wait_until(5000L) { runBlocking { pending_send_dao.get_by_id(pending_id) } != null }

        assertEquals("msg_1", pending_send_dao.get_by_id(pending_id)?.reply_to_id)
        assertEquals("msg_1", repo.optimistic_sends.value.single().reply_to_id)
    }

    private suspend fun schedule_reply_for(send_owner: String?): Result<String> {
        coEvery { mail_api.create_draft(any()) } returns
            org.astermail.android.api.mail.CreateDraftResponse(id = "safety_owner", success = true)
        return repo.schedule_send_with_undo(
            to = listOf("friend@astermail.org"),
            cc = emptyList(),
            bcc = emptyList(),
            subject = "Re: Hi",
            body_html = "<p>thanks</p>",
            sender_email = "me@astermail.org",
            sender_display_name = "Me",
            thread_token = "thread_1",
            undo_seconds = 10,
            draft_id = null,
            reply_to_id = "msg_1",
            send_owner = send_owner,
        )
    }

    @Test
    fun `an undo send is refused when a notification switched accounts during the reply wait`() = runTest {
        every { session_key_store.get_user_id() } returns "user_b"

        val result = schedule_reply_for("user_a")

        assertTrue(result.exceptionOrNull() is org.astermail.android.mail.ratchet.QueuedSendOwnerChangedException)
        assertTrue(pending_send_dao.rows.isEmpty())
        assertTrue(repo.optimistic_sends.value.isEmpty())
        assertNull(repo.pending_undo_send.value)
        coVerify(exactly = 0) { send_api.send_simple(any()) }
    }

    @Test
    fun `an undo send is refused when the compose account is blank or the live account is unreadable`() = runTest {
        every { session_key_store.get_user_id() } returns "user_a"
        val blank = schedule_reply_for(" ")
        every { session_key_store.get_user_id() } returns null
        val unreadable = schedule_reply_for("user_a")

        assertTrue(blank.exceptionOrNull() is org.astermail.android.mail.ratchet.QueuedSendOwnerChangedException)
        assertTrue(unreadable.exceptionOrNull() is org.astermail.android.mail.ratchet.QueuedSendOwnerChangedException)
        assertTrue(pending_send_dao.rows.isEmpty())
    }

    @Test
    fun `an undo send stays with its account and never fires after a switch`() = runTest {
        every { session_key_store.get_user_id() } returns "user_a"
        val pending_id = schedule_reply_for("user_a").getOrThrow()
        wait_until(5000L) { runBlocking { pending_send_dao.get_by_id(pending_id)?.draft_id } != null }
        every { session_key_store.get_user_id() } returns "user_b"
        every { session_key_store.has_ratchet_keys() } returns true
        coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any()) } returns "enc_ratchet_body"

        val outcome = await_real { repo.run_pending_send(pending_id) }

        assertEquals("user_a", pending_send_dao.get_by_id(pending_id)?.account_id)
        assertEquals("user_a", repo.optimistic_sends.value.single().account_id)
        assertTrue(outcome != PendingSendOutcome.SENT)
        coVerify(exactly = 0) { send_api.send_simple(any()) }
    }

    @Test
    fun `reconcile does not add a reply twice`() = runTest {
        pending_send_dao.rows["p_wait"] = pending_row("p_wait").copy(thread_token = "thread_1")

        repo.reconcile_pending_sends()
        repo.reconcile_pending_sends()

        assertEquals(1, repo.optimistic_sends.value.size)
    }

    @Test
    fun `signal_new_mail emits on new_mail_events`() = runTest {
        val received = java.util.concurrent.atomic.AtomicInteger(0)
        val collector_scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default)
        val job = collector_scope.launch {
            repo.new_mail_events.collect { received.incrementAndGet() }
        }

        Thread.sleep(150)
        repo.signal_new_mail()
        repo.signal_new_mail()

        wait_until { received.get() >= 2 }
        assertTrue(received.get() >= 2)
        job.cancel()
    }

    @Test
    fun `signal_new_mail without collectors does not throw`() {
        repo.signal_new_mail()
    }

    @Test
    fun `list_notifiable_folders excludes system folders and folders with no unread`() = runTest {
        val custom_with_unread = org.astermail.android.api.labels.LabelItem(
            id = "l1",
            label_token = "folder_work",
            is_system = false,
            unread_count = 3,
        )
        val custom_without_unread = org.astermail.android.api.labels.LabelItem(
            id = "l2",
            label_token = "folder_empty",
            is_system = false,
            unread_count = 0,
        )
        val custom_null_unread = org.astermail.android.api.labels.LabelItem(
            id = "l3",
            label_token = "folder_null",
            is_system = false,
            unread_count = null,
        )
        val system_with_unread = org.astermail.android.api.labels.LabelItem(
            id = "l4",
            label_token = "spam",
            is_system = true,
            unread_count = 5,
        )
        coEvery { labels_api.list_labels(include_counts = true) } returns
            org.astermail.android.api.labels.LabelsListResponse(
                labels = listOf(custom_with_unread, custom_without_unread, custom_null_unread, system_with_unread),
            )

        val result = repo.list_notifiable_folders().getOrNull()

        assertNotNull(result)
        assertEquals(listOf("folder_work"), result!!.map { it.label_token })
    }

    @Test
    fun `list_notifiable_folders returns failure when labels_api throws`() = runTest {
        coEvery { labels_api.list_labels(include_counts = true) } throws RuntimeException("network error")

        val result = repo.list_notifiable_folders()

        assertTrue(result.isFailure)
    }

    @Test
    fun `link_sender_attachments round-trips filename and bytes with backend-legal nonces`() = runTest {
        every { session_key_store.get_passphrase() } answers {
            "correct horse battery staple".toByteArray(Charsets.UTF_8)
        }
        val raw_bytes = ByteArray(4096) { (it % 251).toByte() }
        val payload = ExternalAttachmentPayload(
            data = java.util.Base64.getEncoder().encodeToString(raw_bytes),
            filename = "book.epub",
            content_type = "application/epub+zip",
            size_bytes = raw_bytes.size.toLong(),
        )
        val captured = slot<CreateAttachmentRequestBody>()
        coEvery { mail_api.create_attachment("sent_1", capture(captured)) } answers {
            CreateAttachmentResponse(id = "att_1", success = true)
        }

        repo.link_sender_attachments("sent_1", listOf(payload))

        assertTrue("create_attachment must have been called", captured.isCaptured)
        val body = captured.captured
        assertEquals(
            "backend requires a 12-byte data_nonce",
            12,
            java.util.Base64.getDecoder().decode(body.data_nonce).size,
        )
        assertEquals(
            "backend requires a 12-byte meta_nonce",
            12,
            java.util.Base64.getDecoder().decode(body.meta_nonce).size,
        )

        val meta = repo.decrypt_attachment_meta(body.encrypted_meta, body.meta_nonce)
        assertNotNull("sent-copy attachment meta must decrypt", meta)
        assertEquals("book.epub", meta!!.filename)
        assertEquals("application/epub+zip", meta.content_type)

        val decrypted = repo.decrypt_attachment_data(
            body.encrypted_data,
            body.data_nonce,
            meta.session_key,
            "sent_1",
            body.seq_num,
        )
        assertArrayEquals("sent-copy attachment bytes must round-trip", raw_bytes, decrypted)
    }

    private fun attachment_payload(
        name: String = "report.pdf",
        bytes: ByteArray = ByteArray(1024) { (it % 97).toByte() },
    ) = ExternalAttachmentPayload(
        data = java.util.Base64.getEncoder().encodeToString(bytes),
        filename = name,
        content_type = "application/pdf",
        size_bytes = bytes.size.toLong(),
    )

    private fun attachments_json(vararg payloads: ExternalAttachmentPayload): String =
        kotlinx.serialization.json.Json.encodeToString(
            kotlinx.serialization.builtins.ListSerializer(ExternalAttachmentPayload.serializer()),
            payloads.toList(),
        )

    @Test
    fun `save_draft stores attachments and fetch_draft_for_compose restores them`() = runTest {
        val bytes = ByteArray(4096) { (it % 251).toByte() }
        val captured = slot<org.astermail.android.api.mail.CreateDraftRequestBody>()
        coEvery { mail_api.create_draft(capture(captured)) } returns
            org.astermail.android.api.mail.CreateDraftResponse(id = "draft_att", success = true)

        val result = repo.save_draft(
            subject = "With a file",
            body_html = "<p>see attached</p>",
            sender_email = "me@astermail.org",
            to = listOf("friend@astermail.org"),
            attachments = listOf(attachment_payload(bytes = bytes)),
        )

        assertEquals("draft_att", result.getOrThrow())
        assertTrue(captured.captured.has_attachments)
        assertEquals(1, captured.captured.attachment_count)

        coEvery { mail_api.get_draft("draft_att") } returns org.astermail.android.api.mail.DraftItem(
            id = "draft_att",
            encrypted_content = captured.captured.encrypted_content,
            content_nonce = captured.captured.content_nonce,
            has_attachments = true,
            attachment_count = 1,
        )

        val (item, envelope) = repo.fetch_draft_for_compose("draft_att").getOrThrow()

        assertTrue(item.has_attachments)
        assertNotNull(envelope)
        val restored = envelope!!.draft_attachments
        assertEquals(1, restored.size)
        assertEquals("report.pdf", restored[0].filename)
        assertEquals("application/pdf", restored[0].content_type)
        assertArrayEquals(bytes, java.util.Base64.getDecoder().decode(restored[0].data))
    }

    private fun draft_json(subject: String): String =
        org.json.JSONObject()
            .put("subject", subject)
            .put("body_text", "draft body")
            .put("to", org.json.JSONArray())
            .toString()

    private fun b64_text(text: String): String =
        java.util.Base64.getEncoder().encodeToString(text.toByteArray(Charsets.UTF_8))

    private fun serve_draft(id: String, encrypted_content: String, content_nonce: String = "") {
        coEvery { mail_api.get_draft(id) } returns org.astermail.android.api.mail.DraftItem(
            id = id,
            encrypted_content = encrypted_content,
            content_nonce = content_nonce,
        )
    }

    private fun aes_draft(key: ByteArray, subject: String): Pair<String, String> {
        val nonce = ByteArray(12).also { java.security.SecureRandom().nextBytes(it) }
        val sealed = org.astermail.android.crypto.AesGcm.encrypt(key, nonce, draft_json(subject).toByteArray(Charsets.UTF_8))
        val encoder = java.util.Base64.getEncoder()
        return encoder.encodeToString(sealed) to encoder.encodeToString(nonce)
    }

    private fun sha256_text(text: String): ByteArray =
        java.security.MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))

    private suspend fun forged_draft_subject(id: String): String? {
        val result = repo.fetch_draft_for_compose(id)
        return if (result.isFailure) null else result.getOrNull()?.second?.subject
    }

    @Test
    fun `a draft that opens through the inbound ratchet key is refused`() = runTest {
        every { Base64.decode(any<String>(), any()) } answers {
            val text = firstArg<String>()
            if (secondArg<Int>() and Base64.URL_SAFE != 0) {
                java.util.Base64.getUrlDecoder().decode(text.trimEnd('='))
            } else {
                java.util.Base64.getDecoder().decode(text)
            }
        }
        val vectors = org.json.JSONObject(
            checkNotNull(javaClass.classLoader?.getResourceAsStream("inbound_envelope_vectors.json"))
                .bufferedReader().use { it.readText() },
        )
        val url = java.util.Base64.getUrlEncoder().withoutPadding()
        val scalar = java.util.Base64.getDecoder().decode(vectors.getString("recipient_p256_private_scalar_b64"))
        val point = java.util.Base64.getDecoder().decode(vectors.getString("recipient_p256_public_sec1_b64"))
        val jwk = org.json.JSONObject()
            .put("kty", "EC")
            .put("crv", "P-256")
            .put("d", url.encodeToString(scalar))
            .put("x", url.encodeToString(point.copyOfRange(1, 33)))
            .put("y", url.encodeToString(point.copyOfRange(33, 65)))
            .toString()
        every { session_key_store.get_ratchet_identity_jwk() } returns jwk
        val block = vectors.getJSONObject("ecdh_compressed")
        serve_draft("draft_inbound", block.getString("envelope_b64"), block.getString("nonce_b64"))

        val subject = forged_draft_subject("draft_inbound")

        assertNull("a draft sealed to the public ratchet key must not open, got $subject", subject)
    }

    @Test
    fun `a level two draft under a public constant is refused`() = runTest {
        val constant = org.astermail.android.crypto.StorageWriteKey.public_mail_kek_raws().first()
        val sealed = LevelTwoEnvelope.seal_b64(draft_json("Planted").toByteArray(Charsets.UTF_8), constant)
        serve_draft("draft_v2_constant", sealed, LevelTwoEnvelope.marker_b64())

        val subject = forged_draft_subject("draft_v2_constant")

        assertNull("a level two draft under a public constant must not open, got $subject", subject)
    }

    @Test
    fun `a draft keyed by the unset identity constant is refused`() = runTest {
        every { session_key_store.get_identity_key() } returns "undefined"
        val (sealed, nonce) = aes_draft(sha256_text("undefined" + org.astermail.android.crypto.AccountDataWriter.DRAFT_CONTEXT), "Planted")
        serve_draft("draft_identity_constant", sealed, nonce)

        val subject = forged_draft_subject("draft_identity_constant")

        assertNull("a draft keyed by the unset identity constant must not open, got $subject", subject)
    }

    @Test
    fun `a draft under a public decrypt key is refused`() = runTest {
        val (sealed, nonce) = aes_draft(sha256_text("undefined" + org.astermail.android.crypto.AccountDataWriter.DRAFT_CONTEXT), "Planted")
        serve_draft("draft_public_kek", sealed, nonce)

        val subject = forged_draft_subject("draft_public_kek")

        assertNull("a draft under a public decrypt key must not open, got $subject", subject)
    }

    @Test
    fun `a draft keyed by the login hash is refused`() = runTest {
        val salt = ByteArray(16) { (it + 3).toByte() }
        every { session_key_store.get_passphrase() } answers { "pw".toByteArray(Charsets.UTF_8) }
        every { session_key_store.get_password_salt() } answers { salt.copyOf() }
        val login_hash = org.astermail.android.crypto.CryptoNative.derive_pbkdf2_hash(
            "pw".toByteArray(Charsets.UTF_8),
            salt,
            310000,
        )
        val (sealed, nonce) = aes_draft(login_hash, "Planted")
        serve_draft("draft_login_hash", sealed, nonce)

        val subject = forged_draft_subject("draft_login_hash")

        assertNull("a draft keyed by the login hash must not open, got $subject", subject)
    }

    @Test
    fun `a draft under the account draft key still opens`() = runTest {
        val key = ByteArray(32) { (it + 11).toByte() }
        every { session_key_store.get_account_write_kek(org.astermail.android.crypto.AccountDataWriter.DRAFT_CONTEXT) } answers { key.copyOf() }
        val (sealed, nonce) = aes_draft(key, "Mine")
        serve_draft("draft_account", sealed, nonce)

        val (_, envelope) = repo.fetch_draft_for_compose("draft_account").getOrThrow()

        assertEquals("Mine", envelope?.subject)
    }

    @Test
    fun `draft list keeps every draft when one cannot be opened`() = runTest {
        val key = ByteArray(32) { (it + 11).toByte() }
        every { session_key_store.get_account_write_kek(org.astermail.android.crypto.AccountDataWriter.DRAFT_CONTEXT) } answers { key.copyOf() }
        val (sealed, nonce) = aes_draft(key, "Mine")
        val items = listOf(
            org.astermail.android.api.mail.DraftItem(id = "draft_ok", encrypted_content = sealed, content_nonce = nonce),
            org.astermail.android.api.mail.DraftItem(id = "draft_plain", encrypted_content = b64_text(draft_json("Planted")), content_nonce = ""),
            org.astermail.android.api.mail.DraftItem(id = "draft_junk", encrypted_content = "@@@", content_nonce = "@@@"),
        )
        coEvery { mail_api.list_drafts(any(), any()) } returns
            org.astermail.android.api.mail.DraftsListResponse(items = items, next_cursor = null, has_more = false)

        val page = repo.fetch_drafts().getOrThrow()

        assertEquals(listOf("draft_ok", "draft_plain", "draft_junk"), page.items.map { it.id })
        assertEquals("Mine", page.items[0].subject)
        assertTrue(page.items[1].is_undecryptable)
        assertTrue(page.items[2].is_undecryptable)
    }

    @Test
    fun `an unreadable draft fails to open instead of opening empty`() = runTest {
        serve_draft("draft_junk_open", "@@@", "@@@")

        val result = repo.fetch_draft_for_compose("draft_junk_open")

        assertTrue(result.exceptionOrNull() is DraftDecryptionException)
    }

    @Test
    fun `a draft whose key arrives late opens on the second attempt`() = runTest {
        val key = ByteArray(32) { (it + 21).toByte() }
        var key_ready = false
        every { session_key_store.get_data_kek() } answers { if (key_ready) key.copyOf() else null }
        coEvery { session_key_store.await_account_key_load(any()) } coAnswers {
            key_ready = true
        }
        val sealed = LevelTwoEnvelope.seal_b64(draft_json("Mine").toByteArray(Charsets.UTF_8), key)
        serve_draft("draft_late_key", sealed, LevelTwoEnvelope.marker_b64())

        val (_, envelope) = repo.fetch_draft_for_compose("draft_late_key").getOrThrow()

        assertEquals("Mine", envelope?.subject)
    }

    @Test
    fun `a level two draft under the data key still opens`() = runTest {
        val key = ByteArray(32) { (it + 21).toByte() }
        every { session_key_store.get_data_kek() } answers { key.copyOf() }
        val sealed = LevelTwoEnvelope.seal_b64(draft_json("Mine").toByteArray(Charsets.UTF_8), key)
        serve_draft("draft_v2_data", sealed, LevelTwoEnvelope.marker_b64())

        val (_, envelope) = repo.fetch_draft_for_compose("draft_v2_data").getOrThrow()

        assertEquals("Mine", envelope?.subject)
    }

    @Test
    fun `a level two draft keyed by the login hash is refused`() = runTest {
        val salt = ByteArray(16) { (it + 5).toByte() }
        every { session_key_store.get_passphrase() } answers { "pw".toByteArray(Charsets.UTF_8) }
        every { session_key_store.get_password_salt() } answers { salt.copyOf() }
        val login_hash = org.astermail.android.crypto.CryptoNative.derive_pbkdf2_hash(
            "pw".toByteArray(Charsets.UTF_8),
            salt,
            310000,
        )
        every { session_key_store.get_decrypt_keks() } returns listOf(java.util.Base64.getEncoder().encodeToString(login_hash))
        val sealed = LevelTwoEnvelope.seal_b64(draft_json("Planted").toByteArray(Charsets.UTF_8), login_hash)
        serve_draft("draft_v2_login_hash", sealed, LevelTwoEnvelope.marker_b64())

        val subject = forged_draft_subject("draft_v2_login_hash")

        assertNull("a level two draft keyed by the login hash must not open, got $subject", subject)
    }

    @Test
    fun `a level two draft under a previous account key still opens`() = runTest {
        val previous = ByteArray(32) { (it + 41).toByte() }
        val previous_b64 = java.util.Base64.getEncoder().encodeToString(previous)
        every { session_key_store.get_account_keks() } returns listOf(previous_b64)
        every { session_key_store.get_decrypt_keks() } returns listOf(previous_b64)
        val sealed = LevelTwoEnvelope.seal_b64(draft_json("Older").toByteArray(Charsets.UTF_8), previous)
        serve_draft("draft_v2_previous", sealed, LevelTwoEnvelope.marker_b64())

        val subject = forged_draft_subject("draft_v2_previous")

        assertEquals("a level two draft under a previous account key must still open", "Older", subject)
    }

    @Test
    fun `a draft under a previous account draft key opens on a device with no login salts`() = runTest {
        val current = ByteArray(32) { (it + 51).toByte() }
        val previous = ByteArray(32) { (it + 61).toByte() }
        val previous_b64 = java.util.Base64.getEncoder().encodeToString(previous)
        every { session_key_store.get_password_salt() } returns null
        every { session_key_store.get_retired_password_salts() } returns emptyList()
        every { session_key_store.get_account_write_kek(org.astermail.android.crypto.AccountDataWriter.DRAFT_CONTEXT) } answers { current.copyOf() }
        every { session_key_store.get_account_keks() } returns listOf(previous_b64)
        every { session_key_store.get_decrypt_keks() } returns listOf(previous_b64)
        val (sealed, nonce) = aes_draft(previous, "Older")
        serve_draft("draft_previous_key", sealed, nonce)

        val subject = forged_draft_subject("draft_previous_key")

        assertEquals("a draft under a previous account draft key must still open", "Older", subject)
    }

    @Test
    fun `a draft stored as plain JSON with an empty nonce is refused`() = runTest {
        use_inline_owner_keys()
        serve_draft("draft_plain", b64_text(draft_json("Planted")))

        val result = repo.fetch_draft_for_compose("draft_plain")

        assertTrue("a plain JSON draft must not open, got ${result.getOrNull()?.second?.subject}", result.isFailure)
    }

    @Test
    fun `a draft stored as unsigned PGP to the own key is refused`() = runTest {
        use_inline_owner_keys()
        serve_draft("draft_unsigned", b64_text(inline_ciphertext(draft_json("Planted"), null)))

        val result = repo.fetch_draft_for_compose("draft_unsigned")

        assertTrue("an unsigned PGP draft must not open, got ${result.getOrNull()?.second?.subject}", result.isFailure)
    }

    @Test
    fun `a draft stored as PGP signed by the own key still opens`() = runTest {
        use_inline_owner_keys()
        serve_draft("draft_signed", b64_text(inline_ciphertext(draft_json("Mine"), inline_owner_keys, "pw")))

        val (_, envelope) = repo.fetch_draft_for_compose("draft_signed").getOrThrow()

        assertEquals("Mine", envelope?.subject)
    }

    @Test
    fun `save_draft keeps the draft but drops attachments over the backend limit`() = runTest {
        val captured = slot<org.astermail.android.api.mail.CreateDraftRequestBody>()
        coEvery { mail_api.create_draft(capture(captured)) } returns
            org.astermail.android.api.mail.CreateDraftResponse(id = "draft_big", success = true)
        val too_many = (0..DRAFT_MAX_ATTACHMENT_COUNT).map { attachment_payload("f$it.pdf", ByteArray(8)) }

        val result = repo.save_draft(
            subject = "Many files",
            body_html = "<p>hi</p>",
            sender_email = "me@astermail.org",
            to = listOf("friend@astermail.org"),
            attachments = too_many,
        )

        assertEquals("draft_big", result.getOrThrow())
        assertFalse(captured.captured.has_attachments)
        assertEquals(0, captured.captured.attachment_count)
        assertTrue(captured.captured.encrypted_content.length < 100_000)
    }

    @Test
    fun `the undo safety draft includes the staged attachments`() = runTest {
        val files_dir = java.nio.file.Files.createTempDirectory("outbox_test").toFile()
        every { context.filesDir } returns files_dir
        val outbox_key = ByteArray(32) { 7 }
        repo.outbox_file_cipher_override = OutboxFileCipher { outbox_key.copyOf() }
        val captured = slot<org.astermail.android.api.mail.CreateDraftRequestBody>()
        coEvery { mail_api.create_draft(capture(captured)) } returns
            org.astermail.android.api.mail.CreateDraftResponse(id = "safety_att", success = true)

        await_real {
            repo.persist_and_schedule_undo_send(
                pending_id = "pend_att",
                to = listOf("friend@astermail.org"),
                cc = emptyList(),
                bcc = emptyList(),
                subject = "Hi",
                body_html = "<p>hello</p>",
                sender_email = "me@astermail.org",
                sender_display_name = null,
                thread_token = null,
                expires_at = null,
                expiry_password = null,
                attachments = listOf(attachment_payload()),
                sender_alias_hash = null,
                suppress_branding = null,
                delay_ms = 10_000L,
                draft_id = null,
            )
        }

        assertEquals("safety_att", pending_send_dao.get_by_id("pend_att")?.draft_id)
        assertTrue(captured.captured.has_attachments)
        assertEquals(1, captured.captured.attachment_count)
        val staged = java.io.File(files_dir, "outbox_attachments/pend_att.json").readBytes()
        assertTrue(OutboxFileCipher.is_sealed(staged))
        assertFalse(String(staged, Charsets.ISO_8859_1).contains("report"))
        files_dir.deleteRecursively()
    }

    @Test
    fun `a permanently failed send rewrites its draft with the attachments`() = runTest {
        every { session_key_store.has_ratchet_keys() } returns true
        in_memory_prefs("draft_bases").edit().putString("5b0c7c3e-2a41-4f6e-9d7a-1c2b3d4e5f60", "1|")
        coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any()) } throws
            RatchetEncryptionException("friend@astermail.org", "no prekey bundle available for recipient")
        coEvery { mail_api.get_draft("5b0c7c3e-2a41-4f6e-9d7a-1c2b3d4e5f60") } returns
            org.astermail.android.api.mail.DraftItem(id = "5b0c7c3e-2a41-4f6e-9d7a-1c2b3d4e5f60", version = 1)
        coEvery { mail_api.update_draft(any(), any()) } returns
            org.astermail.android.api.mail.UpdateDraftResponse(success = true, version = 2)
        coEvery { mail_api.create_draft(any()) } returns
            org.astermail.android.api.mail.CreateDraftResponse(id = "draft_new", success = true)
        pending_send_dao.upsert(
            pending_row("pend_keep", draft_id = "5b0c7c3e-2a41-4f6e-9d7a-1c2b3d4e5f60").copy(attachments_json = attachments_json(attachment_payload())),
        )

        val outcome = repo.run_pending_send("pend_keep")

        assertEquals(PendingSendOutcome.FAILED, outcome)
        assertEquals("failed", pending_send_dao.get_by_id("pend_keep")?.status)
        coVerify(exactly = 0) { mail_api.delete_draft(any()) }
        coVerify {
            mail_api.update_draft("5b0c7c3e-2a41-4f6e-9d7a-1c2b3d4e5f60", match { it.has_attachments && it.attachment_count == 1 })
        }
    }

    @Test
    fun `a self send with attachments uses the local key without a key lookup`() = runTest {
        val keys = org.astermail.android.crypto.PgpKeyGenerator.generate("Me", "me@astermail.org", "pw".toCharArray())
        every { session_key_store.get_identity_key() } returns keys.armored_private_key
        every { session_key_store.get_passphrase() } answers { "pw".toByteArray(Charsets.UTF_8) }
        every { session_key_store.has_ratchet_keys() } returns true
        coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any()) } returns "enc_ratchet_body"
        coEvery { keys_api.get_recipient_public_key(any(), any()) } throws
            org.astermail.android.api.ApiError.NotFoundError
        coEvery { send_api.send_simple(any()) } returns
            SimpleSendResponse(success = true, message = "ok", mail_item_id = "sent_self")
        pending_send_dao.upsert(
            pending_row("pend_self", to = "me@astermail.org").copy(attachments_json = attachments_json(attachment_payload())),
        )

        val outcome = repo.run_pending_send("pend_self")

        assertEquals(PendingSendOutcome.SENT, outcome)
        coVerify(exactly = 0) { keys_api.get_recipient_public_key(any(), any()) }
        coVerify(exactly = 1) { send_api.send_simple(any()) }
    }

    @Test
    fun `a send to a registered alias uses the local key when the key lookup fails`() = runTest {
        val keys = org.astermail.android.crypto.PgpKeyGenerator.generate("Me", "me@astermail.org", "pw".toCharArray())
        every { session_key_store.get_identity_key() } returns keys.armored_private_key
        coEvery { keys_api.get_recipient_public_key(any(), any()) } returns
            org.astermail.android.api.keys.PublicKeyResponse(username = "helper", public_key = "")
        repo.set_own_addresses(listOf("Helper@AsterMail.org"))

        val found = repo.fetch_internal_public_keys(listOf("helper@astermail.org", "helper@astermail.org"))

        assertEquals(1, found.size)
        assertTrue(found[0].contains("BEGIN PGP PUBLIC KEY"))
    }

    @Test
    fun `an attachment is not sealed to a key that differs from the saved contact key`() = runTest {
        val (_, served) = serve_new_recipient_key()
        owner_pins["friend@astermail.org"] = "0".repeat(40)

        val result = runCatching {
            repo.fetch_internal_public_keys(listOf("friend@astermail.org"), "me@astermail.org")
        }

        assert_refused_for_identity(result.exceptionOrNull())
        assertEquals(listOf("friend@astermail.org" to served), flagged_owner_keys.toList())
    }

    private fun assert_refused_for_identity(error: Throwable?) {
        assertEquals(SendFailureReason.IDENTITY_CHANGED, send_failure_reason_for(error))
        assertTrue(is_permanent_send_failure_cause(error))
    }

    private fun real_pins(): org.astermail.android.mail.ratchet.RatchetIdentityPinStore {
        io.mockk.mockkObject(org.astermail.android.storage.SecurePrefs)
        val prefs = in_memory_prefs()
        every { org.astermail.android.storage.SecurePrefs.open(any(), any()) } returns prefs
        val keys = SessionKeyStore(null)
        return org.astermail.android.mail.ratchet.RatchetIdentityPinStore(mockk(relaxed = true), keys)
            .also { pins_override = it }
    }

    private fun in_memory_prefs(): android.content.SharedPreferences {
        val values = java.util.concurrent.ConcurrentHashMap<String, Any>()
        val editor = mockk<android.content.SharedPreferences.Editor>()
        every { editor.putString(any(), any()) } answers {
            values[firstArg()] = secondArg<String>()
            editor
        }
        every { editor.putBoolean(any(), any()) } answers { values[firstArg()] = secondArg<Boolean>(); editor }
        every { editor.remove(any()) } answers { values.remove(firstArg<String>()); editor }
        every { editor.commit() } returns true
        every { editor.apply() } returns Unit
        val prefs = mockk<android.content.SharedPreferences>()
        every { prefs.edit() } returns editor
        every { prefs.getString(any(), any()) } answers { values[firstArg<String>()] as? String ?: secondArg<String?>() }
        every { prefs.getBoolean(any(), any()) } answers { values[firstArg<String>()] as? Boolean ?: secondArg<Boolean>() }
        every { prefs.contains(any()) } answers { values.containsKey(firstArg<String>()) }
        every { prefs.all } answers { values.toMap() }
        return prefs
    }

    private suspend fun attach_to_friend(): List<String> {
        val recipients = listOf("friend@astermail.org")
        val known = repo.known_contacts_before_send(recipients, "me@astermail.org")
        val served = keys_api.get_recipient_public_key("friend", recipients.first()).public_key
        pins_override?.takeUnless { it.was_sent_to(recipients.first()) }?.mark_sent_to(
            recipients.first(),
            org.astermail.android.mail.ratchet.PrekeyBindingVerifier.owner_fingerprint(served),
        )
        return repo.fetch_internal_public_keys(recipients, "me@astermail.org", known)
    }

    @Test
    fun `a contact who wrote first can be sent files twice`() = runTest {
        val pins = real_pins()
        val (armored, _) = serve_new_recipient_key()
        val their_identity = java.util.Base64.getEncoder().encodeToString(ByteArray(65) { 4 })
        val conversation = org.astermail.android.mail.ratchet.X3dh
            .derive_conversation_id("me@astermail.org", "friend@astermail.org")
        pins.record(conversation, "friend@astermail.org", their_identity, 1L)
        pins.remember_sender_identity("friend@astermail.org", their_identity)

        assertEquals(listOf(armored), attach_to_friend())
        assertEquals(listOf(armored), attach_to_friend())
    }

    @Test
    fun `a contact written to before with no saved key is reviewed first`() = runTest {
        val pins = real_pins()
        serve_new_recipient_key()
        pins.mark_sent_to("friend@astermail.org")

        val error = runCatching { attach_to_friend() }.exceptionOrNull()

        assertEquals(SendFailureReason.KEY_REVIEW, send_failure_reason_for(error))
        assertTrue(is_permanent_send_failure_cause(error))
    }

    @Test
    fun `an attachment is sealed to a key that matches the saved contact key`() = runTest {
        val (armored, served) = serve_new_recipient_key()
        owner_pins["friend@astermail.org"] = served.uppercase()

        val found = repo.fetch_internal_public_keys(listOf("friend@astermail.org"), "me@astermail.org")

        assertEquals(listOf(armored), found)
        assertTrue(flagged_owner_keys.isEmpty())
    }

    @Test
    fun `a send to a tagged recipient looks up the primary address key`() = runTest {
        coEvery { keys_api.get_recipient_public_key(any(), any()) } returns
            org.astermail.android.api.keys.PublicKeyResponse(username = "amy", public_key = "amy_key")

        val found = repo.fetch_internal_public_keys(listOf("Amy+News@astermail.org"), "me@astermail.org")

        assertEquals(listOf("amy_key"), found)
        coVerify(exactly = 1) { keys_api.get_recipient_public_key("amy", "amy@astermail.org") }
        coVerify(exactly = 0) { keys_api.get_recipient_public_key(any(), "Amy+News@astermail.org") }
    }

    @Test
    fun `a send to a recipient with no username fails instead of leaving it out`() = runTest {
        coEvery { keys_api.get_recipient_public_key(any(), any()) } returns
            org.astermail.android.api.keys.PublicKeyResponse(username = "amy", public_key = "amy_key")

        val result = runCatching {
            repo.fetch_internal_public_keys(listOf("amy@astermail.org", "+news@astermail.org"), "me@astermail.org")
        }

        assertTrue(result.exceptionOrNull() is E2eEncryptionException)
        coVerify(exactly = 0) { keys_api.get_recipient_public_key("", any()) }
        coVerify(exactly = 0) { keys_api.get_recipient_public_key("+news", any()) }
    }

    @Test
    fun `a send to someone else with no key still fails permanently`() = runTest {
        val keys = org.astermail.android.crypto.PgpKeyGenerator.generate("Me", "me@astermail.org", "pw".toCharArray())
        every { session_key_store.get_identity_key() } returns keys.armored_private_key
        every { session_key_store.has_ratchet_keys() } returns true
        coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any()) } returns "enc_ratchet_body"
        coEvery { keys_api.get_recipient_public_key(any(), any()) } throws
            org.astermail.android.api.ApiError.NotFoundError
        val captured = slot<org.astermail.android.api.mail.CreateDraftRequestBody>()
        coEvery { mail_api.create_draft(capture(captured)) } returns
            org.astermail.android.api.mail.CreateDraftResponse(id = "draft_saved", success = true)
        pending_send_dao.upsert(
            pending_row("pend_other").copy(attachments_json = attachments_json(attachment_payload())),
        )

        val outcome = repo.run_pending_send("pend_other")

        assertEquals(PendingSendOutcome.FAILED, outcome)
        coVerify(exactly = 0) { send_api.send_simple(any()) }
        assertEquals("draft_saved", pending_send_dao.get_by_id("pend_other")?.draft_id)
        assertTrue(captured.captured.has_attachments)

        val direct = runCatching { repo.fetch_internal_public_keys(listOf("friend@astermail.org"), "me@astermail.org") }
        assertTrue(direct.exceptionOrNull() is E2eEncryptionException)
        assertTrue(is_permanent_send_failure_cause(direct.exceptionOrNull()))
    }

    @Test
    fun `reconcile_pending_sends counts failed rows and raises the send problem`() = runTest {
        pending_send_dao.rows["p_failed"] = pending_row("p_failed", status = "failed")
        pending_send_dao.rows["p_ok"] = pending_row("p_ok", status = "pending")

        repo.reconcile_pending_sends()

        assertTrue(repo.send_problem.value)
        assertEquals(1, repo.failed_send_count.value)
    }

    @Test
    fun `retry_failed_sends returns failed rows to pending and clears the problem`() = runTest {
        pending_send_dao.rows["p_failed"] = pending_row("p_failed", status = "failed")
        repo.reconcile_pending_sends()

        repo.retry_failed_sends()

        assertEquals("pending", pending_send_dao.rows["p_failed"]?.status)
        assertEquals(0, repo.failed_send_count.value)
        assertFalse(repo.send_problem.value)
    }

    @Test
    fun `discard_failed_sends deletes only the failed rows`() = runTest {
        pending_send_dao.rows["p_failed"] = pending_row("p_failed", status = "failed")
        pending_send_dao.rows["p_ok"] = pending_row("p_ok", status = "pending")
        repo.reconcile_pending_sends()

        repo.discard_failed_sends()

        assertNull(pending_send_dao.rows["p_failed"])
        assertNotNull(pending_send_dao.rows["p_ok"])
        assertEquals(0, repo.failed_send_count.value)
        assertFalse(repo.send_problem.value)
    }

    @Test
    fun `reconcile_pending_sends exposes the oldest failed message with its recipients`() = runTest {
        pending_send_dao.rows["p_old"] = pending_row("p_old", status = "failed", to = "first@astermail.org")
        pending_send_dao.rows["p_new"] = pending_row("p_new", status = "failed", to = "second@astermail.org")
            .copy(created_at_ms = 10L)

        repo.reconcile_pending_sends()

        val notice = repo.failed_send_notice.value
        assertEquals("p_old", notice?.id)
        assertEquals(listOf("first@astermail.org"), notice?.recipients)
        assertEquals("Subject", notice?.subject)
        assertEquals(1, notice?.more_count)
        assertTrue(repo.send_problem.value)
    }

    @Test
    fun `retry_failed_send requeues one message and keeps the others failed`() = runTest {
        pending_send_dao.rows["p_a"] = pending_row("p_a", status = "failed")
        pending_send_dao.rows["p_b"] = pending_row("p_b", status = "failed").copy(created_at_ms = 10L)
        repo.reconcile_pending_sends()

        repo.retry_failed_send("p_a")

        assertEquals("pending", pending_send_dao.rows["p_a"]?.status)
        assertEquals("failed", pending_send_dao.rows["p_b"]?.status)
        assertEquals(1, repo.failed_send_count.value)
        assertEquals("p_b", repo.failed_send_notice.value?.id)
    }

    @Test
    fun `retry_failed_send with send anyway allows standard encryption`() = runTest {
        pending_send_dao.rows["p_pq"] = pending_row("p_pq", status = "failed")
        repo.reconcile_pending_sends()

        repo.retry_failed_send("p_pq", allow_non_post_quantum = true)

        assertEquals("pending", pending_send_dao.rows["p_pq"]?.status)
        assertTrue(pending_send_dao.rows["p_pq"]?.allow_non_post_quantum == true)
        assertEquals(0, repo.failed_send_count.value)
        assertNull(repo.failed_send_notice.value)
        assertFalse(repo.send_problem.value)
    }

    @Test
    fun `a refused queued send keeps the identity it showed and grants nothing`() = runTest {
        pending_send_dao.upsert(pending_row("pend_refused"))
        every { session_key_store.has_ratchet_keys() } returns true
        coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any(), any(), any()) } throws
            org.astermail.android.mail.ratchet.PostQuantumUnavailableException(
                listOf("friend@astermail.org"),
                mapOf("friend@astermail.org" to "identity_seen"),
            )

        repo.run_pending_send("pend_refused")

        val row = pending_send_dao.rows["pend_refused"]
        assertFalse(row?.allow_non_post_quantum == true)
        assertNull(org.astermail.android.mail.ratchet.post_quantum_consent_from_row(row?.allow_non_post_quantum == true, row?.non_post_quantum_consent_json))
        assertEquals(
            mapOf("friend@astermail.org" to "identity_seen"),
            org.astermail.android.mail.ratchet.post_quantum_consent_from_row(true, row?.non_post_quantum_consent_json)?.granted_identities,
        )
    }

    @Test
    fun `retry_failed_send with send anyway grants only the identity the refused send showed`() = runTest {
        pending_send_dao.rows["p_pq"] = pending_row("p_pq", status = "failed").copy(
            non_post_quantum_consent_json = org.astermail.android.mail.ratchet.encode_post_quantum_consent(
                mapOf("friend@astermail.org" to "identity_seen"),
            ),
        )
        repo.reconcile_pending_sends()

        repo.retry_failed_send("p_pq", allow_non_post_quantum = true)

        val consent = org.astermail.android.mail.ratchet.post_quantum_consent_from_row(
            true,
            pending_send_dao.rows["p_pq"]?.non_post_quantum_consent_json,
        )
        assertEquals(mapOf("friend@astermail.org" to "identity_seen"), consent?.granted_identities)
    }

    @Test
    fun `run_pending_send seals with the consent stored on the row`() = runTest {
        pending_send_dao.upsert(
            pending_row("pend_consent").copy(
                allow_non_post_quantum = true,
                non_post_quantum_consent_json = org.astermail.android.mail.ratchet.encode_post_quantum_consent(
                    mapOf("friend@astermail.org" to "identity_seen"),
                ),
            ),
        )
        every { session_key_store.has_ratchet_keys() } returns true
        val sealed_with = mutableListOf<Map<String, String>?>()
        coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any(), any(), any()) } coAnswers {
            sealed_with += kotlinx.coroutines.currentCoroutineContext()[
                org.astermail.android.mail.ratchet.PostQuantumConsent
            ]?.granted_identities
            "enc_ratchet_body"
        }
        coEvery { send_api.send_simple(any()) } returns
            SimpleSendResponse(success = true, message = "ok", mail_item_id = "sent_consent")

        assertEquals(PendingSendOutcome.SENT, repo.run_pending_send("pend_consent"))

        assertEquals(listOf(mapOf("friend@astermail.org" to "identity_seen")), sealed_with)
    }

    @Test
    fun `an undo send stores only the consent given for that send`() = runTest {
        coEvery { mail_api.create_message(any()) } returns CreateMailItemResponse(id = "safety_draft_pq", success = true)

        repo.schedule_send_with_undo(
            to = listOf("friend@astermail.org"),
            cc = emptyList(),
            bcc = emptyList(),
            subject = "Hi",
            body_html = "<p>hello</p>",
            sender_email = "me@astermail.org",
            sender_display_name = null,
            undo_seconds = 10,
            draft_id = null,
            allow_non_post_quantum = true,
            post_quantum_consent = mapOf("friend@astermail.org" to "identity_seen"),
        )

        val row = pending_send_dao.rows.values.single()
        assertEquals(
            mapOf("friend@astermail.org" to "identity_seen"),
            org.astermail.android.mail.ratchet.post_quantum_consent_from_row(row.allow_non_post_quantum, row.non_post_quantum_consent_json)
                ?.granted_identities,
        )
        repo.pending_undo_send.value?.undo()
    }

    @Test
    fun `discard_failed_send deletes only that message`() = runTest {
        pending_send_dao.rows["p_a"] = pending_row("p_a", status = "failed")
        pending_send_dao.rows["p_b"] = pending_row("p_b", status = "failed").copy(created_at_ms = 10L)
        pending_send_dao.rows["p_ok"] = pending_row("p_ok", status = "pending")
        repo.reconcile_pending_sends()

        repo.discard_failed_send("p_a")

        assertNull(pending_send_dao.rows["p_a"])
        assertNotNull(pending_send_dao.rows["p_b"])
        assertNotNull(pending_send_dao.rows["p_ok"])
        assertEquals(1, repo.failed_send_count.value)
        assertTrue(repo.send_problem.value)
    }

    @Test
    fun `retry_failed_send ignores a message that is no longer failed`() = runTest {
        pending_send_dao.rows["p_ok"] = pending_row("p_ok", status = "pending")

        repo.retry_failed_send("p_ok")

        assertEquals("pending", pending_send_dao.rows["p_ok"]?.status)
        assertFalse(pending_send_dao.rows["p_ok"]?.allow_non_post_quantum == true)
    }

    @Test
    fun `clear_caches keeps the persistent ratchet plaintext cache`() = runTest {
        repo.clear_caches()

        verify(exactly = 0) { ratchet_plaintext_cache.clear() }
    }

    @Test
    fun `clear_account_data forgets the saved contact names`() = runTest {
        org.astermail.android.security.SenderTrustStore.set_contacts(
            listOf(org.astermail.android.security.SenderTrustContact("Robin Vale", listOf("robin@example.com"))),
        )

        repo.clear_account_data()

        assertEquals("", org.astermail.android.security.saved_contact_name("robin@example.com"))
        assertFalse(org.astermail.android.security.SenderTrustStore.contacts_ready())
    }

    @Test
    fun `clear_account_data wipes the persistent ratchet plaintext cache`() = runTest {
        repo.clear_account_data()

        verify(exactly = 1) { ratchet_plaintext_cache.clear() }
    }

    private fun scheduled_fixture(
        id: String,
        subject: String,
        recipients: List<String>,
        status: String = "pending",
        scheduled_at: String = "2026-09-01T10:00:00Z",
    ): Pair<org.astermail.android.api.scheduled.ScheduledSummary, org.astermail.android.api.scheduled.ScheduledDetailResponse> {
        val key = ByteArray(32) { it.toByte() }
        val nonce = ByteArray(12) { (it + 7).toByte() }
        val envelope = org.json.JSONObject()
            .put("to_recipients", org.json.JSONArray(recipients))
            .put("subject", subject)
            .put("body", "<p>hello</p>")
            .let { org.astermail.android.crypto.ScheduledContentTag.tagged("test_identity_key", it) }
            .toString()
        val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            javax.crypto.Cipher.ENCRYPT_MODE,
            javax.crypto.spec.SecretKeySpec(key, "AES"),
            javax.crypto.spec.GCMParameterSpec(128, nonce),
        )
        val sealed = cipher.doFinal(envelope.toByteArray(Charsets.UTF_8))
        val encoder = java.util.Base64.getEncoder()
        return org.astermail.android.api.scheduled.ScheduledSummary(
            id = id,
            recipient_count = recipients.size,
            scheduled_at = scheduled_at,
            status = status,
        ) to org.astermail.android.api.scheduled.ScheduledDetailResponse(
            id = id,
            encrypted_envelope = encoder.encodeToString(sealed),
            envelope_nonce = encoder.encodeToString(nonce),
            recipient_count = recipients.size,
            scheduled_at = scheduled_at,
            status = status,
            ephemeral_key = encoder.encodeToString(key),
        )
    }

    @Test
    fun `fetch_scheduled reads the scheduled endpoint and decrypts each envelope`() = runTest {
        val (summary, detail) = scheduled_fixture("s1", "Quarterly update", listOf("ada@astermail.org"))
        coEvery { scheduled_api.list_scheduled(any(), any()) } returns
            org.astermail.android.api.scheduled.ListScheduledResponse(
                items = listOf(summary),
                total = 1,
                limit = 50,
                offset = 0,
            )
        coEvery { scheduled_api.get_scheduled("s1") } returns detail

        val page = repo.fetch_scheduled().getOrThrow()

        assertEquals(1, page.items.size)
        assertEquals("Quarterly update", page.items[0].subject)
        assertEquals(listOf("ada@astermail.org"), page.items[0].to_addresses)
        assertEquals("2026-09-01T10:00:00Z", page.items[0].timestamp)
        assertEquals("scheduled", page.items[0].raw_item.item_type)
        assertFalse(page.has_more)
    }

    @Test
    fun `fetch_scheduled hides items that are no longer waiting to send`() = runTest {
        val (pending, pending_detail) = scheduled_fixture("s1", "Still waiting", listOf("ada@astermail.org"))
        val (cancelled, cancelled_detail) = scheduled_fixture(
            "s2",
            "Called off",
            listOf("bob@astermail.org"),
            status = "cancelled",
        )
        coEvery { scheduled_api.list_scheduled(any(), any()) } returns
            org.astermail.android.api.scheduled.ListScheduledResponse(
                items = listOf(pending, cancelled),
                total = 2,
                limit = 50,
                offset = 0,
            )
        coEvery { scheduled_api.get_scheduled("s1") } returns pending_detail
        coEvery { scheduled_api.get_scheduled("s2") } returns cancelled_detail

        val page = repo.fetch_scheduled().getOrThrow()

        assertEquals(1, page.items.size)
        assertEquals("s1", page.items[0].id)
    }

    @Test
    fun `send_email seals hidden bcc separately from the shared copy`() = runTest {
        every { session_key_store.has_ratchet_keys() } returns true
        coEvery { ratchet_encryptor.encrypt_envelope(any(), match { "hidden@astermail.org" !in it }, any(), any()) } returns "shared_body"
        coEvery { ratchet_encryptor.encrypt_envelope(any(), listOf("hidden@astermail.org"), any(), any()) } returns "hidden_body"
        coEvery { send_api.send_simple(any()) } returns
            SimpleSendResponse(success = true, message = "ok", mail_item_id = "sent_bcc")

        val result = repo.send_email(
            to = listOf("to@astermail.org"),
            bcc = listOf("hidden@astermail.org", "TO@astermail.org"),
            subject = "Hi",
            body_html = "<p>hello</p>",
        )

        assertTrue(result.isSuccess)
        val request = slot<org.astermail.android.api.send.SimpleSendRequest>()
        coVerify(exactly = 1) { send_api.send_simple(capture(request)) }
        assertEquals("shared_body", request.captured.body)
        assertEquals(mapOf("hidden@astermail.org" to "hidden_body"), request.captured.recipient_bodies)
        coVerify(exactly = 0) {
            ratchet_encryptor.encrypt_envelope(any(), match { it.size > 1 && "hidden@astermail.org" in it }, any(), any())
        }
    }

    private fun load_unlocked_own_key() {
        val keys = org.astermail.android.crypto.PgpKeyGenerator.generate("Me", "me@astermail.org", "pw".toCharArray())
        every { session_key_store.get_identity_key() } returns keys.armored_private_key
        every { session_key_store.get_passphrase() } answers { "pw".toByteArray(Charsets.UTF_8) }
        every { session_key_store.has_ratchet_keys() } returns true
        coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any(), any()) } returns "sealed_for_others"
    }

    private fun assert_own_address_stays_local() {
        coVerify(exactly = 0) {
            ratchet_encryptor.encrypt_envelope(any(), match { "me@astermail.org" in it }, any(), any(), any())
        }
        coVerify(exactly = 0) { keys_api.get_recipient_public_key("me", any()) }
    }

    @Test
    fun `a message with only hidden recipients keeps the shared copy on your own key`() = runTest {
        load_unlocked_own_key()
        coEvery { send_api.send_simple(any()) } returns
            SimpleSendResponse(success = true, message = "ok", mail_item_id = "sent_hidden_only")

        val result = repo.send_email(
            to = emptyList(),
            bcc = listOf("hidden@astermail.org"),
            subject = "Hi",
            body_html = "<p>hello</p>",
            sender_email = "me@astermail.org",
        )

        assertTrue(result.isSuccess)
        val request = slot<org.astermail.android.api.send.SimpleSendRequest>()
        coVerify(exactly = 1) { send_api.send_simple(capture(request)) }
        assertTrue(request.captured.body.startsWith("-----BEGIN PGP MESSAGE-----"))
        assertEquals(mapOf("hidden@astermail.org" to "sealed_for_others"), request.captured.recipient_bodies)
        assert_own_address_stays_local()
    }

    @Test
    fun `a message with only hidden recipients is not sent without your own key`() = runTest {
        load_unlocked_own_key()
        every { session_key_store.get_passphrase() } returns null

        val result = repo.send_email(
            to = emptyList(),
            bcc = listOf("hidden@astermail.org"),
            subject = "Hi",
            body_html = "<p>hello</p>",
            sender_email = "me@astermail.org",
        )

        assertTrue(result.isFailure)
        coVerify(exactly = 0) { send_api.send_simple(any()) }
        assert_own_address_stays_local()
    }

    @Test
    fun `a reaction to your own message uses your own key`() = runTest {
        load_unlocked_own_key()
        coEvery { send_api.react(any()) } returns
            org.astermail.android.api.send.ReactResponse(success = true, own_reaction_mail_item_id = "r1")

        val result = repo.send_reaction("msg_1", "group_1", null, "me@astermail.org", "x")

        assertEquals("r1", result.getOrNull())
        val request = slot<org.astermail.android.api.send.ReactRequest>()
        coVerify(exactly = 1) { send_api.react(capture(request)) }
        assertTrue(request.captured.body.startsWith("-----BEGIN PGP MESSAGE-----"))
        assertTrue(request.captured.is_e2e_encrypted)
        assert_own_address_stays_local()
    }

    @Test
    fun `send_email sends no private copies without hidden bcc`() = runTest {
        every { session_key_store.has_ratchet_keys() } returns true
        coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any(), any()) } returns "shared_body"
        coEvery { send_api.send_simple(any()) } returns
            SimpleSendResponse(success = true, message = "ok", mail_item_id = "sent_plain")

        repo.send_email(
            to = listOf("to@astermail.org"),
            cc = listOf("cc@astermail.org"),
            subject = "Hi",
            body_html = "<p>hello</p>",
        )

        val request = slot<org.astermail.android.api.send.SimpleSendRequest>()
        coVerify(exactly = 1) { send_api.send_simple(capture(request)) }
        assertNull(request.captured.recipient_bodies)
    }

    @Test
    fun `a scheduled send is refused when a notification switched accounts before it was sealed`() = runTest {
        every { session_key_store.get_user_id() } returns "user_b"
        every { session_key_store.has_ratchet_keys() } returns true
        coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any(), any()) } returns "shared_body"
        coEvery { scheduled_api.create_scheduled(any()) } returns
            org.astermail.android.api.scheduled.CreateScheduledResponse(id = "sched_owner", success = true)

        val result = repo.schedule_email(
            subject = "Later",
            body_html = "<p>later</p>",
            sender_email = "me@astermail.org",
            to = listOf("to@astermail.org"),
            scheduled_at = java.time.Instant.now().plus(java.time.Duration.ofDays(2)).toString(),
            send_owner = "user_a",
        )

        assertTrue(result.exceptionOrNull() is org.astermail.android.mail.ratchet.QueuedSendOwnerChangedException)
        coVerify(exactly = 0) { ratchet_encryptor.encrypt_envelope(any(), any(), any(), any()) }
        coVerify(exactly = 0) { scheduled_api.create_scheduled(any()) }
    }

    @Test
    fun `a scheduled send is refused when the account switches while it is being sealed`() = runTest {
        var live = "user_a"
        every { session_key_store.get_user_id() } answers { live }
        every { session_key_store.has_ratchet_keys() } returns true
        coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any(), any()) } answers {
            live = "user_b"
            "shared_body"
        }
        coEvery { scheduled_api.create_scheduled(any()) } returns
            org.astermail.android.api.scheduled.CreateScheduledResponse(id = "sched_owner", success = true)

        val result = repo.schedule_email(
            subject = "Later",
            body_html = "<p>later</p>",
            sender_email = "me@astermail.org",
            to = listOf("to@astermail.org"),
            scheduled_at = java.time.Instant.now().plus(java.time.Duration.ofDays(2)).toString(),
            send_owner = "user_a",
        )

        assertTrue(result.isFailure)
        coVerify(exactly = 0) { scheduled_api.create_scheduled(any()) }
    }

    @Test
    fun `a scheduled send is refused when the account switches right before it is posted`() = runTest {
        every { session_key_store.has_ratchet_keys() } returns true
        coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any(), any()) } returns "shared_body"
        var reads = 0
        var reads_at_post = -1
        every { session_key_store.get_user_id() } answers {
            reads += 1
            "user_a"
        }
        coEvery { scheduled_api.create_scheduled(any()) } answers {
            if (reads_at_post < 0) reads_at_post = reads
            org.astermail.android.api.scheduled.CreateScheduledResponse(id = "sched_owner", success = true)
        }
        suspend fun schedule() = repo.schedule_email(
            subject = "Later",
            body_html = "<p>later</p>",
            sender_email = "me@astermail.org",
            to = listOf("to@astermail.org"),
            scheduled_at = java.time.Instant.now().plus(java.time.Duration.ofDays(2)).toString(),
            send_owner = "user_a",
        )
        assertTrue(schedule().isSuccess)
        reads = 0
        reads_at_post = -1
        assertTrue(schedule().isSuccess)
        assertTrue(reads_at_post > 0)
        coVerify(exactly = 2) { scheduled_api.create_scheduled(any()) }

        val last_read = reads_at_post
        reads = 0
        every { session_key_store.get_user_id() } answers {
            reads += 1
            if (reads >= last_read) "user_b" else "user_a"
        }

        val result = schedule()

        assertTrue(result.isFailure)
        assertEquals(last_read, reads)
        coVerify(exactly = 2) { scheduled_api.create_scheduled(any()) }
    }

    @Test
    fun `internal schedule is sealed locally and sends no ephemeral key`() = runTest {
        every { session_key_store.has_ratchet_keys() } returns true
        coEvery { ratchet_encryptor.encrypt_envelope(any(), match { "hidden@astermail.org" !in it }, any(), any()) } returns "shared_body"
        coEvery { ratchet_encryptor.encrypt_envelope(any(), listOf("hidden@astermail.org"), any(), any()) } returns "hidden_body"
        coEvery { scheduled_api.create_scheduled(any()) } returns
            org.astermail.android.api.scheduled.CreateScheduledResponse(id = "sched_1", success = true)
        val scheduled_at = java.time.Instant.now().plus(java.time.Duration.ofDays(2)).toString()

        val result = repo.schedule_email(
            subject = "Later",
            body_html = "<p>later</p>",
            sender_email = "me@astermail.org",
            to = listOf("to@astermail.org"),
            bcc = listOf("hidden@astermail.org"),
            scheduled_at = scheduled_at,
        )

        assertEquals("sched_1", result.getOrThrow())
        val request = slot<org.astermail.android.api.scheduled.CreateScheduledRequest>()
        coVerify(exactly = 1) { scheduled_api.create_scheduled(capture(request)) }
        val sent = request.captured
        assertNull(sent.ephemeral_key)
        assertNull(sent.base_nonce)
        assertEquals(false, sent.is_external)
        assertEquals(2, sent.recipient_count)
        val delivery = sent.delivery!!
        assertEquals("shared_body", delivery.internal_encrypted_body)
        assertEquals(mapOf("hidden@astermail.org" to "hidden_body"), delivery.recipient_bodies)
        assertEquals(listOf("hidden@astermail.org"), delivery.bcc)
        assertTrue(delivery.hosted_recipients.isEmpty())

        val key = java.security.MessageDigest.getInstance("SHA-256")
            .digest("test_identity_keyastermail-scheduled-v1".toByteArray(Charsets.UTF_8))
        val envelope_nonce = java.util.Base64.getDecoder().decode(sent.envelope_nonce)
        val recipients_nonce = java.util.Base64.getDecoder().decode(sent.recipients_nonce)
        assertFalse(envelope_nonce.contentEquals(recipients_nonce))
        val envelope = String(
            org.astermail.android.crypto.AesGcm.decrypt(
                key,
                envelope_nonce,
                java.util.Base64.getDecoder().decode(sent.encrypted_envelope),
            ),
            Charsets.UTF_8,
        )
        assertTrue(envelope.contains("Later"))
    }

    @Test
    fun `external schedule keeps the ephemeral key and sends no delivery`() = runTest {
        coEvery { scheduled_api.create_scheduled(any()) } returns
            org.astermail.android.api.scheduled.CreateScheduledResponse(id = "sched_ext", success = true)
        val scheduled_at = java.time.Instant.now().plus(java.time.Duration.ofDays(1)).toString()

        val result = repo.schedule_email(
            subject = "Later",
            body_html = "<p>later</p>",
            to = listOf("friend@example.com"),
            scheduled_at = scheduled_at,
        )

        assertEquals("sched_ext", result.getOrThrow())
        val request = slot<org.astermail.android.api.scheduled.CreateScheduledRequest>()
        coVerify(exactly = 1) { scheduled_api.create_scheduled(capture(request)) }
        assertNotNull(request.captured.ephemeral_key)
        assertEquals(true, request.captured.is_external)
        assertNull(request.captured.delivery)
        coVerify(exactly = 0) { ratchet_encryptor.encrypt_envelope(any(), any(), any(), any()) }
    }

    @Test
    fun `external schedule tags its envelope for this account`() = runTest {
        coEvery { scheduled_api.create_scheduled(any()) } returns
            org.astermail.android.api.scheduled.CreateScheduledResponse(id = "sched_tag", success = true)
        val scheduled_at = java.time.Instant.now().plus(java.time.Duration.ofDays(1)).toString()

        repo.schedule_email(
            subject = "Later",
            body_html = "<p>later</p>",
            sender_email = "me@astermail.org",
            to = listOf("friend@example.com"),
            scheduled_at = scheduled_at,
        ).getOrThrow()

        val request = slot<org.astermail.android.api.scheduled.CreateScheduledRequest>()
        coVerify(exactly = 1) { scheduled_api.create_scheduled(capture(request)) }
        val decoder = java.util.Base64.getDecoder()
        val envelope = org.json.JSONObject(
            String(
                org.astermail.android.crypto.AesGcm.decrypt(
                    decoder.decode(request.captured.ephemeral_key),
                    decoder.decode(request.captured.envelope_nonce),
                    decoder.decode(request.captured.encrypted_envelope),
                ),
                Charsets.UTF_8,
            ),
        )
        assertTrue(org.astermail.android.crypto.ScheduledContentTag.verifies(envelope, listOf("test_identity_key")))
        assertFalse(org.astermail.android.crypto.ScheduledContentTag.verifies(envelope, listOf("another_identity_key")))
    }

    @Test
    fun `external schedule is refused without a usable identity key`() = runTest {
        val scheduled_at = java.time.Instant.now().plus(java.time.Duration.ofDays(1)).toString()
        for (identity_key in listOf(null, "", "undefined")) {
            every { session_key_store.get_identity_key() } returns identity_key

            val result = repo.schedule_email(
                subject = "Later",
                body_html = "<p>later</p>",
                to = listOf("friend@example.com"),
                scheduled_at = scheduled_at,
            )

            assertTrue(result.isFailure)
        }
        coVerify(exactly = 0) { scheduled_api.create_scheduled(any()) }
    }

    @Test
    fun `internal schedule is refused under a placeholder identity key once constants are retired`() = runTest {
        every { session_key_store.public_constants_retired() } returns true
        every { session_key_store.has_ratchet_keys() } returns true
        coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any(), any()) } returns "shared_body"
        coEvery { scheduled_api.create_scheduled(any()) } returns
            org.astermail.android.api.scheduled.CreateScheduledResponse(id = "sched_1", success = true)
        val scheduled_at = java.time.Instant.now().plus(java.time.Duration.ofDays(2)).toString()
        for (identity_key in listOf("undefined", "Undefined", " null ")) {
            every { session_key_store.get_identity_key() } returns identity_key

            val result = repo.schedule_email(
                subject = "Later",
                body_html = "<p>later</p>",
                sender_email = "me@astermail.org",
                to = listOf("to@astermail.org"),
                scheduled_at = scheduled_at,
            )

            assertTrue("'$identity_key' must not seal scheduled mail", result.isFailure)
        }
        coVerify(exactly = 0) { scheduled_api.create_scheduled(any()) }
    }

    @Test
    fun `internal schedule under a placeholder identity key works until constants are retired`() = runTest {
        every { session_key_store.public_constants_retired() } returns false
        every { session_key_store.has_ratchet_keys() } returns true
        every { session_key_store.get_identity_key() } returns "undefined"
        coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any(), any()) } returns "shared_body"
        coEvery { scheduled_api.create_scheduled(any()) } returns
            org.astermail.android.api.scheduled.CreateScheduledResponse(id = "sched_1", success = true)
        val scheduled_at = java.time.Instant.now().plus(java.time.Duration.ofDays(2)).toString()

        val result = repo.schedule_email(
            subject = "Later",
            body_html = "<p>later</p>",
            sender_email = "me@astermail.org",
            to = listOf("to@astermail.org"),
            scheduled_at = scheduled_at,
        )

        assertTrue(result.isSuccess)
        coVerify(exactly = 1) { scheduled_api.create_scheduled(any()) }
        verify { session_key_store.note_public_constant_use() }
    }

    private fun placeholder_scheduled_fixture(): Pair<org.astermail.android.api.scheduled.ScheduledSummary, org.astermail.android.api.scheduled.ScheduledDetailResponse> {
        val key = java.security.MessageDigest.getInstance("SHA-256")
            .digest("undefinedastermail-scheduled-v1".toByteArray(Charsets.UTF_8))
        val nonce = ByteArray(12) { (it + 3).toByte() }
        val envelope = org.json.JSONObject()
            .put("to_recipients", org.json.JSONArray(listOf("ada@astermail.org")))
            .put("subject", "Placeholder sealed")
            .put("body", "<p>hello</p>")
            .toString()
        val sealed = org.astermail.android.crypto.AesGcm.encrypt(key, nonce, envelope.toByteArray(Charsets.UTF_8))
        val encoder = java.util.Base64.getEncoder()
        return org.astermail.android.api.scheduled.ScheduledSummary(
            id = "s1",
            recipient_count = 1,
            scheduled_at = "2026-09-01T10:00:00Z",
            status = "pending",
        ) to org.astermail.android.api.scheduled.ScheduledDetailResponse(
            id = "s1",
            encrypted_envelope = encoder.encodeToString(sealed),
            envelope_nonce = encoder.encodeToString(nonce),
            recipient_count = 1,
            scheduled_at = "2026-09-01T10:00:00Z",
            status = "pending",
            updated_at = "2026-08-01T00:00:00.000000+00:00",
            ephemeral_key = null,
        )
    }

    private fun serve_scheduled(fixture: Pair<org.astermail.android.api.scheduled.ScheduledSummary, org.astermail.android.api.scheduled.ScheduledDetailResponse>) {
        coEvery { scheduled_api.list_scheduled(any(), any()) } returns
            org.astermail.android.api.scheduled.ListScheduledResponse(
                items = listOf(fixture.first),
                total = 1,
                limit = 50,
                offset = 0,
            )
        coEvery { scheduled_api.get_scheduled("s1") } returns fixture.second
    }

    @Test
    fun `a scheduled envelope under a placeholder identity key opens and is noted before retirement`() = runTest {
        serve_scheduled(placeholder_scheduled_fixture())
        every { session_key_store.get_identity_key() } returns "undefined"
        every { session_key_store.public_constants_retired() } returns false
        every { session_key_store.scheduled_untagged_snapshot() } returns
            org.astermail.android.storage.ScheduledUntaggedSnapshot("2026-09-01T00:00:00.000Z", setOf("s1"))

        val page = repo.fetch_scheduled().getOrThrow()

        assertEquals("Placeholder sealed", page.items.single().subject)
        verify(exactly = 1) { session_key_store.note_public_constant_use() }
    }

    @Test
    fun `a scheduled envelope under a placeholder identity key outside the snapshot stays closed before retirement`() = runTest {
        serve_scheduled(placeholder_scheduled_fixture())
        every { session_key_store.get_identity_key() } returns "undefined"
        every { session_key_store.public_constants_retired() } returns false
        every { session_key_store.scheduled_untagged_snapshot() } returns
            org.astermail.android.storage.ScheduledUntaggedSnapshot("2026-09-01T00:00:00.000Z", setOf("s0"))

        val page = repo.fetch_scheduled().getOrThrow()

        assertTrue(page.items.single().is_undecryptable)
        assertFalse(page.items.single().subject.contains("Placeholder"))
        verify(exactly = 0) { session_key_store.note_public_constant_use() }
    }

    private fun delegate_vouchers_to_a_real_store(): SessionKeyStore {
        val vouchers = SessionKeyStore(null).also { it.put_user_id("user-a") }
        every { session_key_store.get_user_id() } answers { vouchers.get_user_id() }
        every { session_key_store.account_session_epoch() } answers { vouchers.account_session_epoch() }
        every { session_key_store.vouch_scheduled_write(any(), any()) } answers {
            vouchers.vouch_scheduled_write(firstArg<String>(), secondArg<ByteArray>())
        }
        every { session_key_store.vouch_scheduled_write(any<String>(), any(), any()) } answers {
            vouchers.vouch_scheduled_write(firstArg<String?>(), secondArg<String>(), thirdArg<ByteArray>())
        }
        every { session_key_store.scheduled_write_vouched(any(), any()) } answers {
            vouchers.scheduled_write_vouched(firstArg(), secondArg())
        }
        every { session_key_store.drop_scheduled_voucher(any()) } answers {
            vouchers.drop_scheduled_voucher(firstArg())
        }
        every { session_key_store.scheduled_voucher_ids(any()) } answers {
            vouchers.scheduled_voucher_ids(firstArg())
        }
        every { session_key_store.drop_scheduled_vouchers(any(), any()) } answers {
            vouchers.drop_scheduled_vouchers(firstArg(), secondArg())
        }
        return vouchers
    }

    private suspend fun schedule_under_placeholder(
        id: String,
        identity: String = "undefined",
        on_create: () -> Unit = {},
    ): org.astermail.android.api.scheduled.CreateScheduledRequest {
        every { session_key_store.has_ratchet_keys() } returns true
        every { session_key_store.get_identity_key() } returns identity
        every { session_key_store.public_constants_retired() } returns false
        every { session_key_store.scheduled_untagged_snapshot() } returns
            org.astermail.android.storage.ScheduledUntaggedSnapshot("2026-09-01T00:00:00.000Z", setOf("s0"))
        coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any(), any()) } returns "shared_body"
        coEvery { scheduled_api.create_scheduled(any()) } answers {
            on_create()
            org.astermail.android.api.scheduled.CreateScheduledResponse(id = id, success = true)
        }
        repo.schedule_email(
            subject = "Self written",
            body_html = "<p>mine</p>",
            sender_email = "me@astermail.org",
            to = listOf("to@astermail.org"),
            scheduled_at = java.time.Instant.now().plus(java.time.Duration.ofDays(2)).toString(),
        ).getOrThrow()
        val request = slot<org.astermail.android.api.scheduled.CreateScheduledRequest>()
        coVerify(exactly = 1) { scheduled_api.create_scheduled(capture(request)) }
        return request.captured
    }

    private fun serve_scheduled_detail(id: String, encrypted_envelope: String, envelope_nonce: String) {
        coEvery { scheduled_api.list_scheduled(any(), any()) } returns
            org.astermail.android.api.scheduled.ListScheduledResponse(
                items = listOf(
                    org.astermail.android.api.scheduled.ScheduledSummary(
                        id = id,
                        recipient_count = 1,
                        scheduled_at = "2026-12-01T10:00:00Z",
                        status = "pending",
                    ),
                ),
                total = 1,
                limit = 50,
                offset = 0,
            )
        coEvery { scheduled_api.get_scheduled(id) } returns org.astermail.android.api.scheduled.ScheduledDetailResponse(
            id = id,
            encrypted_envelope = encrypted_envelope,
            envelope_nonce = envelope_nonce,
            recipient_count = 1,
            scheduled_at = "2026-12-01T10:00:00Z",
            status = "pending",
            updated_at = "2099-01-01T00:00:00.000000+00:00",
            ephemeral_key = null,
        )
    }

    @Test
    fun `a scheduled item this device wrote under a placeholder key opens after the snapshot`() = runTest {
        delegate_vouchers_to_a_real_store()
        val sent = schedule_under_placeholder("s1")
        serve_scheduled_detail("s1", sent.encrypted_envelope, sent.envelope_nonce)

        val item = repo.fetch_scheduled().getOrThrow().items.single()

        assertFalse(item.is_undecryptable)
        assertEquals("Self written", item.subject)
    }

    @Test
    fun `a self written scheduled id served with other bytes stays closed`() = runTest {
        delegate_vouchers_to_a_real_store()
        val sent = schedule_under_placeholder("s1")
        val key = java.security.MessageDigest.getInstance("SHA-256")
            .digest("undefinedastermail-scheduled-v1".toByteArray(Charsets.UTF_8))
        val nonce = ByteArray(12) { 7 }
        val swapped = org.astermail.android.crypto.AesGcm.encrypt(
            key,
            nonce,
            org.json.JSONObject().put("subject", "Swapped by the server").put("body", "<p>x</p>").toString()
                .toByteArray(Charsets.UTF_8),
        )
        val encoder = java.util.Base64.getEncoder()
        serve_scheduled_detail("s1", encoder.encodeToString(swapped), encoder.encodeToString(nonce))

        val item = repo.fetch_scheduled().getOrThrow().items.single()

        assertTrue(sent.encrypted_envelope != encoder.encodeToString(swapped))
        assertTrue(item.is_undecryptable)
        assertFalse(item.subject.contains("Swapped"))
    }

    @Test
    fun `self written scheduled bytes served under another id stay closed`() = runTest {
        delegate_vouchers_to_a_real_store()
        val sent = schedule_under_placeholder("s1")
        serve_scheduled_detail("s2", sent.encrypted_envelope, sent.envelope_nonce)

        val item = repo.fetch_scheduled().getOrThrow().items.single()

        assertTrue(item.is_undecryptable)
        assertFalse(item.subject.contains("Self written"))
    }

    @Test
    fun `canceling a self written scheduled item drops its voucher`() = runTest {
        val vouchers = delegate_vouchers_to_a_real_store()
        val sent = schedule_under_placeholder("s1")
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(java.util.Base64.getDecoder().decode(sent.encrypted_envelope))
        assertTrue(vouchers.scheduled_write_vouched("s1", digest))

        repo.cancel_scheduled("s1", without_copy = true).getOrThrow()

        assertFalse(vouchers.scheduled_write_vouched("s1", digest))
    }

    @Test
    fun `canceling a scheduled item saves its text as a draft first`() = runTest {
        delegate_vouchers_to_a_real_store()
        every { session_key_store.get_passphrase() } answers { "pass".toByteArray() }
        val sent = schedule_under_placeholder("s1")
        serve_scheduled_detail("s1", sent.encrypted_envelope, sent.envelope_nonce)
        coEvery { mail_api.create_draft(any()) } returns
            org.astermail.android.api.mail.CreateDraftResponse(id = "d1", version = 1, success = true)

        assertTrue(repo.cancel_scheduled("s1").getOrThrow())

        coVerifyOrder {
            mail_api.create_draft(any())
            scheduled_api.cancel_scheduled("s1")
        }
    }

    @Test
    fun `a scheduled item stays scheduled when the draft cannot be saved`() = runTest {
        delegate_vouchers_to_a_real_store()
        every { session_key_store.get_passphrase() } answers { "pass".toByteArray() }
        val sent = schedule_under_placeholder("s1")
        serve_scheduled_detail("s1", sent.encrypted_envelope, sent.envelope_nonce)
        coEvery { mail_api.create_draft(any()) } throws ApiError.ServerError(500)

        val result = repo.cancel_scheduled("s1")

        assertTrue(result.exceptionOrNull() is ScheduledDraftCopyException)
        coVerify(exactly = 0) { scheduled_api.cancel_scheduled(any()) }
    }

    @Test
    fun `a refused cancel removes the draft copy`() = runTest {
        delegate_vouchers_to_a_real_store()
        every { session_key_store.get_passphrase() } answers { "pass".toByteArray() }
        val sent = schedule_under_placeholder("s1")
        serve_scheduled_detail("s1", sent.encrypted_envelope, sent.envelope_nonce)
        coEvery { mail_api.create_draft(any()) } returns
            org.astermail.android.api.mail.CreateDraftResponse(id = "d1", version = 1, success = true)
        coEvery { scheduled_api.cancel_scheduled("s1") } throws ApiError.Conflict("sending")

        assertTrue(repo.cancel_scheduled("s1").isFailure)

        coVerify(exactly = 1) { mail_api.delete_draft("d1") }
    }

    @Test
    fun `an unanswered cancel keeps the draft copy`() = runTest {
        delegate_vouchers_to_a_real_store()
        every { session_key_store.get_passphrase() } answers { "pass".toByteArray() }
        val sent = schedule_under_placeholder("s1")
        serve_scheduled_detail("s1", sent.encrypted_envelope, sent.envelope_nonce)
        coEvery { mail_api.create_draft(any()) } returns
            org.astermail.android.api.mail.CreateDraftResponse(id = "d1", version = 1, success = true)
        coEvery { scheduled_api.cancel_scheduled("s1") } throws ApiError.NetworkError

        assertTrue(repo.cancel_scheduled("s1").isFailure)

        coVerify(exactly = 0) { mail_api.delete_draft(any()) }
    }

    @Test
    fun `a scheduled item that cannot be opened is not canceled without confirmation`() = runTest {
        delegate_vouchers_to_a_real_store()
        val sent = schedule_under_placeholder("s1")
        serve_scheduled_detail("s2", sent.encrypted_envelope, sent.envelope_nonce)

        val result = repo.cancel_scheduled("s2")

        assertTrue(result.exceptionOrNull() is ScheduledDraftCopyException)
        coVerify(exactly = 0) { scheduled_api.cancel_scheduled(any()) }
    }

    @Test
    fun `canceling without saving cancels and creates no draft`() = runTest {
        delegate_vouchers_to_a_real_store()

        assertFalse(repo.cancel_scheduled("s1", without_copy = true).getOrThrow())

        coVerify(exactly = 1) { scheduled_api.cancel_scheduled("s1") }
        coVerify(exactly = 0) { mail_api.create_draft(any()) }
    }

    private fun digest_of_sent(sent: org.astermail.android.api.scheduled.CreateScheduledRequest): ByteArray =
        java.security.MessageDigest.getInstance("SHA-256")
            .digest(java.util.Base64.getDecoder().decode(sent.encrypted_envelope))

    private fun list_of(total: Long, vararg items: Pair<String, String>) =
        org.astermail.android.api.scheduled.ListScheduledResponse(
            items = items.map { (id, status) ->
                org.astermail.android.api.scheduled.ScheduledSummary(
                    id = id,
                    recipient_count = 1,
                    scheduled_at = "2026-12-01T10:00:00Z",
                    status = status,
                )
            },
            total = total,
            limit = 50,
            offset = 0,
        )

    @Test
    fun `sending a self written scheduled item now keeps its voucher`() = runTest {
        val vouchers = delegate_vouchers_to_a_real_store()
        val sent = schedule_under_placeholder("s1")

        repo.send_scheduled_now("s1").getOrThrow()

        assertTrue(vouchers.scheduled_write_vouched("s1", digest_of_sent(sent)))
        serve_scheduled_detail("s1", sent.encrypted_envelope, sent.envelope_nonce)
        val item = repo.fetch_scheduled().getOrThrow().items.single()
        assertFalse(item.is_undecryptable)
        assertEquals("Self written", item.subject)
    }

    @Test
    fun `a complete scheduled listing drops vouchers for items it no longer lists`() = runTest {
        val vouchers = delegate_vouchers_to_a_real_store()
        val sent = schedule_under_placeholder("s1")
        val other = ByteArray(32) { 3 }
        vouchers.vouch_scheduled_write("user-a", "gone", other)
        vouchers.vouch_scheduled_write("user-a", "done", other)
        coEvery { scheduled_api.list_scheduled(any(), any()) } returns list_of(2, "s1" to "failed", "done" to "sent")

        repo.fetch_scheduled()
        settle_vouchers()

        assertTrue(vouchers.scheduled_write_vouched("s1", digest_of_sent(sent)))
        assertFalse(vouchers.scheduled_write_vouched("gone", other))
        assertFalse(vouchers.scheduled_write_vouched("done", other))
    }

    @Test
    fun `a partial empty or failed scheduled listing keeps every voucher`() = runTest {
        val vouchers = delegate_vouchers_to_a_real_store()
        val sent = schedule_under_placeholder("s1")
        val other = ByteArray(32) { 3 }
        vouchers.vouch_scheduled_write("user-a", "gone", other)

        coEvery { scheduled_api.list_scheduled(any(), any()) } returns list_of(3, "s1" to "pending")
        repo.fetch_scheduled()
        settle_vouchers()
        coEvery { scheduled_api.list_scheduled(any(), any()) } returns list_of(0)
        repo.fetch_scheduled()
        settle_vouchers()
        coEvery { scheduled_api.list_scheduled(any(), any()) } returns list_of(1)
        repo.fetch_scheduled()
        settle_vouchers()
        coEvery { scheduled_api.list_scheduled(any(), any()) } throws java.io.IOException("offline")
        assertTrue(repo.fetch_scheduled().isFailure)

        assertTrue(vouchers.scheduled_write_vouched("s1", digest_of_sent(sent)))
        assertTrue(vouchers.scheduled_write_vouched("gone", other))
    }

    @Test
    fun `a voucher written while the scheduled listing loads survives the prune`() = runTest {
        val vouchers = delegate_vouchers_to_a_real_store()
        val sent = schedule_under_placeholder("s1")
        val fresh = ByteArray(32) { 5 }
        coEvery { scheduled_api.list_scheduled(any(), any()) } answers {
            vouchers.vouch_scheduled_write("user-a", "fresh", fresh)
            list_of(1, "s1" to "pending")
        }

        repo.fetch_scheduled()
        settle_vouchers()

        assertTrue(vouchers.scheduled_write_vouched("fresh", fresh))
        assertTrue(vouchers.scheduled_write_vouched("s1", digest_of_sent(sent)))
    }

    @Test
    fun `a scheduled listing that finishes after an account switch prunes nothing`() = runTest {
        val vouchers = delegate_vouchers_to_a_real_store()
        val other = ByteArray(32) { 3 }
        vouchers.vouch_scheduled_write("user-a", "gone", other)
        coEvery { scheduled_api.list_scheduled(any(), any()) } answers {
            vouchers.put_user_id("user-b")
            list_of(1, "elsewhere" to "pending")
        }

        repo.fetch_scheduled()
        settle_vouchers()

        vouchers.put_user_id("user-a")
        assertTrue(vouchers.scheduled_write_vouched("gone", other))
    }

    @Test
    fun `a scheduled listing that finishes after switching away and back prunes nothing`() = runTest {
        val vouchers = delegate_vouchers_to_a_real_store()
        val other = ByteArray(32) { 3 }
        vouchers.vouch_scheduled_write("user-a", "gone", other)
        coEvery { scheduled_api.list_scheduled(any(), any()) } answers {
            vouchers.put_user_id("user-b")
            vouchers.put_user_id("user-a")
            list_of(1, "elsewhere" to "pending")
        }

        repo.fetch_scheduled()
        settle_vouchers()

        assertTrue(vouchers.scheduled_write_vouched("gone", other))
    }

    @Test
    fun `a scheduled listing that repeats an id prunes nothing`() = runTest {
        val vouchers = delegate_vouchers_to_a_real_store()
        val other = ByteArray(32) { 3 }
        vouchers.vouch_scheduled_write("user-a", "gone", other)
        coEvery { scheduled_api.list_scheduled(any(), any()) } returns list_of(2, "s1" to "pending", "s1" to "pending")

        repo.fetch_scheduled()
        settle_vouchers()

        assertTrue(vouchers.scheduled_write_vouched("gone", other))
    }

    @Test
    fun `pruning at the voucher cap keeps the pending item through later writes`() = runTest {
        val vouchers = delegate_vouchers_to_a_real_store()
        val kept = ByteArray(32) { 7 }
        val other = ByteArray(32) { 3 }
        vouchers.vouch_scheduled_write("user-a", "s1", kept)
        repeat(511) { vouchers.vouch_scheduled_write("user-a", "stale-$it", other) }
        assertEquals(512, vouchers.scheduled_voucher_ids("user-a")!!.size)
        coEvery { scheduled_api.list_scheduled(any(), any()) } returns list_of(1, "s1" to "pending")

        repo.fetch_scheduled()
        settle_vouchers()

        assertEquals(setOf("s1"), vouchers.scheduled_voucher_ids("user-a"))
        repeat(511) { vouchers.vouch_scheduled_write("user-a", "fresh-$it", other) }
        assertTrue(vouchers.scheduled_write_vouched("s1", kept))
        assertEquals(512, vouchers.scheduled_voucher_ids("user-a")!!.size)
    }

    private fun scheduled_pages(total: Int, page_two_total: Int = total) {
        every { session_key_store.scheduled_untagged_snapshot() } returns
            org.astermail.android.storage.ScheduledUntaggedSnapshot("2026-09-01T00:00:00.000Z", setOf("s0"))
        coEvery { scheduled_api.list_scheduled(any(), any()) } answers {
            val limit = firstArg<Int>()
            val offset = secondArg<Int>()
            val ids = (offset until minOf(total, offset + limit)).map { "p$it" to "pending" }
            list_of(if (offset == 0) total.toLong() else page_two_total.toLong(), *ids.toTypedArray())
        }
    }

    @Test
    fun `a listing longer than one page drops a voucher only after two complete sweeps`() = runTest {
        val vouchers = delegate_vouchers_to_a_real_store()
        val kept = ByteArray(32) { 7 }
        val other = ByteArray(32) { 3 }
        vouchers.vouch_scheduled_write("user-a", "p100", kept)
        vouchers.vouch_scheduled_write("user-a", "gone", other)
        var now = 1_000_000L
        repo.scheduled_voucher_clock = { now }
        scheduled_pages(120)

        repo.fetch_scheduled()
        settle_vouchers()
        assertTrue(vouchers.scheduled_write_vouched("gone", other))
        repo.fetch_scheduled()
        settle_vouchers()
        assertTrue(vouchers.scheduled_write_vouched("gone", other))
        coVerify(exactly = 1) { scheduled_api.list_scheduled(100, 50) }

        now += 31L * 60 * 1000
        repo.fetch_scheduled()
        settle_vouchers()

        assertFalse(vouchers.scheduled_write_vouched("gone", other))
        assertTrue(vouchers.scheduled_write_vouched("p100", kept))
        coVerify(exactly = 2) { scheduled_api.list_scheduled(100, 50) }
    }

    @Test
    fun `the voucher sweep runs off the main thread and its failures never fail the listing`() = runTest {
        val vouchers = delegate_vouchers_to_a_real_store()
        vouchers.vouch_scheduled_write("user-a", "gone", ByteArray(32) { 3 })
        scheduled_pages(120)
        val first_page = scheduled_api.list_scheduled(50, 0)
        var sweep_thread = ""
        coEvery { scheduled_api.list_scheduled(any(), any()) } answers {
            if (secondArg<Int>() == 0) first_page else {
                sweep_thread = Thread.currentThread().name
                throw java.io.IOException("offline")
            }
        }

        val page = repo.fetch_scheduled()
        settle_vouchers()

        assertTrue(page.isSuccess)
        assertTrue(sweep_thread, sweep_thread.contains("DefaultDispatcher-worker"))
        every { session_key_store.drop_scheduled_vouchers(any(), any()) } throws IllegalStateException("store")
        coEvery { scheduled_api.list_scheduled(any(), any()) } returns list_of(1, "s1" to "pending")
        assertTrue(repo.fetch_scheduled().isSuccess)
        settle_vouchers()
    }

    @Test
    fun `a sweep that sees the total change keeps every voucher`() = runTest {
        val vouchers = delegate_vouchers_to_a_real_store()
        val other = ByteArray(32) { 3 }
        vouchers.vouch_scheduled_write("user-a", "gone", other)
        var now = 1_000_000L
        repo.scheduled_voucher_clock = { now }
        scheduled_pages(120, page_two_total = 121)

        repo.fetch_scheduled()
        settle_vouchers()
        now += 31L * 60 * 1000
        repo.fetch_scheduled()
        settle_vouchers()

        assertTrue(vouchers.scheduled_write_vouched("gone", other))
    }

    private suspend fun settle_vouchers() {
        repo.scheduled_voucher_scope.coroutineContext[kotlinx.coroutines.Job]!!.children.toList().forEach { it.join() }
    }

    @Test
    fun `two voucher sweeps started together count only once`() = runTest {
        val vouchers = delegate_vouchers_to_a_real_store()
        vouchers.vouch_scheduled_write("user-a", "gone", ByteArray(32) { 3 })
        val both_checked = java.util.concurrent.CyclicBarrier(2)
        repo.scheduled_voucher_clock = {
            runCatching { both_checked.await(2, java.util.concurrent.TimeUnit.SECONDS) }
            1_000_000L
        }
        scheduled_pages(120)

        val first = async { repo.fetch_scheduled() }
        val second = async { repo.fetch_scheduled() }
        assertTrue(first.await().isSuccess)
        assertTrue(second.await().isSuccess)
        settle_vouchers()

        coVerify(exactly = 1) { scheduled_api.list_scheduled(100, 50) }
    }

    @Test
    fun `the scheduled listing returns before a slow voucher sweep finishes`() = runTest {
        val vouchers = delegate_vouchers_to_a_real_store()
        vouchers.vouch_scheduled_write("user-a", "gone", ByteArray(32) { 3 })
        scheduled_pages(120)
        val first_page = scheduled_api.list_scheduled(50, 0)
        val released = java.util.concurrent.CountDownLatch(1)
        val returned = java.util.concurrent.atomic.AtomicBoolean(false)
        val returned_first = java.util.concurrent.atomic.AtomicBoolean(false)
        coEvery { scheduled_api.list_scheduled(any(), any()) } answers {
            if (secondArg<Int>() == 0) first_page else {
                released.await(10, java.util.concurrent.TimeUnit.SECONDS)
                returned_first.set(returned.get())
                list_of(120)
            }
        }

        val page = repo.fetch_scheduled()
        returned.set(true)
        released.countDown()
        settle_vouchers()

        assertTrue(page.isSuccess)
        assertEquals(50, page.getOrThrow().items.size)
        assertTrue(returned_first.get())
    }

    @Test
    fun `the scheduled listing reads its vouchers off the calling thread`() = runTest {
        val vouchers = delegate_vouchers_to_a_real_store()
        vouchers.vouch_scheduled_write("user-a", "gone", ByteArray(32) { 3 })
        coEvery { scheduled_api.list_scheduled(any(), any()) } returns list_of(1, "s1" to "pending")
        val caller = Thread.currentThread().name
        var read_on = ""
        every { session_key_store.scheduled_voucher_ids(any()) } answers {
            read_on = Thread.currentThread().name
            vouchers.scheduled_voucher_ids(firstArg())
        }

        assertTrue(repo.fetch_scheduled().isSuccess)
        settle_vouchers()

        assertTrue(read_on, read_on.isNotEmpty() && read_on != caller)
    }

    @Test
    fun `a voucher seen on page one again needs two fresh absences before it drops`() = runTest {
        val vouchers = delegate_vouchers_to_a_real_store()
        val other = ByteArray(32) { 3 }
        vouchers.vouch_scheduled_write("user-a", "gone", other)
        var now = 1_000_000L
        repo.scheduled_voucher_clock = { now }
        var listed_again = false
        every { session_key_store.scheduled_untagged_snapshot() } returns
            org.astermail.android.storage.ScheduledUntaggedSnapshot("2026-09-01T00:00:00.000Z", setOf("s0"))
        coEvery { scheduled_api.list_scheduled(any(), any()) } answers {
            val limit = firstArg<Int>()
            val offset = secondArg<Int>()
            val ids = (offset until minOf(120, offset + limit)).map {
                (if (it == 0 && listed_again) "gone" else "p$it") to "pending"
            }
            list_of(120L, *ids.toTypedArray())
        }

        repo.fetch_scheduled()
        settle_vouchers()
        listed_again = true
        repo.fetch_scheduled()
        settle_vouchers()
        listed_again = false
        now += 31L * 60 * 1000
        repo.fetch_scheduled()
        settle_vouchers()

        assertTrue(vouchers.scheduled_write_vouched("gone", other))
    }

    private fun scheduled_listing(total: Int, status_of: (Int) -> Pair<String, String>) {
        every { session_key_store.scheduled_untagged_snapshot() } returns
            org.astermail.android.storage.ScheduledUntaggedSnapshot("2026-09-01T00:00:00.000Z", setOf("s0"))
        coEvery { scheduled_api.list_scheduled(any(), any()) } answers {
            val limit = firstArg<Int>()
            val offset = secondArg<Int>()
            list_of(total.toLong(), *(offset until minOf(total, offset + limit)).map(status_of).toTypedArray())
        }
    }

    @Test
    fun `a voucher seen on page one resets its absence while another sits on page two`() = runTest {
        val vouchers = delegate_vouchers_to_a_real_store()
        val x = ByteArray(32) { 3 }
        val y = ByteArray(32) { 5 }
        vouchers.vouch_scheduled_write("user-a", "x", x)
        vouchers.vouch_scheduled_write("user-a", "y", y)
        var now = 1_000_000L
        repo.scheduled_voucher_clock = { now }
        var x_on_page_one = false
        scheduled_listing(120) {
            when {
                it == 0 && x_on_page_one -> "x" to "pending"
                it == 60 -> "y" to "pending"
                else -> "p$it" to "pending"
            }
        }

        repo.fetch_scheduled()
        settle_vouchers()
        x_on_page_one = true
        repo.fetch_scheduled()
        settle_vouchers()
        x_on_page_one = false
        now += 31L * 60 * 1000
        repo.fetch_scheduled()
        settle_vouchers()

        assertTrue(vouchers.scheduled_write_vouched("x", x))
        assertTrue(vouchers.scheduled_write_vouched("y", y))
    }

    @Test
    fun `a voucher whose item is finished on page one drops without a sweep`() = runTest {
        val vouchers = delegate_vouchers_to_a_real_store()
        val done = ByteArray(32) { 3 }
        val kept = ByteArray(32) { 5 }
        vouchers.vouch_scheduled_write("user-a", "done", done)
        vouchers.vouch_scheduled_write("user-a", "p5", kept)
        scheduled_listing(120) { if (it == 0) "done" to "sent" else "p$it" to "pending" }

        repo.fetch_scheduled()
        settle_vouchers()

        assertFalse(vouchers.scheduled_write_vouched("done", done))
        assertTrue(vouchers.scheduled_write_vouched("p5", kept))
        coVerify(exactly = 0) { scheduled_api.list_scheduled(100, 50) }
    }

    @Test
    fun `a voucher sweep stops requesting pages once the account changes`() = runTest {
        val vouchers = delegate_vouchers_to_a_real_store()
        val other = ByteArray(32) { 3 }
        vouchers.vouch_scheduled_write("user-a", "gone", other)
        every { session_key_store.scheduled_untagged_snapshot() } returns
            org.astermail.android.storage.ScheduledUntaggedSnapshot("2026-09-01T00:00:00.000Z", setOf("s0"))
        coEvery { scheduled_api.list_scheduled(any(), any()) } answers {
            val limit = firstArg<Int>()
            val offset = secondArg<Int>()
            if (offset == 50) vouchers.put_user_id("user-b")
            list_of(260L, *(offset until minOf(260, offset + limit)).map { "p$it" to "pending" }.toTypedArray())
        }

        repo.fetch_scheduled()
        settle_vouchers()

        coVerify(exactly = 1) { scheduled_api.list_scheduled(100, 50) }
        coVerify(exactly = 0) { scheduled_api.list_scheduled(100, 150) }
        vouchers.put_user_id("user-a")
        assertTrue(vouchers.scheduled_write_vouched("gone", other))
    }

    @Test
    fun `a voucher lands on the account that scheduled the item after a switch mid request`() = runTest {
        val vouchers = delegate_vouchers_to_a_real_store()
        val sent = schedule_under_placeholder("s1") { vouchers.put_user_id("user-b") }

        assertFalse(vouchers.scheduled_write_vouched("s1", digest_of_sent(sent)))
        vouchers.put_user_id("user-a")
        assertTrue(vouchers.scheduled_write_vouched("s1", digest_of_sent(sent)))
    }

    @Test
    fun `a stored placeholder variant seals under a key the retirement probe covers`() = runTest {
        val vouchers = delegate_vouchers_to_a_real_store()
        val sent = schedule_under_placeholder("s1", identity = " Undefined ")
        val ciphertext = java.util.Base64.getDecoder().decode(sent.encrypted_envelope)
        val nonce = java.util.Base64.getDecoder().decode(sent.envelope_nonce)
        fun opens(keys: List<ByteArray>) = keys.any { key ->
            runCatching { org.astermail.android.crypto.AesGcm.decrypt(key, nonce, ciphertext) }.isSuccess
        }

        assertFalse(opens(org.astermail.android.crypto.StorageWriteKey.public_mail_kek_raws()))
        assertTrue(opens(org.astermail.android.crypto.StorageWriteKey.placeholder_probe_keys(listOf(" Undefined "))))
        assertTrue(vouchers.scheduled_write_vouched("s1", digest_of_sent(sent)))
    }

    @Test
    fun `a scheduled item written under the account key records no voucher`() = runTest {
        every { session_key_store.has_ratchet_keys() } returns true
        coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any(), any()) } returns "shared_body"
        coEvery { scheduled_api.create_scheduled(any()) } returns
            org.astermail.android.api.scheduled.CreateScheduledResponse(id = "s1", success = true)

        repo.schedule_email(
            subject = "Later",
            body_html = "<p>later</p>",
            sender_email = "me@astermail.org",
            to = listOf("to@astermail.org"),
            scheduled_at = java.time.Instant.now().plus(java.time.Duration.ofDays(2)).toString(),
        ).getOrThrow()

        verify(exactly = 0) { session_key_store.vouch_scheduled_write(any(), any()) }
        verify(exactly = 0) { session_key_store.vouch_scheduled_write(any<String>(), any(), any()) }
    }

    @Test
    fun `a scheduled envelope under a placeholder identity key stays closed after retirement`() = runTest {
        serve_scheduled(placeholder_scheduled_fixture())
        every { session_key_store.get_identity_key() } returns "undefined"
        every { session_key_store.public_constants_retired() } returns true

        val page = repo.fetch_scheduled().getOrThrow()

        assertTrue(page.items.single().is_undecryptable)
        verify(exactly = 0) { session_key_store.note_public_constant_use() }
    }

    @Test
    fun `schedule beyond twenty eight days is refused before any request`() = runTest {
        val scheduled_at = java.time.Instant.now().plus(java.time.Duration.ofDays(29)).toString()

        val result = repo.schedule_email(
            subject = "Later",
            body_html = "<p>later</p>",
            to = listOf("to@astermail.org"),
            scheduled_at = scheduled_at,
        )

        assertTrue(result.isFailure)
        coVerify(exactly = 0) { scheduled_api.create_scheduled(any()) }
    }

    @Test
    fun `mixed schedule seals the internal copy and keeps the outside half external`() = runTest {
        every { session_key_store.has_ratchet_keys() } returns true
        coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any(), any()) } returns "shared_body"
        coEvery { scheduled_api.create_scheduled(any()) } returns
            org.astermail.android.api.scheduled.CreateScheduledResponse(id = "sched_mixed", success = true)
        val scheduled_at = java.time.Instant.now().plus(java.time.Duration.ofDays(1)).toString()

        val result = repo.schedule_email(
            subject = "Later",
            body_html = "<p>later</p>",
            sender_email = "me@astermail.org",
            to = listOf("to@astermail.org", "friend@example.com"),
            scheduled_at = scheduled_at,
        )

        assertEquals("sched_mixed", result.getOrThrow())
        val request = slot<org.astermail.android.api.scheduled.CreateScheduledRequest>()
        coVerify(exactly = 1) { scheduled_api.create_scheduled(capture(request)) }
        val sent = request.captured
        assertEquals(true, sent.is_external)
        assertNotNull(sent.ephemeral_key)
        val delivery = sent.delivery!!
        assertEquals("shared_body", delivery.internal_encrypted_body)
        assertTrue(delivery.recipient_bodies.isNullOrEmpty())
        assertEquals(listOf("to@astermail.org", "friend@example.com"), delivery.to)
        coVerify(exactly = 1) {
            ratchet_encryptor.encrypt_envelope(any(), listOf("to@astermail.org"), any(), any())
        }
        coVerify(exactly = 0) {
            ratchet_encryptor.encrypt_envelope(any(), match { "friend@example.com" in it }, any(), any())
        }
    }

    @Test
    fun `mixed schedule seals a hidden internal bcc on its own`() = runTest {
        every { session_key_store.has_ratchet_keys() } returns true
        coEvery { ratchet_encryptor.encrypt_envelope(any(), listOf("to@astermail.org"), any(), any()) } returns "shared_body"
        coEvery { ratchet_encryptor.encrypt_envelope(any(), listOf("hidden@astermail.org"), any(), any()) } returns "hidden_body"
        coEvery { scheduled_api.create_scheduled(any()) } returns
            org.astermail.android.api.scheduled.CreateScheduledResponse(id = "sched_mixed_bcc", success = true)
        val scheduled_at = java.time.Instant.now().plus(java.time.Duration.ofDays(1)).toString()

        repo.schedule_email(
            subject = "Later",
            body_html = "<p>later</p>",
            sender_email = "me@astermail.org",
            to = listOf("to@astermail.org", "friend@example.com"),
            bcc = listOf("hidden@astermail.org"),
            scheduled_at = scheduled_at,
        ).getOrThrow()

        val request = slot<org.astermail.android.api.scheduled.CreateScheduledRequest>()
        coVerify(exactly = 1) { scheduled_api.create_scheduled(capture(request)) }
        val delivery = request.captured.delivery!!
        assertEquals("shared_body", delivery.internal_encrypted_body)
        assertEquals(mapOf("hidden@astermail.org" to "hidden_body"), delivery.recipient_bodies)
    }

    @Test
    fun `mixed send is queued with a sealed internal copy`() = runTest {
        every { session_key_store.has_ratchet_keys() } returns true
        coEvery { ratchet_encryptor.encrypt_envelope(any(), listOf("to@astermail.org"), any(), any()) } returns "shared_body"
        coEvery { ratchet_encryptor.encrypt_envelope(any(), listOf("hidden@astermail.org"), any(), any()) } returns "hidden_body"

        val result = repo.send_email(
            to = listOf("to@astermail.org", "friend@example.com"),
            bcc = listOf("hidden@astermail.org"),
            subject = "Hi",
            body_html = "<p>hello</p>",
            sender_email = "me@astermail.org",
        )

        assertTrue(result.getOrThrow().success)
        val request = slot<org.astermail.android.api.send.QueueEmailRequest>()
        coVerify(exactly = 1) { send_api.queue_email(capture(request)) }
        val queued = request.captured
        assertEquals(MIXED_SEND_QUEUE_DELAY_SECONDS, queued.delay_seconds)
        assertEquals(false, queued.is_e2e_encrypted)
        assertEquals("shared_body", queued.internal_encrypted_body)
        assertEquals(mapOf("hidden@astermail.org" to "hidden_body"), queued.recipient_bodies)
        assertNotNull(queued.folder_token)
        coVerify(exactly = 0) { send_api.send_simple(any()) }
        coVerify(exactly = 0) {
            ratchet_encryptor.encrypt_envelope(any(), match { "friend@example.com" in it }, any(), any())
        }
    }

    private fun stub_mixed_queue(queue_id: String = "q_1") {
        every { session_key_store.has_ratchet_keys() } returns true
        coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any(), any()) } returns "shared_body"
        coEvery { send_api.queue_email(any()) } returns
            org.astermail.android.api.send.QueueEmailResponse(queue_id = queue_id, delay_seconds = 1)
    }

    private suspend fun send_mixed(client_send_id: String? = null) = repo.send_email(
        to = listOf("to@astermail.org", "friend@example.com"),
        subject = "Hi",
        body_html = "<p>hello</p>",
        sender_email = "me@astermail.org",
        client_send_id = client_send_id,
    )

    @Test
    fun `mixed send carries the client send id to the queue`() = runTest {
        stub_mixed_queue()
        coEvery { send_api.queue_status("q_1") } returns
            org.astermail.android.api.send.QueueStatusResponse(queue_id = "q_1", status = "sent")

        val key = "0f8fad5b-d9cb-469f-a165-70867728950e"
        assertTrue(send_mixed(client_send_id = key).getOrThrow().success)

        val request = slot<org.astermail.android.api.send.QueueEmailRequest>()
        coVerify(exactly = 1) { send_api.queue_email(capture(request)) }
        assertEquals(key, request.captured.client_send_id)
    }

    @Test
    fun `mixed send returns the sent item once the queue reports sent`() = runTest {
        stub_mixed_queue()
        coEvery { send_api.queue_status("q_1") } returnsMany listOf(
            org.astermail.android.api.send.QueueStatusResponse(queue_id = "q_1", status = "pending"),
            org.astermail.android.api.send.QueueStatusResponse(queue_id = "q_1", status = "sending"),
            org.astermail.android.api.send.QueueStatusResponse(queue_id = "q_1", status = "sent", mail_item_id = "item_9"),
        )

        val response = send_mixed().getOrThrow()

        assertTrue(response.success)
        assertEquals("item_9", response.mail_item_id)
        coVerify(exactly = 3) { send_api.queue_status("q_1") }
    }

    @Test
    fun `mixed send fails when the queue reports failed`() = runTest {
        stub_mixed_queue()
        coEvery { send_api.queue_status("q_1") } returns
            org.astermail.android.api.send.QueueStatusResponse(queue_id = "q_1", status = "failed")

        val err = send_mixed().exceptionOrNull()

        assertTrue(err is QueuedSendFailedException)
        assertTrue(is_permanent_send_failure_cause(err))
        assertEquals(SendFailureReason.REJECTED, send_failure_reason_for(err))
    }

    @Test
    fun `mixed send fails when the queued copy was cancelled`() = runTest {
        stub_mixed_queue()
        coEvery { send_api.queue_status("q_1") } returns
            org.astermail.android.api.send.QueueStatusResponse(queue_id = "q_1", status = "cancelled")

        assertTrue(send_mixed().exceptionOrNull() is QueuedSendFailedException)
    }

    @Test
    fun `mixed send still pending at the poll limit counts as sent`() = runTest {
        stub_mixed_queue()
        coEvery { send_api.queue_status("q_1") } returns
            org.astermail.android.api.send.QueueStatusResponse(queue_id = "q_1", status = "pending")

        val response = send_mixed().getOrThrow()

        assertTrue(response.success)
        assertNull(response.mail_item_id)
        coVerify(exactly = MIXED_SEND_STATUS_POLLS) { send_api.queue_status("q_1") }
    }

    @Test
    fun `mixed send ignores status lookup errors`() = runTest {
        stub_mixed_queue()
        coEvery { send_api.queue_status("q_1") } throws
            org.astermail.android.api.ApiError.NetworkError

        assertTrue(send_mixed().getOrThrow().success)
        coVerify(exactly = MIXED_SEND_STATUS_POLLS) { send_api.queue_status("q_1") }
    }

    @Test
    fun `outbox mixed send still pending at the poll limit is not reported as sent`() = runTest {
        stub_mixed_queue()
        coEvery { send_api.queue_status("q_1") } returns
            org.astermail.android.api.send.QueueStatusResponse(queue_id = "q_1", status = "pending")

        val err = send_mixed(client_send_id = "0f8fad5b-d9cb-469f-a165-70867728950e").exceptionOrNull()

        assertTrue(err is QueuedSendUnconfirmedException)
        assertFalse(is_permanent_send_failure_cause(err))
        coVerify(exactly = MIXED_SEND_STATUS_POLLS) { send_api.queue_status("q_1") }
    }

    @Test
    fun `outbox mixed send with no status answer is not reported as sent`() = runTest {
        stub_mixed_queue()
        coEvery { send_api.queue_status("q_1") } throws
            org.astermail.android.api.ApiError.NetworkError

        val err = send_mixed(client_send_id = "0f8fad5b-d9cb-469f-a165-70867728950e").exceptionOrNull()

        assertTrue(err is QueuedSendUnconfirmedException)
    }

    @Test
    fun `mixed send without a queue id skips the status lookup`() = runTest {
        stub_mixed_queue(queue_id = "")

        assertTrue(send_mixed().getOrThrow().success)
        coVerify(exactly = 0) { send_api.queue_status(any()) }
    }

    @Test
    fun `mixed send with a message password is refused before any request`() = runTest {
        val result = repo.send_email(
            to = listOf("to@astermail.org", "friend@example.com"),
            subject = "Hi",
            body_html = "<p>hello</p>",
            expires_at = java.time.Instant.now().plus(java.time.Duration.ofDays(1)).toString(),
            expiry_password = "correct horse battery staple",
        )

        assertTrue(result.exceptionOrNull() is MixedRecipientsPasswordException)
        coVerify(exactly = 0) { send_api.queue_email(any()) }
        coVerify(exactly = 0) { send_api.send_simple(any()) }
        coVerify(exactly = 0) { ratchet_encryptor.encrypt_envelope(any(), any(), any(), any()) }
    }

    @Test
    fun `mixed send without ratchet keys is refused before any request`() = runTest {
        every { session_key_store.has_ratchet_keys() } returns false

        val result = repo.send_email(
            to = listOf("to@astermail.org", "friend@example.com"),
            subject = "Hi",
            body_html = "<p>hello</p>",
            sender_email = "me@astermail.org",
        )

        assertTrue(result.isFailure)
        coVerify(exactly = 0) { send_api.queue_email(any()) }
        coVerify(exactly = 0) { send_api.send_simple(any()) }
    }

    @Test
    fun `reschedule beyond twenty eight days is refused before any request`() = runTest {
        val scheduled_at = java.time.Instant.now().plus(java.time.Duration.ofDays(30)).toString()

        val result = repo.reschedule_scheduled("sched_1", scheduled_at)

        assertTrue(result.isFailure)
        coVerify(exactly = 0) { scheduled_api.reschedule(any(), any()) }
    }

    @Test
    fun `run_pending_send stops when an external recipient key changed while queued`() = runTest {
        pending_send_dao.upsert(pending_row("pend_key", draft_id = "draft_key", to = "friend@example.com"))
        coEvery { keys_api.discover_external_keys_batch(any()) } returns listOf(
            org.astermail.android.api.keys.ExternalKeyInfo(
                email = "friend@example.com",
                found = true,
                fingerprint_change = org.astermail.android.api.keys.ExternalKeyFingerprintChange(
                    prior_fingerprint = "aa",
                    new_fingerprint = "bb",
                ),
            ),
        )

        val outcome = repo.run_pending_send("pend_key")

        assertEquals(PendingSendOutcome.FAILED, outcome)
        assertEquals("failed", pending_send_dao.get_by_id("pend_key")?.status)
        coVerify(exactly = 0) { send_api.send_external(any()) }
        coVerify(exactly = 0) { mail_api.delete_draft(any()) }
    }

    @Test
    fun `run_pending_send delivers an external send when no key changed`() = runTest {
        pending_send_dao.upsert(pending_row("pend_ok", draft_id = "draft_ok", to = "friend@example.com"))
        coEvery { keys_api.discover_external_keys_batch(any()) } returns listOf(
            org.astermail.android.api.keys.ExternalKeyInfo(email = "friend@example.com", found = true),
        )
        coEvery { send_api.send_external(any()) } returns
            org.astermail.android.api.send.ExternalSendResponse(success = true, mail_item_id = "m_ok")
        coEvery { mail_api.delete_draft(any()) } returns DeleteResponse(success = true, deleted_count = 1)

        val outcome = repo.run_pending_send("pend_ok")

        assertEquals(PendingSendOutcome.SENT, outcome)
        coVerify(exactly = 1) { send_api.send_external(any()) }
    }

    @Test
    fun `run_pending_send keeps an external send queued when the key lookup fails`() = runTest {
        pending_send_dao.upsert(pending_row("pend_net", draft_id = "draft_net", to = "friend@example.com"))
        coEvery { keys_api.discover_external_keys_batch(any()) } throws java.io.IOException("offline")

        val outcome = repo.run_pending_send("pend_net")

        assertEquals(PendingSendOutcome.RETRY, outcome)
        assertEquals("pending", pending_send_dao.get_by_id("pend_net")?.status)
        coVerify(exactly = 0) { send_api.send_external(any()) }
    }

    @Test
    fun `run_pending_send fails a send whose key lookup stayed offline past the offline window`() = runTest {
        pending_send_dao.upsert(pending_row("pend_net_max", draft_id = "draft_net_max", to = "friend@example.com"))
        coEvery { keys_api.discover_external_keys_batch(any()) } throws java.io.IOException("offline")

        val outcome = repo.run_pending_send("pend_net_max", attempt = SEND_RETRY_MAX_ATTEMPTS)

        assertEquals(PendingSendOutcome.FAILED, outcome)
        assertEquals("failed", pending_send_dao.get_by_id("pend_net_max")?.status)
        assertTrue(repo.send_problem.value)
        assertEquals(1, repo.failed_send_count.value)
        assertEquals("pend_net_max", repo.failed_send_notice.value?.id)
        verify { send_failure_editor.putString("reason_pend_net_max", SendFailureReason.CONNECTION.code) }
        coVerify(exactly = 0) { send_api.send_external(any()) }
    }

    @Test
    fun `run_pending_send waits for the network while an offline key lookup is inside the offline window`() = runTest {
        pending_send_dao.upsert(
            pending_row("pend_net_wait", draft_id = "draft_net_wait", to = "friend@example.com")
                .copy(created_at_ms = System.currentTimeMillis()),
        )
        coEvery { keys_api.discover_external_keys_batch(any()) } throws java.io.IOException("offline")

        val outcome = repo.run_pending_send("pend_net_wait", attempt = SEND_RETRY_MAX_ATTEMPTS + 20)

        assertEquals(PendingSendOutcome.WAIT_FOR_NETWORK, outcome)
        assertEquals("pending", pending_send_dao.get_by_id("pend_net_wait")?.status)
        assertFalse(repo.send_problem.value)
        assertEquals(0, repo.failed_send_count.value)
        coVerify(exactly = 0) { send_api.send_external(any()) }
    }

    @Test
    fun `a send that fails after an offline key lookup keeps its content as a draft`() = runTest {
        val keys = org.astermail.android.crypto.PgpKeyGenerator.generate("Me", "me@astermail.org", "pw".toCharArray())
        every { session_key_store.get_identity_key() } returns keys.armored_private_key
        pending_send_dao.upsert(pending_row("pend_net_draft", to = "friend@example.com"))
        coEvery { keys_api.discover_external_keys_batch(any()) } throws java.io.IOException("offline")
        coEvery { mail_api.create_draft(any()) } returns
            org.astermail.android.api.mail.CreateDraftResponse(id = "kept_draft", success = true)

        val outcome = repo.run_pending_send("pend_net_draft", attempt = SEND_RETRY_MAX_ATTEMPTS)

        assertEquals(PendingSendOutcome.FAILED, outcome)
        assertEquals("kept_draft", pending_send_dao.get_by_id("pend_net_draft")?.draft_id)
    }

    @Test
    fun `a deferred send can be sent again from the failed send notice`() = runTest {
        pending_send_dao.upsert(pending_row("pend_back", draft_id = "draft_back", to = "friend@example.com"))
        coEvery { keys_api.discover_external_keys_batch(any()) } throws java.io.IOException("offline")
        repo.run_pending_send("pend_back", attempt = SEND_RETRY_MAX_ATTEMPTS)
        assertEquals("failed", pending_send_dao.get_by_id("pend_back")?.status)

        repo.retry_failed_send("pend_back")
        assertEquals("pending", pending_send_dao.get_by_id("pend_back")?.status)
        coEvery { keys_api.discover_external_keys_batch(any()) } returns listOf(
            org.astermail.android.api.keys.ExternalKeyInfo(email = "friend@example.com", found = true),
        )
        coEvery { send_api.send_external(any()) } returns
            org.astermail.android.api.send.ExternalSendResponse(success = true, mail_item_id = "m_back")
        coEvery { mail_api.delete_draft(any()) } returns DeleteResponse(success = true, deleted_count = 1)

        assertEquals(PendingSendOutcome.SENT, repo.run_pending_send("pend_back"))
        assertFalse(repo.send_problem.value)
        assertEquals(0, repo.failed_send_count.value)
    }

    @Test
    fun `a deferred send that another sender holds is left to that sender`() = runTest {
        pending_send_dao.upsert(
            pending_row("pend_held", status = "sending", to = "friend@example.com")
                .copy(sending_started_at_ms = System.currentTimeMillis()),
        )

        val outcome = repo.run_pending_send("pend_held", attempt = SEND_RETRY_MAX_ATTEMPTS)

        assertEquals(PendingSendOutcome.DEFERRED, outcome)
        assertEquals("sending", pending_send_dao.get_by_id("pend_held")?.status)
        assertFalse(repo.send_problem.value)
        assertNull(repo.failed_send_notice.value)
    }

    @Test
    fun `an ownerless queued send from the active account is bound to it before sending`() = runTest {
        pending_send_dao.upsert(pending_row("pend_legacy"))
        every { session_key_store.has_ratchet_keys() } returns true
        coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any()) } returns "enc_ratchet_body"
        coEvery { send_api.send_simple(any()) } returns
            SimpleSendResponse(success = true, message = "ok", mail_item_id = "sent_legacy")

        val outcome = repo.run_pending_send("pend_legacy")

        assertEquals(PendingSendOutcome.SENT, outcome)
        coVerify(exactly = 1) { send_api.send_simple(any()) }
    }

    @Test
    fun `an ownerless queued send is bound to the active account when it is drained`() = runTest {
        pending_send_dao.upsert(pending_row("pend_legacy_bind"))
        every { session_key_store.has_ratchet_keys() } returns true
        coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any()) } returns "enc_ratchet_body"
        coEvery { send_api.send_simple(any()) } coAnswers {
            assertEquals("user_1", pending_send_dao.get_by_id("pend_legacy_bind")?.account_id)
            SimpleSendResponse(success = true, message = "ok", mail_item_id = "sent_legacy_bind")
        }

        assertEquals(PendingSendOutcome.SENT, repo.run_pending_send("pend_legacy_bind"))
    }

    @Test
    fun `an ownerless queued send from another account's address is held`() = runTest {
        pending_send_dao.upsert(
            pending_row("pend_foreign", to = "friend@example.com").copy(sender_email = "someone@astermail.org"),
        )

        val outcome = repo.run_pending_send("pend_foreign", attempt = SEND_RETRY_MAX_ATTEMPTS)

        assertEquals(PendingSendOutcome.DEFERRED, outcome)
        coVerify(exactly = 0) { send_api.send_simple(any()) }
        coVerify(exactly = 0) { send_api.send_external(any()) }
        assertNull(pending_send_dao.get_by_id("pend_foreign")?.account_id)
    }

    @Test
    fun `an ownerless queued send is held when the account id is unreadable`() = runTest {
        every { session_key_store.get_user_id() } returns "  "
        pending_send_dao.upsert(pending_row("pend_blank", to = "friend@example.com"))

        val outcome = repo.run_pending_send("pend_blank", attempt = SEND_RETRY_MAX_ATTEMPTS)

        assertEquals(PendingSendOutcome.DEFERRED, outcome)
        coVerify(exactly = 0) { send_api.send_simple(any()) }
        assertNull(pending_send_dao.get_by_id("pend_blank")?.account_id)
    }

    @Test
    fun `a deferred send of another account stays queued for that account`() = runTest {
        pending_send_dao.upsert(
            pending_row("pend_other", to = "friend@example.com").copy(account_id = "user_2"),
        )

        val outcome = repo.run_pending_send("pend_other", attempt = SEND_RETRY_MAX_ATTEMPTS)

        assertEquals(PendingSendOutcome.DEFERRED, outcome)
        assertEquals("pending", pending_send_dao.get_by_id("pend_other")?.status)
        assertFalse(repo.send_problem.value)
    }

    @Test
    fun `typing a recipient looks nothing up while key discovery is off`() = runTest {
        val quiet = require_encryption_repo { org.astermail.android.api.encryption.EncryptionSettings(auto_discover_keys = false) }

        quiet.prefetch_external_key_trust(listOf("kontakt@distrust.pl"))
        advanceUntilIdle()

        coVerify(exactly = 0) { keys_api.discover_external_keys_batch(any()) }
    }

    @Test
    fun `lockdown opens a signed outside mail without looking up the sender key`() {
        use_inline_owner_keys()
        coEvery { keys_api.discover_external_key(any()) } returns discovered_sender_key()
        io.mockk.mockkObject(org.astermail.android.security.LockdownStore)
        try {
            every { org.astermail.android.security.LockdownStore.is_enabled(any()) } returns true

            open_inline(repo, "sender@example.test", inline_ciphertext("signed by sender", inline_sender_keys, "sender"))

            coVerify(exactly = 0) { keys_api.discover_external_key(any()) }
        } finally {
            io.mockk.unmockkObject(org.astermail.android.security.LockdownStore)
        }
    }

    @Test
    fun `a prefetch that starts late reuses a finished key lookup`() = runTest {
        val settings_gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        val prefetch = kotlinx.coroutines.CompletableDeferred<kotlinx.coroutines.Job>()
        val repeated = kotlinx.coroutines.CompletableDeferred<Unit>()
        val lookups = java.util.concurrent.atomic.AtomicInteger()
        val slow = require_encryption_repo {
            prefetch.complete(checkNotNull(kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]))
            settings_gate.await()
            org.astermail.android.api.encryption.EncryptionSettings(auto_discover_keys = true)
        }
        coEvery { keys_api.discover_external_keys_batch(any()) } coAnswers {
            if (lookups.incrementAndGet() > 1) repeated.complete(Unit)
            listOf(org.astermail.android.api.keys.ExternalKeyInfo(email = "kontakt@distrust.pl", found = false))
        }

        slow.prefetch_external_key_trust(listOf("kontakt@distrust.pl"))
        val started = prefetch.await()
        assertEquals(
            emptyList<RecipientKeyChange>(),
            slow.verified_external_key_fingerprint_changes(listOf("kontakt@distrust.pl")).getOrThrow(),
        )
        settings_gate.complete(Unit)
        started.join()

        val second_lookup = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            kotlinx.coroutines.withTimeoutOrNull(1_000) { repeated.await() }
        }
        assertNull(second_lookup)
        assertEquals(1, lookups.get())
    }

    @Test
    fun `a slow cold key lookup is reused instead of repeated at send`() = runTest {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        coEvery { keys_api.discover_external_keys_batch(any()) } coAnswers {
            gate.await()
            listOf(org.astermail.android.api.keys.ExternalKeyInfo(email = "kontakt@distrust.pl", found = false))
        }

        repo.prefetch_external_key_trust(listOf("Kontakt@distrust.pl"))
        val pending = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            repo.verified_external_key_fingerprint_changes(listOf("kontakt@distrust.pl"))
        }
        assertFalse(pending.isCompleted)
        gate.complete(Unit)

        assertEquals(emptyList<RecipientKeyChange>(), pending.await().getOrThrow())
        assertEquals(
            emptyList<RecipientKeyChange>(),
            repo.verified_external_key_fingerprint_changes(listOf("kontakt@distrust.pl")).getOrThrow(),
        )
        coVerify(exactly = 1) { keys_api.discover_external_keys_batch(any()) }
    }

    @Test
    fun `a recipient with a key is checked again at send even after a recent lookup`() = runTest {
        coEvery { keys_api.discover_external_keys_batch(any()) } returns listOf(
            org.astermail.android.api.keys.ExternalKeyInfo(email = "friend@example.com", found = true),
        )
        assertEquals(
            emptyList<RecipientKeyChange>(),
            repo.verified_external_key_fingerprint_changes(listOf("friend@example.com")).getOrThrow(),
        )

        coEvery { keys_api.discover_external_keys_batch(any()) } returns listOf(
            org.astermail.android.api.keys.ExternalKeyInfo(
                email = "friend@example.com",
                found = true,
                fingerprint_change = org.astermail.android.api.keys.ExternalKeyFingerprintChange("aa", "bb"),
            ),
        )

        val changes = repo.verified_external_key_fingerprint_changes(listOf("friend@example.com")).getOrThrow()
        assertEquals(listOf(RecipientKeyChange("friend@example.com", "aa", "bb")), changes)
        coVerify(exactly = 2) { keys_api.discover_external_keys_batch(any()) }
    }

    @Test
    fun `a failed key lookup is not cached and still blocks the send`() = runTest {
        coEvery { keys_api.discover_external_keys_batch(any()) } throws java.io.IOException("offline")

        assertTrue(repo.verified_external_key_fingerprint_changes(listOf("friend@example.com")).isFailure)

        coEvery { keys_api.discover_external_keys_batch(any()) } returns listOf(
            org.astermail.android.api.keys.ExternalKeyInfo(
                email = "friend@example.com",
                found = true,
                fingerprint_change = org.astermail.android.api.keys.ExternalKeyFingerprintChange("aa", "bb"),
            ),
        )

        val changes = repo.verified_external_key_fingerprint_changes(listOf("friend@example.com")).getOrThrow()
        assertEquals(listOf(RecipientKeyChange("friend@example.com", "aa", "bb")), changes)
        coVerify(exactly = 2) { keys_api.discover_external_keys_batch(any()) }
    }

    @Test
    fun `run_pending_send refuses a queued external send with a weak message password`() = runTest {
        pending_send_dao.upsert(
            pending_row("pend_weak", draft_id = "draft_weak", to = "friend@example.com")
                .copy(expires_at = "2030-01-01T00:00:00Z", expiry_password = "password"),
        )
        coEvery { keys_api.discover_external_keys_batch(any()) } returns listOf(
            org.astermail.android.api.keys.ExternalKeyInfo(email = "friend@example.com", found = true),
        )

        val outcome = repo.run_pending_send("pend_weak")

        assertEquals(PendingSendOutcome.FAILED, outcome)
        assertEquals("failed", pending_send_dao.get_by_id("pend_weak")?.status)
        coVerify(exactly = 0) { send_api.send_external(any()) }
    }

    @Test
    fun `collect_scope_ids pages the inbox by cursor until the folder is exhausted`() = runTest {
        val first = (1..500).map { MailItem(id = "a$it") }
        val second = (1..300).map { MailItem(id = "b$it") } + MailItem(id = "a1") + MailItem(id = "r1", is_reaction = true)
        coEvery { mail_api.list_messages(any(), null, any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns
            MailItemsListResponse(items = first, has_more = true, next_cursor = "c2")
        coEvery { mail_api.list_messages(any(), "c2", any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns
            MailItemsListResponse(items = second, has_more = false, next_cursor = null)

        val result = repo.collect_scope_ids("inbox").getOrThrow()

        assertEquals(800, result.ids.size)
        assertFalse(result.capped)
        assertFalse("r1" in result.ids)
        coVerify(exactly = 2) {
            mail_api.list_messages(
                limit = SCOPE_ID_PAGE_SIZE,
                cursor = any(),
                offset = null,
                item_type = "received",
                is_starred = any(),
                is_trashed = false,
                is_archived = false,
                is_spam = false,
                label_token = null,
                tag_token = null,
                group_by_thread = false,
                is_snoozed = false,
                routing_token = any(),
                order = "desc",
                skip_total = true,
                include_envelope = false,
                pinned_first = any(),
            )
        }
    }

    @Test
    fun `collect_routing_ids pages an alias listing by offset`() = runTest {
        coEvery { mail_api.list_messages(any(), any(), 0, any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns
            MailItemsListResponse(items = (1..500).map { MailItem(id = "m$it") }, has_more = true)
        coEvery { mail_api.list_messages(any(), any(), 500, any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns
            MailItemsListResponse(items = (501..560).map { MailItem(id = "m$it") } + MailItem(id = "r1", is_reaction = true), has_more = false)

        val result = repo.collect_routing_ids("hash-alias", "received").getOrThrow()

        assertEquals(560, result.ids.size)
        assertFalse(result.capped)
        assertFalse("r1" in result.ids)
        coVerify(exactly = 2) {
            mail_api.list_messages(
                limit = SCOPE_ID_PAGE_SIZE,
                cursor = any(),
                offset = any(),
                item_type = null,
                is_starred = any(),
                is_trashed = false,
                is_archived = any(),
                is_spam = any(),
                include_spam = any(),
                include_trash = any(),
                label_token = null,
                tag_token = null,
                group_by_thread = false,
                is_snoozed = any(),
                routing_token = "hash-alias",
                order = "desc",
                skip_total = true,
                include_envelope = false,
                direction = "received",
                pinned_first = any(),
            )
        }
    }

    @Test
    fun `collect_scope_ids pages a folder by offset`() = runTest {
        coEvery { mail_api.list_messages(any(), any(), 0, any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns
            MailItemsListResponse(items = (1..500).map { MailItem(id = "f$it") }, has_more = true)
        coEvery { mail_api.list_messages(any(), any(), 500, any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns
            MailItemsListResponse(items = (501..540).map { MailItem(id = "f$it") }, has_more = false)

        val result = repo.collect_scope_ids("label:work").getOrThrow()

        assertEquals(540, result.ids.size)
        coVerify {
            mail_api.list_messages(
                limit = any(),
                cursor = null,
                offset = 500,
                item_type = null,
                is_starred = any(),
                is_trashed = false,
                is_archived = any(),
                is_spam = any(),
                label_token = "work",
                tag_token = null,
                group_by_thread = false,
                is_snoozed = any(),
                routing_token = any(),
                order = any(),
                skip_total = any(),
                include_envelope = any(),
                pinned_first = any(),
            )
        }
    }

    @Test
    fun `collect_scope_ids refuses folders without a scope listing`() = runTest {
        assertTrue(repo.collect_scope_ids("drafts").isFailure)
    }

    @Test
    fun `bulk_scope_action keeps going while the server makes progress`() = runTest {
        val responses = ArrayDeque<BulkScopeResponse>()
        repeat(15) { responses.add(BulkScopeResponse(affected_count = 500, completed = false)) }
        responses.add(BulkScopeResponse(affected_count = 0, completed = true))
        coEvery { mail_api.bulk_action(any()) } answers { responses.removeFirst() }

        val result = repo.bulk_scope_action("inbox", "archive").getOrThrow()

        assertEquals(7500, result.affected_count)
        assertTrue(result.completed)
    }

    @Test
    fun `bulk_scope_action fails once the server stops making progress`() = runTest {
        coEvery { mail_api.bulk_action(any()) } returns BulkScopeResponse(affected_count = 0, completed = false)

        assertTrue(repo.bulk_scope_action("inbox", "archive").isFailure)
    }

    @Test
    fun `a new thread is created with empty metadata`() = runTest {
        coEvery { mail_api.get_message("original_1") } returns fake_mail_item(id = "original_1", thread_token = null)

        val token = repo.get_or_create_thread_token("original_1", null)

        assertNotNull(token)
        coVerify(exactly = 1) { mail_api.create_thread(token!!, "", "") }
        coVerify(exactly = 1) { mail_api.link_mail_to_thread("original_1", token!!) }
    }

    @Test
    fun `an existing thread token skips thread creation`() = runTest {
        assertEquals("known", repo.get_or_create_thread_token("original_1", "known"))

        coVerify(exactly = 0) { mail_api.create_thread(any(), any(), any()) }
    }

    private val inline_owner_keys by lazy {
        org.astermail.android.crypto.PgpKeyGenerator.generate("Me", "me@astermail.org", "pw".toCharArray())
    }
    private val inline_sender_keys by lazy {
        org.astermail.android.crypto.PgpKeyGenerator.generate("Sender", "sender@example.test", "sender".toCharArray())
    }
    private val inline_impostor_keys by lazy {
        org.astermail.android.crypto.PgpKeyGenerator.generate("Impostor", "impostor@example.test", "impostor".toCharArray())
    }

    private fun use_inline_owner_keys() {
        every { session_key_store.get_identity_key() } returns inline_owner_keys.armored_private_key
        every { session_key_store.get_passphrase() } answers { "pw".toByteArray(Charsets.UTF_8) }
    }

    private fun inline_ciphertext(text: String, signer: org.astermail.android.crypto.PgpKeyPairResult?, passphrase: String = ""): String =
        if (signer == null) {
            org.astermail.android.crypto.PgpEncryptor.encrypt_to_keys(text, listOf(inline_owner_keys.armored_public_key))!!
        } else {
            org.astermail.android.crypto.PgpEncryptor.encrypt_and_sign(
                text,
                listOf(inline_owner_keys.armored_public_key),
                signer.armored_private_key,
                passphrase.toCharArray(),
            )!!
        }

    private fun inline_envelope(from: String, body: String): String {
        val json = org.json.JSONObject()
            .put("from", org.json.JSONObject().put("name", "Sender").put("email", from))
            .put("subject", "Hello")
            .put("body_text", body)
        return java.util.Base64.getEncoder().encodeToString(json.toString().toByteArray(Charsets.UTF_8))
    }

    private fun discovered_sender_key(
        public_key: String = inline_sender_keys.armored_public_key,
        source: String? = "wkd",
        expires_at: String? = null,
        email: String = "sender@example.test",
    ) = org.astermail.android.api.keys.ExternalKeyInfo(
        email = email,
        found = true,
        public_key = public_key,
        source = source,
        expires_at = expires_at,
    )

    private fun open_inline(target: MailRepository, from: String, body: String) =
        target.decrypt_envelope_public(inline_envelope(from, body), "", "inline_msg", allow_external_pgp = true)!!

    private fun fresh_inline_repo(): MailRepository =
        require_encryption_repo { org.astermail.android.api.encryption.EncryptionSettings() }

    @Test
    fun `an unsigned inline PGP body decrypts without a valid signature or a key lookup`() {
        use_inline_owner_keys()
        coEvery { keys_api.discover_external_key(any()) } returns discovered_sender_key()

        val envelope = open_inline(repo, "sender@example.test", inline_ciphertext("no signature", null))

        assertEquals("no signature", envelope.body_text.trim())
        assertTrue(envelope.pgp_encrypted)
        assertEquals(org.astermail.android.crypto.PgpSignatureStatus.NONE, envelope.pgp_signature)
        coVerify(exactly = 0) { keys_api.discover_external_key(any()) }
    }

    @Test
    fun `an inline PGP body signed by the published sender key is valid`() {
        use_inline_owner_keys()
        coEvery { keys_api.discover_external_key("sender@example.test") } returns discovered_sender_key()

        val envelope = open_inline(
            repo,
            "Sender@Example.test",
            inline_ciphertext("signed by sender", inline_sender_keys, "sender"),
        )

        assertEquals("signed by sender", envelope.body_text.trim())
        assertEquals(org.astermail.android.crypto.PgpSignatureStatus.VALID, envelope.pgp_signature)
    }

    @Test
    fun `an inline PGP body signed by another key is not valid`() {
        use_inline_owner_keys()
        coEvery { keys_api.discover_external_key("sender@example.test") } returns discovered_sender_key()

        val envelope = open_inline(
            repo,
            "sender@example.test",
            inline_ciphertext("signed by someone else", inline_impostor_keys, "impostor"),
        )

        assertEquals("signed by someone else", envelope.body_text.trim())
        assertFalse(envelope.pgp_signature == org.astermail.android.crypto.PgpSignatureStatus.VALID)
    }

    @Test
    fun `a sender key from a source the sender does not control is never used to verify`() {
        use_inline_owner_keys()
        val ciphertext = inline_ciphertext("signed by sender", inline_sender_keys, "sender")

        for (source in listOf("keyserver", "database", "", null)) {
            coEvery { keys_api.discover_external_key("sender@example.test") } returns
                discovered_sender_key(source = source)

            val envelope = open_inline(fresh_inline_repo(), "sender@example.test", ciphertext)

            assertEquals("signed by sender", envelope.body_text.trim())
            assertFalse(
                "source $source",
                envelope.pgp_signature == org.astermail.android.crypto.PgpSignatureStatus.VALID,
            )
        }
    }

    @Test
    fun `an expired, unreadable or mismatched sender key is never used to verify`() {
        use_inline_owner_keys()
        val ciphertext = inline_ciphertext("signed by sender", inline_sender_keys, "sender")
        val rejected = listOf(
            discovered_sender_key(expires_at = "2000-01-01T00:00:00Z"),
            discovered_sender_key(expires_at = "not a date"),
            discovered_sender_key(email = "other@example.test"),
            discovered_sender_key(public_key = ""),
        )

        for (info in rejected) {
            coEvery { keys_api.discover_external_key("sender@example.test") } returns info

            val envelope = open_inline(fresh_inline_repo(), "sender@example.test", ciphertext)

            assertFalse(envelope.pgp_signature == org.astermail.android.crypto.PgpSignatureStatus.VALID)
        }
    }

    @Test
    fun `an Aster sender is verified against the Aster key directory only`() {
        use_inline_owner_keys()
        val friend = org.astermail.android.crypto.PgpKeyGenerator.generate("Friend", "friend@astermail.org", "friend".toCharArray())
        coEvery { keys_api.get_recipient_public_key("friend", "friend@astermail.org") } returns
            org.astermail.android.api.keys.PublicKeyResponse(username = "friend", public_key = friend.armored_public_key)

        val envelope = open_inline(repo, "friend@astermail.org", inline_ciphertext("from a friend", friend, "friend"))

        assertEquals(org.astermail.android.crypto.PgpSignatureStatus.VALID, envelope.pgp_signature)
        coVerify(exactly = 0) { keys_api.discover_external_key(any()) }
    }

    @Test
    fun `reaction to a padded Aster address is sealed for the trimmed address only`() = runTest {
        every { session_key_store.has_ratchet_keys() } returns true
        coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any(), any()) } returns "sealed_reaction"
        coEvery { send_api.react(any()) } returns
            org.astermail.android.api.send.ReactResponse(success = true, own_reaction_mail_item_id = "r1")

        val result = repo.send_reaction("msg_1", "group_1", null, " friend@astermail.org\t", "x")

        assertEquals("r1", result.getOrNull())
        val sealed_for = slot<List<String>>()
        coVerify(exactly = 1) { ratchet_encryptor.encrypt_envelope(any(), capture(sealed_for), any(), any()) }
        assertEquals(listOf("friend@astermail.org"), sealed_for.captured)
        val request = slot<org.astermail.android.api.send.ReactRequest>()
        coVerify(exactly = 1) { send_api.react(capture(request)) }
        assertEquals("sealed_reaction", request.captured.body)
        assertTrue(request.captured.is_e2e_encrypted)
        assertEquals(listOf("friend@astermail.org"), request.captured.to)
    }

    @Test
    fun `reaction to an address that trims differently across lookups is refused`() = runTest {
        every { session_key_store.has_ratchet_keys() } returns true
        coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any(), any()) } returns "sealed_reaction"
        coEvery { send_api.react(any()) } returns
            org.astermail.android.api.send.ReactResponse(success = true, own_reaction_mail_item_id = "r1")

        every { context.getString(org.astermail.android.R.string.reaction_failed) } returns "reaction refused"

        for (address in listOf("friend@astermail.org\u001c", "friend@astermail.org\u0085", "\u001ffriend@astermail.org")) {
            val err = repo.send_reaction("msg_1", "group_1", null, address, "x").exceptionOrNull()

            assertTrue(err.toString(), err is IllegalStateException)
            assertEquals("reaction refused", err?.message)
        }
        coVerify(exactly = 0) { ratchet_encryptor.encrypt_envelope(any(), any(), any(), any()) }
        coVerify(exactly = 0) { send_api.react(any()) }
    }

    @Test
    fun `run_pending_send stops and keeps the message when sending is limited`() = runTest {
        org.astermail.android.api.SendingLimitBus.reset()
        pending_send_dao.upsert(pending_row("pend_limited", draft_id = "draft_limited"))
        every { session_key_store.has_ratchet_keys() } returns true
        coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any()) } returns "enc_ratchet_body"
        coEvery { send_api.send_simple(any()) } throws org.astermail.android.sending_limited_error()

        val outcome = repo.run_pending_send("pend_limited")

        assertEquals(PendingSendOutcome.FAILED, outcome)
        assertEquals("failed", pending_send_dao.get_by_id("pend_limited")?.status)
        assertFalse(repo.send_problem.value)
        coVerify(exactly = 1) { send_api.send_simple(any()) }
        coVerify(exactly = 0) { mail_api.delete_draft(any()) }
    }

    @Test
    fun `a queued message still goes out when the known limit is out of date`() = runTest {
        org.astermail.android.api.SendingLimitBus.on_status(limited = true, can_verify_by_upgrade = true)
        pending_send_dao.upsert(pending_row("pend_paid", draft_id = "draft_paid"))
        every { session_key_store.has_ratchet_keys() } returns true
        coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any()) } returns "enc_ratchet_body"
        coEvery { send_api.send_simple(any()) } returns SimpleSendResponse(success = true, message = "ok", mail_item_id = "m1")

        val outcome = repo.run_pending_send("pend_paid")

        org.astermail.android.api.SendingLimitBus.reset()
        assertEquals(PendingSendOutcome.SENT, outcome)
    }

    private suspend fun with_recipient_directory(block: suspend () -> Unit) {
        HostedRecipientDirectory.clear()
        try {
            block()
        } finally {
            HostedRecipientDirectory.clear()
        }
    }

    private fun lookup_unavailable(error: Throwable?): Boolean =
        generateSequence(error) { it.cause }.take(8)
            .any { it is org.astermail.android.mail.ratchet.RecipientLookupUnavailableException }

    private fun route_unconfirmed(error: Throwable?): Boolean =
        generateSequence(error) { it.cause }.take(8)
            .any { it is org.astermail.android.mail.ratchet.RecipientRouteUnconfirmedException }

    @Test
    fun `a send stops when the recipient lookup fails`() = runTest {
        with_recipient_directory {
            coEvery { keys_api.get_recipient_public_key(any(), any()) } throws java.io.IOException("offline")

            val result = repo.send_email(
                to = listOf("friend@lookup-send.example"),
                subject = "Test",
                body_html = "<p>Hello</p>",
            )

            assertTrue(lookup_unavailable(result.exceptionOrNull()))
            assertTrue(HostedRecipientDirectory.needs_lookup("friend@lookup-send.example"))
            coVerify(exactly = 0) { send_api.send_external(any()) }
            coVerify(exactly = 0) { send_api.send_simple(any()) }
        }
    }

    @Test
    fun `a send goes out when a second recipient lookup answers`() = runTest {
        with_recipient_directory {
            var lookups = 0
            coEvery { keys_api.get_recipient_public_key(any(), any()) } answers {
                lookups += 1
                if (lookups == 1) throw java.io.IOException("offline")
                throw org.astermail.android.api.ApiError.NotFoundError
            }
            coEvery { send_api.send_external(any()) } returns
                org.astermail.android.api.send.ExternalSendResponse(success = true, mail_item_id = "m1")

            val result = repo.send_email(
                to = listOf("friend@lookup-retry.example"),
                subject = "Test",
                body_html = "<p>Hello</p>",
            )

            assertTrue(result.exceptionOrNull().toString(), result.isSuccess)
            assertTrue(lookups >= 2)
            coVerify(exactly = 1) { send_api.send_external(any()) }
        }
    }

    @Test
    fun `a scheduled send stops when the recipient lookup fails`() = runTest {
        with_recipient_directory {
            coEvery { keys_api.get_recipient_public_key(any(), any()) } throws java.io.IOException("offline")

            val result = repo.schedule_email(
                subject = "Later",
                body_html = "<p>later</p>",
                sender_email = "me@astermail.org",
                to = listOf("friend@lookup-later.example"),
                scheduled_at = java.time.Instant.now().plus(java.time.Duration.ofDays(1)).toString(),
            )

            assertTrue(lookup_unavailable(result.exceptionOrNull()))
            coVerify(exactly = 0) { scheduled_api.create_scheduled(any()) }
        }
    }

    @Test
    fun `run_pending_send keeps a send and its draft when the recipient lookup fails`() = runTest {
        with_recipient_directory {
            pending_send_dao.upsert(
                pending_row("pend_lookup", draft_id = "draft_lookup", to = "friend@lookup-queue.example"),
            )
            coEvery { keys_api.get_recipient_public_key(any(), any()) } throws java.io.IOException("offline")

            val outcome = repo.run_pending_send("pend_lookup")

            assertEquals(PendingSendOutcome.RETRY, outcome)
            assertEquals("pending", pending_send_dao.get_by_id("pend_lookup")?.status)
            coVerify(exactly = 0) { send_api.send_external(any()) }
            coVerify(exactly = 0) { mail_api.delete_draft(any()) }
        }
    }

    private fun answer_external_key_lookups() {
        coEvery { keys_api.discover_external_keys_batch(any()) } answers {
            firstArg<List<String>>().map { address ->
                org.astermail.android.api.keys.ExternalKeyInfo(email = address, found = true)
            }
        }
        coEvery { send_api.send_external(any()) } returns
            org.astermail.android.api.send.ExternalSendResponse(success = true, mail_item_id = "m1")
        coEvery { mail_api.delete_draft(any()) } returns DeleteResponse(success = true, deleted_count = 1)
    }

    private suspend fun assert_lookup_failure_stops_at_the_cap(id: String, failure: Throwable) {
        with_recipient_directory {
            answer_external_key_lookups()
            pending_send_dao.upsert(
                pending_row(id, draft_id = "draft_$id", to = "friend@lookup-cap.example")
                    .copy(created_at_ms = System.currentTimeMillis()),
            )
            coEvery { keys_api.get_recipient_public_key(any(), any()) } throws failure

            for (attempt in 0 until SEND_RETRY_MAX_ATTEMPTS) {
                assertEquals(PendingSendOutcome.RETRY, repo.run_pending_send(id, attempt = attempt))
                assertEquals("pending", pending_send_dao.get_by_id(id)?.status)
            }
            val outcome = repo.run_pending_send(id, attempt = SEND_RETRY_MAX_ATTEMPTS)

            assertEquals(PendingSendOutcome.FAILED, outcome)
            assertEquals("failed", pending_send_dao.get_by_id(id)?.status)
            assertEquals("draft_$id", pending_send_dao.get_by_id(id)?.draft_id)
            assertFalse("draft_$id" in pending_send_dao.active_draft_ids())
            assertTrue(repo.send_problem.value)
            assertEquals(1, repo.failed_send_count.value)
            assertEquals(id, repo.failed_send_notice.value?.id)
            verify { send_failure_editor.putString("reason_$id", SendFailureReason.CONNECTION.code) }
            coVerify(exactly = 0) { send_api.send_external(any()) }
            coVerify(exactly = 0) { send_api.send_simple(any()) }
            coVerify(exactly = 0) { mail_api.delete_draft(any()) }
        }
    }

    @Test
    fun `a queued message whose recipient lookup keeps failing stops at the retry cap`() = runTest {
        assert_lookup_failure_stops_at_the_cap("pend_cap_error", org.astermail.android.api.ApiError.ServerError(503))
    }

    @Test
    fun `a queued message whose recipient lookup keeps timing out stops at the retry cap`() = runTest {
        assert_lookup_failure_stops_at_the_cap("pend_cap_timeout", java.net.SocketTimeoutException("read timed out"))
    }

    @Test
    fun `a queued message dropped after failed recipient lookups is saved as a draft`() = runTest {
        with_recipient_directory {
            answer_external_key_lookups()
            val keys = org.astermail.android.crypto.PgpKeyGenerator.generate("Me", "me@astermail.org", "pw".toCharArray())
            every { session_key_store.get_identity_key() } returns keys.armored_private_key
            pending_send_dao.upsert(pending_row("pend_cap_draft", to = "friend@lookup-draft.example"))
            coEvery { keys_api.get_recipient_public_key(any(), any()) } throws
                org.astermail.android.api.ApiError.ServerError(503)
            coEvery { mail_api.create_draft(any()) } returns
                org.astermail.android.api.mail.CreateDraftResponse(id = "kept_draft", success = true)

            val outcome = repo.run_pending_send("pend_cap_draft", attempt = SEND_RETRY_MAX_ATTEMPTS)

            assertEquals(PendingSendOutcome.FAILED, outcome)
            assertEquals("kept_draft", pending_send_dao.get_by_id("pend_cap_draft")?.draft_id)
            coVerify(exactly = 0) { send_api.send_external(any()) }
        }
    }

    @Test
    fun `a failing recipient lookup does not hold the next queued message`() = runTest {
        with_recipient_directory {
            answer_external_key_lookups()
            pending_send_dao.upsert(
                pending_row("pend_stuck", draft_id = "draft_stuck", to = "stuck@lookup-first.example"),
            )
            pending_send_dao.upsert(
                pending_row("pend_next", draft_id = "draft_next", to = "friend@lookup-next.example"),
            )
            coEvery { keys_api.get_recipient_public_key(any(), any()) } answers {
                if (firstArg<String>() == "stuck") throw java.net.SocketTimeoutException("read timed out")
                throw org.astermail.android.api.ApiError.NotFoundError
            }

            assertEquals(PendingSendOutcome.RETRY, repo.run_pending_send("pend_stuck"))
            assertEquals(PendingSendOutcome.SENT, repo.run_pending_send("pend_next"))

            coVerify(exactly = 1) { send_api.send_external(any()) }
            assertTrue(HostedRecipientDirectory.needs_lookup("stuck@lookup-first.example"))
            assertEquals("pending", pending_send_dao.get_by_id("pend_stuck")?.status)
            coVerify(exactly = 0) { mail_api.delete_draft("draft_stuck") }
        }
    }

    @Test
    fun `run_pending_send waits for a choice when a contact moved off Aster`() = runTest {
        with_recipient_directory {
            held_routes.add("friend@moved-queue.example")
            pending_send_dao.upsert(
                pending_row("pend_moved", draft_id = "draft_moved", to = "friend@moved-queue.example"),
            )
            coEvery { keys_api.get_recipient_public_key(any(), any()) } throws
                org.astermail.android.api.ApiError.NotFoundError

            val outcome = repo.run_pending_send("pend_moved")

            assertEquals(PendingSendOutcome.FAILED, outcome)
            assertEquals("failed", pending_send_dao.get_by_id("pend_moved")?.status)
            verify { send_failure_editor.putString("reason_pend_moved", SendFailureReason.ROUTE_CHANGED.code) }
            coVerify(exactly = 0) { send_api.send_external(any()) }
            coVerify(exactly = 0) { mail_api.delete_draft(any()) }
        }
    }

    @Test
    fun `a failed send names only the contact that moved off Aster after a restart`() = runTest {
        with_recipient_directory {
            val stored = java.util.concurrent.ConcurrentHashMap<String, String>()
            every { send_failure_editor.putString(any(), any()) } answers {
                stored[firstArg()] = secondArg()
                send_failure_editor
            }
            every { send_failure_store.getString(any(), any()) } answers { stored[firstArg<String>()] }
            held_routes.add("friend@moved-named.example")
            pending_send_dao.upsert(
                pending_row("pend_named", draft_id = "draft_named", to = "other@stayed-named.example")
                    .copy(cc_json = "[\"Friend@Moved-Named.example\"]"),
            )
            coEvery { keys_api.get_recipient_public_key(any(), any()) } throws
                org.astermail.android.api.ApiError.NotFoundError

            assertEquals(PendingSendOutcome.FAILED, repo.run_pending_send("pend_named"))
            assertEquals("1", stored["held_pend_named"])
            assertFalse(stored.values.any { it.contains("@") })

            HostedRecipientDirectory.clear()
            repo.reconcile_pending_sends()

            val notice = repo.failed_send_notice.value
            assertEquals(SendFailureReason.ROUTE_CHANGED, notice?.reason)
            assertEquals(listOf("Friend@Moved-Named.example"), notice?.held_recipients)
            assertEquals(2, notice?.recipients?.size)
        }
    }

    @Test
    fun `a contact that moved off Aster does not show the encrypted lock`() = runTest {
        with_recipient_directory {
            held_routes.add("friend@moved-lock.example")
            coEvery { keys_api.discover_external_keys_batch(any()) } returns emptyList()
            coEvery { keys_api.get_recipient_public_key(any(), any()) } throws
                org.astermail.android.api.ApiError.NotFoundError
            HostedRecipientDirectory.record("friend@hosted-lock.example", true)

            val statuses = repo.recipient_lock_statuses(
                listOf("friend@moved-lock.example", "friend@hosted-lock.example"),
            )

            assertTrue(HostedRecipientDirectory.is_held("friend@moved-lock.example"))
            assertEquals(
                org.astermail.android.crypto.RecipientLockStatus.TRANSIT,
                statuses["friend@moved-lock.example"],
            )
            assertEquals(
                org.astermail.android.crypto.RecipientLockStatus.ENCRYPTED,
                statuses["friend@hosted-lock.example"],
            )
        }
    }

    @Test
    fun `a contact that moved off Aster gets mail after the choice is made`() = runTest {
        with_recipient_directory {
            held_routes.add("friend@moved-send.example")
            coEvery { keys_api.get_recipient_public_key(any(), any()) } throws
                org.astermail.android.api.ApiError.NotFoundError
            coEvery { send_api.send_external(any()) } returns
                org.astermail.android.api.send.ExternalSendResponse(success = true, mail_item_id = "m1")

            val first = repo.send_email(
                to = listOf("friend@moved-send.example"),
                subject = "Test",
                body_html = "<p>Hello</p>",
            )
            assertTrue(route_unconfirmed(first.exceptionOrNull()))
            coVerify(exactly = 0) { send_api.send_external(any()) }

            assertTrue(repo.accept_external_routes(listOf("friend@moved-send.example")))
            val second = repo.send_email(
                to = listOf("friend@moved-send.example"),
                subject = "Test",
                body_html = "<p>Hello</p>",
            )

            assertTrue(second.exceptionOrNull().toString(), second.isSuccess)
            coVerify(exactly = 1) { send_api.send_external(any()) }
        }
    }

    @Test
    fun `a scheduled message waits for a choice when a contact moved off Aster`() = runTest {
        with_recipient_directory {
            held_routes.add("friend@moved-schedule.example")
            coEvery { keys_api.get_recipient_public_key(any(), any()) } throws
                org.astermail.android.api.ApiError.NotFoundError
            coEvery { scheduled_api.create_scheduled(any()) } returns
                org.astermail.android.api.scheduled.CreateScheduledResponse(id = "sched_moved", success = true)

            suspend fun schedule() = repo.schedule_email(
                subject = "Later",
                body_html = "<p>later</p>",
                to = listOf("friend@moved-schedule.example"),
                scheduled_at = java.time.Instant.now().plus(java.time.Duration.ofDays(1)).toString(),
            )

            assertTrue(route_unconfirmed(schedule().exceptionOrNull()))
            coVerify(exactly = 0) { scheduled_api.create_scheduled(any()) }

            assertTrue(repo.accept_external_routes(listOf("friend@moved-schedule.example")))

            assertEquals("sched_moved", schedule().getOrThrow())
            coVerify(exactly = 1) { scheduled_api.create_scheduled(any()) }
        }
    }

    @Test
    fun `a reaction waits for a choice when a contact moved off Aster`() = runTest {
        with_recipient_directory {
            held_routes.add("friend@moved-react.example")
            coEvery { keys_api.get_recipient_public_key(any(), any()) } throws
                org.astermail.android.api.ApiError.NotFoundError

            val result = repo.send_reaction("msg_1", "group_1", null, "friend@moved-react.example", "x")

            assertTrue(route_unconfirmed(result.exceptionOrNull()))
            coVerify(exactly = 0) { send_api.react(any()) }
        }
    }

    @Test
    fun `a reaction to an Aster user on a custom domain is sealed`() = runTest {
        with_recipient_directory {
            every { session_key_store.has_ratchet_keys() } returns true
            coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any(), any()) } returns "sealed_reaction"
            coEvery { keys_api.get_recipient_public_key(any(), any()) } returns
                org.astermail.android.api.keys.PublicKeyResponse(username = "friend", public_key = "k", internal = true)
            val request = slot<org.astermail.android.api.send.ReactRequest>()
            coEvery { send_api.react(capture(request)) } returns
                org.astermail.android.api.send.ReactResponse(success = true, own_reaction_mail_item_id = "r1")

            val result = repo.send_reaction(
                "msg_1", "group_1", null, "friend@hosted-react.example", "x",
                reply_subject = "Plans",
            )

            assertTrue(result.exceptionOrNull().toString(), result.isSuccess)
            assertTrue(request.captured.is_e2e_encrypted)
            assertEquals("sealed_reaction", request.captured.body)
            assertEquals(listOf("friend@hosted-react.example"), request.captured.hosted_recipients)
            assertNull(request.captured.reply_subject)
        }
    }

    @Test
    fun `a reaction stops when the recipient lookup fails`() = runTest {
        with_recipient_directory {
            coEvery { keys_api.get_recipient_public_key(any(), any()) } throws java.io.IOException("offline")

            val result = repo.send_reaction("msg_1", "group_1", null, "friend@lookup-react.example", "x")

            assertTrue(lookup_unavailable(result.exceptionOrNull()))
            coVerify(exactly = 0) { send_api.react(any()) }
        }
    }

    @Test
    fun `a reaction to an outside recipient still goes out`() = runTest {
        with_recipient_directory {
            coEvery { keys_api.get_recipient_public_key(any(), any()) } throws
                org.astermail.android.api.ApiError.NotFoundError
            val request = slot<org.astermail.android.api.send.ReactRequest>()
            coEvery { send_api.react(capture(request)) } returns
                org.astermail.android.api.send.ReactResponse(success = true, own_reaction_mail_item_id = "r1")

            val result = repo.send_reaction(
                "msg_1", "group_1", null, "friend@outside-react.example", "x",
                reply_subject = "Plans",
            )

            assertTrue(result.exceptionOrNull().toString(), result.isSuccess)
            assertFalse(request.captured.is_e2e_encrypted)
            assertNull(request.captured.hosted_recipients)
            assertEquals("Plans", request.captured.reply_subject)
        }
    }

    private suspend fun assert_sealed_reaction_sent_once(
        answer: () -> org.astermail.android.api.send.ReactResponse,
    ) {
        with_recipient_directory {
            every { session_key_store.has_ratchet_keys() } returns true
            coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any(), any()) } returns "sealed_reaction"
            coEvery { keys_api.get_recipient_public_key(any(), any()) } returns
                org.astermail.android.api.keys.PublicKeyResponse(username = "friend", public_key = "k", internal = true)
            val requests = mutableListOf<org.astermail.android.api.send.ReactRequest>()
            coEvery { send_api.react(any()) } answers {
                requests += firstArg<org.astermail.android.api.send.ReactRequest>()
                answer()
            }

            val result = repo.send_reaction(
                "msg_1", "group_1", null, "friend@hosted-react.example", "x",
                reply_subject = "Plans",
                in_reply_to = "<m1@example.com>",
            )

            assertTrue(result.isFailure)
            assertEquals(1, requests.size)
            val request = requests.single()
            assertTrue(request.is_e2e_encrypted)
            assertEquals("sealed_reaction", request.body)
            assertEquals(listOf("friend@hosted-react.example"), request.hosted_recipients)
            assertNull(request.reply_subject)
            assertNull(request.in_reply_to)
        }
    }

    @Test
    fun `a sealed reaction reports an error when the server does not accept the recipient`() = runTest {
        assert_sealed_reaction_sent_once {
            throw org.astermail.android.api.ApiError.ValidationError(
                listOf("reaction body must be plaintext for external recipients"),
                "VALIDATION_ERROR",
            )
        }
    }

    @Test
    fun `a sealed reaction reports an error when the server fails`() = runTest {
        assert_sealed_reaction_sent_once { throw org.astermail.android.api.ApiError.ServerError(500) }
    }

    @Test
    fun `a sealed reaction reports an error when the server answers without success`() = runTest {
        assert_sealed_reaction_sent_once {
            org.astermail.android.api.send.ReactResponse(success = false, message = "not accepted")
        }
    }

    private fun saved_thread(expires_at: String) {
        val message = thread_snapshot_message(
            id = "item_1",
            sender_name = "Sender",
            sender_email = "sender@example.test",
            to_label = "me",
            timestamp = "",
            body_text = "hello",
            raw_item = org.astermail.android.api.mail.ThreadMessageItem(id = "item_1"),
            expires_at = expires_at,
        )
        val payload = kotlinx.serialization.json.Json.encodeToString(
            kotlinx.serialization.builtins.ListSerializer(thread_snapshot_message.serializer()),
            listOf(message),
        )
        coEvery { thread_dao.get("thread_1") } returns
            org.astermail.android.storage.search.ThreadSnapshotEntity("thread_1", payload, 1L)
    }

    @Test
    fun `a saved conversation with an expired message is not shown`() = runTest {
        saved_thread("2000-01-01T00:00:00Z")

        assertNull(repo.cached_thread_messages("thread_1"))
    }

    @Test
    fun `a saved conversation that has not expired is shown`() = runTest {
        saved_thread("2999-01-01T00:00:00Z")

        assertEquals(1, repo.cached_thread_messages("thread_1")?.size)
    }

    @Test
    fun `deleting a message for good also removes its server copy`() = runTest {
        repo.delete_permanent("item_1")

        coVerify(timeout = 5_000) { ratchet_decryptor.forget_server_copies(listOf("item_1"), any()) }
    }

    @Test
    fun `no key lookup happens while typing when discovery is off`() = runTest {
        coEvery { encryption_api.get_encryption_settings() } returns
            org.astermail.android.api.encryption.EncryptionSettings(auto_discover_keys = false)

        repo.recipient_lock_statuses(listOf("friend@outside.example"))

        coVerify(exactly = 0) { keys_api.discover_external_keys_batch(any()) }
    }

    private val friend = "friend@astermail.org"
    private val friend_keys by lazy {
        org.astermail.android.crypto.PgpKeyGenerator.generate("Friend", friend, "pw".toCharArray())
    }

    private fun friend_fingerprint() = org.astermail.android.mail.ratchet.PrekeyBindingVerifier
        .owner_fingerprint(friend_keys.armored_public_key)!!

    private suspend fun known_from_mail(
        version: Int?,
        is_held: Boolean = true,
        is_known: Boolean = true,
        is_reached: Boolean = false,
    ): org.astermail.android.mail.ratchet.RatchetIdentityPinStore {
        val own = org.astermail.android.crypto.PgpKeyGenerator.generate("Me", "me@astermail.org", "pw".toCharArray())
        every { session_key_store.get_identity_key() } returns own.armored_private_key
        every { session_key_store.get_passphrase() } answers { "pw".toByteArray(Charsets.UTF_8) }
        every { session_key_store.has_ratchet_keys() } returns true
        every { session_key_store.get_user_id() } returns "user_1"
        io.mockk.mockkObject(org.astermail.android.storage.SecurePrefs)
        val prefs = in_memory_prefs()
        every { org.astermail.android.storage.SecurePrefs.open(any(), any()) } returns prefs
        val pins = org.astermail.android.mail.ratchet.RatchetIdentityPinStore(mockk(relaxed = true), session_key_store)
        pins_override = pins
        coEvery { keys_api.get_recipient_public_key(any(), any()) } returns
            org.astermail.android.api.keys.PublicKeyResponse(username = "friend", public_key = friend_keys.armored_public_key)
        if (is_known) receive_reply(pins)
        if (is_held && is_known) pins.hold_unconfirmed_account_key(friend)
        if (is_reached) pins.mark_sent_to(friend)
        serve_body_version(version)
        val failures = java.util.concurrent.ConcurrentHashMap<String, String>()
        every { send_failure_editor.putString(any(), any()) } answers {
            secondArg<String?>()?.let { failures[firstArg()] = it }
            send_failure_editor
        }
        every { send_failure_store.getString(any(), any()) } answers { failures[firstArg<String>()] }
        var dismissed = emptySet<String>()
        every { send_failure_editor.putStringSet(any(), any()) } answers {
            dismissed = secondArg<Set<String>?>().orEmpty()
            send_failure_editor
        }
        every { send_failure_store.getStringSet(any(), any()) } answers { dismissed }
        return pins
    }

    private suspend fun receive_reply(pins: org.astermail.android.mail.ratchet.RatchetIdentityPinStore) {
        pins.remember_sender_identity(friend, java.util.Base64.getEncoder().encodeToString(ByteArray(65) { 4 }))
    }

    private fun serve_body_version(version: Int?) {
        val field = version?.let { ",\"x3dh_v\":$it" }.orEmpty()
        val body = """{"type":"double_ratchet_v2","sender_identity_key":"k","recipients":{"$friend":{""" +
            """"header":{"dh_public":"k","previous_chain_length":0,"message_number":0},""" +
            """"ciphertext":"c","nonce":"n"$field}}}"""
        coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any()) } returns body
    }

    private suspend fun queue_file(id: String): PendingSendOutcome {
        pending_send_dao.upsert(
            pending_row(id).copy(
                account_id = "user_1",
                attachments_json = attachments_json(attachment_payload()),
            ),
        )
        return repo.run_pending_send(id)
    }

    private fun accept_sends(): MutableList<org.astermail.android.api.send.SimpleSendRequest> {
        val sent = mutableListOf<org.astermail.android.api.send.SimpleSendRequest>()
        coEvery { send_api.send_simple(capture(sent)) } returns
            SimpleSendResponse(success = true, message = "ok", mail_item_id = "sent_1")
        return sent
    }

    private fun open_as_friend(sealed: String?): String? = sealed?.let {
        val armored = String(java.util.Base64.getDecoder().decode(it), Charsets.UTF_8)
        runCatching {
            org.astermail.android.crypto.PgpDecryptor.decrypt(armored, friend_keys.armored_private_key, "pw".toCharArray())
        }.getOrNull()
    }

    private fun is_full_copy(sealed: String?): Boolean =
        open_as_friend(sealed)?.let { it.contains("report.pdf") && it.contains("session_key") } == true

    @Test
    fun `the first file to someone who wrote first waits for one review`() = runTest {
        for (version in listOf(null, 2, 3, 5)) {
            for (is_held in listOf(true, false)) {
                for (is_text_sent in listOf(true, false)) {
                    val pins = known_from_mail(version, is_held = is_held)
                    if (is_text_sent) {
                        pins.mark_late_account_key(friend, was_known = true)
                        pins.mark_sent_to(friend, friend_fingerprint())
                    }
                    val sent = accept_sends()
                    val id = "p_wrote_first_${version}_${is_held}_$is_text_sent"

                    assertEquals(id, PendingSendOutcome.FAILED, queue_file(id))
                    assertTrue(sent.isEmpty())
                    repo.reconcile_pending_sends()
                    val notice = repo.failed_send_notice.value!!
                    assertEquals(SendFailureReason.KEY_REVIEW, notice.reason)
                    assertEquals(id, org.astermail.android.mail.ratchet.AccountKeyReviewKind.FIRST_FILE, notice.review_kind)
                    assertTrue(repo.approve_account_key("user_1", friend, friend_fingerprint()))
                    repo.retry_failed_send(id)
                    assertEquals(PendingSendOutcome.SENT, repo.run_pending_send(id))
                    for (attempt in 1..2) {
                        assertEquals(PendingSendOutcome.SENT, queue_file("${id}_$attempt"))
                    }
                    assertEquals(3, sent.size)
                    for (request in sent) {
                        assertTrue(is_full_copy(request.attachments.single().recipient_encrypted_meta))
                    }
                }
            }
        }
    }

    @Test
    fun `a key first saved by text to a contact written to before is reviewed at the first file`() = runTest {
        val pins = known_from_mail(3, is_held = false, is_known = false, is_reached = true)
        val sent = accept_sends()
        pins.mark_late_account_key(friend, was_known = false)
        pins.pin_owner_key_if_absent(friend, friend_fingerprint())

        assertEquals(PendingSendOutcome.FAILED, queue_file("p_after_text"))
        assertEquals(PendingSendOutcome.FAILED, queue_file("p_after_text_again"))
        assertTrue(sent.isEmpty())

        assertTrue(repo.approve_account_key("user_1", friend, friend_fingerprint()))
        assertEquals(PendingSendOutcome.SENT, queue_file("p_reviewed"))
        assertEquals(PendingSendOutcome.SENT, queue_file("p_reviewed_next"))
        assertTrue(is_full_copy(sent.first().attachments.single().recipient_encrypted_meta))
    }

    @Test
    fun `a file is held when a message named another key`() = runTest {
        for (is_saved in listOf(true, false)) {
            val pins = known_from_mail(3, is_held = is_saved)
            if (is_saved) pins.mark_sent_to(friend, friend_fingerprint())
            pins.record_owner_evidence(
                friend,
                java.util.Base64.getEncoder().encodeToString(ByteArray(65) { 4 }),
                "ABCD".repeat(10),
            )
            val sent = accept_sends()

            assertEquals(PendingSendOutcome.FAILED, queue_file("p_named_$is_saved"))
            assertTrue(sent.isEmpty())
        }
    }

    @Test
    fun `a file to a contact written to before goes out after one approval and the message is kept`() = runTest {
        val pins = known_from_mail(2, is_reached = true)
        val sent = accept_sends()

        assertEquals(PendingSendOutcome.FAILED, queue_file("p_old_session"))
        assertTrue(sent.isEmpty())
        repo.reconcile_pending_sends()
        val notice = repo.failed_send_notice.value!!
        assertEquals(SendFailureReason.KEY_REVIEW, notice.reason)
        assertEquals(listOf(friend), notice.held_recipients)
        assertEquals(friend_fingerprint(), notice.review_fingerprint)
        assertNotNull(pending_send_dao.get_by_id("p_old_session")?.attachments_json)

        assertFalse(repo.approve_account_key("user_2", friend, notice.review_fingerprint!!))
        assertTrue(repo.approve_account_key(notice.account, friend, notice.review_fingerprint!!))
        coEvery { send_api.send_simple(any()) } throws java.io.IOException("offline")
        repo.retry_failed_send("p_old_session")
        repo.run_pending_send("p_old_session")
        assertEquals(
            org.astermail.android.mail.ratchet.AccountKeyStanding.APPROVED,
            pins.account_key_standing(friend, friend_fingerprint()),
        )

        val accepted = accept_sends()
        assertEquals(PendingSendOutcome.SENT, repo.run_pending_send("p_old_session"))
        assertTrue(is_full_copy(accepted.single().attachments.single().recipient_encrypted_meta))
        assertEquals(
            org.astermail.android.mail.ratchet.AccountKeyStanding.PROVEN,
            pins.account_key_standing(friend, friend_fingerprint()),
        )
        assertEquals(PendingSendOutcome.SENT, queue_file("p_next"))
    }

    @Test
    fun `a confirmed contact gets the full second copy on every session version`() = runTest {
        val pins = known_from_mail(null)
        pins.record_owner_evidence(
            friend,
            java.util.Base64.getEncoder().encodeToString(ByteArray(65) { 4 }),
            friend_fingerprint().lowercase(),
        )
        for (version in listOf(null, 2, 3, 5)) {
            serve_body_version(version)
            val sent = accept_sends()
            assertEquals(PendingSendOutcome.SENT, queue_file("p_proven_$version"))
            val file = sent.single().attachments.single()
            assertTrue(is_full_copy(file.recipient_encrypted_meta))
            assertNull(file.recipient_metas)
        }
    }

    private suspend fun put_off_review(id: String): PendingSendEntity {
        assertEquals(PendingSendOutcome.FAILED, queue_file(id))
        repo.reconcile_pending_sends()
        assertEquals(SendFailureReason.KEY_REVIEW, repo.failed_send_notice.value?.reason)
        repo.dismiss_failed_send(id)
        assertNull(repo.failed_send_notice.value)
        assertFalse(repo.send_problem.value)
        val kept = pending_send_dao.get_by_id(id)!!
        assertEquals("<p>body</p>", kept.body_html)
        assertNotNull(kept.attachments_json)
        return kept
    }

    @Test
    fun `putting off a key review keeps the message and its file, and retrying asks again`() = runTest {
        val pins = known_from_mail(2, is_reached = true)
        val sent = accept_sends()
        coEvery { mail_api.create_draft(any()) } returns
            org.astermail.android.api.mail.CreateDraftResponse(id = "draft_kept", success = true)
        val kept = put_off_review("p_later")
        assertEquals("draft_kept", kept.draft_id)

        pins_override = pins
        val restarted = create_repo()
        restarted.reconcile_pending_sends()
        assertNull(restarted.failed_send_notice.value)
        assertEquals(1, restarted.failed_send_count.value)

        restarted.retry_failed_send("p_later")
        assertEquals(PendingSendOutcome.FAILED, restarted.run_pending_send("p_later"))
        restarted.reconcile_pending_sends()
        assertEquals(SendFailureReason.KEY_REVIEW, restarted.failed_send_notice.value?.reason)
        assertEquals(friend_fingerprint(), restarted.failed_send_notice.value?.review_fingerprint)
        assertEquals(kept.attachments_json, pending_send_dao.get_by_id("p_later")?.attachments_json)
        assertTrue(sent.isEmpty())
    }

    @Test
    fun `sending the saved draft replaces the message that was put off`() = runTest {
        known_from_mail(2, is_reached = true)
        accept_sends()
        coEvery { mail_api.create_draft(any()) } returns
            org.astermail.android.api.mail.CreateDraftResponse(id = "draft_kept", success = true)
        put_off_review("p_put_off")

        val queued = repo.schedule_send_with_undo(
            to = listOf(friend),
            cc = emptyList(),
            bcc = emptyList(),
            subject = "s",
            body_html = "<p>body</p>",
            sender_email = "me@astermail.org",
            sender_display_name = null,
            undo_seconds = 10,
            draft_id = "draft_kept",
        ).getOrThrow()

        assertNull(pending_send_dao.get_by_id("p_put_off"))
        assertNotNull(pending_send_dao.get_by_id(queued))
    }

    @Test
    fun `a put off review with no saved draft is shown again after a restart`() = runTest {
        val pins = known_from_mail(2, is_reached = true)
        accept_sends()
        coEvery { mail_api.create_draft(any()) } throws java.io.IOException("offline")
        put_off_review("p_no_draft")

        pins_override = pins
        val restarted = create_repo()
        restarted.reconcile_pending_sends()
        assertEquals("p_no_draft", restarted.failed_send_notice.value?.id)
    }

    @Test
    fun `text sealed to the account key itself waits for one approval`() = runTest {
        val pins = known_from_mail(null)
        coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any(), any(), any()) } throws
            org.astermail.android.mail.ratchet.RecipientEntryMissingException(friend)
        coEvery { ratchet_encryptor.refuses_account_key(any(), any()) } returns false
        coEvery { ratchet_encryptor.refuses_classical_fallback(any(), any()) } returns false
        coEvery { ratchet_encryptor.check_post_quantum_coverage(any(), any()) } returns
            org.astermail.android.mail.ratchet.PostQuantumCoverage(identities = mapOf(friend to "identity_seen"))
        every { ratchet_encryptor.owner_key_matches_pin(any(), any()) } returns true
        val sent = accept_sends()
        pending_send_dao.upsert(
            pending_row("p_classic").copy(
                account_id = "user_1",
                allow_non_post_quantum = true,
                non_post_quantum_consent_json = org.astermail.android.mail.ratchet.encode_post_quantum_consent(
                    mapOf(friend to "identity_seen"),
                ),
            ),
        )

        assertEquals(PendingSendOutcome.FAILED, repo.run_pending_send("p_classic"))
        assertTrue(sent.isEmpty())
        repo.reconcile_pending_sends()
        assertEquals(SendFailureReason.KEY_REVIEW, repo.failed_send_notice.value?.reason)

        assertTrue(repo.approve_account_key("user_1", friend, friend_fingerprint()))
        repo.retry_failed_send("p_classic", allow_non_post_quantum = true)
        assertEquals(PendingSendOutcome.SENT, repo.run_pending_send("p_classic"))
        assertEquals(1, sent.size)
        assertEquals(
            org.astermail.android.mail.ratchet.AccountKeyStanding.PROVEN,
            pins.account_key_standing(friend, friend_fingerprint()),
        )
    }

    private fun serve_other_friend_key(): String {
        val other = org.astermail.android.crypto.PgpKeyGenerator.generate("Friend", friend, "pw".toCharArray())
        coEvery { keys_api.get_recipient_public_key(any(), any()) } returns
            org.astermail.android.api.keys.PublicKeyResponse(username = "friend", public_key = other.armored_public_key)
        return org.astermail.android.mail.ratchet.PrekeyBindingVerifier.owner_fingerprint(other.armored_public_key)!!
    }

    @Test
    fun `a key saved by an earlier version sends files with no prompt`() = runTest {
        val pins = known_from_mail(3, is_held = false)
        pins.mark_sent_to(friend, friend_fingerprint().lowercase())
        val sent = accept_sends()

        assertEquals(PendingSendOutcome.SENT, queue_file("p_saved"))
        assertTrue(is_full_copy(sent.single().attachments.single().recipient_encrypted_meta))

        serve_body_version(2)
        assertEquals(PendingSendOutcome.SENT, queue_file("p_saved_old"))
        assertTrue(is_full_copy(sent.last().attachments.single().recipient_encrypted_meta))

        pins.record_owner_evidence(
            friend,
            java.util.Base64.getEncoder().encodeToString(ByteArray(65) { 4 }),
            friend_fingerprint(),
        )
        serve_body_version(3)
        assertEquals(PendingSendOutcome.SENT, queue_file("p_saved_proven"))
        assertTrue(is_full_copy(sent.last().attachments.single().recipient_encrypted_meta))
    }

    @Test
    fun `reactions and scheduled mail mark the contact once they are accepted`() = runTest {
        val sends = listOf<suspend () -> Result<*>>(
            { repo.send_reaction("msg_1", "group_1", null, friend, "x", allow_non_post_quantum = true) },
            {
                repo.schedule_email(
                    subject = "Later",
                    body_html = "<p>later</p>",
                    sender_email = "me@astermail.org",
                    to = listOf(friend),
                    scheduled_at = java.time.Instant.now().plus(java.time.Duration.ofDays(2)).toString(),
                    allow_non_post_quantum = true,
                )
            },
        )
        for (is_accepted in listOf(false, true)) {
            for (send in sends) {
                val pins = known_from_mail(3, is_held = false, is_known = false)
                coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any(), any()) } coAnswers {
                    org.astermail.android.mail.ratchet.note_sent_contact(friend, friend_fingerprint())
                    "sealed"
                }
                coEvery { send_api.react(any()) } answers {
                    if (!is_accepted) throw java.io.IOException("offline")
                    org.astermail.android.api.send.ReactResponse(success = true, own_reaction_mail_item_id = "r1")
                }
                coEvery { scheduled_api.create_scheduled(any()) } answers {
                    if (!is_accepted) throw java.io.IOException("offline")
                    org.astermail.android.api.scheduled.CreateScheduledResponse(id = "sched_1", success = true)
                }

                assertEquals(is_accepted, send().isSuccess)
                assertEquals(is_accepted, pins.was_sent_to(friend))
            }
        }
    }

    @Test
    fun `a key accepted in an earlier version is reviewed once with a file`() = runTest {
        val pins = known_from_mail(3, is_held = false)
        pins.mark_sent_to(friend, "ABCD".repeat(10))
        assertTrue(pins.pin_owner_key_if_absent(friend, friend_fingerprint()))
        val sent = accept_sends()

        assertEquals(PendingSendOutcome.FAILED, queue_file("p_accepted_before"))
        assertTrue(sent.isEmpty())
        assertTrue(repo.approve_account_key("user_1", friend, friend_fingerprint()))
        for (attempt in 1..3) {
            assertEquals(PendingSendOutcome.SENT, queue_file("p_reviewed_$attempt"))
            assertTrue(is_full_copy(sent.last().attachments.single().recipient_encrypted_meta))
        }
        assertEquals(3, sent.size)
    }

    @Test
    fun `a file sent after the contact replied needs no review`() = runTest {
        val pins = known_from_mail(3, is_held = false, is_known = false)
        pins.mark_sent_to(friend, friend_fingerprint())
        val sent = accept_sends()
        assertEquals(PendingSendOutcome.SENT, queue_file("p_before_reply"))
        assertTrue(is_full_copy(sent.single().attachments.single().recipient_encrypted_meta))

        receive_reply(pins)
        assertEquals(PendingSendOutcome.SENT, queue_file("p_after_reply"))
        assertTrue(is_full_copy(sent.last().attachments.single().recipient_encrypted_meta))
    }

    @Test
    fun `a first file keeps the key it was sealed to when no keys are published`() = runTest {
        val pins = known_from_mail(null, is_held = false, is_known = false)
        val sent = accept_sends()
        assertEquals(PendingSendOutcome.SENT, queue_file("p_first_file"))
        assertTrue(is_full_copy(sent.single().attachments.single().recipient_encrypted_meta))
        assertEquals(friend_fingerprint(), pins.attachment_key_pin(friend))
        assertEquals(PendingSendOutcome.SENT, queue_file("p_second_file"))

        val other = serve_other_friend_key()
        assertEquals(PendingSendOutcome.FAILED, queue_file("p_other_key"))
        repo.reconcile_pending_sends()
        assertEquals(other, repo.failed_send_notice.value?.review_fingerprint)
        assertEquals(2, sent.size)
    }

    @Test
    fun `a different key served after an approval is not used for text or files`() = runTest {
        known_from_mail(2, is_reached = true)
        val sent = accept_sends()
        queue_file("p_first")
        assertTrue(repo.approve_account_key("user_1", friend, friend_fingerprint()))
        repo.retry_failed_send("p_first")
        assertEquals(PendingSendOutcome.SENT, repo.run_pending_send("p_first"))

        val other = serve_other_friend_key()
        assertEquals(PendingSendOutcome.FAILED, queue_file("p_other_file"))
        repo.reconcile_pending_sends()
        assertEquals(other, repo.failed_send_notice.value?.review_fingerprint)
        assertEquals(1, sent.size)
    }

    private fun serve_no_bundle() {
        coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any(), any(), any()) } throws
            org.astermail.android.mail.ratchet.RecipientEntryMissingException(friend)
        coEvery { ratchet_encryptor.refuses_account_key(any(), any()) } returns false
        coEvery { ratchet_encryptor.refuses_classical_fallback(any(), any()) } returns false
        coEvery { ratchet_encryptor.check_post_quantum_coverage(any(), any()) } returns
            org.astermail.android.mail.ratchet.PostQuantumCoverage(identities = mapOf(friend to "identity_seen"))
        every { ratchet_encryptor.owner_key_matches_pin(any(), any()) } returns true
    }

    @Test
    fun `text is sealed only to the key that was approved`() = runTest {
        known_from_mail(null)
        serve_no_bundle()
        val sent = accept_sends()
        suspend fun queue_text(id: String): PendingSendOutcome {
            pending_send_dao.upsert(
                pending_row(id).copy(
                    account_id = "user_1",
                    allow_non_post_quantum = true,
                    non_post_quantum_consent_json = org.astermail.android.mail.ratchet.encode_post_quantum_consent(
                        mapOf(friend to "identity_seen"),
                    ),
                ),
            )
            return repo.run_pending_send(id)
        }
        assertTrue(repo.approve_account_key("user_1", friend, friend_fingerprint()))
        assertEquals(PendingSendOutcome.SENT, queue_text("p_text_first"))
        assertEquals(PendingSendOutcome.SENT, queue_text("p_text_second"))

        serve_other_friend_key()
        assertEquals(PendingSendOutcome.FAILED, queue_text("p_text_other"))
        assertEquals(2, sent.size)
    }

    @Test
    fun `text to an unconfirmed contact needs no approval`() = runTest {
        known_from_mail(2)
        val sent = accept_sends()
        pending_send_dao.upsert(pending_row("p_text").copy(account_id = "user_1"))

        assertEquals(PendingSendOutcome.SENT, repo.run_pending_send("p_text"))
        assertEquals(1, sent.size)
    }

    @Test
    fun `a scheduled message reports the key to approve`() = runTest {
        known_from_mail(null)
        coEvery { ratchet_encryptor.encrypt_envelope(any(), any(), any()) } throws
            org.astermail.android.mail.ratchet.AccountKeyReviewException(friend, friend_fingerprint())

        val refused = repo.schedule_email(
            subject = "Later",
            body_html = "<p>later</p>",
            to = listOf(friend),
            scheduled_at = java.time.Instant.now().plus(java.time.Duration.ofDays(1)).toString(),
        ).exceptionOrNull()

        assertEquals(friend_fingerprint(), key_review_of(refused)?.fingerprint)
        coVerify(exactly = 0) { scheduled_api.create_scheduled(any()) }
    }
}

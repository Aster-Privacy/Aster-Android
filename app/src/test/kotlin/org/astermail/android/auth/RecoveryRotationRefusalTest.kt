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

package org.astermail.android.auth

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.runs
import io.mockk.spyk
import io.mockk.unmockkAll
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.astermail.android.api.ApiError
import org.astermail.android.api.recovery.CodesStatusResponse
import org.astermail.android.api.recovery.InactiveKeySetInfo
import org.astermail.android.api.recovery.ListInactiveKeySetsResponse
import org.astermail.android.api.recovery.RecoveryApi
import org.astermail.android.api.recovery.SaveRecoveryBackupRequest
import org.astermail.android.api.recovery.SaveRecoveryBackupResponse
import org.astermail.android.api.recovery.UnlockInactiveWithCodeRequest
import org.astermail.android.api.recovery.UnlockInactiveWithCodeResponse
import org.astermail.android.crypto.StorageKeyGate
import org.astermail.android.crypto.SyncFormatReadiness
import org.astermail.android.crypto.storage_rotation.BACKUP_DROPS_PUBLISHED_KEY_CODE
import org.astermail.android.crypto.storage_rotation.PlainVaultCodec
import org.astermail.android.crypto.storage_rotation.RECOVERY_BACKUP_GENERATION_TOO_FAR_CODE
import org.astermail.android.crypto.storage_rotation.RECOVERY_BACKUP_OUTDATED_CODE
import org.astermail.android.crypto.storage_rotation.SealedVault
import org.astermail.android.crypto.storage_rotation.ServerVaultSnapshot
import org.astermail.android.crypto.storage_rotation.StorageRekeyService
import org.astermail.android.crypto.storage_rotation.StoredVaultServer
import org.astermail.android.crypto.storage_rotation.VaultDraft
import org.astermail.android.crypto.storage_rotation.VaultEdit
import org.astermail.android.crypto.storage_rotation.VaultUpdateOutcome
import org.astermail.android.crypto.storage_rotation.VaultUpdater
import org.astermail.android.crypto.storage_rotation.VaultUpdates
import org.astermail.android.crypto.storage_rotation.key_set_names
import org.astermail.android.crypto.storage_rotation.large_key_sets
import org.astermail.android.crypto.storage_rotation.saved_set_names
import org.astermail.android.crypto.sync_format_readiness
import org.astermail.android.storage.SessionKeyStore
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class RecoveryRotationRefusalTest {

    private val step_up_token = "step-up-once"
    private val saved_tokens = mutableListOf<String?>()
    private val saved_requests = mutableListOf<SaveRecoveryBackupRequest>()
    private lateinit var recovery_api: RecoveryApi
    private var vault_recovery_codes: List<String> = emptyList()

    @Before
    fun set_up() {
        sync_format_readiness.install { SyncFormatReadiness(ratchet_state_v2 = true, recovery_backup_v2 = true) }
        mockkConstructor(StorageRekeyService::class)
        every { anyConstructed<StorageRekeyService>().watch_vault_keys() } just runs
        val updater = mockk<VaultUpdater>()
        coEvery { updater.replace_through(any(), any()) } coAnswers {
            val edit = firstArg<suspend (VaultDraft) -> VaultEdit>()
            val send = secondArg<suspend (JSONObject, SealedVault, ServerVaultSnapshot) -> Boolean>()
            val vault = JSONObject()
            if (vault_recovery_codes.isNotEmpty()) vault.put("recovery_codes", JSONArray(vault_recovery_codes))
            val snapshot = ServerVaultSnapshot("sealed", "nonce", "sha")
            edit(VaultDraft(vault, snapshot))
            val sealed = SealedVault("sealed-next", "nonce-next")
            send(vault, sealed, snapshot)
            VaultUpdateOutcome.Written(vault, sealed)
        }
        mockkConstructor(VaultUpdates::class)
        every { anyConstructed<VaultUpdates>().with_passphrase(any()) } returns updater
    }

    @After
    fun tear_down() {
        unmockkAll()
        sync_format_readiness.uninstall()
        StorageKeyGate.reset()
        StorageRekeyService.install_backup_builder(null)
    }

    private fun repository_refusing_once_with(
        code: String,
        context: Context = ApplicationProvider.getApplicationContext(),
        prepare_store: (SessionKeyStore) -> Unit = {},
    ): AuthRepository {
        recovery_api = mockk(relaxed = true)
        coEvery { recovery_api.codes_status() } returns CodesStatusResponse(backup_generation = 0L)
        coEvery { recovery_api.backup(any()) } answers {
            val request = firstArg<SaveRecoveryBackupRequest>()
            saved_tokens += request.step_up_token
            saved_requests += request
            if (saved_tokens.size == 1) {
                throw ApiError.Conflict("refused", code, mapOf("backup_generation" to "3"))
            }
            SaveRecoveryBackupResponse(success = true)
        }
        val session_key_store = mockk<SessionKeyStore>(relaxed = true)
        every { session_key_store.get_passphrase() } answers { "passphrase".toByteArray() }
        every { session_key_store.get_user_id() } returns "user-1"
        every { session_key_store.get_user_email() } returns "user@astermail.org"
        prepare_store(session_key_store)
        return AuthRepository(
            auth_api = mockk(relaxed = true),
            recovery_api = recovery_api,
            keys_api = mockk(relaxed = true),
            recovery_email_api = mockk(relaxed = true),
            settings_api = mockk(relaxed = true),
            encryption_api = mockk(relaxed = true),
            api_client = mockk(relaxed = true),
            session_refresher = mockk(relaxed = true),
            token_store = mockk(relaxed = true) { every { access_token } returns null },
            session_key_store = session_key_store,
            account_store = mockk(relaxed = true),
            database_provider = mockk(relaxed = true),
            session_snapshot_store = mockk(relaxed = true),
            trusted_device_store = mockk(relaxed = true),
            mail_repository = mockk(relaxed = true),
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
            context = context,
        )
    }

    private fun assert_one_step_up_through_refusal(code: String) = runBlocking {
        val repository = repository_refusing_once_with(code)

        val codes = repository.rotate_recovery_codes(step_up_token)

        assertEquals(RECOVERY_CODE_SET_SIZE, codes.size)
        assertEquals(listOf<String?>(step_up_token, step_up_token), saved_tokens)
        coVerify(exactly = 2) { recovery_api.backup(any()) }
        coVerify(exactly = 0) { recovery_api.verify_step_up(any()) }
    }

    @Test
    fun `a rotation refused as outdated retries with the same step-up`() =
        assert_one_step_up_through_refusal(RECOVERY_BACKUP_OUTDATED_CODE)

    @Test
    fun `a rotation refused as too far ahead retries with the same step-up`() =
        assert_one_step_up_through_refusal(RECOVERY_BACKUP_GENERATION_TOO_FAR_CODE)

    @Test
    fun `with the key set switch off a renewal never lists archived sets`() = runBlocking {
        val repository = repository_refusing_once_with(RECOVERY_BACKUP_OUTDATED_CODE)
        repository.move_archived_code_wraps = { false }

        repository.rotate_recovery_codes(step_up_token)

        coVerify(exactly = 0) { recovery_api.list_inactive_key_sets() }
        coVerify(exactly = 0) { recovery_api.unlock_inactive_key_sets_with_code(any()) }
        assertEquals(2, saved_requests.size)
        saved_requests.forEach { request ->
            assertNull(request.archived_key_set_rewraps)
            assertNull(request.archived_key_sets_kept)
        }
    }

    @Test
    fun `with the key set switch on the move is built once across a refused save`() = runBlocking {
        val repository = repository_refusing_once_with(RECOVERY_BACKUP_OUTDATED_CODE)
        coEvery { recovery_api.list_inactive_key_sets() } returns ListInactiveKeySetsResponse(emptyList())
        repository.move_archived_code_wraps = { true }

        repository.rotate_recovery_codes(step_up_token)

        coVerify(exactly = 1) { recovery_api.list_inactive_key_sets() }
        assertEquals(2, saved_requests.size)
        saved_requests.forEach { request ->
            assertEquals(emptyList<Any>(), request.archived_key_set_rewraps)
            assertEquals(emptyList<Any>(), request.archived_key_sets_kept)
        }
    }

    @Test
    fun `archived sets the vault has no older codes for are kept and the renewal completes`() = runBlocking {
        val repository = repository_refusing_once_with(RECOVERY_BACKUP_OUTDATED_CODE)
        coEvery { recovery_api.list_inactive_key_sets() } returns
            ListInactiveKeySetsResponse(listOf(InactiveKeySetInfo(id = "set-1"), InactiveKeySetInfo(id = "set-2")))
        repository.move_archived_code_wraps = { true }

        val codes = repository.rotate_recovery_codes(step_up_token)

        assertEquals(RECOVERY_CODE_SET_SIZE, codes.size)
        coVerify(exactly = 0) { recovery_api.unlock_inactive_key_sets_with_code(any()) }
        assertEquals(2, saved_requests.size)
        saved_requests.forEach { request ->
            assertEquals(emptyList<Any>(), request.archived_key_set_rewraps)
            assertEquals(listOf("set-1", "set-2"), request.archived_key_sets_kept)
        }
    }

    @Test
    fun `a failed archived listing stops the renewal before any save`() = runBlocking {
        val context = spyk(ApplicationProvider.getApplicationContext<Context>())
        every { context.getString(any()) } returns "retry"
        val repository = repository_refusing_once_with(RECOVERY_BACKUP_OUTDATED_CODE, context)
        coEvery { recovery_api.list_inactive_key_sets() } throws ApiError.NetworkError
        repository.move_archived_code_wraps = { true }

        try {
            repository.rotate_recovery_codes(step_up_token)
            fail()
        } catch (_: ApiError.UnknownError) {
        }

        assertEquals(0, saved_requests.size)
    }

    @Test
    fun `this build renews codes while another device is not ready`() = runBlocking {
        sync_format_readiness.install { SyncFormatReadiness(ratchet_state_v2 = true, recovery_backup_v2 = false) }
        val repository = repository_refusing_once_with(RECOVERY_BACKUP_OUTDATED_CODE)
        vault_recovery_codes = generate_recovery_codes(3)
        repository.move_archived_code_wraps = { false }

        val codes = repository.rotate_recovery_codes(step_up_token)

        assertEquals(RECOVERY_CODE_SET_SIZE, codes.size)
        coVerify(exactly = 2) { recovery_api.backup(any()) }
    }

    @Test
    fun `with the generation switch on an unavailable rotation makes no backup or archive request`() = runBlocking {
        mockkObject(RecoveryBackupFloors.Companion)
        every { RecoveryBackupFloors.of(any()) } returns RecoveryBackupFloors(null, refuse_ungenerated = { true })
        sync_format_readiness.install { SyncFormatReadiness(ratchet_state_v2 = true, recovery_backup_v2 = false) }
        val repository = repository_refusing_once_with(RECOVERY_BACKUP_OUTDATED_CODE)
        vault_recovery_codes = generate_recovery_codes(3)
        repository.move_archived_code_wraps = { true }

        try {
            repository.rotate_recovery_codes("confirmed")
            fail()
        } catch (_: RecoveryBackupBindingUnavailableException) {
        }

        coVerify(exactly = 0) { recovery_api.backup(any()) }
        coVerify(exactly = 0) { recovery_api.list_inactive_key_sets() }
    }

    @Test
    fun `older codes unlock archived sets in one batch request`() = runBlocking {
        val repository = repository_refusing_once_with(RECOVERY_BACKUP_OUTDATED_CODE)
        vault_recovery_codes = generate_recovery_codes(3)
        val unlock_requests = mutableListOf<UnlockInactiveWithCodeRequest>()
        coEvery { recovery_api.list_inactive_key_sets() } returns
            ListInactiveKeySetsResponse(listOf(InactiveKeySetInfo(id = "set-1")))
        coEvery { recovery_api.unlock_inactive_key_sets_with_code(any()) } answers {
            unlock_requests += firstArg<UnlockInactiveWithCodeRequest>()
            UnlockInactiveWithCodeResponse()
        }
        repository.move_archived_code_wraps = { true }

        repository.rotate_recovery_codes(step_up_token)

        assertEquals(1, unlock_requests.size)
        val body = Json { encodeDefaults = true; explicitNulls = false }
            .encodeToJsonElement(UnlockInactiveWithCodeRequest.serializer(), unlock_requests.single())
            .jsonObject
        assertEquals(3, body["codes"]!!.jsonArray.size)
        saved_requests.forEach { request -> assertEquals(listOf("set-1"), request.archived_key_sets_kept) }
    }

    @Test
    fun `new recovery codes are saved next to a long device history`() = runBlocking {
        for (held in listOf(5, 90, 140)) {
            saved_tokens.clear()
            saved_requests.clear()
            val vault = JSONObject().put("ratchet_previous_keys", large_key_sets("held", held))
            every { anyConstructed<VaultUpdates>().with_passphrase(any()) } returns
                StoredVaultServer(vault).updater("user-1")
            val repository = repository_refusing_once_with(BACKUP_DROPS_PUBLISHED_KEY_CODE) { store ->
                every { store.get_ratchet_identity_jwk() } returns "device_key"
                every { store.get_ratchet_identity_public_b64() } returns "device_current"
                every { store.get_ratchet_signed_prekey_jwk() } returns "device_prekey"
                every { store.get_ratchet_signed_prekey_public_b64() } returns "device_prekey_public"
                every { store.get_ratchet_pq_identity_secret() } returns null
                every { store.get_ratchet_pq_identity_public() } returns null
                every { store.get_ratchet_previous_keys_json() } returns large_key_sets("device", 150).toString()
            }

            val codes = repository.rotate_recovery_codes(step_up_token)

            val sent = checkNotNull(saved_requests.last().encrypted_vault)
            val saved_vault = checkNotNull(PlainVaultCodec().decrypt(sent, "nonce"))
            val saved = saved_set_names(saved_vault)
            assertEquals(RECOVERY_CODE_SET_SIZE, codes.size)
            assertEquals(codes.size, saved_vault.getJSONArray("recovery_codes").length())
            assertEquals(2, saved_requests.size)
            assertTrue(saved.containsAll(key_set_names("held", held)))
            assertEquals(held < 140, "device_current" in saved)
        }
    }
}

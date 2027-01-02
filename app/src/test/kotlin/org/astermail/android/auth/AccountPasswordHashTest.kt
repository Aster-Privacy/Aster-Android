//
// Aster Communications Inc.
//
// Copyright (c) 2026 Aster Communications Inc.
//
// This file is part of this project.
//
// This program is free software: you can redistribute it and/or modify
// it under the terms of the AGPLv3 as published by
// the Free Software Foundation, either version 3 of the License, or
// (at your option) any later version.
//
// This program is distributed in the hope that it will be useful,
// but WITHOUT ANY WARRANTY; without even the implied warranty of
// MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
// AGPLv3 for more details.
//
// You should have received a copy of the AGPLv3
// along with this program. If not, see <https://www.gnu.org/licenses/>.
//
package org.astermail.android.auth

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.runs
import io.mockk.unmockkAll
import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonPrimitive
import org.astermail.android.api.ApiError
import org.astermail.android.api.auth.AuthApi
import org.astermail.android.api.auth.SaltResponse
import org.astermail.android.api.keys.CurrentVaultResult
import org.astermail.android.api.keys.KeysApi
import org.astermail.android.api.settings.ChangePasswordRequest
import org.astermail.android.api.settings.SettingsApi
import org.astermail.android.crypto.CryptoNative
import org.astermail.android.crypto.StorageKeyGate
import org.astermail.android.crypto.SyncFormatReadiness
import org.astermail.android.crypto.storage_rotation.StorageRekeyService
import org.astermail.android.crypto.storage_rotation.key_set_names
import org.astermail.android.crypto.storage_rotation.large_key_sets
import org.astermail.android.crypto.storage_rotation.saved_set_names
import org.astermail.android.crypto.sync_format_readiness
import org.astermail.android.mail.ratchet.vault_max_bytes
import org.astermail.android.storage.SessionKeyStore
import org.astermail.android.storage.SessionSnapshot
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AccountPasswordHashTest {
    private val auth_api = mockk<AuthApi>()
    private val account_api = mockk<AuthApi>()
    private val session_key_store = mockk<SessionKeyStore>(relaxed = true)

    @Before
    fun set_up() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        sync_format_readiness.install { SyncFormatReadiness(ratchet_state_v2 = true, recovery_backup_v2 = true) }
        mockkConstructor(StorageRekeyService::class)
        every { anyConstructed<StorageRekeyService>().watch_vault_keys() } just runs
        every { session_key_store.get_remembered_vault_salts() } returns emptyList()
        every { session_key_store.get_encrypted_vault() } returns null
        every { session_key_store.get_password_salt() } answers { ByteArray(32) { (it + 1).toByte() } }
        session_user("robin")
        coEvery { auth_api.get_user_salt(any()) } returns salt_response(1)
        coEvery { account_api.get_user_salt(any()) } returns salt_response(90)
    }

    @After
    fun tear_down() {
        unmockkAll()
        sync_format_readiness.uninstall()
        StorageKeyGate.reset()
        StorageRekeyService.install_backup_builder(null)
        Dispatchers.resetMain()
    }

    private fun session_user(name: String) {
        every { session_key_store.get_user_id() } returns "id-$name"
        every { session_key_store.get_user_email() } returns "$name@astermail.org"
    }

    private fun salt_response(first: Int) = SaltResponse(
        salt = Base64.getEncoder().encodeToString(ByteArray(32) { (it + first).toByte() }),
        kdf_version = JsonPrimitive(2),
        login_v3 = false,
    )

    private fun snapshot(password_salt: ByteArray?) = SessionSnapshot(
        token_access = "access",
        token_refresh = "refresh",
        csrf_token = null,
        session_key = null,
        passphrase = null,
        identity_key = null,
        encrypted_vault = null,
        vault_nonce = null,
        password_salt = password_salt,
        user_id = "id-kim",
        user_email = "kim@astermail.org",
        recovery_codes = null,
        previous_keys = null,
        legacy_keks = null,
    )

    private fun repository(
        session_key_store: SessionKeyStore = this.session_key_store,
        keys_api: KeysApi = mockk(relaxed = true),
        settings_api: SettingsApi = mockk(relaxed = true),
    ) = AuthRepository(
        auth_api = auth_api,
        recovery_api = mockk(relaxed = true),
        keys_api = keys_api,
        recovery_email_api = mockk(relaxed = true),
        settings_api = settings_api,
        encryption_api = mockk(relaxed = true),
        api_client = mockk(relaxed = true),
        session_refresher = mockk(relaxed = true),
        token_store = mockk(relaxed = true),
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
        family_invites = mockk(relaxed = true),
        context = ApplicationProvider.getApplicationContext(),
    )

    @Test
    fun another_account_gets_the_hash_it_would_get_when_open() = runBlocking {
        val repository = repository()
        val for_snapshot = repository.derive_account_password_hash_b64("secret", snapshot(null), account_api)
        coVerify(exactly = 0) { auth_api.get_user_salt(any()) }
        val for_session_user = repository.derive_password_hash_b64("secret")

        session_user("kim")
        coEvery { auth_api.get_user_salt(any()) } returns salt_response(90)
        val when_open = repository.derive_password_hash_b64("secret")

        assertNotNull(for_snapshot)
        assertEquals(when_open, for_snapshot)
        assertNotEquals(for_session_user, for_snapshot)
    }

    @Test
    fun an_account_with_no_salt_never_falls_back_to_the_open_account() = runBlocking {
        coEvery { account_api.get_user_salt(any()) } throws IllegalStateException("offline")
        assertNull(repository().derive_account_password_hash_b64("secret", snapshot(null), account_api))
    }

    @Test
    fun a_password_change_keeps_every_saved_key_set_next_to_a_long_device_history() = runBlocking {
        val encoder = Base64.getEncoder()
        val stored = JSONObject()
            .put("data_kek", encoder.encodeToString(ByteArray(32) { 7 }))
            .put("data_kek_random", true)
            .put("ratchet_previous_keys", large_key_sets("held", 60))
        val sealed = CryptoNative.encrypt_vault_with_password(stored.toString().toByteArray(), "secret".toByteArray())
        val store = SessionKeyStore(null)
        store.put_user_id("id-robin")
        store.put_user_email("robin@astermail.org")
        store.put_password_salt(ByteArray(32) { (it + 1).toByte() })
        store.put_encrypted_vault(encoder.encodeToString(sealed.encrypted_vault), encoder.encodeToString(sealed.vault_nonce))
        store.put_ratchet_keys("device_key", "device_current", "device_prekey", "device_prekey_public")
        store.put_ratchet_previous_keys(large_key_sets("device", 150).toString())
        val keys_api = mockk<KeysApi>(relaxed = true)
        coEvery { keys_api.fetch_current_vault() } returns CurrentVaultResult.Missing
        val settings_api = mockk<SettingsApi>(relaxed = true)
        val sent = mutableListOf<ChangePasswordRequest>()
        coEvery { settings_api.change_password(any()) } answers {
            sent.add(firstArg())
            throw ApiError.NetworkError
        }

        val repository = repository(store, keys_api, settings_api)
        repository.fold_vault_history = { false }

        val result = repository.change_password("secret", "a longer new secret")

        assertTrue(result.exceptionOrNull().toString(), result.exceptionOrNull() is ApiError.NetworkError)
        val request = sent.single()
        val plain = CryptoNative.unwrap_vault(
            Base64.getDecoder().decode(request.new_encrypted_vault),
            Base64.getDecoder().decode(request.new_vault_nonce),
            "a longer new secret".toByteArray(),
            request.vault_kdf_iterations,
        ).plaintext
        val saved = saved_set_names(JSONObject(String(plain, Charsets.UTF_8)))
        assertTrue(saved.containsAll(key_set_names("held", 60) + "device_current" + "device_0"))
        assertTrue(plain.size <= vault_max_bytes)
    }
}

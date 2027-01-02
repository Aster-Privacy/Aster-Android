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

package org.astermail.android.auth

import android.app.Application
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.runs
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.astermail.android.api.auth.AuthApi
import org.astermail.android.api.auth.LoginResponse
import org.astermail.android.api.auth.VaultResponse
import org.astermail.android.api.keys.CurrentVaultResult
import org.astermail.android.api.keys.KeysApi
import org.astermail.android.api.settings.ChangePasswordResponse
import org.astermail.android.api.settings.SettingsApi
import org.astermail.android.billing.PlanLimitsCache
import org.astermail.android.crypto.CryptoNative
import org.astermail.android.crypto.StorageKeyGate
import org.astermail.android.crypto.SyncFormatReadiness
import org.astermail.android.crypto.VaultBindingFloor
import org.astermail.android.crypto.VaultKdf
import org.astermail.android.crypto.VaultOpenFloor
import org.astermail.android.crypto.storage_rotation.StorageRekeyService
import org.astermail.android.crypto.storage_rotation.StorageVaultOutcome
import org.astermail.android.crypto.sync_format_readiness
import org.astermail.android.di.StorageModule
import org.astermail.android.storage.SecurePrefs
import org.astermail.android.storage.SessionKeyStore
import org.astermail.android.storage.SessionSnapshotStore
import org.astermail.android.storage.TokenStore
import org.astermail.android.storage.search.AsterDatabase
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class vault_refresh_owner_test {

    private val first_id = "0f1e2d3c-4b5a-6978-8796-a5b4c3d2e1f0"
    private val second_id = "1f1e2d3c-4b5a-6978-8796-a5b4c3d2e1f1"
    private val shared_password = "sample phrase one"
    private val next_password = "sample phrase two"
    private val auth_api = mockk<AuthApi>(relaxed = true)
    private val keys_api = mockk<KeysApi>(relaxed = true)
    private val settings_api = mockk<SettingsApi>(relaxed = true)
    private val token_store = mockk<TokenStore>(relaxed = true)
    private lateinit var store: SessionKeyStore
    private lateinit var snapshots: SessionSnapshotStore
    private lateinit var served: VaultResponse

    @Before
    fun set_up() {
        VaultOpenFloor.reset()
        VaultBindingFloor.reset()
        sync_format_readiness.install { SyncFormatReadiness(ratchet_state_v2 = true, recovery_backup_v2 = true) }
        mockkConstructor(StorageRekeyService::class)
        every { anyConstructed<StorageRekeyService>().watch_vault_keys() } just runs
        coEvery { anyConstructed<StorageRekeyService>().ensure_random_storage_key() } returns
            StorageVaultOutcome.Skipped("test")
        val context = ApplicationProvider.getApplicationContext<Application>()
        mockkObject(SecurePrefs)
        every { SecurePrefs.open(any(), any()) } answers {
            context.getSharedPreferences(secondArg<String>(), 0)
        }
        store = StorageModule.provide_session_key_store(context, dagger.Lazy { mockk(relaxed = true) })
        snapshots = SessionSnapshotStore(context)
        val sealed = CryptoNative.encrypt_vault_with_password(
            JSONObject()
                .put("identity_key", "first_key")
                .put("data_kek", encoded(ByteArray(32) { 7 }))
                .put("data_kek_random", true)
                .toString().toByteArray(),
            shared_password.toByteArray(),
            VaultKdf.DEFAULT_ITERATIONS,
            true,
        )
        served = VaultResponse(encoded(sealed.encrypted_vault), encoded(sealed.vault_nonce), VaultKdf.DEFAULT_ITERATIONS)
        sign_in(first_id, "held_first")
        mockkObject(CryptoNative)
    }

    @After
    fun tear_down() {
        PlanLimitsCache.reset()
        unmockkAll()
        VaultOpenFloor.reset()
        VaultBindingFloor.reset()
        sync_format_readiness.uninstall()
        StorageKeyGate.reset()
        StorageRekeyService.install_backup_builder(null)
    }

    private fun encoded(bytes: ByteArray): String = Base64.encodeToString(bytes, Base64.NO_WRAP)

    private fun sign_in(id: String, label: String) {
        store.clear()
        store.put_user_id(id)
        store.put_passphrase(shared_password.toByteArray())
        store.put_password_salt(ByteArray(32) { 5 })
        store.put_identity_key("${label}_key")
        store.put_encrypted_vault("${label}_vault", "${label}_nonce")
    }

    private fun assert_second_untouched() {
        assertEquals(second_id, store.get_user_id())
        assertEquals("held_second_key", store.get_identity_key())
        assertEquals("held_second_vault", store.get_encrypted_vault()?.first)
        assertEquals(shared_password, String(store.get_passphrase()!!))
    }

    private fun repository() = AuthRepository(
        auth_api = auth_api,
        recovery_api = mockk(relaxed = true),
        keys_api = keys_api,
        recovery_email_api = mockk(relaxed = true),
        settings_api = settings_api,
        encryption_api = mockk(relaxed = true),
        api_client = mockk(relaxed = true),
        session_refresher = mockk(relaxed = true),
        token_store = token_store,
        session_key_store = store,
        account_store = mockk(relaxed = true),
        database_provider = mockk<AsterDatabase>(relaxed = true).let { database -> dagger.Lazy { database } },
        session_snapshot_store = snapshots,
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
        app_lock_store = dagger.Lazy { mockk(relaxed = true) },
        family_invites = dagger.Lazy { mockk(relaxed = true) },
        context = ApplicationProvider.getApplicationContext(),
    )

    @Test
    fun an_unchanged_account_stores_the_fetched_vault() = runBlocking {
        coEvery { auth_api.get_vault() } returns served
        assertTrue(repository().try_refresh_vault_keys())
        assertEquals("first_key", store.get_identity_key())
        assertEquals(served.encrypted_vault, store.get_encrypted_vault()?.first)
    }

    @Test
    fun a_vault_the_stored_password_cannot_open_raises_the_notice() = runBlocking {
        coEvery { auth_api.get_vault() } returns served
        store.put_passphrase(next_password.toByteArray())
        val repository = repository()
        assertFalse(repository.try_refresh_vault_keys())
        assertTrue(first_id in repository.vault_open_failed.value)
        assertTrue(first_id in repository().vault_open_failed.value)
        assertEquals("held_first_key", store.get_identity_key())
        coVerify(exactly = 0) { token_store.clear() }
    }

    @Test
    fun an_older_copy_is_reported_until_a_current_one_opens() = runBlocking {
        store.raise_vault_generation_floor(5)
        val repository = repository()
        val refused = runCatching {
            repository.require_current_vault(JSONObject().put("vault_generation", 4), first_id)
        }.exceptionOrNull()
        assertTrue(refused is OlderVaultCopyException)
        assertEquals(setOf(first_id), repository.vault_older_copy.value)
        assertEquals(setOf(first_id), repository().vault_older_copy.value)
        assertTrue(repository.vault_open_failed.value.isEmpty())

        coEvery { auth_api.get_vault() } returns served
        repository.try_refresh_vault_keys()
        assertEquals(setOf(first_id), repository.vault_older_copy.value)
        assertEquals("held_first_key", store.get_identity_key())

        val current = CryptoNative.encrypt_vault_with_password(
            JSONObject().put("identity_key", "first_key").put("vault_generation", 6).toString().toByteArray(),
            shared_password.toByteArray(),
            VaultKdf.DEFAULT_ITERATIONS,
            true,
        )
        coEvery { auth_api.get_vault() } returns
            VaultResponse(encoded(current.encrypted_vault), encoded(current.vault_nonce), VaultKdf.DEFAULT_ITERATIONS)
        repository.try_refresh_vault_keys()
        assertTrue(repository.vault_older_copy.value.isEmpty())
        assertEquals("first_key", store.get_identity_key())
    }

    @Test
    fun a_refused_refresh_is_reported_only_without_keys_and_once() = runBlocking {
        coEvery { auth_api.get_vault() } returns served
        store.raise_vault_generation_floor(5)
        val repository = repository()
        repository.try_refresh_vault_keys()
        assertTrue(repository.vault_older_copy.value.isEmpty())

        store.clear()
        store.put_user_id(first_id)
        store.put_passphrase(shared_password.toByteArray())
        assertFalse(repository.try_refresh_vault_keys())
        assertEquals(setOf(first_id), repository.vault_older_copy.value)
        assertEquals(null, store.get_identity_key())

        repository.dismiss_vault_open_failed()
        repository.try_refresh_vault_keys()
        assertTrue(repository.vault_older_copy.value.isEmpty())
    }

    @Test
    fun a_failed_open_replaces_the_older_copy_notice() = runBlocking {
        coEvery { auth_api.get_vault() } returns served
        store.raise_vault_generation_floor(5)
        val repository = repository()
        runCatching { repository.require_current_vault(JSONObject().put("vault_generation", 4), first_id) }
        store.put_passphrase(next_password.toByteArray())
        repository.try_refresh_vault_keys()
        assertTrue(repository.vault_older_copy.value.isEmpty())
        assertEquals(setOf(first_id), repository.vault_open_failed.value)
    }

    private fun sign_in_answer(vault: VaultResponse) = LoginResponse(
        user_id = first_id,
        username = "first",
        email = "first@example.test",
        csrf_token = "csrf",
        encrypted_vault = vault.encrypted_vault,
        vault_nonce = vault.vault_nonce,
        vault_kdf_iterations = vault.vault_kdf_iterations,
    )

    private suspend fun open_at_sign_in(repository: AuthRepository) = repository.open_sign_in_vault(
        sign_in_answer(served),
        shared_password.toByteArray(),
        ByteArray(32) { 5 },
        null,
    ) {}

    @Test
    fun a_refused_sign_in_raises_the_notice_and_stores_nothing() = runBlocking {
        store.raise_vault_generation_floor(5)
        store.clear()
        store.put_user_id(first_id)
        store.put_passphrase(shared_password.toByteArray())
        val repository = repository()
        open_at_sign_in(repository)
        assertEquals(setOf(first_id), repository.vault_older_copy.value)
        assertTrue(repository.vault_open_failed.value.isEmpty())
        assertEquals(null, store.get_identity_key())
        assertEquals(null, store.get_encrypted_vault())
    }

    @Test
    fun a_current_sign_in_stores_the_vault_without_a_notice() = runBlocking {
        store.clear()
        store.put_user_id(first_id)
        store.put_passphrase(shared_password.toByteArray())
        val repository = repository()
        open_at_sign_in(repository)
        assertTrue(repository.vault_older_copy.value.isEmpty())
        assertEquals("first_key", store.get_identity_key())
        assertEquals(served.encrypted_vault, store.get_encrypted_vault()?.first)
    }

    @Test
    fun a_current_copy_raises_no_notice() {
        store.raise_vault_generation_floor(5)
        val repository = repository()
        repository.require_current_vault(JSONObject().put("vault_generation", 5), first_id)
        assertTrue(repository.vault_older_copy.value.isEmpty())
    }

    @Test
    fun a_failure_that_is_not_about_the_password_raises_no_notice() = runBlocking {
        coEvery { auth_api.get_vault() } returns served
        every {
            CryptoNative.unwrap_vault(any(), any(), any(), any(), any(), any(), any())
        } throws IllegalStateException("storage unavailable")
        val repository = repository()
        assertFalse(repository.try_refresh_vault_keys())
        assertTrue(repository.vault_open_failed.value.isEmpty())
    }

    @Test
    fun signing_out_forgets_the_notice_for_that_account() = runBlocking {
        coEvery { auth_api.get_vault() } returns served
        store.put_passphrase(next_password.toByteArray())
        val repository = repository()
        repository.try_refresh_vault_keys()
        assertTrue(first_id in repository.vault_open_failed.value)
        repository.logout()
        assertFalse(first_id in repository.vault_open_failed.value)
    }

    @Test
    fun a_reported_account_is_checked_again_when_the_inbox_opens() {
        kotlinx.coroutines.Dispatchers.setMain(kotlinx.coroutines.test.UnconfinedTestDispatcher())
        try {
            val repository = mockk<AuthRepository>(relaxed = true)
            every { repository.vault_open_failed } returns kotlinx.coroutines.flow.MutableStateFlow(setOf(first_id))
            every { repository.vault_older_copy } returns kotlinx.coroutines.flow.MutableStateFlow(emptySet())
            VaultNoticeViewModel(repository)
            coVerify { repository.try_refresh_vault_keys() }
        } finally {
            kotlinx.coroutines.Dispatchers.resetMain()
        }
    }

    @Test
    fun storing_the_same_ratchet_keys_again_is_not_a_key_change() {
        store.put_ratchet_keys("identity", "public", "prekey", "prekey_public")
        val after_first = store.key_material_events().value
        store.put_ratchet_keys("identity", "public", "prekey", "prekey_public")
        assertEquals(after_first, store.key_material_events().value)
        store.put_ratchet_keys("identity two", "public", "prekey", "prekey_public")
        assertNotEquals(after_first, store.key_material_events().value)
    }

    @Test
    fun an_account_switch_during_the_fetch_keeps_the_new_account_as_it_was() = runBlocking {
        coEvery { auth_api.get_vault() } answers {
            sign_in(second_id, "held_second")
            served
        }
        assertFalse(repository().try_refresh_vault_keys())
        assert_second_untouched()
        coVerify(exactly = 0) { token_store.clear() }
        verify(exactly = 0) { CryptoNative.unwrap_vault(any(), any(), any(), any(), any(), any(), any()) }
    }

    @Test
    fun an_account_switch_while_the_vault_opens_keeps_the_new_account_as_it_was() = runBlocking {
        coEvery { auth_api.get_vault() } returns served
        every { CryptoNative.unwrap_vault(any(), any(), any(), any(), any(), any(), any()) } answers {
            val opened = callOriginal()
            sign_in(second_id, "held_second")
            opened
        }
        assertFalse(repository().try_refresh_vault_keys())
        assert_second_untouched()
    }

    @Test
    fun signing_in_again_during_the_fetch_keeps_the_newer_session() = runBlocking {
        coEvery { auth_api.get_vault() } answers {
            sign_in(first_id, "held_again")
            served
        }
        assertFalse(repository().try_refresh_vault_keys())
        assertEquals("held_again_key", store.get_identity_key())
        assertEquals("held_again_vault", store.get_encrypted_vault()?.first)
    }

    @Test
    fun a_new_password_saved_during_the_fetch_stays() = runBlocking {
        coEvery { auth_api.get_vault() } returns served
        every { CryptoNative.unwrap_vault(any(), any(), any(), any(), any(), any(), any()) } answers {
            val opened = callOriginal()
            store.put_passphrase(next_password.toByteArray())
            store.put_encrypted_vault("newer_vault", "newer_nonce")
            opened
        }
        assertFalse(repository().try_refresh_vault_keys())
        assertEquals("newer_vault", store.get_encrypted_vault()?.first)
        assertEquals(next_password, String(store.get_passphrase()!!))
    }

    private fun serve_password_change() {
        val sealed = CryptoNative.encrypt_vault_with_password(
            JSONObject()
                .put("data_kek", encoded(ByteArray(32) { 7 }))
                .put("data_kek_random", true)
                .toString().toByteArray(),
            shared_password.toByteArray(),
            VaultKdf.DEFAULT_ITERATIONS,
            true,
        )
        coEvery { keys_api.get_vault_history() } throws IllegalStateException("none")
        coEvery { keys_api.fetch_current_vault() } returns CurrentVaultResult.Available(
            encoded(sealed.encrypted_vault),
            encoded(sealed.vault_nonce),
            VaultKdf.DEFAULT_ITERATIONS,
        )
    }

    private fun save_first_snapshot() {
        snapshots.save(
            account_id = first_id,
            token_access = "access_one",
            token_refresh = "refresh_one",
            csrf_token = "csrf_one",
            session_key = null,
            passphrase = shared_password.toByteArray(),
            identity_key = "held_first_key",
            encrypted_vault = "held_first_vault",
            vault_nonce = "held_first_nonce",
            password_salt = ByteArray(32) { 5 },
            user_id = first_id,
            user_email = null,
            recovery_codes = null,
            previous_keys = null,
            legacy_keks = null,
        )
    }

    @Test
    fun a_password_change_is_not_sent_after_an_account_switch() = runBlocking {
        serve_password_change()
        every { CryptoNative.unwrap_vault(any(), any(), any(), any(), any(), any(), any()) } answers {
            val opened = callOriginal()
            sign_in(second_id, "held_second")
            opened
        }
        assertTrue(repository().change_password(shared_password, next_password).isFailure)
        coVerify(exactly = 0) { settings_api.change_password(any()) }
        assert_second_untouched()
    }

    @Test
    fun a_password_change_answered_after_a_switch_is_kept_for_its_own_account() = runBlocking {
        serve_password_change()
        coEvery { settings_api.change_password(any()) } answers {
            save_first_snapshot()
            sign_in(second_id, "held_second")
            ChangePasswordResponse(csrf_token = "csrf_two", access_token = "access_two", refresh_token = "refresh_two")
        }
        val result = repository().change_password(shared_password, next_password)
        assertTrue("${result.exceptionOrNull()}", result.isSuccess)
        assert_second_untouched()
        coVerify(exactly = 0) { token_store.save(any(), any()) }
        val saved = snapshots.load(first_id)!!
        assertEquals(next_password, String(saved.passphrase!!))
        assertEquals("access_two", saved.token_access)
        assertEquals("refresh_two", saved.token_refresh)
        assertEquals("csrf_two", saved.csrf_token)
        assertNotEquals("held_first_vault", saved.encrypted_vault)
        assertFalse(ByteArray(32) { 5 }.contentEquals(saved.password_salt))
    }

    @Test
    fun a_password_change_without_a_switch_updates_the_active_account() = runBlocking {
        serve_password_change()
        coEvery { settings_api.change_password(any()) } returns
            ChangePasswordResponse(csrf_token = "csrf_two", access_token = "access_two", refresh_token = "refresh_two")
        val result = repository().change_password(shared_password, next_password)
        assertTrue("${result.exceptionOrNull()}", result.isSuccess)
        assertEquals(next_password, String(store.get_passphrase()!!))
        assertNotEquals("held_first_vault", store.get_encrypted_vault()?.first)
        coVerify { token_store.save("access_two", "refresh_two") }
    }
}

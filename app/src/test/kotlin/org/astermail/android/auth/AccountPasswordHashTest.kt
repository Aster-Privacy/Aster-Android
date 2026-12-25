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
import org.astermail.android.api.auth.AuthApi
import org.astermail.android.api.auth.SaltResponse
import org.astermail.android.crypto.StorageKeyGate
import org.astermail.android.crypto.SyncFormatReadiness
import org.astermail.android.crypto.storage_rotation.StorageRekeyService
import org.astermail.android.crypto.sync_format_readiness
import org.astermail.android.storage.SessionKeyStore
import org.astermail.android.storage.SessionSnapshot
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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

    private fun repository() = AuthRepository(
        auth_api = auth_api,
        recovery_api = mockk(relaxed = true),
        keys_api = mockk(relaxed = true),
        recovery_email_api = mockk(relaxed = true),
        settings_api = mockk(relaxed = true),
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
}

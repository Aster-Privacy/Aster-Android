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
import androidx.test.core.app.ApplicationProvider
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.runs
import io.mockk.unmockkAll
import java.util.Base64
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonPrimitive
import org.astermail.android.api.ApiError
import org.astermail.android.api.auth.AuthApi
import org.astermail.android.api.auth.LoginRequest
import org.astermail.android.api.auth.LoginV3FinishRequest
import org.astermail.android.api.auth.LoginV3StartRequest
import org.astermail.android.api.auth.LoginV3StartResponse
import org.astermail.android.api.auth.SaltResponse
import org.astermail.android.crypto.StorageKeyGate
import org.astermail.android.crypto.SyncFormatReadiness
import org.astermail.android.crypto.opaque.LoginV3Client
import org.astermail.android.crypto.storage_rotation.StorageRekeyService
import org.astermail.android.crypto.sync_format_readiness
import org.astermail.android.storage.SessionKeyStore
import org.astermail.android.storage.TokenStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class SignInGroupForwardingTest {

    private val auth_api = mockk<AuthApi>()
    private val session_key_store = mockk<SessionKeyStore>(relaxed = true)
    private val token_store = mockk<TokenStore>(relaxed = true)
    private val logins = mutableListOf<LoginRequest>()
    private val starts = mutableListOf<LoginV3StartRequest>()
    private val finishes = mutableListOf<LoginV3FinishRequest>()
    private val addresses = listOf("robin@astermail.org", "robin@aster.cx", "robin@aster.me")
    private val plain_password = "correct horse"
    private val accented_password = "caf\u00e9 horse"

    @Before
    fun set_up() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        sync_format_readiness.install { SyncFormatReadiness(ratchet_state_v2 = true, recovery_backup_v2 = true) }
        mockkConstructor(StorageRekeyService::class)
        every { anyConstructed<StorageRekeyService>().watch_vault_keys() } just runs
        every { session_key_store.get_remembered_vault_salts() } returns emptyList()
        every { session_key_store.get_encrypted_vault() } returns null
        every { token_store.access_token } returns null
        mockkObject(PlayIntegrityLogin)
        coEvery { PlayIntegrityLogin.fetch(any(), any()) } returns null
        mockkObject(LoginV3Client)
        every { LoginV3Client.login_finish(any(), any(), any()) } returns ByteArray(64) { 4 }
        coEvery { auth_api.login(any(), any()) } answers {
            logins += firstArg<LoginRequest>()
            throw ApiError.InvalidCredentials
        }
        coEvery { auth_api.login_v3_start(any(), any()) } answers {
            starts += firstArg<LoginV3StartRequest>()
            LoginV3StartResponse("state", b64(ByteArray(320)))
        }
        coEvery { auth_api.login_v3_finish(any(), any()) } answers {
            finishes += firstArg<LoginV3FinishRequest>()
            throw ApiError.InvalidCredentials
        }
    }

    @After
    fun tear_down() {
        unmockkAll()
        sync_format_readiness.uninstall()
        StorageKeyGate.reset()
        StorageRekeyService.install_backup_builder(null)
        Dispatchers.resetMain()
    }

    private fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    private fun offer(login_v3: Boolean) {
        coEvery { auth_api.get_user_salt(any()) } returns SaltResponse(
            salt = b64(ByteArray(32) { (it + 1).toByte() }),
            kdf_version = JsonPrimitive(2),
            login_v3 = login_v3,
        )
    }

    private fun repository() = AuthRepository(
        auth_api = auth_api,
        recovery_api = mockk(relaxed = true),
        keys_api = mockk(relaxed = true),
        recovery_email_api = mockk(relaxed = true),
        settings_api = mockk(relaxed = true),
        encryption_api = mockk(relaxed = true),
        api_client = mockk(relaxed = true),
        session_refresher = mockk(relaxed = true),
        token_store = token_store,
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

    private suspend fun press(vm: AuthViewModel, password: String, tried: List<String>) {
        vm.submit_login(tried.first(), password, other_addresses = tried.drop(1))
        val state = withTimeout(60_000L) {
            vm.ui_state.first { it != AuthUiState.Loading && it != AuthUiState.Idle }
        }
        assertTrue("$state", state is AuthUiState.Error)
    }

    private fun view_model(): AuthViewModel {
        val application = mockk<Application>(relaxed = true)
        every { application.getString(any()) } returns "text"
        return AuthViewModel(application, repository())
    }

    private fun single_group(sent: List<String?>): String {
        val group = sent.distinct().single()
        assertEquals(group, UUID.fromString(group).toString())
        return checkNotNull(group)
    }

    @Test
    fun one_press_sends_the_same_group_on_every_login_request() = runBlocking {
        offer(login_v3 = false)
        val vm = view_model()

        press(vm, accented_password, addresses)

        assertEquals(6, logins.size)
        assertEquals(3, logins.map { it.user_hash }.distinct().size)
        assertEquals(6, logins.map { it.user_hash to it.password_hash }.distinct().size)
        val first = single_group(logins.map { it.sign_in_group })
        logins.clear()

        press(vm, accented_password, addresses)

        assertEquals(6, logins.size)
        assertNotEquals(first, single_group(logins.map { it.sign_in_group }))
    }

    @Test
    fun one_press_sends_the_same_group_on_every_v3_start_and_finish() = runBlocking {
        offer(login_v3 = true)

        press(view_model(), plain_password, addresses)

        assertEquals(3, starts.size)
        assertEquals(3, starts.map { it.user_hash }.distinct().size)
        assertEquals(3, finishes.size)
        single_group(starts.map { it.sign_in_group } + finishes.map { it.sign_in_group })
        assertTrue(logins.isEmpty())
    }

    @Test
    fun a_v3_start_that_falls_back_keeps_the_group() = runBlocking {
        offer(login_v3 = true)
        coEvery { auth_api.login_v3_start(any(), any()) } answers {
            starts += firstArg<LoginV3StartRequest>()
            null
        }

        press(view_model(), plain_password, addresses)

        assertEquals(3, starts.size)
        assertEquals(3, logins.size)
        single_group(starts.map { it.sign_in_group } + logins.map { it.sign_in_group })
        assertTrue(finishes.isEmpty())
    }

    @Test
    fun a_single_address_sends_no_group() = runBlocking {
        offer(login_v3 = false)
        press(view_model(), accented_password, addresses.take(1))
        offer(login_v3 = true)
        press(view_model(), plain_password, addresses.take(1))

        assertEquals(listOf<String?>(null, null), logins.map { it.sign_in_group })
        assertEquals(listOf<String?>(null), starts.map { it.sign_in_group })
        assertEquals(listOf<String?>(null), finishes.map { it.sign_in_group })
    }
}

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
import io.mockk.runs
import io.mockk.unmockkAll
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.astermail.android.api.auth.AuthApi
import org.astermail.android.api.auth.LoginResponse
import org.astermail.android.api.billing.PlanLimitsResponse
import org.astermail.android.api.guard.GuardSignInComplete
import org.astermail.android.billing.PlanLimitsCache
import org.astermail.android.crypto.StorageKeyGate
import org.astermail.android.crypto.SyncFormatReadiness
import org.astermail.android.crypto.storage_rotation.StorageRekeyService
import org.astermail.android.crypto.storage_rotation.StorageVaultOutcome
import org.astermail.android.crypto.sync_format_readiness
import org.astermail.android.mail.MailRepository
import org.astermail.android.security.AppLockStore
import org.astermail.android.storage.AccountStore
import org.astermail.android.storage.SessionKeyStore
import org.astermail.android.storage.SessionSnapshot
import org.astermail.android.storage.SessionSnapshotStore
import org.astermail.android.storage.TokenStore
import org.astermail.android.storage.search.AsterDatabase
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class auth_work_dispatch_test {

    private val account_id = "0f1e2d3c-4b5a-6978-8796-a5b4c3d2e1f0"
    private val auth_api = mockk<AuthApi>(relaxed = true)
    private val session_key_store = mockk<SessionKeyStore>(relaxed = true)
    private val account_store = mockk<AccountStore>(relaxed = true)
    private val session_snapshot_store = mockk<SessionSnapshotStore>(relaxed = true)
    private val mail_repository = mockk<MailRepository>(relaxed = true)
    private val app_lock_store = mockk<AppLockStore>(relaxed = true)
    private val token_store = mockk<TokenStore>(relaxed = true)
    private val worker = AtomicReference<Thread?>()

    @Before
    fun set_up() {
        sync_format_readiness.install { SyncFormatReadiness(ratchet_state_v2 = true, recovery_backup_v2 = true) }
        mockkConstructor(StorageRekeyService::class)
        every { anyConstructed<StorageRekeyService>().watch_vault_keys() } just runs
        coEvery { anyConstructed<StorageRekeyService>().ensure_random_storage_key() } returns
            StorageVaultOutcome.Skipped("test")
        every { account_store.get_all() } returns emptyList()
        every { session_key_store.get_user_email() } returns null
        every { session_key_store.get_password_salt() } returns null
        every { session_key_store.get_user_id() } returns account_id
        every { token_store.access_token } returns null
    }

    @After
    fun tear_down() {
        PlanLimitsCache.reset()
        unmockkAll()
        sync_format_readiness.uninstall()
        StorageKeyGate.reset()
        StorageRekeyService.install_backup_builder(null)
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
        account_store = account_store,
        database_provider = mockk<AsterDatabase>(relaxed = true).let { database -> dagger.Lazy { database } },
        session_snapshot_store = session_snapshot_store,
        trusted_device_store = mockk(relaxed = true),
        mail_repository = mail_repository,
        theme_store = mockk(relaxed = true),
        ratchet_bootstrap_service = mockk(relaxed = true),
        system_folder_bootstrap = mockk(relaxed = true),
        password_change_sent_mail = mockk(relaxed = true),
        identity_pins = mockk(relaxed = true),
        offer_preferences_store = mockk(relaxed = true),
        login_pins = mockk(relaxed = true),
        external_pgp_key_store = mockk(relaxed = true),
        guard_device_store = mockk(relaxed = true),
        app_lock_store = dagger.Lazy { app_lock_store },
        context = ApplicationProvider.getApplicationContext(),
    )

    private fun note_worker() {
        worker.compareAndSet(null, Thread.currentThread())
    }

    private fun assert_left(caller: Thread) {
        assertNotNull("the probe never ran", worker.get())
        assertNotSame(caller, worker.get())
    }

    private fun snapshot() = SessionSnapshot(
        token_access = "a",
        token_refresh = "r",
        csrf_token = null,
        session_key = null,
        passphrase = null,
        identity_key = null,
        encrypted_vault = null,
        vault_nonce = null,
        password_salt = null,
        user_id = account_id,
        user_email = null,
        recovery_codes = null,
        previous_keys = null,
        legacy_keks = null,
    )

    private fun challenge(credentials: GuardLoginCredentials) = GuardSignInChallenge(
        request_id = "request",
        guard_token = "guard",
        expires_at = "",
        methods = emptyList(),
        email = "user@astermail.org",
        user_id = account_id,
        credentials = credentials,
    )

    private val completed = GuardSignInComplete(
        LoginResponse(
            user_id = account_id,
            username = "user",
            email = "user@astermail.org",
            csrf_token = "c",
            encrypted_vault = "v",
            vault_nonce = "n",
        ),
        null,
    )

    @Test
    fun finishing_an_approved_sign_in_leaves_the_calling_thread_and_wipes_its_secrets() = runBlocking {
        val credentials = GuardLoginCredentials(byteArrayOf(1, 2), byteArrayOf(3, 4), byteArrayOf(5), "hash")
        coEvery { mail_repository.pause_pending_drain() } answers {
            note_worker()
            throw IllegalStateException("stop here")
        }
        val result = runCatching { repository().complete_guard_sign_in(challenge(credentials), completed, null) }
        assertTrue("${result.exceptionOrNull()}", result.exceptionOrNull() is IllegalStateException)
        assert_left(Thread.currentThread())
        assertArrayEquals(byteArrayOf(0, 0), credentials.password_bytes)
        assertArrayEquals(byteArrayOf(0, 0), credentials.password_hash_bytes)
    }

    @Test
    fun restoring_a_session_leaves_the_calling_thread() = runBlocking {
        coEvery { mail_repository.pause_pending_drain() } answers { note_worker() }
        every { account_store.account_exists(any()) } returns false
        assertFalse(repository().try_restore_session(account_id))
        assert_left(Thread.currentThread())
    }

    @Test
    fun removing_a_stored_account_leaves_the_calling_thread() = runBlocking {
        every { account_store.remove(any()) } answers {
            note_worker()
            AccountStore.RemoveResult(removed = true, switched_to = null)
        }
        repository().remove_stored_account("another")
        assert_left(Thread.currentThread())
    }

    @Test
    fun refreshing_vault_keys_leaves_the_calling_thread() = runBlocking {
        coEvery { auth_api.get_vault() } answers {
            note_worker()
            throw IllegalStateException("offline")
        }
        assertFalse(repository().try_refresh_vault_keys())
        assert_left(Thread.currentThread())
    }

    @Test
    fun changing_the_password_leaves_the_calling_thread() = runBlocking {
        val repository = repository()
        every { session_key_store.get_user_email() } answers {
            note_worker()
            null
        }
        assertTrue(repository.change_password("current-password", "next-password-long").isFailure)
        assert_left(Thread.currentThread())
    }

    @Test
    fun signing_out_everywhere_leaves_the_calling_thread() = runBlocking {
        every { session_key_store.clear() } answers { note_worker() }
        val result = repository().logout_all()
        assertTrue("${result.exceptionOrNull()}", result.isSuccess)
        assert_left(Thread.currentThread())
    }

    @Test
    fun deleting_the_account_wipes_off_the_calling_thread() = runBlocking {
        every { session_key_store.get_password_salt() } answers { ByteArray(32) { 7 } }
        every { session_key_store.clear() } answers { note_worker() }
        val result = repository().delete_account("current-password")
        assertTrue("${result.exceptionOrNull()}", result.isSuccess)
        assert_left(Thread.currentThread())
    }

    @Test
    fun the_signed_out_state_is_published_before_the_lock_is_forgotten() = runBlocking {
        val repository = repository()
        var signed_in_when_forgotten: Boolean? = null
        var account_when_forgotten: String? = "unset"
        every { account_store.account_exists(account_id) } returns true
        every { session_snapshot_store.load(account_id) } returns snapshot()
        assertTrue(repository.try_restore_session(account_id))
        assertTrue(repository.is_signed_in.value)
        every { app_lock_store.forget_after_last_sign_out() } answers {
            signed_in_when_forgotten = repository.is_signed_in.value
            account_when_forgotten = repository.active_account_id.value
        }
        repository.logout_all()
        assertEquals(false, signed_in_when_forgotten)
        assertEquals(null, account_when_forgotten)
    }

    @Test
    fun the_next_account_is_published_only_after_the_previous_limits_are_dropped() = runBlocking {
        every { account_store.account_exists(account_id) } returns true
        every { session_snapshot_store.load(account_id) } returns snapshot()
        val repository = repository()
        PlanLimitsCache.update(PlanLimitsResponse())
        var published = false
        var limits_when_published: PlanLimitsResponse? = null
        val watcher = CoroutineScope(Job() + Dispatchers.Unconfined).launch {
            repository.active_account_id.collect { id ->
                if (id == account_id && !published) {
                    limits_when_published = PlanLimitsCache.limits()
                    published = true
                }
            }
        }
        try {
            assertTrue(repository.try_restore_session(account_id))
        } finally {
            watcher.cancelAndJoin()
        }
        assertTrue(published)
        assertEquals(null, limits_when_published)
    }
}

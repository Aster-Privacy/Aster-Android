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
import io.mockk.coVerifyOrder
import io.mockk.mockk
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import org.astermail.android.family.FamilyInvitesController
import org.astermail.android.mail.MailRepository
import org.astermail.android.storage.LockKeyHolder
import org.astermail.android.storage.SessionKeyStore
import org.junit.After
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class SignOutFamilyLinkTest {

    private val store = SessionKeyStore(null).also { it.put_user_id("user_a") }
    private val invites = mockk<FamilyInvitesController>(relaxed = true)
    private val mail = mockk<MailRepository>(relaxed = true)
    private val app_lock = mockk<org.astermail.android.security.AppLockStore>(relaxed = true)

    @After
    fun tear_down() {
        listOf("open_listeners", "close_listeners").forEach { name ->
            val field = LockKeyHolder::class.java.getDeclaredField(name).apply { isAccessible = true }
            (field.get(LockKeyHolder) as CopyOnWriteArrayList<*>).clear()
        }
        org.astermail.android.crypto.storage_rotation.StorageRekeyService.install_backup_builder(null)
    }

    private fun auth_repository(): AuthRepository {
        return AuthRepository(
            auth_api = mockk(relaxed = true),
            recovery_api = mockk(relaxed = true),
            keys_api = mockk(relaxed = true),
            recovery_email_api = mockk(relaxed = true),
            settings_api = mockk(relaxed = true),
            encryption_api = mockk(relaxed = true),
            api_client = mockk(relaxed = true),
            session_refresher = mockk(relaxed = true),
            token_store = mockk(relaxed = true),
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
            app_lock_store = dagger.Lazy { app_lock },
            family_invites = dagger.Lazy { invites },
            context = RuntimeEnvironment.getApplication(),
        )
    }

    @Test
    fun signing_out_forgets_the_invitation_link_before_the_session_ends() = runBlocking<Unit> {
        auth_repository().logout()
        coVerifyOrder {
            invites.forget_link()
            mail.clear_account_data()
        }
        coVerify(exactly = 0) { invites.end_session(any()) }
    }

    @Test
    fun signing_out_of_every_account_forgets_the_invitation_link() = runBlocking<Unit> {
        auth_repository().logout_all()
        coVerify(exactly = 1) { invites.forget_link() }
    }

    @Test
    fun signing_out_of_every_account_forgets_the_app_lock() = runBlocking<Unit> {
        auth_repository().logout_all()
        io.mockk.verify { app_lock.forget_after_last_sign_out() }
    }

    @Test
    fun an_expired_session_ties_the_invitation_link_to_its_account() = runBlocking<Unit> {
        auth_repository().force_sign_out("user_a")
        coVerify(exactly = 1) { invites.end_session("user_a") }
        coVerify(exactly = 0) { invites.forget_link() }
    }

    @Test
    fun a_late_expiry_for_another_account_leaves_the_link_alone() = runBlocking<Unit> {
        auth_repository().force_sign_out("user_b")
        coVerify(exactly = 0) { invites.end_session(any()) }
        coVerify(exactly = 0) { invites.forget_link() }
    }

    @Test
    fun a_failed_cleanup_does_not_stop_signing_out() = runBlocking<Unit> {
        coEvery { invites.forget_link() } throws IllegalStateException("closed")
        auth_repository().logout()
        assertNull(store.get_user_id())
    }
}

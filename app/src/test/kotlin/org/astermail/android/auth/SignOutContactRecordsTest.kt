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
import android.content.Context
import android.content.SharedPreferences
import io.mockk.every
import io.mockk.mockk
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import org.astermail.android.crypto.storage_rotation.StorageRekeyService
import org.astermail.android.mail.ratchet.IdentityPinOutcome
import org.astermail.android.mail.ratchet.RatchetIdentityPinStore
import org.astermail.android.storage.AccountStore
import org.astermail.android.storage.LockKeyHolder
import org.astermail.android.storage.SecurePrefs
import org.astermail.android.storage.SessionKeyStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class SignOutContactRecordsTest {

    private val context = RuntimeEnvironment.getApplication()
    private val session = SessionKeyStore(null)
    private val accounts = mockk<AccountStore>(relaxed = true)
    private lateinit var pins: RatchetIdentityPinStore
    private val first_key = java.util.Base64.getEncoder().encodeToString(ByteArray(65) { 4 })
    private val other_key = java.util.Base64.getEncoder().encodeToString(ByteArray(65) { 9 })

    private val stored: SharedPreferences
        get() = context.getSharedPreferences("test_" + RatchetIdentityPinStore.prefs_name, Context.MODE_PRIVATE)

    @Before
    fun set_up() {
        SecurePrefs.forget_for_test(RatchetIdentityPinStore.prefs_name)
        SecurePrefs.open_override = { app, name -> app.getSharedPreferences("test_$name", Context.MODE_PRIVATE) }
        assertSame(stored, SecurePrefs.open(context, RatchetIdentityPinStore.prefs_name))
        pins = RatchetIdentityPinStore(context, session)
        every { accounts.get_all() } returns emptyList()
    }

    @After
    fun tear_down() {
        SecurePrefs.open_override = null
        SecurePrefs.forget_for_test(RatchetIdentityPinStore.prefs_name)
        listOf("open_listeners", "close_listeners").forEach { name ->
            val field = LockKeyHolder::class.java.getDeclaredField(name).apply { isAccessible = true }
            (field.get(LockKeyHolder) as CopyOnWriteArrayList<*>).clear()
        }
        StorageRekeyService.install_backup_builder(null)
    }

    private fun auth_repository(): AuthRepository = AuthRepository(
        auth_api = mockk(relaxed = true),
        recovery_api = mockk(relaxed = true),
        keys_api = mockk(relaxed = true),
        recovery_email_api = mockk(relaxed = true),
        settings_api = mockk(relaxed = true),
        encryption_api = mockk(relaxed = true),
        api_client = mockk(relaxed = true),
        session_refresher = mockk(relaxed = true),
        token_store = mockk(relaxed = true),
        session_key_store = session,
        account_store = accounts,
        database_provider = mockk(relaxed = true),
        session_snapshot_store = mockk(relaxed = true),
        trusted_device_store = mockk(relaxed = true),
        mail_repository = mockk(relaxed = true),
        theme_store = mockk(relaxed = true),
        ratchet_bootstrap_service = mockk(relaxed = true),
        system_folder_bootstrap = mockk(relaxed = true),
        password_change_sent_mail = mockk(relaxed = true),
        identity_pins = dagger.Lazy { pins },
        offer_preferences_store = mockk(relaxed = true),
        login_pins = mockk(relaxed = true),
        external_pgp_key_store = mockk(relaxed = true),
        guard_device_store = mockk(relaxed = true),
        app_lock_store = mockk(relaxed = true),
        family_invites = mockk(relaxed = true),
        context = context,
    )

    private val kinds = listOf(
        "owner_friend",
        "sentto_friend",
        "safetynum_friend",
        "idretired_friend",
        "idrotated_friend",
        "x3dhadvc_friend",
        "bootseen_friend",
        "lanereplay_friend",
        "ecused_7",
        "deliverylog",
        "idconfirmed_friend",
        "idsibling_friend",
        "idreplaced_friend",
        "ownerauth_friend",
        "ownerheld_friend",
        "ownerapproved_friend",
        "ownerseen_friend",
        "ownerconfirmed_friend",
        "ownersettled_friend",
        "ownerlate_friend",
        "owneronly_friend",
        "ownerorigin_friend",
        "hist_friend",
        "binding_friend",
        "safetycmp_friend",
        "pqsigc_friend",
        "lanepin_friend",
        "hostedkey_friend",
        "routeaccept_friend",
        "returnheld_friend",
    )

    private fun save_records(account: String) = runBlocking {
        session.put_user_id(account)
        pins.record("conversation", "friend@astermail.org", first_key, 1L)
        val editor = stored.edit()
        kinds.forEach { editor.putString("acct/$account/$it", "saved") }
        editor.commit()
    }

    private fun names_of(account: String): Set<String> =
        stored.all.keys.filter { it.startsWith("acct/$account/") && !it.endsWith("/returnaddr") }.toSet()

    @Test
    fun an_ended_session_keeps_every_contact_record() = runBlocking<Unit> {
        save_records("user_a")
        val before = names_of("user_a")
        assertTrue(before.size > kinds.size)

        auth_repository().force_sign_out("user_a")

        assertEquals(before, names_of("user_a"))
    }

    @Test
    fun signing_out_from_an_account_status_screen_keeps_every_contact_record() = runBlocking<Unit> {
        save_records("user_a")
        val before = names_of("user_a")

        auth_repository().logout_keeping_contact_records()

        assertEquals(before, names_of("user_a"))
    }

    @Test
    fun the_kept_key_is_compared_at_the_next_sign_in() = runBlocking<Unit> {
        save_records("user_a")
        auth_repository().force_sign_out("user_a")
        session.put_user_id("user_a")
        val reopened = RatchetIdentityPinStore(context, session)

        assertEquals(
            IdentityPinOutcome.UNCHANGED,
            reopened.record("conversation", "friend@astermail.org", first_key, 2L),
        )
        assertEquals(
            IdentityPinOutcome.CHANGED,
            reopened.record("conversation", "friend@astermail.org", other_key, 2L),
        )
    }

    @Test
    fun another_account_starts_without_the_kept_records() = runBlocking<Unit> {
        save_records("user_a")
        auth_repository().force_sign_out("user_a")
        session.put_user_id("user_b")

        assertEquals(
            IdentityPinOutcome.FIRST_CONTACT,
            RatchetIdentityPinStore(context, session)
                .record("conversation", "friend@astermail.org", other_key, 2L),
        )
    }

    @Test
    fun an_address_that_returns_under_a_new_account_gets_one_review() = runBlocking<Unit> {
        for (by_server in listOf(true, false)) {
            session.put_user_id("user_a")
            session.put_user_email("me@astermail.org")
            pins.mark_sent_to("friend@astermail.org", "AAAA")
            val auth = auth_repository()
            if (by_server) auth.force_sign_out("user_a") else auth.logout()
            session.put_user_id("user_b")
            session.put_user_email("me@astermail.org")

            assertEquals(by_server, pins.awaits_return_review("friend@astermail.org"))
            pins.clear()
        }
    }

    @Test
    fun a_chosen_sign_out_erases_only_that_account() = runBlocking<Unit> {
        save_records("user_b")
        save_records("user_a")
        val kept = names_of("user_b")

        auth_repository().logout()

        assertTrue(names_of("user_a").isEmpty())
        assertEquals(kept, names_of("user_b"))
    }

    @Test
    fun removing_an_account_after_its_session_ended_erases_its_records() = runBlocking<Unit> {
        save_records("user_a")
        val auth = auth_repository()
        auth.force_sign_out("user_a")
        session.put_user_id("user_b")

        auth.remove_stored_account("user_a")

        assertTrue(names_of("user_a").isEmpty())
    }

    @Test
    fun signing_out_of_every_account_erases_records_kept_earlier() = runBlocking<Unit> {
        save_records("user_a")
        val auth = auth_repository()
        auth.logout_keeping_contact_records()
        save_records("user_b")

        auth.logout_all()

        assertTrue(stored.all.isEmpty())
    }

    @Test
    fun account_status_screens_keep_contact_records() {
        for (name in listOf("SuspendedAccountViewModel", "PendingDeletionViewModel")) {
            val source = File("src/main/kotlin/org/astermail/android/account/$name.kt").readText()
            assertTrue(name, "auth_repository.logout_keeping_contact_records()" in source)
            assertFalse(name, "auth_repository.logout()" in source)
        }
    }
}

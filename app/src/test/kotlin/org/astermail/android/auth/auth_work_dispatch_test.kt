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
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.mockkObject
import io.mockk.runs
import io.mockk.unmockkAll
import io.mockk.verify
import java.io.File
import java.util.Base64
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
import org.astermail.android.di.StorageModule
import org.astermail.android.mail.MailRepository
import org.astermail.android.mail.invite.invite_calendar_bases
import org.astermail.android.mail.ratchet.RatchetStateStore
import org.astermail.android.notifications.UnifiedPushState
import org.astermail.android.notifications.push_instance_for
import org.astermail.android.security.AppLockStore
import org.astermail.android.storage.AccountStore
import org.astermail.android.storage.PreferencesCacheStore
import org.astermail.android.storage.SecurePrefs
import org.astermail.android.storage.SessionKeyStore
import org.astermail.android.storage.SessionSnapshot
import org.astermail.android.storage.SessionSnapshotStore
import org.astermail.android.storage.StoredAccount
import org.astermail.android.storage.TokenStore
import org.astermail.android.storage.contacts.ContactCacheDao
import org.astermail.android.storage.contacts.ContactGroupCacheDao
import org.astermail.android.storage.outbox.PendingSendDao
import org.astermail.android.storage.outbox.PendingSendEntity
import org.astermail.android.storage.search.AsterDatabase
import org.astermail.android.subscriptions.memory_unsubscribe_info_dao
import org.astermail.android.ui.mail.remote_image_cache
import org.astermail.android.ui.mail.remote_image_cache_store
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

    private fun repository(
        accounts: AccountStore = account_store,
        snapshots: SessionSnapshotStore = session_snapshot_store,
        database: AsterDatabase = mockk(relaxed = true),
    ) = AuthRepository(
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
        account_store = accounts,
        database_provider = dagger.Lazy { database },
        session_snapshot_store = snapshots,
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
        family_invites = dagger.Lazy { mockk(relaxed = true) },
        context = ApplicationProvider.getApplicationContext(),
    )

    private fun note_worker() {
        worker.compareAndSet(null, Thread.currentThread())
    }

    private fun local_preferences(): Application {
        val context = ApplicationProvider.getApplicationContext<Application>()
        mockkObject(SecurePrefs)
        every { SecurePrefs.open(any(), any()) } answers {
            context.getSharedPreferences(secondArg<String>(), 0)
        }
        return context
    }

    @Test
    fun removing_an_inactive_account_only_clears_its_own_data() = runBlocking {
        val context = local_preferences()
        val prefs = PreferencesCacheStore(context)
        val ratchet = RatchetStateStore.sealed_store(context)
        val root = File(context.noBackupFilesDir, "remote_image_cache")
        val images = remote_image_cache_store(root, mockk(relaxed = true))
        mockkObject(remote_image_cache)
        every { remote_image_cache.clear_account(context, any()) } answers {
            images.clear(secondArg<String>())
        }
        val other = account_id + "b"
        fun folder(id: String) = File(root, images.scope_name(id))
        fun state(id: String) = RatchetStateStore.account_prefix(id) + "ratchet_state_1"
        fun floor(id: String) = RatchetStateStore.account_prefix(id) + "ratchet_sync_floor_1"
        for (id in listOf(account_id, other)) {
            prefs.write(id, id)
            ratchet.edit().putString(state(id), id).putLong(floor(id), 8L).commit()
            folder(id).mkdirs()
            File(folder(id), "image").writeText("sample")
            UnifiedPushState.save_endpoint(context, id, null, null, push_instance_for(id))
        }
        val auth = repository()
        auth.remove_stored_account(account_id)
        assertEquals(account_id, prefs.read(account_id))
        assertEquals(other, prefs.read(other))
        assertTrue(folder(other).exists())
        assertEquals(other, UnifiedPushState.endpoint(context, push_instance_for(other)))

        auth.remove_stored_account(other)

        assertEquals(account_id, prefs.read(account_id))
        assertEquals(null, prefs.read(other))
        assertEquals(account_id, ratchet.getString(state(account_id), null))
        assertEquals(null, ratchet.getString(state(other), null))
        assertEquals(8L, ratchet.getLong(floor(account_id), 0L))
        assertEquals(0L, ratchet.getLong(floor(other), 0L))
        assertTrue(folder(account_id).exists())
        assertFalse(folder(other).exists())
        assertEquals(account_id, UnifiedPushState.endpoint(context, push_instance_for(account_id)))
        assertEquals(null, UnifiedPushState.endpoint(context, push_instance_for(other)))
    }

    @Test
    fun signing_out_everywhere_removes_sessions_that_could_not_be_restored() = runBlocking {
        val snapshots = SessionSnapshotStore(local_preferences())
        val accounts = AccountStore()
        val sample = snapshot()
        for (id in listOf("other", account_id)) {
            accounts.add_or_update(StoredAccount(id, "$id@example.invalid", added_at = 1L), max_accounts = 2)
            snapshots.save(
                account_id = id,
                token_access = sample.token_access,
                token_refresh = sample.token_refresh,
                csrf_token = null,
                session_key = null,
                passphrase = null,
                identity_key = null,
                encrypted_vault = null,
                vault_nonce = null,
                password_salt = null,
                user_id = id,
                user_email = null,
                recovery_codes = null,
                previous_keys = null,
                legacy_keks = null,
            )
            assertTrue(snapshots.has(id))
        }
        assertEquals(2, accounts.count())
        every { session_key_store.has_sealed_values() } returns true

        assertTrue(repository(accounts, snapshots).logout_all().isSuccess)

        assertFalse(snapshots.has(account_id))
        assertFalse(snapshots.has("other"))
        assertEquals(0, accounts.count())
    }

    private val inactive_id = "1a2b3c4d-5e6f-4a5b-8c7d-9e0f1a2b3c4d"

    private fun session_token(subject: String, nonce: String): String {
        val encoder = Base64.getUrlEncoder().withoutPadding()
        val header = encoder.encodeToString("{\"alg\":\"none\"}".toByteArray())
        val body = encoder.encodeToString("{\"sub\":\"$subject\",\"jti\":\"$nonce\"}".toByteArray())
        return "$header.$body.sig"
    }

    private fun save_session(snapshots: SessionSnapshotStore, id: String, access: String, refresh: String) {
        snapshots.save(
            account_id = id,
            token_access = access,
            token_refresh = refresh,
            csrf_token = "csrf-$id",
            session_key = null,
            passphrase = null,
            identity_key = null,
            encrypted_vault = null,
            vault_nonce = null,
            password_salt = null,
            user_id = id,
            user_email = null,
            recovery_codes = null,
            previous_keys = null,
            legacy_keks = null,
        )
    }

    private fun two_accounts(): AccountStore = AccountStore().also { accounts ->
        for (id in listOf(inactive_id, account_id)) {
            accounts.add_or_update(StoredAccount(id, "$id@example.invalid", added_at = 1L), max_accounts = 2)
        }
    }

    private fun queued_send(id: String, owner: String) = PendingSendEntity(
        id = id,
        to_json = "[]",
        cc_json = "[]",
        bcc_json = "[]",
        subject = "",
        body_html = "",
        sender_email = null,
        sender_display_name = null,
        thread_token = null,
        expires_at = null,
        expiry_password = null,
        attachments_json = "[]",
        sender_alias_hash = null,
        suppress_branding = null,
        draft_id = null,
        fire_at_ms = 0L,
        status = "pending",
        created_at_ms = 0L,
        account_id = owner,
    )

    @Test
    fun removing_an_inactive_account_signs_out_its_own_session_once() = runBlocking {
        val snapshots = SessionSnapshotStore(local_preferences())
        val accounts = two_accounts()
        val access = session_token(inactive_id, "access")
        val refresh = session_token(inactive_id, "refresh")
        save_session(snapshots, inactive_id, access, refresh)
        save_session(snapshots, account_id, session_token(account_id, "access"), session_token(account_id, "refresh"))
        val sent = Channel<SignOutTokens>(Channel.UNLIMITED)
        val auth = repository(accounts, snapshots)
        auth.notify_removed_session = { sent.send(it) }

        auth.remove_stored_account(account_id)
        auth.remove_stored_account(inactive_id)

        val tokens = withTimeout(5_000L) { sent.receive() }
        assertEquals(access, tokens.access)
        assertEquals(refresh, tokens.refresh)
        assertEquals("csrf-$inactive_id", tokens.csrf)
        delay(100L)
        assertTrue(sent.tryReceive().isFailure)
        assertFalse(snapshots.has(inactive_id))
        assertTrue(snapshots.has(account_id))
        assertEquals(listOf(account_id), accounts.get_all().map { it.id })
        coVerify(exactly = 0) { token_store.clear() }
        verify(exactly = 0) { session_key_store.clear() }
    }

    @Test
    fun removing_an_inactive_account_never_uses_another_accounts_tokens() = runBlocking {
        val snapshots = SessionSnapshotStore(local_preferences())
        val foreign = session_token(account_id, "access")
        val own = session_token(inactive_id, "access")
        val shared = session_token(inactive_id, "shared")
        val cases = listOf(foreign to foreign, own to foreign, foreign to own, "opaque" to "opaque", shared to own, own to shared)
        every { token_store.access_token } returns shared
        every { token_store.refresh_token } returns shared
        val sent = Channel<SignOutTokens>(Channel.UNLIMITED)
        for ((access, refresh) in cases) {
            val accounts = two_accounts()
            save_session(snapshots, inactive_id, access, refresh)
            val auth = repository(accounts, snapshots)
            auth.notify_removed_session = { sent.send(it) }
            auth.remove_stored_account(inactive_id)
            assertFalse(snapshots.has(inactive_id))
            assertEquals(1, accounts.count())
        }
        delay(200L)
        assertTrue(sent.tryReceive().isFailure)
    }

    @Test
    fun removing_an_inactive_account_does_not_wait_for_the_server() = runBlocking {
        val snapshots = SessionSnapshotStore(local_preferences())
        for (stalls in listOf(true, false)) {
            val accounts = two_accounts()
            save_session(
                snapshots,
                inactive_id,
                session_token(inactive_id, "access"),
                session_token(inactive_id, "refresh"),
            )
            val started = CompletableDeferred<Unit>()
            val auth = repository(accounts, snapshots)
            auth.notify_removed_session = {
                started.complete(Unit)
                if (stalls) awaitCancellation() else throw java.io.IOException("offline")
            }
            withTimeout(5_000L) { auth.remove_stored_account(inactive_id) }
            assertFalse(snapshots.has(inactive_id))
            assertEquals(1, accounts.count())
            withTimeout(5_000L) { started.await() }
        }
    }

    @Test
    fun removing_an_inactive_account_clears_its_queued_mail_and_contacts_only() = runBlocking {
        val context = local_preferences()
        val database = mockk<AsterDatabase>(relaxed = true)
        val pending_sends = mockk<PendingSendDao>(relaxed = true)
        val contacts = mockk<ContactCacheDao>(relaxed = true)
        val contact_groups = mockk<ContactGroupCacheDao>(relaxed = true)
        every { database.pending_send_dao() } returns pending_sends
        every { database.contact_cache_dao() } returns contacts
        every { database.contact_group_cache_dao() } returns contact_groups
        coEvery { pending_sends.get_owned_by(inactive_id) } returns
            listOf(queued_send("queued_inactive", inactive_id))
        val files = File(context.filesDir, OUTBOX_ATTACHMENTS_DIR_NAME).apply { mkdirs() }
        val removed = File(files, "queued_inactive.json").apply { writeText("{}") }
        val kept = File(files, "queued_active.json").apply { writeText("{}") }

        repository(two_accounts(), SessionSnapshotStore(context), database).remove_stored_account(inactive_id)

        coVerify(exactly = 1) { pending_sends.clear_for_account(inactive_id) }
        coVerify(exactly = 1) { contacts.clear_for_account(inactive_id) }
        coVerify(exactly = 1) { contact_groups.clear_for_account(inactive_id) }
        coVerify(exactly = 0) { pending_sends.clear_for_account(account_id) }
        coVerify(exactly = 0) { contacts.clear_for_account(account_id) }
        coVerify(exactly = 0) { contact_groups.clear_for_account(account_id) }
        coVerify(exactly = 0) { pending_sends.clear_all() }
        assertFalse(removed.exists())
        assertTrue(kept.exists())
        kept.delete()
        Unit
    }

    @Test
    fun signing_out_everywhere_also_ends_sessions_that_could_not_be_restored() = runBlocking {
        val snapshots = SessionSnapshotStore(local_preferences())
        val accounts = two_accounts()
        val access = session_token(inactive_id, "access")
        save_session(snapshots, inactive_id, access, session_token(inactive_id, "refresh"))
        every { session_key_store.has_sealed_values() } returns true
        val database = mockk<AsterDatabase>(relaxed = true)
        val pending_sends = mockk<PendingSendDao>(relaxed = true)
        every { database.pending_send_dao() } returns pending_sends
        val sent = Channel<SignOutTokens>(Channel.UNLIMITED)
        val auth = repository(accounts, snapshots, database)
        auth.notify_removed_session = { sent.send(it) }

        assertTrue(auth.logout_all().isSuccess)

        assertEquals(access, withTimeout(5_000L) { sent.receive() }.access)
        assertFalse(snapshots.has(inactive_id))
        assertEquals(0, accounts.count())
        coVerify(atLeast = 1) { pending_sends.clear_for_account(inactive_id) }
    }

    private fun signed_in(access: String, refresh: String) {
        var signed_in = true
        every { token_store.access_token } answers { access.takeIf { signed_in } }
        every { token_store.refresh_token } answers { refresh.takeIf { signed_in } }
        every { session_key_store.get_user_id() } answers { account_id.takeIf { signed_in } }
        coEvery { token_store.clear() } answers { signed_in = false }
    }

    @Test
    fun signing_out_offline_keeps_the_session_for_a_later_try() = runBlocking {
        val context = local_preferences()
        val access = session_token(account_id, "access")
        val refresh = session_token(account_id, "refresh")
        signed_in(access, refresh)
        val auth = repository(AccountStore(), SessionSnapshotStore(context))
        var scheduled = 0
        var online = false
        val plans = mutableListOf<SignOutPlan>()
        auth.schedule_sign_out_retry = { scheduled++ }
        auth.send_sign_out = { _, plan ->
            plans += plan
            if (online) SignOutOutcome.Ended else SignOutOutcome.TryAgain
        }

        auth.logout()

        val held = PendingSignOutStore(context).all().single()
        assertEquals(access, held.access)
        assertEquals(refresh, held.refresh)
        assertEquals(1, scheduled)
        assertEquals(null, token_store.access_token)
        assertFalse(auth.retry_pending_sign_outs())
        assertEquals(1, PendingSignOutStore(context).all().size)
        online = true
        assertTrue(auth.retry_pending_sign_outs())
        assertTrue(PendingSignOutStore(context).all().isEmpty())
        assertTrue(plans.last().release_slot)
    }

    @Test
    fun a_finished_sign_out_keeps_nothing() = runBlocking {
        val context = local_preferences()
        signed_in(session_token(account_id, "access"), session_token(account_id, "refresh"))
        val auth = repository(AccountStore(), SessionSnapshotStore(context))
        var held_while_sending = 0
        auth.schedule_sign_out_retry = {}
        auth.send_sign_out = { _, _ ->
            held_while_sending = PendingSignOutStore(context).all().size
            SignOutOutcome.Ended
        }

        auth.logout()

        assertEquals(1, held_while_sending)
        assertTrue(PendingSignOutStore(context).all().isEmpty())
    }

    @Test
    fun removing_an_inactive_account_offline_keeps_its_session_for_a_later_try() = runBlocking {
        val context = local_preferences()
        val snapshots = SessionSnapshotStore(context)
        val access = session_token(inactive_id, "access")
        save_session(snapshots, inactive_id, access, session_token(inactive_id, "refresh"))
        val auth = repository(two_accounts(), snapshots)
        val sent = Channel<Unit>(Channel.UNLIMITED)
        auth.schedule_sign_out_retry = {}
        auth.send_sign_out = { _, _ ->
            sent.send(Unit)
            throw java.io.IOException("offline")
        }

        auth.remove_stored_account(inactive_id)
        withTimeout(5_000L) { sent.receive() }

        assertFalse(snapshots.has(inactive_id))
        assertEquals(access, PendingSignOutStore(context).all().single().access)
    }

    @Test
    fun a_later_try_keeps_the_account_slot_when_signed_in_again() = runBlocking {
        val context = local_preferences()
        PendingSignOutStore(context).hold(SignOutTokens(session_token(account_id, "old"), "refresh", null))
        val auth = repository(AccountStore(), SessionSnapshotStore(context))
        val plans = mutableListOf<SignOutPlan>()
        auth.send_sign_out = { _, plan ->
            plans += plan
            SignOutOutcome.Ended
        }

        assertTrue(auth.retry_pending_sign_outs())

        assertFalse(plans.single().release_slot)
    }

    @Test
    fun a_sign_in_during_a_later_try_keeps_the_new_session_slot() = runBlocking {
        val context = local_preferences()
        var signed_in = false
        every { session_key_store.get_user_id() } answers { account_id.takeIf { signed_in } }
        PendingSignOutStore(context).hold(SignOutTokens(session_token(account_id, "old"), "refresh", null))
        val auth = repository(AccountStore(), SessionSnapshotStore(context))
        val checks = mutableListOf<Boolean>()
        auth.send_sign_out = { _, plan ->
            checks += plan.may_release()
            signed_in = true
            checks += plan.may_release()
            SignOutOutcome.Ended
        }

        assertTrue(auth.retry_pending_sign_outs())

        assertEquals(listOf(true, false), checks)
        coVerify(exactly = 0) { token_store.clear() }
    }

    @Test
    fun a_later_try_uses_the_tokens_saved_last_and_only_its_own_entry() = runBlocking {
        val context = local_preferences()
        val held = PendingSignOutStore(context)
        held.hold(SignOutTokens(session_token(account_id, "one"), "refresh-1", null, "one"))
        held.hold(SignOutTokens(session_token(inactive_id, "two"), "refresh-2", null, "two"))
        val auth = repository(AccountStore(), SessionSnapshotStore(context))
        val sent = mutableListOf<String?>()
        auth.send_sign_out = { tokens, _ ->
            sent += tokens.refresh
            held.update(SignOutTokens(tokens.access, "renewed", null, tokens.id))
            SignOutOutcome.TryAgain
        }

        assertFalse(auth.retry_pending_sign_outs("one"))
        assertFalse(auth.retry_pending_sign_outs("one"))
        assertTrue(auth.retry_pending_sign_outs("gone"))

        assertEquals(listOf<String?>("refresh-1", "renewed"), sent)
        assertEquals("refresh-2", held.find("two")?.refresh)
    }

    @Test
    fun signing_out_everywhere_offline_keeps_one_entry_for_each_account() = runBlocking {
        val context = local_preferences()
        val snapshots = SessionSnapshotStore(context)
        val current_access = session_token(account_id, "access")
        val inactive_access = session_token(inactive_id, "access")
        save_session(snapshots, inactive_id, inactive_access, session_token(inactive_id, "refresh"))
        signed_in(current_access, session_token(account_id, "refresh"))
        every { session_key_store.has_sealed_values() } returns true
        val auth = repository(two_accounts(), snapshots)
        val scheduled = mutableListOf<String>()
        auth.schedule_sign_out_retry = { scheduled += it }
        auth.send_sign_out = { _, _ -> SignOutOutcome.TryAgain }

        assertTrue(auth.logout_all().isSuccess)

        val held = PendingSignOutStore(context).all()
        assertEquals(setOf(current_access, inactive_access), held.map { it.access }.toSet())
        assertEquals(2, held.size)
        assertEquals(held.map { it.id }.toSet(), scheduled.toSet())
    }

    @Test
    fun deleting_the_account_keeps_no_session_for_a_later_try() = runBlocking {
        val context = local_preferences()
        signed_in(session_token(account_id, "access"), session_token(account_id, "refresh"))
        every { session_key_store.get_password_salt() } answers { ByteArray(32) { 7 } }
        val auth = repository(AccountStore(), SessionSnapshotStore(context))
        auth.schedule_sign_out_retry = {}

        assertTrue(auth.delete_account("current-password") { error("no key was asked for") }.isSuccess)

        assertTrue(PendingSignOutStore(context).all().isEmpty())
    }

    @Test
    fun locking_and_signing_out_clear_calendar_data_and_ignore_late_loads() {
        val store = StorageModule.provide_session_key_store(local_preferences(), dagger.Lazy { mockk(relaxed = true) })
        val first = store.account_kek_generation()
        val bases = listOf(ByteArray(32) { 3 })
        invite_calendar_bases.replace(bases, first, store::account_kek_generation)
        assertEquals(1, invite_calendar_bases.snapshot(first).size)
        store.clear_locked_keys()
        assertTrue(invite_calendar_bases.snapshot(first).isEmpty())

        val second = store.account_kek_generation()
        invite_calendar_bases.replace(bases, second, store::account_kek_generation)
        invite_calendar_bases.replace(bases, first, store::account_kek_generation)
        assertTrue(invite_calendar_bases.snapshot(first).isEmpty())
        assertEquals(1, invite_calendar_bases.snapshot(second).size)
        store.clear()
        assertTrue(invite_calendar_bases.snapshot(second).isEmpty())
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
        val result = repository().delete_account("current-password") { error("no key was asked for") }
        assertTrue("${result.exceptionOrNull()}", result.isSuccess)
        assert_left(Thread.currentThread())
    }

    @Test
    fun deleting_the_account_answers_a_key_request() = runBlocking {
        val assertion = org.astermail.android.api.security.StepUpKeyAssertion(
            raw_id = "credential",
            response = org.astermail.android.api.auth.WebAuthnAssertionData("auth-data", "client-data", "signature"),
            challenge_token = "token",
        )
        val sent = mutableListOf<org.astermail.android.api.auth.DeleteAccountRequest>()
        every { session_key_store.get_password_salt() } answers { ByteArray(32) { 7 } }
        coEvery { auth_api.delete_account(capture(sent)) } answers {
            if (sent.last().hardware_key_assertion == null) {
                throw org.astermail.android.api.ApiError.ValidationError(listOf("key"), code = "SECURITY_KEY_REQUIRED")
            }
        }

        val result = repository().delete_account("current-password") { assertion }

        assertTrue("${result.exceptionOrNull()}", result.isSuccess)
        assertEquals(listOf(null, assertion), sent.map { it.hardware_key_assertion })
        assertEquals(1, sent.map { it.password_hash }.toSet().size)
    }

    @Test
    fun switching_accounts_during_the_key_check_sends_nothing_more() = runBlocking {
        var current = account_id
        every { session_key_store.get_password_salt() } answers { ByteArray(32) { 7 } }
        every { session_key_store.get_user_id() } answers { current }
        coEvery { auth_api.delete_account(any()) } throws
            org.astermail.android.api.ApiError.ValidationError(listOf("key"), code = "SECURITY_KEY_REQUIRED")

        val result = repository().delete_account("current-password") {
            current = "another-account"
            org.astermail.android.api.security.StepUpKeyAssertion(
                raw_id = "credential",
                response = org.astermail.android.api.auth.WebAuthnAssertionData("auth-data", "client-data", "signature"),
                challenge_token = "token",
            )
        }

        assertTrue(result.isFailure)
        coVerify(exactly = 1) { auth_api.delete_account(any()) }
        verify(exactly = 0) { session_key_store.clear() }
    }

    @Test
    fun switching_accounts_during_the_delete_request_keeps_the_new_account() = runBlocking {
        val next_account = "1a2b3c4d-5e6f-7081-92a3-b4c5d6e7f809"
        var current = account_id
        every { session_key_store.get_password_salt() } answers { ByteArray(32) { 7 } }
        every { session_key_store.get_user_id() } answers { current }
        coEvery { auth_api.delete_account(any()) } coAnswers { current = next_account }

        val result = repository().delete_account("current-password") { error("no key was asked for") }

        assertTrue("${result.exceptionOrNull()}", result.isSuccess)
        verify(exactly = 0) { session_key_store.clear() }
        coVerify(exactly = 0) { token_store.clear() }
        verify(exactly = 0) { account_store.remove(next_account) }
        verify(exactly = 0) { session_snapshot_store.remove(next_account) }
        verify(exactly = 1) { account_store.remove(account_id) }
        verify(exactly = 1) { session_snapshot_store.remove(account_id) }
    }

    @Test
    fun leaving_the_screen_during_the_delete_request_still_removes_the_account() = runBlocking {
        val sent = CompletableDeferred<Unit>()
        val answer = CompletableDeferred<Unit>()
        every { session_key_store.get_password_salt() } answers { ByteArray(32) { 7 } }
        coEvery { auth_api.delete_account(any()) } coAnswers {
            sent.complete(Unit)
            answer.await()
        }
        val auth = repository()

        val caller = launch { auth.delete_account("current-password") { error("no key was asked for") } }
        sent.await()
        caller.cancel()
        answer.complete(Unit)
        caller.join()

        verify(exactly = 1) { session_key_store.clear() }
        verify(exactly = 1) { account_store.remove(account_id) }
    }

    private suspend fun delete_while_leaving(auth: AuthRepository, leave: Boolean) = kotlinx.coroutines.coroutineScope {
        val sent = CompletableDeferred<Unit>()
        val answer = CompletableDeferred<Unit>()
        every { session_key_store.get_password_salt() } answers { ByteArray(32) { 7 } }
        coEvery { auth_api.delete_account(any()) } coAnswers {
            sent.complete(Unit)
            answer.await()
        }
        val caller = launch { auth.delete_account("current-password") { error("no key was asked for") } }
        sent.await()
        if (leave) caller.cancel()
        answer.complete(Unit)
        caller.join()
    }

    private fun save_another_account(): String {
        val next_account = "1a2b3c4d-5e6f-7081-92a3-b4c5d6e7f809"
        val saved = org.astermail.android.storage.StoredAccount(id = next_account, email = "next@example.com", added_at = 1)
        every { account_store.get_all() } returns listOf(saved)
        every { account_store.account_exists(next_account) } returns true
        every { session_snapshot_store.has(next_account) } returns true
        every { session_snapshot_store.load(next_account) } returns
            org.astermail.android.storage.SessionSnapshot(
                token_access = "access",
                token_refresh = "refresh",
                csrf_token = null,
                session_key = null,
                passphrase = null,
                identity_key = null,
                encrypted_vault = null,
                vault_nonce = null,
                password_salt = null,
                user_id = next_account,
                user_email = null,
                recovery_codes = null,
                previous_keys = null,
                legacy_keks = null,
            )
        return next_account
    }

    @Test
    fun leaving_during_the_delete_request_opens_the_next_account() = runBlocking {
        val next_account = save_another_account()
        val auth = repository()
        val switches = mutableListOf<String>()
        val watcher = launch(Dispatchers.Unconfined) { auth.forced_account_switch.collect { switches += it } }

        delete_while_leaving(auth, leave = true)
        watcher.cancel()

        assertEquals(next_account, auth.active_account_id.value)
        assertEquals(listOf(next_account), switches)
        assertFalse(auth.session_expired.value)
    }

    @Test
    fun leaving_during_the_delete_request_returns_to_sign_in_without_another_account() = runBlocking {
        val auth = repository()

        delete_while_leaving(auth, leave = true)

        assertFalse(auth.is_signed_in.value)
        assertTrue(auth.session_expired.value)
    }

    @Test
    fun staying_on_the_screen_lets_it_finish_the_deletion() = runBlocking {
        save_another_account()
        val auth = repository()
        val switches = mutableListOf<String>()
        val watcher = launch(Dispatchers.Unconfined) { auth.forced_account_switch.collect { switches += it } }

        delete_while_leaving(auth, leave = false)
        watcher.cancel()

        assertEquals(emptyList<String>(), switches)
        assertFalse(auth.session_expired.value)
    }

    @Test
    fun leaving_the_screen_during_the_key_check_sends_nothing_more() = runBlocking {
        val asked = CompletableDeferred<Unit>()
        every { session_key_store.get_password_salt() } answers { ByteArray(32) { 7 } }
        coEvery { auth_api.delete_account(any()) } throws
            org.astermail.android.api.ApiError.ValidationError(listOf("key"), code = "SECURITY_KEY_REQUIRED")
        val auth = repository()

        val caller = launch {
            auth.delete_account("current-password") {
                asked.complete(Unit)
                kotlinx.coroutines.awaitCancellation()
            }
        }
        asked.await()
        caller.cancel()
        caller.join()

        coVerify(exactly = 1) { auth_api.delete_account(any()) }
        verify(exactly = 0) { session_key_store.clear() }
    }

    @Test
    fun a_rejected_key_reads_as_a_failed_key_check() = runBlocking {
        every { session_key_store.get_password_salt() } answers { ByteArray(32) { 7 } }
        coEvery { auth_api.delete_account(any()) } answers {
            val sent = firstArg<org.astermail.android.api.auth.DeleteAccountRequest>()
            val code = if (sent.hardware_key_assertion == null) "SECURITY_KEY_REQUIRED" else "INVALID_TWO_FACTOR_CODE"
            throw org.astermail.android.api.ApiError.ValidationError(listOf("key"), code = code)
        }

        val result = repository().delete_account("current-password") {
            org.astermail.android.api.security.StepUpKeyAssertion(
                raw_id = "credential",
                response = org.astermail.android.api.auth.WebAuthnAssertionData("auth-data", "client-data", "signature"),
                challenge_token = "token",
            )
        }

        assertTrue("${result.exceptionOrNull()}", result.exceptionOrNull() is PasskeyFailedException)
        verify(exactly = 0) { session_key_store.clear() }
    }

    @Test
    fun a_failed_key_check_keeps_the_account() = runBlocking {
        every { session_key_store.get_password_salt() } answers { ByteArray(32) { 7 } }
        coEvery { auth_api.delete_account(any()) } throws
            org.astermail.android.api.ApiError.ValidationError(listOf("key"), code = "SECURITY_KEY_REQUIRED")

        val result = repository().delete_account("current-password") { throw PasskeyCancelledException() }

        assertTrue(result.exceptionOrNull() is PasskeyCancelledException)
        verify(exactly = 0) { session_key_store.clear() }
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

    private fun database_with(dao: memory_unsubscribe_info_dao): AsterDatabase = mockk(relaxed = true) {
        every { unsubscribe_info_dao() } returns dao
    }

    @Test
    fun removing_an_account_clears_only_its_mailing_list_links() = runBlocking {
        val dao = memory_unsubscribe_info_dao()
        dao.seed(account_id)
        dao.seed("other")

        repository(database = database_with(dao)).remove_stored_account("other")

        assertEquals(listOf(account_id), dao.all().map { it.account_id })
    }

    @Test
    fun signing_out_clears_the_mailing_list_links_of_that_account() = runBlocking {
        val dao = memory_unsubscribe_info_dao()
        dao.seed(account_id)
        dao.seed("other")

        val result = repository(database = database_with(dao)).logout()

        assertTrue("${result.exceptionOrNull()}", result.isSuccess)
        assertEquals(listOf("other"), dao.all().map { it.account_id })
    }

    @Test
    fun signing_out_everywhere_clears_all_mailing_list_links() = runBlocking {
        val dao = memory_unsubscribe_info_dao()
        dao.seed(account_id)
        dao.seed("other")

        val result = repository(database = database_with(dao)).logout_all()

        assertTrue("${result.exceptionOrNull()}", result.isSuccess)
        assertTrue(dao.all().isEmpty())
    }
}

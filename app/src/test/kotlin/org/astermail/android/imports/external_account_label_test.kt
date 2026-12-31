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

package org.astermail.android.imports

import android.app.Application
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
import java.util.concurrent.Executors
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.astermail.android.api.ApiError
import org.astermail.android.api.external_accounts.CreateManualAccountRequest
import org.astermail.android.api.external_accounts.ExternalAccount
import org.astermail.android.api.external_accounts.ExternalAccountsApi
import org.astermail.android.api.external_accounts.ExternalAccountListResponse
import org.astermail.android.api.external_accounts.ExternalSource
import org.astermail.android.api.external_accounts.ExternalSourcesResponse
import org.astermail.android.api.external_accounts.OAuthAuthorizeRequest
import org.astermail.android.api.external_accounts.OAuthAuthorizeResponse
import org.astermail.android.api.external_accounts.OAuthCompleteRequest
import org.astermail.android.api.external_accounts.OAuthCompleteResponse
import org.astermail.android.api.external_accounts.TriggerSyncResponse
import org.astermail.android.api.external_accounts.UpdateAccountRequest
import org.astermail.android.api.tags.CreateTagRequest
import org.astermail.android.api.tags.CreateTagResponse
import org.astermail.android.api.tags.TagItem
import org.astermail.android.api.tags.TagsApi
import org.astermail.android.api.tags.TagsListResponse
import org.astermail.android.crypto.StorageKeyGate
import org.astermail.android.storage.SessionKeyStore
import org.junit.After
import org.junit.Assert.assertEquals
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
class external_account_label_test {
    private val identity_key = "identity-key-for-tests"
    private val address = "sam@example.com"
    private val link_state = "ab".repeat(32)
    private val main_thread = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val api = mockk<ExternalAccountsApi>(relaxed = true)
    private val tags_api = mockk<TagsApi>(relaxed = true)
    private val session_keys = mockk<SessionKeyStore>(relaxed = true)
    private val tags = mutableListOf<TagItem>()
    private val created_tags = mutableListOf<CreateTagRequest>()
    private val created_accounts = mutableListOf<CreateManualAccountRequest>()
    private val updates = mutableListOf<UpdateAccountRequest>()

    private val links by lazy { PendingOAuthLinks(ApplicationProvider.getApplicationContext()) }
    private val labels by lazy { ExternalAccountLabels(api, tags_api, session_keys) }
    private val view_model by lazy {
        ExternalAccountsViewModel(
            ApplicationProvider.getApplicationContext(),
            api,
            session_keys,
            mockk(relaxed = true),
            labels,
            links,
        )
    }

    @Before
    fun set_up() {
        Dispatchers.setMain(main_thread)
        mockkObject(StorageKeyGate)
        coEvery { StorageKeyGate.await_write_key(any()) } answers { ByteArray(32) { 7 } }
        every { session_keys.get_identity_key() } returns identity_key
        every { session_keys.get_previous_keys() } returns emptyList()
        every { session_keys.public_constants_retired() } returns false
        coEvery { tags_api.list_tags(any()) } answers { TagsListResponse(tags.toList()) }
        coEvery { tags_api.create_tag(capture(created_tags)) } returns CreateTagResponse(success = true)
        coEvery { api.create_manual(capture(created_accounts)) } returns mockk(relaxed = true)
        coEvery { api.update_account(capture(updates)) } returns mockk(relaxed = true)
        coEvery { api.trigger_sync(any()) } returns TriggerSyncResponse(success = true)
        has_accounts(account("acct"))
        has_source("acct", null)
    }

    @After
    fun tear_down() {
        runBlocking { withTimeout(10_000) { view_model.viewModelScope.coroutineContext.job.cancelAndJoin() } }
        links.clear()
        unmockkAll()
        Dispatchers.resetMain()
        main_thread.close()
    }

    private fun account(token: String, email: String? = null) = ExternalAccount(
        account_token = token,
        encrypted_account_data = "data",
        account_data_nonce = "nonce",
        integrity_hash = "hash",
        is_enabled = false,
        oauth_provider = email?.let { "yahoo" },
        oauth_email = email,
    )

    private fun has_accounts(vararg accounts: ExternalAccount) {
        coEvery { api.list_accounts() } returns ExternalAccountListResponse(accounts = accounts.toList())
    }

    private fun has_source(account_token: String, tag_token: String?) {
        coEvery { api.list_sources() } returns ExternalSourcesResponse(
            listOf(ExternalSource("id", "external", account_token, tag_token)),
        )
    }

    private fun has_tag(token: String, name: String) {
        val (encrypted_name, name_nonce) = seal_tag_field(name, identity_key)
        tags += TagItem(id = token, tag_token = token, encrypted_name = encrypted_name, name_nonce = name_nonce)
    }

    private fun wait_for(ready: (ExternalAccountsUiState) -> Boolean) =
        runBlocking { withTimeout(10_000) { view_model.state.first(ready) } }

    private fun on_main(action: () -> Unit) = runBlocking { withContext(Dispatchers.Main) { action() } }

    private fun add_manual() {
        on_main {
            view_model.submit_manual_imap(
                address, "imap.example.com", 993, address, "pw", true, "smtp.example.com", 587, address, "pw",
            )
        }
        wait_for { it.manual_success }
    }

    private fun edit(): Boolean {
        val result = CompletableDeferred<Boolean>()
        on_main {
            view_model.submit_update(
                account_token = "acct",
                email = address,
                host = "imap.example.com",
                port = 993,
                username = address,
                password = "pw",
                use_tls = true,
                smtp_host = "smtp.example.com",
                smtp_port = 587,
                smtp_username = address,
                smtp_password = "pw",
            ) { result.complete(it) }
        }
        return runBlocking { withTimeout(10_000) { result.await() } }
    }

    private fun created_name(): String? =
        created_tags.single().let { open_tag_field(it.encrypted_name, it.name_nonce, listOf(identity_key)) }

    @Test
    fun a_manual_account_gets_its_own_label() {
        add_manual()
        assertNotNull(created_accounts.single().tag_token)
        assertEquals(created_accounts.single().tag_token, created_tags.single().tag_token)
        assertEquals(address, created_name())
    }

    @Test
    fun a_manual_account_reuses_the_label_with_its_name() {
        has_tag("existing", "Sam@Example.com")
        add_manual()
        assertEquals("existing", created_accounts.single().tag_token)
        assertTrue(created_tags.isEmpty())
    }

    @Test
    fun a_label_failure_does_not_undo_the_account() {
        coEvery { tags_api.create_tag(any()) } throws ApiError.RateLimited()
        add_manual()
        assertNull(view_model.state.value.error)
    }

    @Test
    fun a_refused_first_sync_does_not_follow_a_saved_account_with_an_error() {
        val refusal = CompletableDeferred<Unit>()
        coEvery { api.trigger_sync(any()) } coAnswers {
            refusal.await()
            throw ApiError.RateLimited()
        }
        add_manual()
        wait_for { it.syncing_tokens.isNotEmpty() }
        refusal.complete(Unit)
        assertNull(wait_for { it.syncing_tokens.isEmpty() }.error)
    }

    @Test
    fun editing_keeps_the_label_an_account_has() {
        has_source("acct", "kept")
        assertTrue(edit())
        assertEquals("kept", updates.single().tag_token)
        assertTrue(created_tags.isEmpty())
    }

    @Test
    fun editing_gives_a_label_to_an_account_without_one() {
        assertTrue(edit())
        assertNotNull(updates.single().tag_token)
        assertEquals(updates.single().tag_token, created_tags.single().tag_token)
    }

    @Test
    fun editing_stops_when_the_current_label_is_unknown() {
        coEvery { api.list_sources() } throws ApiError.RateLimited()
        edit()
        assertTrue(updates.isEmpty())
    }

    @Test
    fun finds_accounts_without_a_visible_label() = runBlocking {
        val accounts = listOf(account("a"), account("b"), account("c"), account("d"))
        has_tag("AQI=", "one")
        coEvery { api.list_sources() } returns ExternalSourcesResponse(
            listOf(
                ExternalSource("1", "external", "a", "\\x0102"),
                ExternalSource("2", "external", "b", null),
                ExternalSource("3", "external", "c", "gone"),
            ),
        )
        assertEquals(setOf("b", "c"), labels.accounts_without_label(accounts))
    }

    @Test
    fun an_existing_account_can_be_given_a_label_without_touching_its_settings() = runBlocking {
        labels.ensure(account("acct"), address)
        val update = updates.single()
        assertEquals(created_tags.single().tag_token, update.tag_token)
        assertEquals(false, update.is_enabled)
        assertNull(update.credentials)
        assertEquals("data", update.encrypted_account_data)
    }

    @Test
    fun provider_sign_in_asks_to_return_to_the_app_with_a_label() {
        val requests = mutableListOf<OAuthAuthorizeRequest>()
        coEvery { api.start_oauth(capture(requests)) } returns
            OAuthAuthorizeResponse("https://api.login.yahoo.com/oauth2/request_auth?state=$link_state")
        on_main { view_model.start_oauth("yahoo") }
        wait_for { it.authorize_url != null }
        assertEquals("aster://oauth/callback", requests.single().return_to)
        assertNotNull(requests.single().tag_token)
        assertEquals(requests.single().account_token, links.find(link_state)?.account_token)
    }

    @Test
    fun a_returned_sign_in_links_the_account_and_creates_its_label() {
        links.expect(pending_oauth_link(link_state, "yahoo", "new", Long.MAX_VALUE))
        has_accounts(account("new", address))
        has_source("new", "from-sign-in")
        coEvery { api.complete_oauth(any()) } returns OAuthCompleteResponse(success = true, provider = "yahoo")
        on_main { view_model.finish_oauth(oauth_return(link_state, code = "code")) }
        wait_for { it.oauth_connected == 1 && it.connecting_provider == null }
        coVerify(exactly = 1) { api.complete_oauth(OAuthCompleteRequest(link_state, "code")) }
        assertEquals("from-sign-in", created_tags.single().tag_token)
        assertEquals(address, created_name())
        assertNull(view_model.state.value.error)
    }

    @Test
    fun a_new_mail_only_sign_in_skips_older_mail_before_the_first_sync() {
        links.expect(pending_oauth_link(link_state, "yahoo", "new", Long.MAX_VALUE, only_new = true))
        assertEquals(true, links.find(link_state)?.only_new)
        has_accounts(account("new", address))
        coEvery { api.complete_oauth(any()) } returns OAuthCompleteResponse(success = true, provider = "yahoo")
        coEvery { api.get_sync_settings("new") } returns mockk(relaxed = true)
        coEvery { api.update_sync_settings(any()) } returns mockk { every { success } returns true }
        coEvery { api.list_oauth_folders("new") } returns mockk {
            every { folders } returns listOf(
                mockk {
                    every { excluded } returns false
                    every { name } returns "INBOX"
                },
            )
        }
        coEvery { api.save_folder_mapping(any()) } returns mockk { every { success } returns true }
        on_main { view_model.finish_oauth(oauth_return(link_state, code = "code")) }
        wait_for { it.oauth_connected == 1 && it.connecting_provider == null }
        coVerify(timeout = 5_000) { api.trigger_sync(any()) }
        coVerifyOrder {
            api.update_sync_settings(match { it.sync_since_date != null })
            api.save_folder_mapping(match { it.selected_folders == listOf("INBOX") })
            api.trigger_sync(any())
        }
        assertNull(view_model.state.value.error)
    }

    @Test
    fun a_new_mail_only_sign_in_does_not_import_older_mail_when_the_choice_cannot_be_saved() {
        links.expect(pending_oauth_link(link_state, "yahoo", "new", Long.MAX_VALUE, only_new = true))
        has_accounts(account("new", address))
        coEvery { api.complete_oauth(any()) } returns OAuthCompleteResponse(success = true, provider = "yahoo")
        coEvery { api.get_sync_settings("new") } throws java.io.IOException("offline")
        on_main { view_model.finish_oauth(oauth_return(link_state, code = "code")) }
        assertEquals(ExternalAccountsError.UPDATE_FAILED, wait_for { it.error != null }.error)
        coVerify(exactly = 0) { api.trigger_sync(any()) }
    }

    @Test
    fun a_refused_first_sync_does_not_follow_a_successful_sign_in_with_an_error() {
        val refusal = CompletableDeferred<Unit>()
        links.expect(pending_oauth_link(link_state, "yahoo", "new", Long.MAX_VALUE))
        has_accounts(account("new", address))
        coEvery { api.complete_oauth(any()) } returns OAuthCompleteResponse(success = true, provider = "yahoo")
        coEvery { api.trigger_sync(any()) } coAnswers {
            refusal.await()
            throw ApiError.RateLimited()
        }
        on_main { view_model.finish_oauth(oauth_return(link_state, code = "code")) }
        wait_for { it.oauth_connected == 1 && it.connecting_provider == null && "new" in it.syncing_tokens }
        refusal.complete(Unit)
        assertNull(wait_for { "new" !in it.syncing_tokens }.error)
    }

    @Test
    fun a_refused_sync_someone_asked_for_is_still_shown() {
        coEvery { api.trigger_sync(any()) } throws ApiError.RateLimited()
        on_main { view_model.trigger_sync("acct") }
        assertEquals(ExternalAccountsError.SYNC_FAILED, wait_for { it.error != null }.error)
    }

    @Test
    fun a_lost_reply_still_counts_when_the_account_was_added() {
        links.expect(pending_oauth_link(link_state, "yahoo", "new", Long.MAX_VALUE))
        has_accounts(account("new", address))
        coEvery { api.complete_oauth(any()) } throws java.io.IOException("reset")
        on_main { view_model.finish_oauth(oauth_return(link_state, code = "code")) }
        val state = wait_for { (it.oauth_connected == 1 && it.connecting_provider == null) || it.error != null }
        assertEquals(1, state.oauth_connected)
        assertNull(state.error)
    }

    @Test
    fun a_lost_reply_is_a_failure_when_no_account_was_added() {
        links.expect(pending_oauth_link(link_state, "yahoo", "new", Long.MAX_VALUE))
        coEvery { api.complete_oauth(any()) } throws java.io.IOException("reset")
        on_main { view_model.finish_oauth(oauth_return(link_state, code = "code")) }
        assertEquals(ExternalAccountsError.OAUTH_NOT_CONNECTED, wait_for { it.error != null }.error)
    }

    @Test
    fun a_failed_sign_in_says_why() {
        links.expect(pending_oauth_link(link_state, "yahoo", "new", Long.MAX_VALUE))
        coEvery { api.complete_oauth(any()) } throws ApiError.ForbiddenError("nope", "OAUTH_WRONG_ACCOUNT")
        on_main { view_model.finish_oauth(oauth_return(link_state, code = "code")) }
        val state = wait_for { it.error != null }
        assertEquals(ExternalAccountsError.OAUTH_WRONG_ACCOUNT, state.error)
        assertEquals(0, state.oauth_connected)
    }

    @Test
    fun a_sign_in_this_app_did_not_start_is_ignored() {
        on_main { view_model.finish_oauth(oauth_return(link_state, code = "code")) }
        coVerify(exactly = 0) { api.complete_oauth(any()) }
        assertNull(view_model.state.value.error)
    }
}

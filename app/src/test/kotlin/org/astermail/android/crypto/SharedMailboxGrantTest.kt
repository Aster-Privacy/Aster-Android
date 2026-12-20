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

package org.astermail.android.crypto

import io.mockk.coEvery
import io.mockk.mockk
import java.util.Base64
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.astermail.android.api.family.FamilyApi
import org.astermail.android.api.family.ListSharedMailboxesResponse
import org.astermail.android.api.family.SharedMailboxInfo
import org.astermail.android.api.family.SharedMailboxMyGrant
import org.astermail.android.api.keys.KeysApi
import org.astermail.android.api.keys.PublicKeyResponse
import org.astermail.android.mail.ExternalKeyPinRead
import org.astermail.android.mail.ExternalKeyPinSource
import org.astermail.android.shared_mailbox.SharedGrantReview
import org.astermail.android.shared_mailbox.SharedMailboxOpenFailure
import org.astermail.android.shared_mailbox.SharedMailboxesViewModel
import org.astermail.android.shared_mailbox.is_self_grant
import org.astermail.android.storage.SessionKeyStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedMailboxGrantTest {

    private val passphrase = "pass".toCharArray()
    private val member = PgpKeyGenerator.generate("member", "member@astermail.org", passphrase)
    private val owner = PgpKeyGenerator.generate("owner", "owner@astermail.org", passphrase)
    private val stranger = PgpKeyGenerator.generate("stranger", "stranger@astermail.org", passphrase)

    private val valid_json =
        """{"v":1,"mailbox_user_id":"mb-1","email":"Team@astermail.org","login_secret":"s3cret"}"""

    private fun wrap(
        json: String,
        to: PgpKeyPairResult = member,
        signer: PgpKeyPairResult = owner,
    ): String {
        val armored = PgpEncryptor.encrypt_and_sign(
            json,
            listOf(to.armored_public_key),
            signer.armored_private_key,
            passphrase,
        )!!
        return Base64.getEncoder().encodeToString(armored.toByteArray(Charsets.UTF_8))
    }

    private fun open(
        wrapped: String,
        id: String = "mb-1",
        granter_public_key: String? = owner.armored_public_key,
        is_self_grant: Boolean = false,
    ) = SharedMailboxGrant.open(
        wrapped_grant = wrapped,
        mailbox_email = "team@astermail.org",
        mailbox_user_id = id,
        own_private_keys = listOf(member.armored_private_key),
        passphrase = passphrase,
        granter_public_key = granter_public_key,
        is_self_grant = is_self_grant,
    )

    private fun failed(reason: SharedMailboxGrantFailure) = SharedMailboxGrantResult.Failed(reason)

    @Test
    fun opens_a_grant_signed_by_the_granter() {
        assertEquals(SharedMailboxGrantResult.Opened("s3cret"), open(wrap(valid_json)))
    }

    @Test
    fun rejects_a_grant_signed_by_someone_other_than_the_granter() {
        val wrapped = wrap(valid_json, signer = stranger)
        assertEquals(failed(SharedMailboxGrantFailure.UNVERIFIED), open(wrapped))
    }

    @Test
    fun rejects_a_grant_when_the_granter_key_is_unavailable() {
        assertEquals(
            failed(SharedMailboxGrantFailure.UNVERIFIED),
            open(wrap(valid_json), granter_public_key = null),
        )
    }

    @Test
    fun rejects_an_unsigned_grant_from_another_member() {
        val armored = PgpEncryptor.encrypt_to_keys(valid_json, listOf(member.armored_public_key))!!
        val wrapped = Base64.getEncoder().encodeToString(armored.toByteArray(Charsets.UTF_8))
        assertEquals(failed(SharedMailboxGrantFailure.UNVERIFIED), open(wrapped))
    }

    @Test
    fun accepts_a_self_grant_signed_with_own_keys() {
        val wrapped = wrap(valid_json, signer = member)
        assertEquals(
            SharedMailboxGrantResult.Opened("s3cret"),
            open(wrapped, granter_public_key = member.armored_public_key, is_self_grant = true),
        )
    }

    @Test
    fun self_grants_use_the_members_own_signing_keys() {
        val wrapped = wrap(valid_json, signer = stranger)
        assertEquals(
            failed(SharedMailboxGrantFailure.UNVERIFIED),
            open(wrapped, granter_public_key = null, is_self_grant = true),
        )
        assertEquals(
            failed(SharedMailboxGrantFailure.UNVERIFIED),
            open(wrapped, granter_public_key = stranger.armored_public_key, is_self_grant = true),
        )
        val other_mailbox = wrap(
            """{"v":1,"mailbox_user_id":"mb-1","email":"other@astermail.org","login_secret":"s3cret"}""",
            signer = member,
        )
        assertEquals(
            failed(SharedMailboxGrantFailure.WRONG_MAILBOX),
            open(other_mailbox, granter_public_key = null, is_self_grant = true),
        )
    }

    @Test
    fun rejects_a_grant_for_another_mailbox() {
        val wrapped = wrap("""{"v":1,"mailbox_user_id":"mb-9","email":"team@astermail.org","login_secret":"s3cret"}""")
        assertEquals(failed(SharedMailboxGrantFailure.WRONG_MAILBOX), open(wrapped))
    }

    @Test
    fun opens_a_pending_grant_only_for_the_matching_address() {
        val pending = wrap("""{"v":1,"mailbox_user_id":"pending","email":"team@astermail.org","login_secret":"s3cret"}""")
        assertEquals(SharedMailboxGrantResult.Opened("s3cret"), open(pending))
        val pending_elsewhere = wrap(
            """{"v":1,"mailbox_user_id":"pending","email":"other@astermail.org","login_secret":"s3cret"}""",
        )
        assertEquals(failed(SharedMailboxGrantFailure.WRONG_MAILBOX), open(pending_elsewhere))
    }

    @Test
    fun rejects_malformed_payloads() {
        assertEquals(
            failed(SharedMailboxGrantFailure.UNREADABLE),
            open(wrap("""{"v":2,"mailbox_user_id":"mb-1","email":"team@astermail.org","login_secret":"s3cret"}""")),
        )
        assertEquals(
            failed(SharedMailboxGrantFailure.UNREADABLE),
            open(wrap("""{"v":1,"mailbox_user_id":"mb-1","email":"team@astermail.org","login_secret":""}""")),
        )
    }

    @Test
    fun reports_unreadable_grants() {
        val for_someone_else = wrap(valid_json, to = stranger)
        assertEquals(failed(SharedMailboxGrantFailure.UNREADABLE), open(for_someone_else))
        assertTrue(open("not base64 !!") is SharedMailboxGrantResult.Failed)
    }

    @Test
    fun detects_self_grants_by_id_or_address() {
        val grant = SharedMailboxMyGrant(
            wrapped_grant = "x",
            granted_by = "user-1",
            granted_by_username = "owner",
            granted_by_email_domain = "astermail.org",
        )
        assertTrue(is_self_grant(grant, "owner@astermail.org", "user-1", null))
        assertTrue(is_self_grant(grant, "owner@astermail.org", "user-2", "Owner@astermail.org"))
        assertFalse(is_self_grant(grant, "owner@astermail.org", "user-2", "member@astermail.org"))
        assertFalse(is_self_grant(grant.copy(granted_by = ""), "owner@astermail.org", "", null))
    }

    private class Pins : ExternalKeyPinSource {
        val saved = mutableMapOf<Pair<String, String>, String>()
        var readable = true
        var writable = true

        override fun read(account_id: String, email: String) =
            ExternalKeyPinRead(readable, saved[account_id to email])

        override fun pin(account_id: String, email: String, fingerprint: String): Boolean {
            if (!writable) return false
            saved[account_id to email] = fingerprint
            return true
        }
    }

    private val pins = Pins()
    private val session = SessionKeyStore()
    private val opened = mutableListOf<String>()

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun review_test(block: suspend CoroutineScope.() -> Unit) {
        Dispatchers.setMain(Dispatchers.Unconfined)
        try {
            session.put_user_id("viewer")
            session.put_user_email("member@astermail.org")
            session.put_identity_key(member.armored_private_key)
            session.put_passphrase(String(passphrase).toByteArray())
            runBlocking { withTimeout(20_000, block) }
        } finally {
            Dispatchers.resetMain()
        }
    }

    private fun mailbox(
        key: PgpKeyPairResult = owner,
        wrapped: String = wrap(valid_json, signer = key),
    ): SharedMailboxesViewModel {
        val info = SharedMailboxInfo(
            id = "shared",
            mailbox_user_id = "mb-1",
            username = "team",
            email_domain = "astermail.org",
            my_grant = SharedMailboxMyGrant(
                wrapped_grant = wrapped,
                granted_by = "owner-id",
                granted_by_username = "owner",
                granted_by_email_domain = "astermail.org",
            ),
        )
        val family = mockk<FamilyApi>()
        coEvery { family.list_shared_mailboxes() } returns ListSharedMailboxesResponse(listOf(info))
        val keys = mockk<KeysApi>()
        coEvery { keys.get_recipient_public_key("owner", "owner@astermail.org") } returns
            PublicKeyResponse("owner", key.armored_public_key)
        return SharedMailboxesViewModel(family, session, keys, pins)
    }

    private suspend fun SharedMailboxesViewModel.start_open() {
        val info = state.first { !it.is_loading }.mailboxes.single()
        open(info) { email, _ -> opened.add(email) }
    }

    private suspend fun SharedMailboxesViewModel.prompt(): SharedGrantReview =
        requireNotNull(state.first { it.review != null }.review)

    @Test
    fun first_review_waits_for_acceptance_then_remembers_the_choice() = review_test {
        val vm = mailbox()
        val task = launch { vm.start_open() }
        val first = vm.prompt()
        assertEquals("team@astermail.org", first.mailbox)
        assertEquals("owner@astermail.org", first.granter)
        assertEquals(owner.fingerprint, first.fingerprint)
        assertEquals(null, first.previous)
        assertTrue(opened.isEmpty())
        assertTrue(pins.saved.isEmpty())
        first.respond(true)
        task.join()
        assertEquals(listOf("team@astermail.org"), opened)
        mailbox().start_open()
        assertEquals(2, opened.size)
        assertEquals(owner.fingerprint, pins.saved.values.single())
    }

    @Test
    fun changing_the_key_needs_a_new_choice_and_can_be_declined() = review_test {
        val first = mailbox()
        val task = launch { first.start_open() }
        first.prompt().respond(true)
        task.join()
        val changed = mailbox(stranger)
        val request = launch { changed.start_open() }
        val prompt = changed.prompt()
        assertEquals(owner.fingerprint, prompt.previous)
        assertEquals(stranger.fingerprint, prompt.fingerprint)
        prompt.respond(false)
        prompt.respond(true)
        request.join()
        assertEquals(1, opened.size)
        assertEquals(owner.fingerprint, pins.saved.values.single())
        val next = launch { changed.start_open() }
        changed.prompt().respond(true)
        next.join()
        assertEquals(2, opened.size)
        assertEquals(stranger.fingerprint, pins.saved.values.single())
    }

    @Test
    fun leaving_the_screen_discards_the_old_choice() = review_test {
        val vm = mailbox()
        val task = launch { vm.start_open() }
        val prompt = vm.prompt()
        task.cancelAndJoin()
        prompt.respond(true)
        assertEquals(null, vm.state.value.review)
        assertFalse(vm.state.value.opening)
        assertTrue(pins.saved.isEmpty())
        assertTrue(opened.isEmpty())
    }

    @Test
    fun the_choice_is_scoped_to_the_viewer_and_session() = review_test {
        val first = mailbox()
        val task = launch { first.start_open() }
        first.prompt().respond(true)
        task.join()
        session.put_user_id("other")
        val second = mailbox()
        val request = launch { second.start_open() }
        val prompt = second.prompt()
        assertEquals(null, prompt.previous)
        session.put_user_id("viewer")
        session.put_user_id("other")
        prompt.respond(true)
        request.join()
        assertEquals(1, pins.saved.size)
        assertEquals(1, opened.size)
    }

    @Test
    fun incorrect_grants_leave_the_mailbox_closed_without_asking() = review_test {
        val wrong = mailbox(wrapped = wrap(valid_json.replace("mb-1", "mb-2")))
        wrong.start_open()
        assertEquals(SharedMailboxOpenFailure.WRONG_MAILBOX, wrong.state.value.open_failure)
        val invalid = mailbox(wrapped = wrap(valid_json, signer = stranger))
        invalid.start_open()
        assertEquals(SharedMailboxOpenFailure.UNREADABLE, invalid.state.value.open_failure)
        assertTrue(pins.saved.isEmpty())
        assertTrue(opened.isEmpty())
    }

    @Test
    fun unavailable_storage_keeps_the_mailbox_closed() = review_test {
        val vm = mailbox()
        pins.readable = false
        vm.start_open()
        assertEquals(SharedMailboxOpenFailure.UNREADABLE, vm.state.value.open_failure)
        pins.readable = true
        pins.writable = false
        val task = launch { vm.start_open() }
        vm.prompt().respond(true)
        task.join()
        assertEquals(SharedMailboxOpenFailure.UNREADABLE, vm.state.value.open_failure)
        assertTrue(opened.isEmpty())
    }
}

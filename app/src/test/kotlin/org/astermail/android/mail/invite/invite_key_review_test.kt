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


package org.astermail.android.mail.invite

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import androidx.lifecycle.viewModelScope
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.astermail.android.mail.MailRepository
import org.astermail.android.mail.invite.invite_test_data.self
import org.astermail.android.mail.ratchet.AccountKeyReviewException
import org.astermail.android.storage.SessionKeyStore
import org.astermail.android.ui.mail.MessageAttachment
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class invite_key_review_test {
    private val organizer = "boss@astermail.org"
    private val fingerprint = "A1B2".repeat(10)
    private val repository = mockk<MailRepository>(relaxed = true)
    private val calendar = mockk<invite_calendar_service>(relaxed = true)
    private val session = mockk<SessionKeyStore>(relaxed = true)
    private val context = mockk<Context>(relaxed = true)
    private lateinit var card: invite_card_view_model

    @Before
    fun setup() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        mockkStatic(Base64::class)
        every { Base64.encodeToString(any(), any()) } answers {
            java.util.Base64.getEncoder().encodeToString(firstArg())
        }
        every { context.getSharedPreferences(any(), any()) } returns mockk<SharedPreferences>(relaxed = true)
        every { context.getString(any()) } returns "text"
        every { context.getString(any(), *anyVararg()) } returns "text"
        every { session.get_user_id() } returns "user_1"
        coEvery { calendar.calendar_available() } returns false
        val attachment = MessageAttachment("a1", "invite.ics", "text/calendar; method=REQUEST", 900L)
        coEvery { repository.download_attachment(any(), any(), any()) } returns Result.success(
            attachment to invite_test_data.request_ics(organizer = organizer).toByteArray(),
        )
        card = invite_card_view_model(calendar, repository, session, context)
        card.set_identity(
            invite_identity_context(
                self,
                "Me",
                listOf(invite_sender_option(self, "primary")),
                invite_own_addresses(listOf(self)),
                false,
            ),
        )
        card.load(
            invite_card_input(
                email_id = "m1",
                sender_email = organizer,
                body = "",
                html = null,
                attachments = listOf(attachment),
                item_type = "received",
                is_external = false,
                system_origin = false,
                dmarc_result = null,
                timestamp = 1L,
                sender_identity_mismatch = false,
                e2e_verified = true,
            ),
        )
        wait_for { it.load == invite_load_state.ready }
    }

    @After
    fun teardown() {
        runBlocking { card.viewModelScope.coroutineContext.job.cancelAndJoin() }
        unmockkStatic(Base64::class)
        Dispatchers.resetMain()
    }

    private fun wait_for(check: (invite_card_state) -> Boolean): invite_card_state = runBlocking {
        withTimeout(10_000) { card.state.first(check) }
    }

    private fun answer_sends(results: List<Result<org.astermail.android.api.send.SimpleSendResponse>>) {
        coEvery {
            repository.send_email(
                to = any(),
                subject = any(),
                body_html = any(),
                sender_email = any(),
                sender_display_name = any(),
                attachments = any(),
                sender_alias_hash = any(),
            )
        } returnsMany results
    }

    private fun held() = Result.failure<org.astermail.android.api.send.SimpleSendResponse>(
        IllegalStateException("held", AccountKeyReviewException(organizer, fingerprint)),
    )

    private fun accepted() = Result.success(
        org.astermail.android.api.send.SimpleSendResponse(success = true, message = "ok", mail_item_id = "s1"),
    )

    @Test
    fun a_held_reply_shows_the_key_and_goes_out_after_one_approval() {
        answer_sends(listOf(held(), accepted()))
        coEvery { repository.approve_account_key(any(), any(), any()) } returns true

        card.respond(attendee_response.accepted, confirmed = true)

        assertEquals(invite_key_review("user_1", organizer, fingerprint), wait_for { it.key_review != null }.key_review)
        card.approve_reviewed_key()

        assertNull(wait_for { it.stored_answer?.response == attendee_response.accepted }.key_review)
        coVerify(exactly = 1) { repository.approve_account_key("user_1", organizer, fingerprint) }
    }

    @Test
    fun closing_the_review_sends_and_approves_nothing() {
        answer_sends(listOf(held(), accepted()))

        card.respond(attendee_response.accepted, confirmed = true)
        wait_for { it.key_review != null }
        card.close_key_review()

        assertNull(card.state.value.key_review)
        assertNull(card.state.value.stored_answer)
        coVerify(exactly = 0) { repository.approve_account_key(any(), any(), any()) }
    }
}

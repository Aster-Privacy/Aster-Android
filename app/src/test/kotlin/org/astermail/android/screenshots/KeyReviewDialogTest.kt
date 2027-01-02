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

package org.astermail.android.screenshots

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dagger.hilt.internal.GeneratedComponent
import dagger.hilt.internal.GeneratedComponentManager
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import org.astermail.android.design.AsterTheme
import org.astermail.android.mail.FailedSendNotice
import org.astermail.android.mail.MailViewModel
import org.astermail.android.mail.MailRepository
import org.astermail.android.mail.SendFailureReason
import org.astermail.android.mail.ratchet.AccountKeyReviewKind
import org.astermail.android.mail.safety.SafetyNumberRepository
import org.astermail.android.ui.mail.failed_send_dialog
import org.astermail.android.ui.safety.SafetyNumberDeps
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

class KeyReviewTestApplication : Application(), GeneratedComponentManager<Any> {
    private val component = object : GeneratedComponent, SafetyNumberDeps {
        private val safety_numbers = mockk<SafetyNumberRepository>(relaxed = true).also {
            every { it.revision } returns MutableStateFlow(0L)
        }

        override fun safety_number_repository(): SafetyNumberRepository = safety_numbers
        override fun mail_repository(): MailRepository = mockk(relaxed = true)
    }

    override fun generatedComponent(): Any = component
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = KeyReviewTestApplication::class, qualifiers = "w411dp-h891dp-xxhdpi")
class KeyReviewDialogTest {

    @get:Rule
    val compose = createComposeRule()

    private val contact = "jane@astermail.org"
    private val fingerprint = "88b0a8a61c2d4e5f60718293a4b5c6d7e8f90a1b"
    private val mail_vm = mockk<MailViewModel>(relaxed = true)

    @Before
    fun setup() {
        every { mail_vm.send_problem } returns MutableStateFlow(true)
        every { mail_vm.failed_send_count } returns MutableStateFlow(1)
        every { mail_vm.identity_changes } returns MutableStateFlow(emptyList())
        every { mail_vm.failed_send_notice } returns MutableStateFlow(notice())
    }

    private fun notice(kind: AccountKeyReviewKind = AccountKeyReviewKind.UNCONFIRMED) =
        FailedSendNotice(
            id = "send_1",
            subject = "Lunch on Friday",
            recipients = listOf(contact),
            reason = SendFailureReason.KEY_REVIEW,
            more_count = 0,
            held_recipients = listOf(contact),
            review_fingerprint = fingerprint,
            account = "user_1",
            review_kind = kind,
        )

    private fun show(dark: Boolean = false) {
        compose.setContent { AsterTheme(use_dark_theme = dark) { failed_send_dialog(mail_vm) } }
        compose.waitForIdle()
    }

    @Test
    fun `trusting the key sends the same message with the key that was shown`() {
        show()
        compose.onNodeWithText("88B0 A8A6 1C2D", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Lunch on Friday", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Trust key").performClick()
        verify(exactly = 1) { mail_vm.approve_account_key_and_retry("send_1", "user_1", contact, fingerprint) }
        verify(exactly = 0) { mail_vm.discard_failed_send(any()) }
    }

    @Test
    fun `not now keeps the message`() {
        show()
        compose.onNodeWithText("Not now").performClick()
        verify(exactly = 1) { mail_vm.dismiss_failed_send("send_1") }
        verify(exactly = 0) { mail_vm.discard_failed_send(any()) }
        compose.onNodeWithText("Discard").assertDoesNotExist()
    }

    @Test
    fun `the fingerprint stands on its own line`() {
        show()
        val shown = fingerprint.uppercase().chunked(4).joinToString(" ")
        compose.onNodeWithText("\n\u2066$shown\u2069\n", substring = true).assertIsDisplayed()
    }

    @Test
    fun `a first file is shown as a first check`() {
        every { mail_vm.failed_send_notice } returns MutableStateFlow(notice(AccountKeyReviewKind.FIRST_FILE))
        show()
        compose.onNodeWithText("Sending files for the first time").assertIsDisplayed()
        compose.onNodeWithText("You haven't sent files to $contact", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Encryption key not confirmed").assertDoesNotExist()
        compose.onNodeWithText("Trust key").assertIsDisplayed()
    }

    @Test
    fun `a contact from before the update is shown a neutral check`() {
        every { mail_vm.failed_send_notice } returns MutableStateFlow(notice(AccountKeyReviewKind.EARLIER_CONTACT))
        show()
        compose.onNodeWithText("Check the key before you send files").assertIsDisplayed()
        compose.onNodeWithText("To check the encryption key for $contact", substring = true).assertIsDisplayed()
        compose.onNodeWithText("88B0 A8A6 1C2D", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Encryption key not confirmed").assertDoesNotExist()
        compose.onNodeWithText("Sending files for the first time").assertDoesNotExist()
        compose.onNodeWithText("Trust key").assertIsDisplayed()
    }
}

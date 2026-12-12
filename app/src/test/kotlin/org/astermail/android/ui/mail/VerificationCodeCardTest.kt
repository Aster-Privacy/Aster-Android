// Aster Mail - Privacy-first encrypted email
// Copyright (C) 2026 Aster Privacy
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

package org.astermail.android.ui.mail

import org.astermail.android.security.PhishingLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VerificationCodeCardTest {

    private fun message(
        body: String = "Use 482913 to finish signing in. It expires in 10 minutes.",
        sender_email: String = "no-reply@service.example",
        item_type: String = "received",
        send_status: String? = null,
        is_undecryptable: Boolean = false,
        is_body_pending: Boolean = false,
    ) = ThreadMessage(
        id = "m1",
        sender_name = "Service",
        sender_email = sender_email,
        to_label = "me@aster.cx",
        timestamp = 0L,
        body = body,
        item_type = item_type,
        send_status = send_status,
        is_undecryptable = is_undecryptable,
        is_body_pending = is_body_pending,
    )

    private fun value(
        msg: ThreadMessage = message(),
        subject: String = "Your sign-in code",
        enabled: Boolean = true,
        is_own_message: Boolean = false,
        phishing_level: PhishingLevel? = PhishingLevel.safe,
        sender_failed_auth: Boolean = false,
    ) = code_card_value(subject, msg, enabled, is_own_message, phishing_level, sender_failed_auth)

    @Test
    fun `a safe received code is shown`() {
        assertEquals("482913", value())
    }

    @Test
    fun `spam hides the code`() {
        assertNull(value(enabled = false))
    }

    @Test
    fun `your own message hides the code`() {
        assertNull(value(is_own_message = true))
    }

    @Test
    fun `suspicious and dangerous mail hide the code`() {
        assertNull(value(phishing_level = PhishingLevel.suspicious))
        assertNull(value(phishing_level = PhishingLevel.dangerous))
    }

    @Test
    fun `the code waits for the phishing check`() {
        assertNull(value(phishing_level = null))
    }

    @Test
    fun `failed sender authentication hides the code`() {
        assertNull(value(sender_failed_auth = true))
    }

    @Test
    fun `sent and pending mail hide the code`() {
        assertNull(value(msg = message(item_type = "sent")))
        assertNull(value(msg = message(send_status = "sending")))
    }

    @Test
    fun `unreadable or loading bodies hide the code`() {
        assertNull(value(msg = message(is_undecryptable = true)))
        assertNull(value(msg = message(is_body_pending = true)))
    }

    @Test
    fun `mail without a code shows nothing`() {
        assertNull(value(msg = message(body = "See you at lunch on Friday.")))
    }

    @Test
    fun `a code a person mentions in everyday mail shows nothing`() {
        val personal = message(
            body = "Hi! The gate code is 4821 and your code for the lockbox is 7390. See you soon.",
            sender_email = "sam@example.com",
        )
        assertNull(value(msg = personal, subject = "Friday visit"))
        assertNull(value(msg = personal, subject = ""))
    }

    @Test
    fun `a person sending a code with a code subject is shown`() {
        val msg = message(body = "Your verification code is 482913.", sender_email = "sam@example.com")
        assertEquals("482913", value(msg = msg, subject = "Your verification code"))
    }

    @Test
    fun `an automated sender is shown without a code subject`() {
        val msg = message(body = "Your verification code is 482913.")
        assertEquals("482913", value(msg = msg, subject = "Welcome"))
    }

    @Test
    fun `a promo code subject is not intent`() {
        val msg = message(body = "Your code is 4821.", sender_email = "hello@shop.example")
        assertNull(value(msg = msg, subject = "Your promo code inside"))
    }

    @Test
    fun `a user number before the code does not replace the code`() {
        val msg = message(
            body = "Dear User 87109272,\nYour verification code is: 547279",
            sender_email = "security@nameslink.com",
        )
        assertEquals("547279", value(msg = msg, subject = "[NamesLink] Dear User, Please check your code"))
    }
}

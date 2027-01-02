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

package org.astermail.android

import android.content.Context
import io.mockk.every
import io.mockk.mockk
import org.astermail.android.mail.ratchet.RecipientKeyMissingException
import org.astermail.android.mail.ratchet.RecipientLookupUnavailableException
import org.astermail.android.mail.ratchet.RecipientRouteUnconfirmedException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RecipientRouteErrorTextTest {
    private val context = mockk<Context>(relaxed = true) {
        every { getString(R.string.route_change_notice, "a@example.com, b@example.com") } returns "route changed"
        every { getString(R.string.recipient_lookup_unavailable, "a@example.com") } returns "lookup failed"
        every { getString(R.string.recipient_key_unconfirmed, "a@example.com") } returns "key not checked"
    }

    @Test
    fun an_unconfirmed_route_names_every_recipient() {
        val error = RecipientRouteUnconfirmedException(listOf("a@example.com", "b@example.com"))

        assertEquals("route changed", localized_api_error(context, error, "fallback"))
        assertEquals("route changed", localized_api_error(context, RuntimeException(error), "fallback"))
    }

    @Test
    fun a_failed_lookup_names_the_recipient() {
        val error = RecipientLookupUnavailableException("a@example.com", java.io.IOException("offline"))

        assertEquals("lookup failed", localized_api_error(context, error, "fallback"))
        assertEquals("lookup failed", localized_api_error(context, RuntimeException(error), "fallback"))
    }

    @Test
    fun a_contact_without_a_key_to_review_names_the_recipient() {
        val error = RecipientKeyMissingException("a@example.com")

        assertEquals("key not checked", localized_api_error(context, error, "fallback"))
        assertEquals("key not checked", localized_api_error(context, RuntimeException(error), "fallback"))
    }

    @Test
    fun `a waiting comparison names the contact`() {
        val context = mockk<Context>()
        every { context.getString(R.string.outbox_failed_reason_compare, "friend@astermail.org") } returns "compare first"
        val error = IllegalStateException(
            "held",
            org.astermail.android.mail.ratchet.RecipientComparisonRequiredException("friend@astermail.org"),
        )

        assertEquals("compare first", localized_api_error(context, error, "fallback"))
        assertEquals("friend@astermail.org", org.astermail.android.mail.comparison_contact_of(error))
    }

    @Test
    fun other_errors_have_no_recipient_text() {
        assertNull(recipient_route_error_text(context, RecipientLookupUnavailableException(null)))
        assertNull(recipient_route_error_text(context, RecipientLookupUnavailableException(" ")))
        assertNull(recipient_route_error_text(context, IllegalStateException("other")))
    }
}

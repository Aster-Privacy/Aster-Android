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

package org.astermail.android.billing

import android.app.Application
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class BillingReturnLinkTest {

    private fun parse(raw: String) = parse_billing_return(Uri.parse(raw))

    @Test
    fun both_web_hosts_are_accepted() {
        listOf("app.astermail.org", "mail.aster.me").forEach { host ->
            assertEquals(billing_return_outcome.open, parse("https://$host/settings/billing"))
            assertEquals(billing_return_outcome.success, parse("https://$host/settings/billing?billing=success"))
            assertEquals(billing_return_outcome.cancelled, parse("https://$host/settings/billing/?billing=cancelled"))
        }
    }

    @Test
    fun look_alike_hosts_are_rejected() {
        listOf(
            "mail.aster.me.evil.example",
            "evil-mail.aster.me",
            "x.mail.aster.me",
            "aster.me",
            "app.aster.me",
            "app.astermail.org.evil.example",
            "mail.aster.me@evil.example",
        ).forEach { host ->
            assertNull(host, parse("https://$host/settings/billing?billing=success"))
        }
    }

    @Test
    fun http_and_other_paths_are_rejected() {
        assertNull(parse("http://mail.aster.me/settings/billing"))
        assertNull(parse("http://app.astermail.org/settings/billing"))
        assertNull(parse("https://mail.aster.me/settings/family"))
    }

    @Test
    fun generated_links_keep_the_primary_host() {
        assertEquals("https://app.astermail.org/settings/billing?billing=success", BILLING_RETURN_SUCCESS)
        assertEquals("https://app.astermail.org/settings/billing?billing=cancelled", BILLING_RETURN_CANCELLED)
    }
}

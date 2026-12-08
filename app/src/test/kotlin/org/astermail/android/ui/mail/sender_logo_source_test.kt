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
//
package org.astermail.android.ui.mail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class sender_logo_source_test {
    private val catalog_senders = listOf(
        "no-reply@accounts.google.com",
        "noreply@account.tiktok.com",
        "noreply@tm.openai.com",
        "no-reply@mail.anthropic.com",
        "account-security-noreply@accountprotection.microsoft.com",
    )

    private fun source_for(email: String, logo_allowed: Boolean = true, recently_missed: Boolean = false): sender_logo_source {
        val root = inbox_logo_root_domain(extract_domain(email))
        return sender_logo_source_for(root, logo_allowed, recently_missed, sender_brand_for(root))
    }

    @Test
    fun `catalog brands still load the real logo`() {
        for (email in catalog_senders) {
            val root = inbox_logo_root_domain(extract_domain(email))
            assertNotNull(email, sender_brand_for(root))
            assertEquals(email, sender_logo_source.favicon, source_for(email))
        }
    }

    @Test
    fun `unknown senders load the real logo`() {
        assertEquals(sender_logo_source.favicon, source_for("hello@example-shop.com"))
    }

    @Test
    fun `brand tile is the fallback when the logo cannot load`() {
        for (email in catalog_senders) {
            assertEquals(email, sender_logo_source.brand_tile, source_for(email, logo_allowed = false))
            assertEquals(email, sender_logo_source.brand_tile, source_for(email, recently_missed = true))
        }
    }

    @Test
    fun `initials are the fallback without a brand`() {
        assertEquals(sender_logo_source.initials, source_for("hello@example-shop.com", logo_allowed = false))
        assertEquals(sender_logo_source.initials, source_for("hello@example-shop.com", recently_missed = true))
    }

    @Test
    fun `blank domains show initials`() {
        assertEquals(sender_logo_source.initials, sender_logo_source_for("", true, false, null))
        assertEquals(sender_logo_source.initials, source_for("not-an-address"))
    }
}

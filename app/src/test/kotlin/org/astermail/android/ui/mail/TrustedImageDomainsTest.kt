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

package org.astermail.android.ui.mail

import org.astermail.android.api.preferences.UserPreferences
import org.astermail.android.security.PhishingLevel
import org.astermail.android.security.SenderTrustContext
import org.astermail.android.security.SenderTrustMessage
import org.astermail.android.security.evaluate_sender_trust
import org.astermail.android.security.sender_trust_input
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrustedImageDomainsTest {

    private val context = SenderTrustContext(own_addresses = listOf("me@astermail.org"))

    private val verified = SenderTrustMessage(
        sender_name = "Shop",
        sender_email = "news@shop-example.com",
        is_external = true,
        spf_result = "pass",
        dkim_result = "pass",
        dmarc_result = "pass",
        sender_aligned = true,
    )

    private fun decide(
        message: SenderTrustMessage? = verified,
        contacts_ready: Boolean = true,
        has_other_warning: Boolean = false,
        content_level: PhishingLevel? = PhishingLevel.safe,
        trusted: List<String>? = listOf("shop-example.com"),
    ) = decide_image_domain(
        message = message,
        trust = message?.let { evaluate_sender_trust(sender_trust_input(it, context)) },
        contacts_ready = contacts_ready,
        has_other_warning = has_other_warning,
        content_level = content_level,
        trusted_domains = trusted,
    )

    @Test
    fun `addresses map to one exact domain or none`() {
        val cases = listOf(
            "news@shop-example.com" to "shop-example.com",
            "News@SHOP-Example.COM" to "shop-example.com",
            "news@shop-example.com." to "shop-example.com",
            "news@mail.shop-example.com" to "mail.shop-example.com",
            "news@b\u00fccher-example.de" to java.net.IDN.toASCII("b\u00fccher-example.de"),
            "news@shop-example.com.evil.test" to "shop-example.com.evil.test",
            "news@notshop-example.com" to "notshop-example.com",
            "news@shop-example.com.." to null,
            "shop-example.com" to null,
            "" to null,
            null to null,
            "news@" to null,
            "a@shop-example.com, b@evil.test" to null,
            "a@evil.test@shop-example.com" to null,
            "\"a@shop-example.com\" <b@evil.test>" to null,
            "a@gmail.com" to null,
            "a@astermail.org" to null,
            "a@aster.cx" to null,
            "a@co.uk" to null,
            "a@com" to null,
            "a@privaterelay.appleid.com" to null,
        )

        cases.forEach { (address, expected) -> assertEquals(address, expected, image_domain_of(address)) }
    }

    @Test
    fun `a trusted domain loads images and an unknown one is offered`() {
        assertEquals(ImageDomainDecision("shop-example.com", true), decide())
        assertEquals(ImageDomainDecision("shop-example.com", false), decide(trusted = emptyList()))
    }

    @Test
    fun `only the exact domain matches`() {
        listOf("mail.shop-example.com", "notshop-example.com", "shop-example.com.evil.test").forEach {
            assertFalse(it, decide(verified.copy(sender_email = "news@$it")).loads_images)
        }
    }

    @Test
    fun `external mail needs a passing and aligned result`() {
        listOf(
            verified.copy(dmarc_result = null),
            verified.copy(dmarc_result = "none"),
            verified.copy(dmarc_result = "fail"),
            verified.copy(sender_aligned = null),
            verified.copy(sender_aligned = false),
            verified.copy(is_external = null, dmarc_result = null, sender_aligned = null),
        ).forEach { assertEquals(ImageDomainDecision(), decide(it)) }
    }

    @Test
    fun `internal mail needs a verification that did not fail`() {
        val internal = SenderTrustMessage(sender_name = "Shop", sender_email = "news@shop-example.com", is_external = false)

        assertTrue(decide(internal).loads_images)
        assertEquals(ImageDomainDecision(), decide(internal.copy(sender_verification = "invalid")))
    }

    @Test
    fun `any warning or unfinished check keeps images blocked`() {
        assertEquals(ImageDomainDecision(), decide(contacts_ready = false))
        assertEquals(ImageDomainDecision(), decide(has_other_warning = true))
        assertEquals(ImageDomainDecision(), decide(content_level = null))
        assertEquals(ImageDomainDecision(), decide(content_level = PhishingLevel.suspicious))
        assertEquals(ImageDomainDecision(), decide(content_level = PhishingLevel.dangerous))
        assertEquals(ImageDomainDecision(), decide(message = null))
        assertEquals(ImageDomainDecision(), decide(verified.copy(sender_name = "PayPal")))
        assertEquals(ImageDomainDecision(), decide(verified.copy(display_sender_email = "alias@other-example.com")))
    }

    @Test
    fun `only the ask setting uses the list`() {
        val ask = UserPreferences(
            load_remote_images = "ask",
            block_external_content = true,
            trusted_image_domains = listOf("shop-example.com"),
        )

        assertEquals(listOf("shop-example.com"), usable_trusted_image_domains(ask, false, false, false))
        assertNull(usable_trusted_image_domains(null, false, false, false))
        assertNull(usable_trusted_image_domains(ask, true, false, false))
        assertNull(usable_trusted_image_domains(ask, false, true, false))
        assertNull(usable_trusted_image_domains(ask, false, false, true))
        assertNull(usable_trusted_image_domains(ask.copy(load_remote_images = "never"), false, false, false))
        assertEquals(ImageDomainDecision(), decide(trusted = null))
    }

    @Test
    fun `the stored list is cleaned and capped`() {
        assertEquals(
            listOf("shop-example.com"),
            sanitize_trusted_image_domains(listOf("SHOP-example.com", "shop-example.com.", "gmail.com", "co.uk", "", "a@b.test", "*")),
        )
        assertEquals(
            MAX_TRUSTED_IMAGE_DOMAINS,
            sanitize_trusted_image_domains((0..MAX_TRUSTED_IMAGE_DOMAINS).map { "shop$it-example.com" }).size,
        )
    }
}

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

import androidx.compose.ui.graphics.Color
import org.astermail.android.security.SenderAuthState
import org.astermail.android.security.SenderTrustContext
import org.astermail.android.security.SenderTrustMessage
import org.astermail.android.security.sender_trust_for
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class sender_logo_policy_test {

    @Test
    fun `exact personal mail domains match`() {
        for (domain in listOf(
            "gmail.com", "googlemail.com", "outlook.com", "msn.com", "icloud.com", "me.com", "mac.com",
            "proton.me", "pm.me", "tuta.com", "web.de", "mail.ru", "qq.com", "naver.com", "fastmail.fm",
            "comcast.net", "orange.fr", "t-online.de", "wp.pl", "btinternet.com", "shaw.ca", "uol.com.br",
        )) {
            assertTrue(domain, is_personal_mail_domain(domain))
        }
    }

    @Test
    fun `any public suffix variants match`() {
        for (domain in listOf(
            "outlook.fr", "outlook.de", "outlook.co.th", "hotmail.com", "hotmail.co.uk", "hotmail.fr",
            "live.com", "live.co.uk", "live.nl", "yahoo.com", "yahoo.co.jp", "yahoo.com.br", "yahoo.de",
            "gmx.de", "gmx.net", "gmx.at", "gmx.com", "yandex.ru", "yandex.com", "yandex.com.tr",
        )) {
            assertTrue(domain, is_personal_mail_domain(domain))
        }
    }

    @Test
    fun `subdomains and case are handled`() {
        assertTrue(is_personal_mail_domain("GMAIL.COM"))
        assertTrue(is_personal_mail_domain("mail.yahoo.co.jp"))
        assertTrue(is_personal_mail_domain("eu.mail.proton.me"))
        assertTrue(is_personal_mail_domain("gmail.com."))
    }

    @Test
    fun `business domains are not personal`() {
        for (domain in listOf(
            "github.com", "liveperson.com", "live.example.com", "notgmail.com", "gmail.com.evil.example",
            "outlook-news.com", "yahoofinance.example", "bank.co.uk", "shop.example", "", "localhost",
        )) {
            assertFalse(domain, is_personal_mail_domain(domain))
        }
    }

    @Test
    fun `small brand logos are kept instead of falling back to letters`() {
        assertTrue(sender_logo_large_enough(192, 192))
        assertTrue(sender_logo_large_enough(32, 32))
        assertTrue(sender_logo_large_enough(16, 16))
        assertFalse(sender_logo_large_enough(15, 15))
        assertFalse(sender_logo_large_enough(8, 192))
    }

    @Test
    fun `small logos are drawn at a whole multiple of their pixels`() {
        assertEquals(3, crisp_logo_scale(16, 16, 50.4f))
        assertEquals(1, crisp_logo_scale(32, 32, 50.4f))
        assertEquals(2, crisp_logo_scale(32, 32, 79.2f))
        assertEquals(1, crisp_logo_scale(32, 16, 50.4f))
        assertNull(crisp_logo_scale(192, 192, 79.2f))
        assertNull(crisp_logo_scale(180, 180, 100.8f))
        assertNull(crisp_logo_scale(0, 16, 50f))
        assertNull(crisp_logo_scale(16, 16, 0f))
    }

    @Test
    fun `a crisp logo never grows past its box`() {
        for (side in listOf(16, 24, 32, 48, 64, 120)) {
            for (box in listOf(20f, 33.6f, 50.4f, 79.2f, 100.8f, 151.2f)) {
                val scale = crisp_logo_scale(side, side, box) ?: continue
                assertTrue(side * scale <= box)
                assertTrue(side * (scale + 1) > box)
            }
        }
    }

    @Test
    fun `logo requests use the new endpoint and cache keys`() {
        assertTrue(get_favicon_url("example.com").endsWith("/api/images/v2/favicon/example.com"))
        assertEquals("favicon:v3:example.com", sender_logo_disk_key("example.com"))
    }

    @Test
    fun `logo plate is neutral`() {
        assertEquals(Color.White, sender_logo_plate(null))
        assertEquals(Color.White, sender_logo_plate(LogoTone.none))
        assertEquals(Color.White, sender_logo_plate(LogoTone.dark))
        assertEquals(logo_dark_backdrop, sender_logo_plate(LogoTone.light))
    }

    private val context = SenderTrustContext(own_addresses = listOf("me@astermail.org"))

    private fun message(spf: String, dkim: String, dmarc: String, aligned: Boolean) = SenderTrustMessage(
        sender_name = "Bank",
        sender_email = "news@bank.example",
        is_external = true,
        spf_result = spf,
        dkim_result = dkim,
        dmarc_result = dmarc,
        sender_aligned = aligned,
    )

    @Test
    fun `authenticated senders may show a logo`() {
        val trust = sender_trust_for(message("pass", "pass", "pass", true), context)
        assertEquals(SenderAuthState.authenticated, trust?.auth_state)
        assertTrue(trust_allows_sender_logo(trust))
    }

    @Test
    fun `failed authentication shows letters`() {
        val trust = sender_trust_for(message("fail", "fail", "fail", false), context)
        assertFalse(trust_allows_sender_logo(trust))
    }
}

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

package org.astermail.android.mail

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ForwardedPgpMimeTest {

    private val forwarded_headers: List<String> = buildList {
        add("From: \"Store 'notices at sender.invalid'\" <shop+notices=sender.invalid@relay.invalid>")
        add("To: shop@relay.invalid")
        add("Subject: =?utf-8?Q?Store=C2=AE_status?=")
        add("Feedback-ID: 1.sender:status")
        add("Message-ID: <synthetic-1@sender.invalid>")
        add("List-Unsubscribe: <https://sender.invalid/unsubscribe>")
        for (hop in 0 until 6) {
            add(
                "Received: from relay$hop.sender.invalid (relay$hop.sender.invalid [192.0.2.${hop + 10}])\r\n" +
                    "\tby mx$hop.relay.invalid (Postfix) with ESMTPS id ABCDEF$hop\r\n" +
                    "\tfor <shop@relay.invalid>; Mon, 7 Dec 2026 10:0$hop:00 +0000 (UTC)",
            )
        }
        add("X-AnonAddy-Authentication-Results: dkim=pass; spf=pass; dmarc=pass")
        add("X-AnonAddy-Original-Sender: notices@sender.invalid")
        add("X-AnonAddy-Original-From-Header: Store <notices@sender.invalid>")
        add("Date: Mon, 07 Dec 2026 10:10:00 +0000")
        add("MIME-Version: 1.0")
    }

    private val alternative_parts = listOf(
        "",
        "--=_synthetic",
        "Content-Type: text/plain; charset=utf-8",
        "Content-Transfer-Encoding: quoted-printable",
        "",
        "Your order is out for delivery.",
        "--=_synthetic",
        "Content-Type: text/html; charset=utf-8",
        "Content-Transfer-Encoding: quoted-printable",
        "",
        "<div style=3D\"font-size:12px\">This email was sent to your alias</div>",
        "<p>Your order is out for delivery.</p>",
        "--=_synthetic--",
        "",
    )

    private val protected_headers = (
        forwarded_headers +
            "Content-Type: multipart/alternative;\r\n boundary=\"=_synthetic\";\r\n protected-headers=\"v1\"" +
            alternative_parts
        ).joinToString("\r\n")

    private val protected_headers_text_only = (
        forwarded_headers + listOf(
            "Content-Type: text/plain; charset=utf-8; protected-headers=\"v1\"",
            "Content-Transfer-Encoding: quoted-printable",
            "",
            "Your order is out for delivery.",
            "--",
            "",
        )
        ).joinToString("\r\n")

    @After
    fun clear_store() {
        DecryptedMimeAttachments.clear()
    }

    private fun assert_no_forwarded_headers(value: String?) {
        val shown = value ?: ""
        assertFalse(shown.contains("Received: from"))
        assertFalse(shown.contains("X-AnonAddy-Original-Sender"))
        assertFalse(shown.contains("Feedback-ID"))
        assertFalse(shown.contains("=?utf-8?Q?"))
    }

    @Test
    fun protected_headers_message_renders_its_html_part() {
        assertTrue(MimeParser.looks_like_mime(protected_headers))

        val result = MimeParser.parse(protected_headers)

        val html = result.html
        assertNotNull(html)
        assertTrue(html!!.contains("<p>Your order is out for delivery.</p>"))
        assertEquals("Your order is out for delivery.", result.text?.trim())
        assert_no_forwarded_headers(html)
        assert_no_forwarded_headers(result.text)
    }

    @Test
    fun protected_headers_text_only_message_renders_its_body() {
        assertTrue(MimeParser.looks_like_mime(protected_headers_text_only))

        val result = MimeParser.parse(protected_headers_text_only)

        assertNull(result.html)
        assertTrue(result.text!!.startsWith("Your order is out for delivery."))
        assert_no_forwarded_headers(result.text)
    }

    @Test
    fun protected_headers_message_has_no_attachments() {
        DecryptedMimeAttachments.keep_from_plaintext("forward-1", protected_headers)

        assertFalse(DecryptedMimeAttachments.has("forward-1"))
    }

    @Test
    fun inline_plain_text_is_not_treated_as_mime() {
        assertFalse(MimeParser.looks_like_mime("Your order is out for delivery.\r\n\r\nContent-Type: mentioned later"))
    }
}

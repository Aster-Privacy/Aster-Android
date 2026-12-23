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
package org.astermail.android.mail_rules

import org.astermail.android.api.mail_rules.AddressOp
import org.astermail.android.api.mail_rules.Condition
import org.astermail.android.api.mail_rules.SealedRuleItem
import org.astermail.android.api.mail_rules.TextOp
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageHeadersTest {
    private val item = SealedRuleItem(id = "i1", encrypted_envelope = "", envelope_nonce = "")

    private fun hit(condition: Condition, vararg headers: Pair<String, String>): Boolean {
        val raw = JSONArray()
        for ((name, value) in headers) raw.put(JSONObject().put("name", name).put("value", value))
        val envelope = JSONObject().put("from", "alice@example.com").put("raw_headers", raw)
        return local_condition_matches(condition, local_input_from_envelope(envelope, item), 0L)
    }

    private fun tag(op: TextOp, value: String, vararg headers: Pair<String, String>): Boolean =
        hit(Condition.Header("X-Tag", op, value), *headers)

    private fun reply_to(op: AddressOp, value: String, vararg headers: Pair<String, String>): Boolean =
        hit(Condition.ReplyTo(op, value), *headers)

    private val two = arrayOf("X-Tag" to "first one", "x-tag" to "second two")

    @Test
    fun `positive operators match any occurrence`() {
        assertTrue(tag(TextOp.IS, "second two", *two))
        assertTrue(tag(TextOp.CONTAINS, "ond t", *two))
        assertTrue(tag(TextOp.STARTS_WITH, "second", *two))
        assertTrue(tag(TextOp.ENDS_WITH, "two", *two))
        assertTrue(tag(TextOp.MATCHES_REGEX, "^second", *two))
        assertTrue(tag(TextOp.IS, "first one", *two))
        assertFalse(tag(TextOp.IS, "third", *two))
    }

    @Test
    fun `negative operators need every occurrence to differ`() {
        assertFalse(tag(TextOp.IS_NOT, "second two", *two))
        assertFalse(tag(TextOp.DOES_NOT_CONTAIN, "two", *two))
        assertTrue(tag(TextOp.IS_NOT, "third", *two))
        assertTrue(tag(TextOp.DOES_NOT_CONTAIN, "third", *two))
    }

    @Test
    fun `every list identifier is checked`() {
        val headers = arrayOf("List-Id" to "<a.example.com>", "List-Id" to "<b.example.com>")
        assertTrue(hit(Condition.ListId(TextOp.CONTAINS, "b.example.com"), *headers))
        assertFalse(hit(Condition.ListId(TextOp.DOES_NOT_CONTAIN, "b.example.com"), *headers))
    }

    @Test
    fun `a regex matches only when the header is present`() {
        assertFalse(tag(TextOp.MATCHES_REGEX, "^"))
        assertFalse(tag(TextOp.MATCHES_REGEX, ".*"))
        assertTrue(tag(TextOp.MATCHES_REGEX, "^", "X-Tag" to ""))
        assertTrue(tag(TextOp.MATCHES_REGEX, "^", "X-Tag" to "a"))
    }

    @Test
    fun `an absent header counts as empty`() {
        assertTrue(tag(TextOp.IS_EMPTY, ""))
        assertTrue(tag(TextOp.IS, ""))
        assertFalse(tag(TextOp.IS_NOT, ""))
        assertFalse(tag(TextOp.CONTAINS, "a"))
        assertTrue(tag(TextOp.IS_NOT, "a"))
        assertTrue(tag(TextOp.DOES_NOT_CONTAIN, "a"))
    }

    @Test
    fun `a header is empty only when every occurrence is`() {
        val mixed = arrayOf("X-Tag" to "", "X-Tag" to "a")
        val blank = arrayOf("X-Tag" to "", "X-Tag" to "")
        assertFalse(tag(TextOp.IS_EMPTY, "", *mixed))
        assertFalse(tag(TextOp.IS, "", *mixed))
        assertTrue(tag(TextOp.IS_NOT, "", *mixed))
        assertTrue(tag(TextOp.IS_EMPTY, "", *blank))
        assertFalse(tag(TextOp.IS_NOT, "", *blank))
    }

    @Test
    fun `encoded words are decoded before matching`() {
        val base64 = "X-Tag" to "=?UTF-8?B?w4lsw6ltZW50cw==?= du mois"
        val quoted = "X-Tag" to "=?iso-8859-1?q?caf=E9_noir?="
        assertTrue(tag(TextOp.IS, "\u00c9l\u00e9ments du mois", base64))
        assertTrue(tag(TextOp.CONTAINS, "caf\u00e9 noir", quoted))
        assertFalse(tag(TextOp.DOES_NOT_CONTAIN, "caf\u00e9", quoted))
        assertTrue(tag(TextOp.IS, "plain", "X-Tag" to "=?utf-8*en?Q?plain?="))
        assertTrue(tag(TextOp.IS, "caf\u00e9", "X-Tag" to "=?UTF-8?Q?caf=C3?= =?UTF-8?Q?=A9?="))
        assertTrue(tag(TextOp.IS, "a \u20ac b", "X-Tag" to "a =?iso-8859-1?Q?=80?= b"))
    }

    @Test
    fun `unreadable encoded words stay as written`() {
        for (raw in listOf("=?no-such-charset?Q?abc?=", "=?utf-8?B?a?=", "=?utf-8?X?abc?=", "=?utf-8?Q?abc")) {
            assertTrue(raw, tag(TextOp.IS, raw, "X-Tag" to raw))
        }
        assertTrue(tag(TextOp.IS, "a=zz=4", "X-Tag" to "=?utf-8?Q?a=zz=4?="))
    }

    @Test
    fun `quoted commas in reply addresses stay together`() {
        val header = "Reply-To" to "\"Doe, John\" <john@example.org>, ann@example.net"
        assertTrue(reply_to(AddressOp.IS, "john@example.org", header))
        assertTrue(reply_to(AddressOp.IS, "ann@example.net", header))
        assertFalse(reply_to(AddressOp.STARTS_WITH, "\"doe", header))
        assertFalse(reply_to(AddressOp.MATCHES_REGEX, "^[^@]*$", header))
    }

    @Test
    fun `every reply address is read and names are decoded`() {
        val headers = arrayOf(
            "Reply-To" to "one@example.org",
            "Reply-To" to "=?utf-8?Q?Caf=C3=A9=2C_Bar?= <two@example.org>",
        )
        assertTrue(reply_to(AddressOp.IS, "two@example.org", *headers))
        assertTrue(reply_to(AddressOp.CONTAINS, "caf\u00e9, bar", *headers))
        assertFalse(reply_to(AddressOp.IS_NOT, "two@example.org", *headers))
    }

    @Test
    fun `the sender is used without a reply address`() {
        assertTrue(reply_to(AddressOp.IS, "alice@example.com"))
        assertTrue(reply_to(AddressOp.IS, "alice@example.com", "Reply-To" to "  "))
    }
}

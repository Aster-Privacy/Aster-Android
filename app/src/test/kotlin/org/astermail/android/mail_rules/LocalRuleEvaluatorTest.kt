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

import java.time.Instant
import org.astermail.android.api.mail_rules.AddressOp
import org.astermail.android.api.mail_rules.AttachmentNameOp
import org.astermail.android.api.mail_rules.AuthResult
import org.astermail.android.api.mail_rules.Condition
import org.astermail.android.api.mail_rules.DateOp
import org.astermail.android.api.mail_rules.MailRule
import org.astermail.android.api.mail_rules.MatchMode
import org.astermail.android.api.mail_rules.NumericOp
import org.astermail.android.api.mail_rules.SealedRuleItem
import org.astermail.android.api.mail_rules.TextOp
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalRuleEvaluatorTest {
    private val now_ms = Instant.parse("2026-12-06T12:00:00Z").toEpochMilli()

    private fun input(
        from: String = "sender@example.org",
        to: List<String> = emptyList(),
        cc: List<String> = emptyList(),
        bcc: List<String> = emptyList(),
        subject: String = "",
        body_text: String = "",
        headers: Map<String, String> = emptyMap(),
        has_attachment: Boolean = false,
        attachment_names: List<String>? = emptyList(),
        attachment_sizes: List<Long> = emptyList(),
        total_size: Long = 0,
        spam_score: Double? = null,
        date_received_ms: Long? = null,
        dkim: LocalAuthResult? = null,
        spf: LocalAuthResult? = null,
        dmarc: LocalAuthResult? = null,
    ) = LocalRuleInput(
        from = from,
        reply_to = listOf(from),
        to = to,
        cc = cc,
        bcc = bcc,
        subject = subject,
        body_text = body_text,
        headers = headers.mapValues { listOf(it.value) },
        has_attachment = has_attachment,
        attachment_names = attachment_names,
        attachment_sizes = attachment_sizes,
        total_size = total_size,
        spam_score = spam_score,
        date_received_ms = date_received_ms,
        dkim_result = dkim,
        spf_result = spf,
        dmarc_result = dmarc,
    )

    private fun rule(vararg conditions: Condition, mode: MatchMode = MatchMode.ALL) =
        MailRule(id = "r1", name = "r", match_mode = mode, conditions = conditions.toList())

    private fun matches(condition: Condition, value: LocalRuleInput) =
        local_condition_matches(condition, value, now_ms)

    private val politics = rule(
        Condition.From(AddressOp.MATCHES_DOMAIN, "newsclub.org, Example.ORG ,other.org;  Third.Net"),
        Condition.From(AddressOp.IS, "friend@mail.example"),
        mode = MatchMode.ANY,
    )

    @Test
    fun `domain list rule matches every listed domain and display name forms`() {
        for (from in listOf(
            "a@newsclub.org",
            "News <a@NewsClub.org>",
            "b@sub.example.org",
            "c@other.org",
            "d@third.net",
            "friend@mail.example",
        )) {
            assertTrue(from, evaluate_rule_locally(politics, input(from = from), now_ms))
        }
    }

    @Test
    fun `domain list rule rejects lookalike domains`() {
        for (from in listOf("a@newsclub.org.evil.com", "newsclub.org@attacker.test", "a@notexample.org")) {
            assertFalse(from, evaluate_rule_locally(politics, input(from = from), now_ms))
        }
    }

    @Test
    fun `all mode needs every condition`() {
        val all = politics.copy(match_mode = MatchMode.ALL)
        assertFalse(evaluate_rule_locally(all, input(from = "a@newsclub.org"), now_ms))
    }

    @Test
    fun `rule with no conditions never matches`() {
        assertFalse(evaluate_rule_locally(rule(), input(), now_ms))
        assertFalse(rule_supports_local_evaluation(rule()))
    }

    @Test
    fun `address operators follow the server`() {
        assertTrue(address_matches("a@x.org", AddressOp.DOES_NOT_MATCH_DOMAIN, "y.org", false))
        assertFalse(address_matches("a@x.org", AddressOp.DOES_NOT_MATCH_DOMAIN, "x.org", false))
        assertTrue(address_matches("Name <q@z.org>", AddressOp.IS, "p@y.org, @z.org", false))
        assertFalse(address_matches("q@z.org.evil", AddressOp.IS, "@z.org", false))
        assertTrue(address_matches("Bob <bob@x.org>", AddressOp.CONTAINS, "bob <", false))
        assertTrue(address_matches("bob@x.org", AddressOp.STARTS_WITH, "BOB", false))
        assertFalse(address_matches("bob@x.org", AddressOp.STARTS_WITH, "BOB", true))
        assertTrue(address_matches("", AddressOp.IS_EMPTY, "", false))
        assertTrue(address_matches("bob@x.org", AddressOp.MATCHES_REGEX, "^bob@", false))
        assertFalse(address_matches("Bob <bob@x.org>", AddressOp.MATCHES_REGEX, "^Bob <", false))
        assertEquals(
            listOf("a.org", "b.org", "c.org", "d.org"),
            domain_list_entries(" @a.org,  *.b.org ;c.org. \n d.org"),
        )
    }

    @Test
    fun `negative address operators need every recipient`() {
        val value = input(to = listOf("a@x.org", "b@y.org"))
        assertFalse(matches(Condition.To(AddressOp.DOES_NOT_MATCH_DOMAIN, "x.org"), value))
        assertTrue(matches(Condition.To(AddressOp.DOES_NOT_MATCH_DOMAIN, "z.org"), value))
        assertTrue(matches(Condition.To(AddressOp.MATCHES_DOMAIN, "y.org"), value))
        assertTrue(matches(Condition.AnyRecipient(AddressOp.IS, "c@w.org"), input(bcc = listOf("c@w.org"))))
    }

    @Test
    fun `text operators handle empty needles`() {
        assertTrue(text_matches("", TextOp.IS, "", false))
        assertFalse(text_matches("x", TextOp.IS, "", false))
        assertTrue(text_matches("x", TextOp.IS_NOT, "", false))
        assertTrue(text_matches("x", TextOp.DOES_NOT_CONTAIN, "", false))
        assertFalse(text_matches("x", TextOp.CONTAINS, "", false))
        assertTrue(text_matches("Hello World", TextOp.CONTAINS, "world", false))
        assertFalse(text_matches("Hello World", TextOp.CONTAINS, "world", true))
        assertTrue(text_matches("Café", TextOp.IS, "Café", false))
    }

    @Test
    fun `regex follows the server limits`() {
        assertTrue(rule_regex_matches("hello", false, "HELLO there"))
        assertFalse(rule_regex_matches("hello", true, "HELLO there"))
        assertFalse(rule_regex_matches("", false, "anything"))
        assertFalse(rule_regex_matches("(?<=a)b", false, "ab"))
        assertFalse(rule_regex_matches("(a)\\1", false, "aa"))
        assertFalse(rule_regex_matches("x".repeat(513), false, "x".repeat(600)))
        assertTrue(rule_regex_matches("x".repeat(512), false, "x".repeat(600)))
        assertTrue(rule_regex_matches("(?s)a.b", false, "a\nb"))
        assertFalse(rule_regex_matches("a.b", false, "a\nb"))
        assertTrue(rule_regex_matches("(?m)^b$", false, "a\nb\nc"))
        assertTrue(rule_regex_matches("^\\w+$", false, "café"))
    }

    @Test
    fun `unsupported regex syntax makes the rule unsupported`() {
        assertFalse(rule_supports_local_evaluation(rule(Condition.Subject(TextOp.MATCHES_REGEX, "(?x) a b"))))
        assertFalse(rule_supports_local_evaluation(rule(Condition.Unsupported)))
        assertFalse(
            rule_supports_local_evaluation(
                rule(Condition.Not(Condition.Or(listOf(Condition.Unsupported)))),
            ),
        )
        assertTrue(rule_supports_local_evaluation(rule(Condition.SpamScore(NumericOp.GREATER_THAN, 5.0))))
        assertTrue(rule_supports_local_evaluation(rule(Condition.Subject(TextOp.MATCHES_REGEX, "(?<=a)b"))))
        assertTrue(rule_supports_local_evaluation(rule(Condition.Subject(TextOp.MATCHES_REGEX, "(?i)abc"))))
    }

    @Test
    fun `from regex sees the address only`() {
        val condition = Condition.From(AddressOp.MATCHES_REGEX, "^news@")
        assertTrue(matches(condition, input(from = "News Team <news@x.org>")))
    }

    @Test
    fun `forward prefixes`() {
        val yes = Condition.IsForward(true)
        assertTrue(matches(yes, input(subject = "  Fwd: hi")))
        assertTrue(matches(yes, input(subject = "WG: hallo")))
        assertTrue(matches(yes, input(subject = "转发: 你好")))
        assertFalse(matches(yes, input(subject = "Re: Fwd: hi")))
        assertTrue(matches(Condition.IsForward(false), input(subject = "")))
    }

    @Test
    fun `reply auto submitted and list headers`() {
        assertTrue(matches(Condition.IsReply(true), input(headers = mapOf("in-reply-to" to "<a@b>"))))
        assertTrue(matches(Condition.IsReply(false), input(headers = mapOf("references" to "  "))))
        assertTrue(matches(Condition.IsAutoSubmitted(true), input(headers = mapOf("auto-submitted" to "auto-replied"))))
        assertTrue(matches(Condition.IsAutoSubmitted(false), input(headers = mapOf("auto-submitted" to " No "))))
        assertTrue(matches(Condition.HasListId(true), input(headers = mapOf("list-id" to "<l.x.org>"))))
        assertTrue(matches(Condition.ListId(TextOp.CONTAINS, "l.x"), input(headers = mapOf("list-id" to "<l.x.org>"))))
        assertTrue(matches(Condition.Header("X-Tag", TextOp.IS, "blue"), input(headers = mapOf("x-tag" to "blue"))))
    }

    @Test
    fun `calendar invite from attachment or content type`() {
        val yes = Condition.HasCalendarInvite(true)
        assertTrue(matches(yes, input(attachment_names = listOf("Invite.ICS"))))
        assertTrue(matches(yes, input(headers = mapOf("content-type" to "multipart/mixed; text/calendar"))))
        assertFalse(matches(yes, input(attachment_names = listOf("a.pdf"))))
    }

    @Test
    fun `attachment names`() {
        val value = input(attachment_names = listOf("Report.PDF", "notes.txt"), has_attachment = true)
        assertTrue(matches(Condition.AttachmentName(AttachmentNameOp.ENDS_WITH, ".pdf"), value))
        assertFalse(matches(Condition.AttachmentName(AttachmentNameOp.ENDS_WITH, ".pdf", true), value))
        assertTrue(matches(Condition.AttachmentName(AttachmentNameOp.CONTAINS, "note"), value))
        assertFalse(matches(Condition.AttachmentName(AttachmentNameOp.CONTAINS, ""), value))
        assertTrue(matches(Condition.AttachmentName(AttachmentNameOp.MATCHES_REGEX, "^rep"), value))
    }

    @Test
    fun `unknown attachment names make input incomplete only for name rules`() {
        val value = input(has_attachment = true, attachment_names = null)
        assertFalse(local_input_is_complete(rule(Condition.AttachmentName(AttachmentNameOp.CONTAINS, "a")), value))
        assertFalse(local_input_is_complete(rule(Condition.Not(Condition.HasCalendarInvite(true))), value))
        assertTrue(local_input_is_complete(rule(Condition.HasAttachment(true)), value))
    }

    @Test
    fun `attachment size uses any for equals and max for comparisons`() {
        val value = input(attachment_sizes = listOf(100, 5000))
        assertTrue(matches(Condition.AttachmentSize(NumericOp.EQUALS, 100), value))
        assertTrue(matches(Condition.AttachmentSize(NumericOp.GREATER_THAN, 4000), value))
        assertFalse(matches(Condition.AttachmentSize(NumericOp.LESS_THAN, 200), value))
        assertFalse(matches(Condition.AttachmentSize(NumericOp.LESS_THAN, 200), input()))
    }

    @Test
    fun `recipient count counts unique addresses`() {
        val value = input(to = listOf("A@x.org", "Name <a@x.org>"), cc = listOf("b@x.org"))
        assertTrue(matches(Condition.RecipientCount(NumericOp.EQUALS, 2), value))
        assertTrue(matches(Condition.TotalSize(NumericOp.GREATER_THAN, 10), input(total_size = 11)))
    }

    @Test
    fun `spam score uses a relative tolerance`() {
        val condition = Condition.SpamScore(NumericOp.EQUALS, 5.3)
        assertTrue(matches(condition, input(spam_score = 5.3000001)))
        assertFalse(matches(condition, input(spam_score = 5.31)))
        assertFalse(matches(condition, input(spam_score = null)))
        assertTrue(matches(Condition.SpamScore(NumericOp.GREATER_THAN, 5.0), input(spam_score = 7.0)))
    }

    @Test
    fun `date received uses whole seconds`() {
        val day = 86_400_000L
        val older = Condition.DateReceived(DateOp.OLDER_THAN_DAYS, 2)
        val newer = Condition.DateReceived(DateOp.NEWER_THAN_DAYS, 2)
        assertTrue(matches(older, input(date_received_ms = now_ms - 2 * day - 1000)))
        assertFalse(matches(older, input(date_received_ms = now_ms - 2 * day - 999)))
        assertTrue(matches(newer, input(date_received_ms = now_ms - 2 * day + 1000)))
        assertFalse(matches(newer, input(date_received_ms = now_ms - 2 * day)))
        assertFalse(matches(older, input(date_received_ms = null)))
        assertFalse(matches(Condition.DateReceived(DateOp.NEWER_THAN_DAYS, -1), input(date_received_ms = now_ms)))
    }

    @Test
    fun `auth results`() {
        assertTrue(matches(Condition.DkimResult(AuthResult.PASS), input(dkim = LocalAuthResult.PASS)))
        assertTrue(matches(Condition.SpfResult(AuthResult.MISSING), input(spf = null)))
        assertFalse(matches(Condition.DmarcResult(AuthResult.MISSING), input(dmarc = LocalAuthResult.NONE)))
        assertEquals(LocalAuthResult.FAIL, parse_local_auth_result("TempError"))
        assertEquals(LocalAuthResult.NONE, parse_local_auth_result("none"))
        assertNull(parse_local_auth_result(null))
        assertNull(parse_local_auth_result("softfail"))
    }

    private fun item(
        has_attachments: Boolean = false,
        attachment_sizes: List<Long> = emptyList(),
        message_ts: String? = "2026-12-01T00:00:00Z",
    ) = SealedRuleItem(
        id = "m1",
        encrypted_envelope = "e",
        envelope_nonce = "n",
        message_ts = message_ts,
        has_attachments = has_attachments,
        size_bytes = 2048,
        spam_score = 1.5,
        spf_result = "pass",
        dkim_result = "permerror",
        dmarc_result = null,
        attachment_sizes = attachment_sizes,
    )

    @Test
    fun `input from envelope reads recipients headers and meta`() {
        val envelope = JSONObject()
            .put("from", JSONObject().put("name", "A").put("email", " a@x.org "))
            .put("to", JSONArray().put(JSONObject().put("email", "b@y.org")).put("C <c@z.org>").put("").put(JSONObject.NULL))
            .put("cc", "d@w.org")
            .put("subject", "Hello")
            .put("body_text", "Body")
            .put(
                "raw_headers",
                JSONArray()
                    .put(JSONObject().put("name", "Reply-To").put("value", "r1@x.org, r2@x.org"))
                    .put(JSONObject().put("name", "X-Tag").put("value", "first"))
                    .put(JSONObject().put("name", "x-tag").put("value", "second"))
                    .put(JSONObject().put("name", "Date").put("value", "Tue, 1 Dec 2026 10:00:00 +0000")),
            )
        val value = local_input_from_envelope(envelope, item())
        assertEquals("a@x.org", value.from)
        assertEquals(listOf("b@y.org", "C <c@z.org>"), value.to)
        assertEquals(listOf("d@w.org"), value.cc)
        assertEquals(emptyList<String>(), value.bcc)
        assertEquals(listOf("r1@x.org", "r2@x.org"), value.reply_to)
        assertEquals(listOf("first", "second"), value.headers["x-tag"])
        assertEquals("Hello", value.subject)
        assertEquals("Body", value.body_text)
        assertEquals(2048L, value.total_size)
        assertEquals(1.5, value.spam_score!!, 0.0)
        assertEquals(LocalAuthResult.PASS, value.spf_result)
        assertEquals(LocalAuthResult.FAIL, value.dkim_result)
        assertNull(value.dmarc_result)
        assertEquals(Instant.parse("2026-12-01T10:00:00Z").toEpochMilli(), value.date_received_ms)
        assertEquals(emptyList<String>(), value.attachment_names)
    }

    @Test
    fun `input from envelope falls back to from email message ts and reply to from`() {
        val envelope = JSONObject().put("from_email", "z@x.org").put("text_body", "plain")
        val value = local_input_from_envelope(envelope, item(message_ts = "2026-11-30T08:00:00Z"))
        assertEquals("z@x.org", value.from)
        assertEquals(listOf("z@x.org"), value.reply_to)
        assertEquals("plain", value.body_text)
        assertEquals(Instant.parse("2026-11-30T08:00:00Z").toEpochMilli(), value.date_received_ms)
        assertEquals("override", local_input_from_envelope(envelope, item(), body_text_override = "override").body_text)
    }

    @Test
    fun `header date with obsolete zone and no seconds`() {
        val envelope = JSONObject().put(
            "raw_headers",
            JSONArray().put(JSONObject().put("name", "Date").put("value", "1 Dec 26 10:00 EST")),
        )
        val value = local_input_from_envelope(envelope, item(message_ts = null))
        assertEquals(Instant.parse("2026-12-01T15:00:00Z").toEpochMilli(), value.date_received_ms)
    }

    @Test
    fun `input from envelope attachments`() {
        val named = JSONObject().put(
            "attachments",
            JSONArray()
                .put(JSONObject().put("filename", "a.pdf").put("size", 10))
                .put(JSONObject().put("name", "b.ics").put("size_bytes", 20)),
        )
        val value = local_input_from_envelope(named, item(has_attachments = true))
        assertEquals(listOf("a.pdf", "b.ics"), value.attachment_names)
        assertEquals(listOf(10L, 20L), value.attachment_sizes)

        val keys = JSONObject().put("attachments", JSONArray()).put(
            "attachment_keys",
            JSONArray().put(JSONObject().put("filename", "k.txt").put("size", 5)),
        )
        assertEquals(listOf("k.txt"), local_input_from_envelope(keys, item(has_attachments = true)).attachment_names)

        val unnamed = JSONObject().put("attachments", JSONArray().put(JSONObject().put("size", 7)))
        val partial = local_input_from_envelope(unnamed, item(has_attachments = true))
        assertNull(partial.attachment_names)
        assertEquals(listOf(7L), partial.attachment_sizes)

        val none = local_input_from_envelope(JSONObject(), item(has_attachments = true, attachment_sizes = listOf(99)))
        assertNull(none.attachment_names)
        assertEquals(listOf(99L), none.attachment_sizes)

        val plain = local_input_from_envelope(JSONObject(), item(has_attachments = false, attachment_sizes = listOf(99)))
        assertEquals(emptyList<String>(), plain.attachment_names)
        assertEquals(emptyList<Long>(), plain.attachment_sizes)
    }
}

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

package org.astermail.android.contacts

import org.astermail.android.contacts.sync.contact_card_from_json
import org.astermail.android.contacts.sync.patch_contact_json
import org.astermail.android.ui.contacts.Contact
import org.astermail.android.ui.contacts.contact_matches_query
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ContactPronounsTest {

    private fun contact(id: String = "1", pronouns: String = "") =
        Contact(id = id, name = "Ada Lovelace", email = "ada@example.com", pronouns = pronouns)

    private fun card(vararg lines: String) =
        (listOf("BEGIN:VCARD", "VERSION:3.0", "FN:Ada Lovelace") + lines + "END:VCARD").joinToString("\r\n")

    private fun code_points(text: String) = text.codePointCount(0, text.length)

    @Test
    fun `clean pronouns removes line breaks and control characters`() {
        assertEquals("they/them", clean_pronouns("  they/them\u0000 "))
        assertEquals("she/her  TEL:+1555", clean_pronouns("she/her\r\nTEL:+1555"))
        assertEquals("", clean_pronouns(" \n\t "))
    }

    @Test
    fun `clean pronouns caps the length without splitting an emoji`() {
        assertEquals(200, code_points(clean_pronouns("a".repeat(500))))
        val emoji = clean_pronouns("\uD83C\uDF08".repeat(300))
        assertEquals("\uD83C\uDF08".repeat(200), emoji)
    }

    @Test
    fun `vcard round trip keeps plain emoji and right to left pronouns`() {
        for (value in listOf("she/her", "xe, xem; xyr \\ any", "\u05D4\u05D9\u05D0/\u05D4\u05D5\u05D0", "they \uD83C\uDFF3\uFE0F\u200D\uD83C\uDF08")) {
            val parsed = parse_vcards(contact_to_vcard(contact(pronouns = value)))
            assertEquals(1, parsed.size)
            assertEquals(value, parsed.first().pronouns)
        }
    }

    @Test
    fun `vcard export cannot gain a line from a pronouns value`() {
        val text = contact_to_vcard(contact(pronouns = "she/her\r\nTEL:+15550100"))
        assertTrue(text.contains("X-PRONOUNS:she/her  TEL:+15550100"))
        assertFalse(text.lines().any { it.startsWith("TEL") })
        assertEquals("", parse_vcards(text).first().phone)
    }

    @Test
    fun `vcard export leaves out blank pronouns`() {
        assertFalse(contact_to_vcard(contact()).contains("PRONOUNS"))
        assertFalse(contact_to_vcard(contact(pronouns = " \n ")).contains("PRONOUNS"))
    }

    @Test
    fun `vcard import reads every pronouns property name`() {
        for (key in listOf("PRONOUNS", "X-PRONOUNS", "X-ASTER-PRONOUNS", "PRONOUNS;LANGUAGE=en;PREF=1")) {
            assertEquals(key, "they/them", parse_vcards(card("$key:they/them")).first().pronouns)
        }
    }

    @Test
    fun `vcard import keeps the first pronouns value that is not blank`() {
        val text = card("PRONOUNS:", "X-PRONOUNS:she/her", "X-ASTER-PRONOUNS:they/them")
        assertEquals("she/her", parse_vcards(text).first().pronouns)
        assertEquals("", parse_vcards(card()).first().pronouns)
    }

    @Test
    fun `csv round trip keeps pronouns and leaves other contacts empty`() {
        val csv = contacts_to_csv(listOf(contact(pronouns = "she, her"), contact(id = "2").copy(email = "b@example.com")))
        assertEquals(listOf("she, her", ""), parse_csv_contacts(csv).map { it.pronouns })
    }

    @Test
    fun `csv export has no pronouns column when no contact has pronouns`() {
        assertFalse(contacts_to_csv(listOf(contact())).contains("Pronouns"))
    }

    @Test
    fun `merge keeps the first pronouns value that is set`() {
        assertEquals(
            "they/them",
            merge_contacts(listOf(contact(id = "a"), contact(id = "b", pronouns = "they/them"))).pronouns,
        )
        assertEquals(
            "she/her",
            merge_contacts(listOf(contact(id = "a", pronouns = "she/her"), contact(id = "b", pronouns = "they/them"))).pronouns,
        )
    }

    @Test
    fun `an address book sync edit keeps pronouns`() {
        val json = """{"first_name":"Ada","pronouns":"she/her"}"""
        val card = contact_card_from_json(json)
        val patched = JSONObject(patch_contact_json(json, card, card.copy(nickname = "Addie")))
        assertEquals("she/her", patched.getString("pronouns"))
    }

    @Test
    fun `an offline edit keeps pronouns set on another client`() {
        val merged = JSONObject(
            merge_contact_json(
                """{"first_name":"Ada"}""",
                """{"first_name":"Ada","company":"Acme"}""",
                """{"first_name":"Ada","pronouns":"she/her"}""",
            ),
        )
        assertEquals("she/her", merged.getString("pronouns"))
        assertEquals("Acme", merged.getString("company"))
    }

    @Test
    fun `search finds a contact by pronouns`() {
        assertTrue(contact_matches_query(contact(pronouns = "they/them"), "they"))
        assertFalse(contact_matches_query(contact(), "they"))
    }

    @Test
    fun `sharing one contact leaves pronouns out`() {
        val shared = contact(pronouns = "they/them")
        val text = contact_share_vcard(shared)
        assertFalse(text.contains("PRONOUNS"))
        assertFalse(text.contains("they/them"))
        assertTrue(text.contains("FN:Ada Lovelace"))
        assertTrue(text.contains("ada@example.com"))
        assertTrue(text.endsWith("END:VCARD\r\n"))
        assertEquals("Ada Lovelace", contact_share_text(shared))
    }

    @Test
    fun `a full export keeps pronouns`() {
        val contacts = listOf(contact(pronouns = "they/them"))
        assertTrue(contacts_to_vcard(contacts).contains("X-PRONOUNS:they/them"))
        assertTrue(contacts_to_csv(contacts).contains("they/them"))
    }

    @Test
    fun `a longer saved value is shortened only when it is edited`() {
        val saved = "a".repeat(260)
        assertEquals(saved, edited_pronouns(saved, saved))
        assertEquals("a".repeat(200), edited_pronouns(saved + "b", saved))
        assertEquals("", edited_pronouns("", saved))
        assertEquals("she/her", edited_pronouns(" she/her ", ""))
    }
}

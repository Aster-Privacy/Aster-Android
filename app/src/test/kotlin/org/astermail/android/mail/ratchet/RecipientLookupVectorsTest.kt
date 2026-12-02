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

package org.astermail.android.mail.ratchet

import org.astermail.android.mail.HostedRecipientDirectory
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class RecipientLookupVectorsTest {

    private fun cases(): List<JSONObject> {
        val stream = checkNotNull(javaClass.classLoader?.getResourceAsStream("recipient_lookup_vectors.json"))
        val root = JSONObject(stream.bufferedReader(Charsets.UTF_8).use { it.readText() })
        val list = root.getJSONArray("cases")
        return (0 until list.length()).map { list.getJSONObject(it) }
    }

    private fun expected_username(case: JSONObject): String =
        if (case.isNull("username")) "" else case.getString("username")

    @Test
    fun `lookup addresses match the shared table`() {
        for (case in cases()) {
            val input = case.getString("input")
            assertEquals(input, case.getString("address"), recipient_lookup_address(input))
        }
    }

    @Test
    fun `lookup usernames match the shared table`() {
        for (case in cases()) {
            val input = case.getString("input")
            assertEquals(input, expected_username(case), recipient_lookup_username(input))
        }
    }

    @Test
    fun `the username of a lookup address matches the username of its input`() {
        for (case in cases()) {
            val input = case.getString("input")
            assertEquals(input, expected_username(case), recipient_lookup_username(recipient_lookup_address(input)))
        }
    }

    @Test
    fun `hosted lookup usernames match the shared table`() {
        for (case in cases()) {
            val input = case.getString("input")
            val expected = if (case.isNull("hosted")) null else case.getString("hosted")
            assertEquals(input, expected, HostedRecipientDirectory.lookup_username(input))
            assertEquals(input, expected, HostedRecipientDirectory.lookup_username(recipient_lookup_address(input)))
        }
    }

    @Test
    fun `pin ids trim the same characters as lookups`() {
        for (case in cases()) {
            val input = case.getString("input")
            assertEquals(input, PinIdentity.canonical_id(trim_lookup_address(input)), PinIdentity.canonical_id(input))
        }
    }
}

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

package org.astermail.android.api.preferences

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class TrustedImageDomainsPreferenceTest {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    private fun load(raw: String) = merge_decrypted_preferences(json, raw, null)

    private fun prefs(vararg domains: String) = UserPreferences(trusted_image_domains = domains.toList())

    private fun rebase(server: UserPreferences, baseline: UserPreferences?, updated: UserPreferences) =
        rebase_preferences_changes(json, server, baseline, updated).trusted_image_domains

    @Test
    fun a_missing_or_malformed_list_reads_as_empty() {
        listOf("{}", """{"trusted_image_domains":null}""", """{"trusted_image_domains":"a.test"}""", """{"trusted_image_domains":{"a":1}}""")
            .forEach { assertEquals(it, emptyList<String>(), load(it).trusted_image_domains) }
        assertEquals(listOf("a.test"), load("""{"theme":"light","trusted_image_domains":["a.test",1,null]}""").trusted_image_domains)
    }

    @Test
    fun a_stale_edit_does_not_bring_back_a_removed_domain() {
        assertEquals(
            listOf("a.test", "c.test"),
            rebase(prefs("a.test"), prefs("a.test", "b.test"), prefs("a.test", "b.test", "c.test")),
        )
    }

    @Test
    fun a_stale_change_to_another_setting_keeps_the_server_list() {
        val stale = prefs("a.test", "b.test")

        assertEquals(listOf("a.test"), rebase(prefs("a.test"), stale, stale.copy(relative_dates = !stale.relative_dates)))
    }

    @Test
    fun a_removal_keeps_a_domain_added_elsewhere() {
        assertEquals(listOf("c.test"), rebase(prefs("a.test", "c.test"), prefs("a.test"), prefs()))
    }

    @Test
    fun without_a_baseline_the_server_list_stays() {
        assertEquals(listOf("a.test"), rebase(prefs("a.test"), null, prefs("b.test")))
    }

    @Test
    fun a_save_keeps_keys_this_version_does_not_know() {
        val raw = """{"trusted_image_domains":["a.test"],"setting_from_a_future_client":"kept"}"""
        val saved = json.parseToJsonElement(encode_preferences_preserving_unknown(json, load(raw), raw)).jsonObject

        assertEquals(JsonPrimitive("kept"), saved["setting_from_a_future_client"])
        assertEquals("""["a.test"]""", saved["trusted_image_domains"].toString())
    }
}

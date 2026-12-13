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
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShowDateHeadersPreferenceTest {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    private fun save(loaded_raw: String, fresh_raw: String, edit: (UserPreferences) -> UserPreferences): JsonObject {
        val baseline = merge_decrypted_preferences(json, loaded_raw, null)
        val updated = edit(baseline)
        val server_prefs = merge_decrypted_preferences(json, fresh_raw, baseline)
        val to_save = rebase_preferences_changes(json, server_prefs, baseline, updated)
        val payload = encode_preferences_preserving_unknown(json, to_save, fresh_raw)
        return json.parseToJsonElement(payload).jsonObject
    }

    @Test
    fun date_headers_are_off_by_default() {
        assertFalse(UserPreferences().show_date_headers)
        assertFalse(merge_decrypted_preferences(json, """{"theme":"dark"}""", null).show_date_headers)
    }

    @Test
    fun only_an_explicit_true_turns_them_on() {
        assertTrue(merge_decrypted_preferences(json, """{"show_date_headers":true}""", null).show_date_headers)
        assertFalse(merge_decrypted_preferences(json, """{"show_date_headers":false}""", null).show_date_headers)
        assertFalse(merge_decrypted_preferences(json, """{"show_date_headers":"true"}""", null).show_date_headers)
        assertFalse(merge_decrypted_preferences(json, """{"show_date_headers":1}""", null).show_date_headers)
        assertFalse(merge_decrypted_preferences(json, """{"show_date_headers":null}""", null).show_date_headers)
    }

    @Test
    fun turning_them_on_writes_the_shared_key_and_keeps_unknown_keys() {
        val blob = """{"theme":"light","web_only_setting":"kept"}"""
        val saved = save(blob, blob) { it.copy(show_date_headers = true) }
        assertEquals(JsonPrimitive(true), saved["show_date_headers"])
        assertEquals(JsonPrimitive("kept"), saved["web_only_setting"])
    }

    @Test
    fun an_unrelated_save_keeps_the_value_another_device_wrote() {
        val loaded = """{"theme":"light"}"""
        val fresh = """{"theme":"light","show_date_headers":true}"""
        val saved = save(loaded, fresh) { it.copy(relative_dates = false) }
        assertEquals(JsonPrimitive(true), saved["show_date_headers"])
    }
}

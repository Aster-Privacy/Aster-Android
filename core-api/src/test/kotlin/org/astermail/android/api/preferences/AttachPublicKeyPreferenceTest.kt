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

package org.astermail.android.api.preferences

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AttachPublicKeyPreferenceTest {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    @Test
    fun attaching_the_public_key_is_off_by_default() {
        assertFalse(UserPreferences().attach_public_key)
        assertFalse(merge_decrypted_preferences(json, """{"theme":"dark"}""", null).attach_public_key)
    }

    @Test
    fun the_synced_key_is_read_and_written_under_the_shared_name() {
        val prefs = merge_decrypted_preferences(json, """{"attach_public_key":true}""", null)

        assertTrue(prefs.attach_public_key)
        val saved = json.parseToJsonElement(encode_preferences_preserving_unknown(json, prefs, null)).jsonObject
        assertEquals(JsonPrimitive(true), saved["attach_public_key"])
    }
}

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

package org.astermail.android.auth

import java.security.MessageDigest
import java.util.Base64
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.astermail.android.api.preferences.PreferencesSaveResult
import org.astermail.android.api.preferences.UserPreferences
import org.astermail.android.api.preferences.merge_decrypted_preferences
import org.astermail.android.api.network.should_block_remote_images
import org.astermail.android.crypto.AesGcm
import org.astermail.android.ui.mail.setting_blocks_remote_images
import org.astermail.android.ui.mail.setting_removes_tracking_pixels
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SignupPreferencesTest {
    @Test
    fun new_account_preferences_are_encrypted_and_keep_tracking_protection() = runTest {
        val identity = "test signup identity"
        val result = save_signup_preferences(identity) { request ->
            assertEquals(0, request.expected_version)
            val key = MessageDigest.getInstance("SHA-256").digest((identity + "astermail-preferences-v1").toByteArray())
            val nonce = Base64.getDecoder().decode(request.preferences_nonce)
            assertEquals(12, nonce.size)
            val body = AesGcm.decrypt(key, nonce, Base64.getDecoder().decode(request.encrypted_preferences)).decodeToString()
            val fields = Json.parseToJsonElement(body).jsonObject
            assertEquals(8, fields.size)
            assertEquals("trackers", fields.getValue("external_content_blocking_mode").jsonPrimitive.content)
            assertEquals("true", fields.getValue("migration_tracker_blocking_v2_done").jsonPrimitive.content)
            val prefs = merge_decrypted_preferences(Json { encodeDefaults = true }, body, null)
            assertEquals("always", prefs.load_remote_images)
            assertFalse(prefs.block_external_images)
            assertFalse(setting_blocks_remote_images(prefs))
            assertTrue(should_block_remote_images(prefs.block_external_images, true))
            assertTrue(setting_removes_tracking_pixels(prefs))
            assertTrue(prefs.block_external_content && prefs.block_remote_fonts && prefs.block_remote_css)
            assertTrue(setting_blocks_remote_images(UserPreferences()))
            assertTrue(setting_blocks_remote_images(null))
            PreferencesSaveResult.SAVED
        }
        assertEquals(PreferencesSaveResult.SAVED, result)
    }

    @Test
    fun existing_preferences_are_never_overwritten() = runTest {
        var attempts = 0
        val result = save_signup_preferences("test signup identity") { request ->
            attempts++
            assertEquals(0, request.expected_version)
            PreferencesSaveResult.CONFLICT
        }
        assertEquals(1, attempts)
        assertEquals(PreferencesSaveResult.CONFLICT, result)
    }

    @Test
    fun missing_material_or_network_failure_keeps_the_private_default() = runTest {
        val missing = save_signup_preferences("") { throw AssertionError("Unexpected save") }
        assertEquals(PreferencesSaveResult.FAILED, missing)
        val failed = save_signup_preferences("test signup identity") { throw java.io.IOException() }
        assertEquals(PreferencesSaveResult.FAILED, failed)
        assertTrue(setting_blocks_remote_images(null))
    }
}

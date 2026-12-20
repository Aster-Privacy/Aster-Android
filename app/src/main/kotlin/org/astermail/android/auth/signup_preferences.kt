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
import java.security.SecureRandom
import java.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.astermail.android.api.preferences.PreferencesSaveResult
import org.astermail.android.api.preferences.SaveVersionedPreferencesRequest
import org.astermail.android.crypto.AccountDataWriter
import org.astermail.android.crypto.AesGcm
import org.astermail.android.mail.is_secret_identity_key

internal suspend fun save_signup_preferences(
    identity_key: String,
    save: suspend (SaveVersionedPreferencesRequest) -> PreferencesSaveResult,
): PreferencesSaveResult {
    if (!is_secret_identity_key(identity_key)) return PreferencesSaveResult.FAILED
    val payload = buildJsonObject {
        put("load_remote_images", "always")
        put("block_remote_images", false)
        put("block_external_content", true)
        put("external_content_blocking_mode", "trackers")
        put("block_remote_css", true)
        put("block_remote_fonts", true)
        put("block_tracking_pixels", true)
        put("migration_tracker_blocking_v2_done", true)
    }
    return try {
        val nonce = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val key = MessageDigest.getInstance("SHA-256")
            .digest((identity_key + AccountDataWriter.PREFERENCES_CONTEXT).toByteArray(Charsets.UTF_8))
        val sealed = try {
            AesGcm.encrypt(key, nonce, payload.toString().toByteArray(Charsets.UTF_8))
        } finally {
            key.fill(0)
        }
        val request = SaveVersionedPreferencesRequest(
            encrypted_preferences = Base64.getEncoder().encodeToString(sealed),
            preferences_nonce = Base64.getEncoder().encodeToString(nonce),
            expected_version = 0,
        )
        withTimeoutOrNull(5_000L) { save(request) } ?: PreferencesSaveResult.FAILED
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        PreferencesSaveResult.FAILED
    }
}

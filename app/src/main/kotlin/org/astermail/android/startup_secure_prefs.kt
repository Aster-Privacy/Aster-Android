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

package org.astermail.android

internal object startup_secure_prefs {

    val first_frame: List<String> = listOf(
        "aster_tokens_v1",
        "aster_accounts_v1",
        "aster_session_keys_v1",
        "aster_app_lock",
        "aster_db_meta",
        "aster_session_snapshots_v1",
        org.astermail.android.storage.SessionKeyStore.mail_legacy_retired_prefs_name,
        org.astermail.android.storage.SessionKeyStore.folder_key_pins_prefs_name,
        org.astermail.android.storage.SessionKeyStore.storage_legacy_retired_prefs_name,
        org.astermail.android.storage.SessionKeyStore.public_constants_retired_prefs_name,
        org.astermail.android.storage.SessionKeyStore.vault_generation_floor_prefs_name,
        "aster_preferences_cache",
        "aster_app_lock_biometric",
        "aster_app_lock_device",
        org.astermail.android.mail.ratchet.RatchetStateStore.prefs_name,
        org.astermail.android.mail.ratchet.RatchetIdentityPinStore.prefs_name,
        org.astermail.android.mail.ratchet.RatchetPlaintextCache.prefs_name,
        org.astermail.android.storage.TrustedDeviceStore.prefs_name,
        org.astermail.android.guard.GuardDeviceStore.PREFS_NAME,
    )

    val deferred: List<String> = listOf(
        org.astermail.android.storage.SessionKeyStore.scheduled_untagged_prefs_name,
        "aster_unifiedpush_secure",
        "aster_compose_seed",
        "aster_recent_emoji_v1",
        "aster_unsubscribed_sender_keys",
        "aster_outbox_file_key",
        org.astermail.android.mail.extraction.receipt_review_secure_prefs_name,
        org.astermail.android.storage.FamilyInviteStore.prefs_name,
    )

    val sealed: List<String> = listOf(
        "aster_session_keys_v1",
        "aster_session_snapshots_v1",
    )
}

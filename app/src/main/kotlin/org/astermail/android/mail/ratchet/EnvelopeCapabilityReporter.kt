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

import android.content.Context
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID
import org.astermail.android.api.ratchet.EnvelopeCapabilityResponse
import org.astermail.android.api.ratchet.RatchetApi
import org.astermail.android.api.ratchet.ReportEnvelopeCapabilityRequest
import org.astermail.android.crypto.ratchet.RecoveryLaneKey

data class EnvelopeCapabilityReport(
    val at_ms: Long,
    val identity_fingerprint: String,
    val pq_identity_fingerprint: String = "",
    val pgp_external_version: Int = 0,
    val address_identity_version: Int = 0,
    val bound_envelope_version: Int = 0,
    val x3dh_max_version: Int = 0,
    val ratchet_sync_version: Int = 0,
    val recovery_backup_version: Int = 0,
    val session_tag: String = "",
    val recovery_lane_version: Int = 0,
    val stored_field_version: Int = 0,
)

interface EnvelopeCapabilityStore {
    fun get_client_id(): String?
    fun put_client_id(client_id: String)
    fun get_last_report(user_id: String): EnvelopeCapabilityReport?
    fun put_last_report(user_id: String, report: EnvelopeCapabilityReport)
}

class SharedPrefsEnvelopeCapabilityStore(private val context: Context) : EnvelopeCapabilityStore {

    private fun prefs() = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun get_client_id(): String? = prefs().getString(CLIENT_ID_KEY, null)

    override fun put_client_id(client_id: String) {
        prefs().edit().putString(CLIENT_ID_KEY, client_id).apply()
    }

    override fun get_last_report(user_id: String): EnvelopeCapabilityReport? {
        val stored = runCatching { prefs().getString(LAST_REPORTED_PREFIX + user_id, null) }
            .getOrNull() ?: return null
        val parts = stored.split('|')
        val at_ms = parts.firstOrNull()?.toLongOrNull() ?: return null
        return EnvelopeCapabilityReport(
            at_ms,
            parts.getOrElse(1) { "" },
            parts.getOrElse(2) { "" },
            parts.getOrNull(3)?.toIntOrNull() ?: 0,
            parts.getOrNull(4)?.toIntOrNull() ?: 0,
            parts.getOrNull(5)?.toIntOrNull() ?: 0,
            parts.getOrNull(6)?.toIntOrNull() ?: 0,
            parts.getOrNull(7)?.toIntOrNull() ?: 0,
            parts.getOrNull(8)?.toIntOrNull() ?: 0,
            parts.getOrElse(9) { "" },
            parts.getOrNull(10)?.toIntOrNull() ?: 0,
            parts.getOrNull(11)?.toIntOrNull() ?: 0,
        )
    }

    override fun put_last_report(user_id: String, report: EnvelopeCapabilityReport) {
        prefs().edit()
            .putString(
                LAST_REPORTED_PREFIX + user_id,
                "${report.at_ms}|${report.identity_fingerprint}|${report.pq_identity_fingerprint}|${report.pgp_external_version}|${report.address_identity_version}|${report.bound_envelope_version}|${report.x3dh_max_version}|${report.ratchet_sync_version}|${report.recovery_backup_version}|${report.session_tag}|${report.recovery_lane_version}|${report.stored_field_version}",
            )
            .apply()
    }

    private companion object {
        const val PREFS_NAME = "envelope_capability"
        const val CLIENT_ID_KEY = "client_id"
        const val LAST_REPORTED_PREFIX = "last_reported_"
    }
}

class EnvelopeCapabilityReporter(
    private val store: EnvelopeCapabilityStore,
    private val ratchet_api: RatchetApi,
    private val new_client_id: () -> String = { UUID.randomUUID().toString() },
    private val now_ms: () -> Long = { System.currentTimeMillis() },
) {

    fun last_lane_version(user_id: String): Int? = store.get_last_report(user_id)?.recovery_lane_version

    suspend fun report_if_due(
        user_id: String,
        identity_public_b64: String?,
        pq_identity_public_b64: String? = null,
        holds_pq_identity_secret: Boolean = false,
        force: Boolean = false,
        one_time_prekeys_readable: Boolean = false,
        session_id: String? = null,
        recovery_lane_version: Int = 0,
        is_lane_version_known: Boolean = true,
    ): EnvelopeCapabilityResponse? {
        if (user_id.isBlank()) return null

        val x3dh_max_version = reported_x3dh_max_version(one_time_prekeys_readable)

        val now = now_ms()
        val fingerprint = identity_fingerprint(identity_public_b64)
        val pq_fingerprint = pq_identity_fingerprint(pq_identity_public_b64, holds_pq_identity_secret)
        val last = store.get_last_report(user_id)
        val session_tag = session_tag(session_id)

        if (!force &&
            last != null &&
            last.at_ms > 0L &&
            last.identity_fingerprint == fingerprint &&
            last.pq_identity_fingerprint == pq_fingerprint &&
            last.pgp_external_version == PGP_EXTERNAL_VERSION &&
            last.address_identity_version == ADDRESS_IDENTITY_VERSION &&
            last.bound_envelope_version == BOUND_ENVELOPE_VERSION &&
            last.ratchet_sync_version == RATCHET_SYNC_VERSION &&
            last.recovery_backup_version == RECOVERY_BACKUP_VERSION &&
            last.session_tag == session_tag &&
            (last.recovery_lane_version == recovery_lane_version ||
                (!is_lane_version_known && last.recovery_lane_version > 0)) &&
            last.stored_field_version == STORED_FIELD_VERSION &&
            (last.x3dh_max_version.takeIf { it > 0 } ?: X3DH_MAX_VERSION) == x3dh_max_version &&
            now - last.at_ms in 0 until REPORT_INTERVAL_MS + (if (is_lane_version_known) 0L else UNKNOWN_VERSION_WAIT_MS)
        ) {
            return null
        }

        val client_id = store.get_client_id() ?: new_client_id().also { store.put_client_id(it) }

        val response = runCatching {
            ratchet_api.report_envelope_capability(
                ReportEnvelopeCapabilityRequest(
                    client_id = client_id,
                    max_envelope_marker = MAX_ENVELOPE_MARKER,
                    platform = PLATFORM,
                    identity_fingerprint = fingerprint.ifEmpty { null },
                    pq_identity_fingerprint = pq_fingerprint.ifEmpty { null },
                    x3dh_max_version = x3dh_max_version,
                    pgp_external_version = PGP_EXTERNAL_VERSION,
                    bound_envelope_version = BOUND_ENVELOPE_VERSION,
                    address_identity_version = ADDRESS_IDENTITY_VERSION,
                    ratchet_sync_version = RATCHET_SYNC_VERSION,
                    recovery_backup_version = RECOVERY_BACKUP_VERSION,
                    recovery_lane_version = recovery_lane_version.takeIf { it > 0 },
                    stored_field_version = STORED_FIELD_VERSION,
                ),
            )
        }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
            .getOrNull()

        if (response != null && response.success) {
            store.put_last_report(
                user_id,
                EnvelopeCapabilityReport(
                    now,
                    fingerprint,
                    pq_fingerprint,
                    PGP_EXTERNAL_VERSION,
                    ADDRESS_IDENTITY_VERSION,
                    BOUND_ENVELOPE_VERSION,
                    x3dh_max_version,
                    RATCHET_SYNC_VERSION,
                    RECOVERY_BACKUP_VERSION,
                    session_tag,
                    recovery_lane_version,
                    STORED_FIELD_VERSION,
                ),
            )
        }
        return response
    }

    private fun session_tag(session_id: String?): String {
        val trimmed = session_id?.trim().orEmpty()
        if (trimmed.isEmpty() || trimmed.length > MAX_SESSION_ID_LEN) return ""
        val digest = MessageDigest.getInstance("SHA-256")
            .digest((SESSION_TAG_CONTEXT + trimmed).toByteArray(Charsets.UTF_8))
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest.copyOf(SESSION_TAG_BYTES))
    }

    private fun identity_fingerprint(identity_public_b64: String?): String {
        if (identity_public_b64.isNullOrBlank()) return ""

        return runCatching {
            val point = Base64.getDecoder().decode(identity_public_b64)
            if (point.size != IDENTITY_POINT_LEN || point[0] != UNCOMPRESSED_POINT_TAG) return ""
            Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(point))
        }.getOrDefault("")
    }

    private fun pq_identity_fingerprint(
        pq_identity_public_b64: String?,
        holds_pq_identity_secret: Boolean,
    ): String {
        if (!holds_pq_identity_secret || pq_identity_public_b64.isNullOrBlank()) return ""

        return runCatching {
            val key = Base64.getDecoder().decode(pq_identity_public_b64)
            if (key.size != ML_KEM_768_PUBLIC_KEY_LEN) return ""
            Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(key))
        }.getOrDefault("")
    }

    companion object {
        const val MAX_ENVELOPE_MARKER: Int = 4
        const val X3DH_MAX_VERSION: Int = X3dh.VERSION_MAX
        const val X3DH_ONE_TIME_READ_VERSION: Int = X3dh.VERSION_ONE_TIME_BOUND
        const val PGP_EXTERNAL_VERSION: Int = 1
        const val BOUND_ENVELOPE_VERSION: Int = 2
        const val RATCHET_SYNC_VERSION: Int = 3
        const val RECOVERY_BACKUP_VERSION: Int = 2
        const val STORED_FIELD_VERSION: Int = 1
        const val RECOVERY_LANE_VERSION: Int = RecoveryLaneKey.SEALED_STORAGE_VERSION
        const val ADDRESS_IDENTITY_VERSION: Int = AddressIdentityDirectory.ADDRESS_IDENTITY_VERSION
        const val PLATFORM: String = "android"
        const val REPORT_INTERVAL_MS: Long = 7L * 24 * 60 * 60 * 1000
        const val UNKNOWN_VERSION_WAIT_MS: Long = 24L * 60 * 60 * 1000
        private const val IDENTITY_POINT_LEN: Int = 65
        private const val UNCOMPRESSED_POINT_TAG: Byte = 0x04
        private const val ML_KEM_768_PUBLIC_KEY_LEN: Int = 1184
        private const val MAX_SESSION_ID_LEN: Int = 128
        private const val SESSION_TAG_BYTES: Int = 16
        private const val SESSION_TAG_CONTEXT: String = "aster-capability-session:"

        fun reported_x3dh_max_version(one_time_prekeys_readable: Boolean): Int =
            when {
                !one_time_prekeys_readable -> X3DH_MAX_VERSION
                ADVERTISE_HANDSHAKE_V5 -> HandshakeV5.VERSION
                else -> X3DH_ONE_TIME_READ_VERSION
            }
    }
}

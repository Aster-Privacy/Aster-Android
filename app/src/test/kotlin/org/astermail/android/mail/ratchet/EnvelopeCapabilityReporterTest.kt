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

import java.security.MessageDigest
import java.util.Base64
import kotlinx.coroutines.test.runTest
import org.astermail.android.api.ratchet.EnvelopeCapabilityResponse
import org.astermail.android.api.ratchet.PostStateOutcome
import org.astermail.android.api.ratchet.PqSecretResponse
import org.astermail.android.api.ratchet.PrekeyBundleResponse
import org.astermail.android.api.ratchet.PutStateOutcome
import org.astermail.android.api.ratchet.RatchetApi
import org.astermail.android.api.ratchet.RatchetStateResponse
import org.astermail.android.api.ratchet.ReportEnvelopeCapabilityRequest
import org.astermail.android.api.ratchet.UploadPrekeyBundleRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class FakeStore : EnvelopeCapabilityStore {
    var client_id: String? = null
    val last_reported = mutableMapOf<String, EnvelopeCapabilityReport>()

    override fun get_client_id(): String? = client_id

    override fun put_client_id(client_id: String) {
        this.client_id = client_id
    }

    override fun get_last_report(user_id: String): EnvelopeCapabilityReport? = last_reported[user_id]

    override fun put_last_report(user_id: String, report: EnvelopeCapabilityReport) {
        last_reported[user_id] = report
    }

    fun last_reported_at_ms(user_id: String): Long = last_reported[user_id]?.at_ms ?: 0L
}

private class FakeRatchetApi(
    private val response: EnvelopeCapabilityResponse? = EnvelopeCapabilityResponse(
        success = true,
        min_supported_marker = 4,
        pq_hybrid_enabled = true,
        identity_verified = true,
    ),
    private val thrown: Throwable? = null,
) : RatchetApi {
    val requests = mutableListOf<ReportEnvelopeCapabilityRequest>()

    override suspend fun report_envelope_capability(
        request: ReportEnvelopeCapabilityRequest,
    ): EnvelopeCapabilityResponse? {
        requests.add(request)
        thrown?.let { throw it }
        return response
    }

    override suspend fun fetch_state(conversation_id_b64: String): RatchetStateResponse? = null
    override suspend fun post_state(
        conversation_id_b64: String,
        encrypted_state: String,
        state_nonce: String,
    ): PostStateOutcome = PostStateOutcome.Failure(500)

    override suspend fun put_state(
        conversation_id_b64: String,
        encrypted_state: String,
        state_nonce: String,
        expected_version: Int,
    ): PutStateOutcome = PutStateOutcome.Failure(500)

    override suspend fun fetch_pq_secret(key_id: Int): PqSecretResponse? = null
    override suspend fun fetch_prekey_bundle(username: String, email: String): PrekeyBundleResponse? = null
    override suspend fun delete_state(conversation_id_b64: String): Boolean = false
    override suspend fun upload_prekey_bundle(request: UploadPrekeyBundleRequest): Boolean = false
}

class EnvelopeCapabilityReporterTest {

    private val user_id = "11111111-2222-3333-4444-555555555555"

    private fun identity_point(fill: Byte): String =
        Base64.getEncoder().encodeToString(ByteArray(65) { if (it == 0) 0x04 else fill })

    private fun expected_fingerprint(point_b64: String): String =
        Base64.getEncoder().encodeToString(
            MessageDigest.getInstance("SHA-256").digest(Base64.getDecoder().decode(point_b64)),
        )

    private val identity = identity_point(0x11)

    private fun pq_key(fill: Byte): String =
        Base64.getEncoder().encodeToString(ByteArray(1184) { fill })

    private val pq_identity = pq_key(0x22)

    private fun reporter(
        store: EnvelopeCapabilityStore,
        api: RatchetApi,
        now: () -> Long,
        client_id: String = "fixed-client-id",
    ) = EnvelopeCapabilityReporter(
        store = store,
        ratchet_api = api,
        new_client_id = { client_id },
        now_ms = now,
    )

    @Test
    fun attests_the_post_quantum_key_when_the_secret_is_held() = runTest {
        val store = FakeStore()
        val api = FakeRatchetApi()

        reporter(store, api, now = { 1_000L })
            .report_if_due(user_id, identity, pq_identity, holds_pq_identity_secret = true)

        assertEquals(expected_fingerprint(pq_identity), api.requests[0].pq_identity_fingerprint)
    }

    @Test
    fun attests_nothing_when_the_post_quantum_secret_is_missing() = runTest {
        val store = FakeStore()
        val api = FakeRatchetApi()

        reporter(store, api, now = { 1_000L })
            .report_if_due(user_id, identity, pq_identity, holds_pq_identity_secret = false)

        assertNull(api.requests[0].pq_identity_fingerprint)
    }

    @Test
    fun reports_again_as_soon_as_the_post_quantum_key_arrives() = runTest {
        val store = FakeStore()
        val api = FakeRatchetApi()

        reporter(store, api, now = { 1_000L })
            .report_if_due(user_id, identity, pq_identity, holds_pq_identity_secret = false)
        reporter(store, api, now = { 2_000L })
            .report_if_due(user_id, identity, pq_identity, holds_pq_identity_secret = true)

        assertEquals(2, api.requests.size)
        assertEquals(expected_fingerprint(pq_identity), api.requests[1].pq_identity_fingerprint)
    }

    @Test
    fun a_wrong_length_post_quantum_key_is_never_attested() = runTest {
        val store = FakeStore()
        val api = FakeRatchetApi()

        reporter(store, api, now = { 1_000L })
            .report_if_due(user_id, identity, identity, holds_pq_identity_secret = true)

        assertNull(api.requests[0].pq_identity_fingerprint)
    }

    @Test
    fun reports_marker_four_because_android_decapsulates_ml_kem() = runTest {
        val store = FakeStore()
        val api = FakeRatchetApi()

        val response = reporter(store, api, now = { 1_000L }).report_if_due(user_id, identity)

        assertEquals(1, api.requests.size)
        assertEquals(4, api.requests[0].max_envelope_marker)
        assertEquals("android", api.requests[0].platform)
        assertEquals("fixed-client-id", api.requests[0].client_id)
        assertEquals(true, response?.pq_hybrid_enabled)
        assertEquals(1, api.requests[0].pgp_external_version)
        assertEquals(1, store.last_reported[user_id]?.pgp_external_version)
        assertEquals(1, api.requests[0].address_identity_version)
        assertEquals(1, store.last_reported[user_id]?.address_identity_version)
    }

    @Test
    fun reports_again_when_the_stored_report_predates_address_identities() = runTest {
        val store = FakeStore()
        val api = FakeRatchetApi()

        reporter(store, api, now = { 1_000L }).report_if_due(user_id, identity)
        val stored = store.last_reported.getValue(user_id)
        store.last_reported[user_id] = stored.copy(address_identity_version = 0)
        reporter(store, api, now = { 2_000L }).report_if_due(user_id, identity)

        assertEquals(2, api.requests.size)
        assertEquals(1, api.requests[1].address_identity_version)
    }

    @Test
    fun reports_again_when_the_stored_report_predates_external_key_support() = runTest {
        val store = FakeStore()
        val api = FakeRatchetApi()

        reporter(store, api, now = { 1_000L }).report_if_due(user_id, identity)
        val stored = store.last_reported.getValue(user_id)
        store.last_reported[user_id] = stored.copy(pgp_external_version = 0)
        reporter(store, api, now = { 2_000L }).report_if_due(user_id, identity)

        assertEquals(2, api.requests.size)
        assertEquals(1, api.requests[1].pgp_external_version)
    }

    @Test
    fun reports_that_android_reads_transcript_bound_envelopes() = runTest {
        val store = FakeStore()
        val api = FakeRatchetApi()

        reporter(store, api, now = { 1_000L }).report_if_due(user_id, identity)

        assertEquals(2, EnvelopeCapabilityReporter.BOUND_ENVELOPE_VERSION)
        assertEquals(2, api.requests[0].bound_envelope_version)
        assertEquals(2, store.last_reported[user_id]?.bound_envelope_version)
    }

    @Test
    fun reports_again_when_the_stored_report_predates_transcript_bound_envelopes() = runTest {
        val store = FakeStore()
        val api = FakeRatchetApi()

        reporter(store, api, now = { 1_000L }).report_if_due(user_id, identity)
        val stored = store.last_reported.getValue(user_id)
        store.last_reported[user_id] = stored.copy(bound_envelope_version = 1)
        reporter(store, api, now = { 2_000L }).report_if_due(user_id, identity)

        assertEquals(2, api.requests.size)
        assertEquals(2, api.requests[1].bound_envelope_version)
    }

    @Test
    fun reports_again_when_the_stored_report_predates_bound_envelopes() = runTest {
        val store = FakeStore()
        val api = FakeRatchetApi()

        reporter(store, api, now = { 1_000L }).report_if_due(user_id, identity)
        val stored = store.last_reported.getValue(user_id)
        store.last_reported[user_id] = stored.copy(bound_envelope_version = 0)
        reporter(store, api, now = { 2_000L }).report_if_due(user_id, identity)

        assertEquals(2, api.requests.size)
        assertEquals(2, api.requests[1].bound_envelope_version)
    }

    @Test
    fun persists_and_reuses_one_client_id_across_reports() = runTest {
        val store = FakeStore()
        val api = FakeRatchetApi()

        reporter(store, api, now = { 1_000L }, client_id = "first").report_if_due(user_id, identity)
        reporter(store, api, now = { 1_000L }, client_id = "second").report_if_due(user_id, identity, force = true)

        assertEquals("first", store.client_id)
        assertEquals(listOf("first", "first"), api.requests.map { it.client_id })
    }

    @Test
    fun skips_a_second_report_inside_the_interval() = runTest {
        val store = FakeStore()
        val api = FakeRatchetApi()

        reporter(store, api, now = { 1_000L }).report_if_due(user_id, identity)
        val second = reporter(store, api, now = { 1_000L + 60_000L }).report_if_due(user_id, identity)

        assertNull(second)
        assertEquals(1, api.requests.size)
    }

    @Test
    fun reports_again_once_the_interval_elapses() = runTest {
        val store = FakeStore()
        val api = FakeRatchetApi()
        val start = 1_000L

        reporter(store, api, now = { start }).report_if_due(user_id, identity)
        reporter(store, api, now = { start + EnvelopeCapabilityReporter.REPORT_INTERVAL_MS })
            .report_if_due(user_id, identity)

        assertEquals(2, api.requests.size)
        assertEquals(
            start + EnvelopeCapabilityReporter.REPORT_INTERVAL_MS,
            store.last_reported_at_ms(user_id),
        )
    }

    @Test
    fun re_reports_after_the_server_ttl_is_shorter_than_the_client_interval() {
        assertTrue(
            "clients must re-report well inside the server's 90 day capability ttl",
            EnvelopeCapabilityReporter.REPORT_INTERVAL_MS < 90L * 24 * 60 * 60 * 1000,
        )
    }

    @Test
    fun a_failed_report_is_retried_on_the_next_bootstrap() = runTest {
        val store = FakeStore()
        val api = FakeRatchetApi(response = null)

        assertNull(reporter(store, api, now = { 1_000L }).report_if_due(user_id, identity))
        assertEquals(0L, store.last_reported_at_ms(user_id))

        reporter(store, api, now = { 2_000L }).report_if_due(user_id, identity)
        assertEquals(2, api.requests.size)
    }

    @Test
    fun an_unsuccessful_response_does_not_count_as_reported() = runTest {
        val store = FakeStore()
        val api = FakeRatchetApi(
            response = EnvelopeCapabilityResponse(success = false, min_supported_marker = null),
        )

        reporter(store, api, now = { 1_000L }).report_if_due(user_id, identity)

        assertEquals(0L, store.last_reported_at_ms(user_id))
    }

    @Test
    fun a_throwing_api_does_not_crash_the_caller() = runTest {
        val store = FakeStore()
        val api = FakeRatchetApi(thrown = IllegalStateException("offline"))

        assertNull(reporter(store, api, now = { 1_000L }).report_if_due(user_id, identity))
        assertEquals(0L, store.last_reported_at_ms(user_id))
    }

    @Test
    fun a_blank_user_id_is_never_reported() = runTest {
        val store = FakeStore()
        val api = FakeRatchetApi()

        assertNull(reporter(store, api, now = { 1_000L }).report_if_due("  ", identity))

        assertEquals(0, api.requests.size)
        assertNull(store.client_id)
    }

    @Test
    fun reports_the_fingerprint_of_the_identity_key_it_holds() = runTest {
        val store = FakeStore()
        val api = FakeRatchetApi()

        reporter(store, api, now = { 1_000L }).report_if_due(user_id, identity)

        assertEquals(expected_fingerprint(identity), api.requests[0].identity_fingerprint)
    }

    @Test
    fun the_fingerprint_matches_the_shared_cross_client_vector() = runTest {
        val store = FakeStore()
        val api = FakeRatchetApi()

        reporter(store, api, now = { 1_000L }).report_if_due(user_id, identity)

        assertEquals(
            "8LkxWgRZ2rerX6aQPnM8kXdhFUIWzZDl2XnabIUsYCo=",
            api.requests[0].identity_fingerprint,
        )
    }

    @Test
    fun a_missing_identity_key_reports_no_fingerprint() = runTest {
        val store = FakeStore()
        val api = FakeRatchetApi()

        reporter(store, api, now = { 1_000L }).report_if_due(user_id, null)

        assertNull(api.requests[0].identity_fingerprint)
    }

    @Test
    fun a_malformed_identity_key_reports_no_fingerprint() = runTest {
        val store = FakeStore()
        val api = FakeRatchetApi()

        reporter(store, api, now = { 1_000L }).report_if_due(user_id, "not-a-point")

        assertNull(api.requests[0].identity_fingerprint)
    }

    @Test
    fun a_rotated_identity_key_reports_immediately() = runTest {
        val store = FakeStore()
        val api = FakeRatchetApi()
        val rotated = identity_point(0x22)

        reporter(store, api, now = { 1_000L }).report_if_due(user_id, identity)
        reporter(store, api, now = { 2_000L }).report_if_due(user_id, rotated)

        assertEquals(2, api.requests.size)
        assertEquals(expected_fingerprint(rotated), api.requests[1].identity_fingerprint)
    }

    @Test
    fun a_clock_that_moved_backwards_reports_instead_of_going_silent() = runTest {
        val store = FakeStore()
        val api = FakeRatchetApi()

        reporter(store, api, now = { 10_000_000L }).report_if_due(user_id, identity)
        reporter(store, api, now = { 5_000L }).report_if_due(user_id, identity)

        assertEquals(2, api.requests.size)
    }

    @Test
    fun reports_the_ratchet_sync_and_recovery_backup_versions() = runTest {
        val store = FakeStore()
        val api = FakeRatchetApi()

        reporter(store, api, now = { 1_000L })
            .report_if_due(user_id, identity, pq_identity, holds_pq_identity_secret = true)

        assertEquals(3, api.requests[0].ratchet_sync_version)
        assertEquals(2, api.requests[0].recovery_backup_version)
        assertEquals(3, store.last_reported[user_id]?.ratchet_sync_version)
        assertEquals(2, store.last_reported[user_id]?.recovery_backup_version)
    }

    @Test
    fun reports_again_when_the_saved_report_predates_the_sync_versions() = runTest {
        val store = FakeStore()
        val api = FakeRatchetApi()
        reporter(store, api, now = { 1_000L })
            .report_if_due(user_id, identity, pq_identity, holds_pq_identity_secret = true)
        store.last_reported[user_id] = store.last_reported.getValue(user_id)
            .copy(ratchet_sync_version = 0, recovery_backup_version = 0)

        reporter(store, api, now = { 2_000L })
            .report_if_due(user_id, identity, pq_identity, holds_pq_identity_secret = true)

        assertEquals(2, api.requests.size)
        assertEquals(3, api.requests[1].ratchet_sync_version)
    }

    @Test
    fun reports_again_right_after_a_new_sign_in_on_the_same_install() = runTest {
        val store = FakeStore()
        val api = FakeRatchetApi()

        reporter(store, api, now = { 1_000L }).report_if_due(user_id, identity, session_id = "session-a")
        reporter(store, api, now = { 2_000L }).report_if_due(user_id, identity, session_id = "session-a")
        assertEquals(1, api.requests.size)

        reporter(store, api, now = { 3_000L }).report_if_due(user_id, identity, session_id = "session-b")
        assertEquals(2, api.requests.size)
        assertEquals(api.requests[0].client_id, api.requests[1].client_id)
    }

    @Test
    fun a_report_from_before_sessions_were_tracked_is_sent_again() = runTest {
        val store = FakeStore()
        val api = FakeRatchetApi()

        reporter(store, api, now = { 1_000L }).report_if_due(user_id, identity)
        reporter(store, api, now = { 2_000L }).report_if_due(user_id, identity, session_id = "session-a")

        assertEquals(2, api.requests.size)
    }

    @Test
    fun the_stored_report_never_holds_the_raw_session_id() = runTest {
        val store = FakeStore()
        val api = FakeRatchetApi()

        reporter(store, api, now = { 1_000L }).report_if_due(user_id, identity, session_id = "session-a")

        val tag = store.last_reported.getValue(user_id).session_tag
        assertTrue(tag.isNotEmpty())
        assertFalse(tag.contains("session-a"))
        assertFalse(tag.contains('|'))
    }

    @Test
    fun reports_the_stored_field_version_again_after_an_update_adds_it() = runTest {
        val store = FakeStore()
        val api = FakeRatchetApi()
        reporter(store, api, now = { 1_000L })
            .report_if_due(user_id, identity, pq_identity, holds_pq_identity_secret = true)
        assertEquals(1, api.requests[0].stored_field_version)
        store.last_reported[user_id] = store.last_reported.getValue(user_id).copy(stored_field_version = 0)

        reporter(store, api, now = { 2_000L })
            .report_if_due(user_id, identity, pq_identity, holds_pq_identity_secret = true)

        assertEquals(2, api.requests.size)
    }
}

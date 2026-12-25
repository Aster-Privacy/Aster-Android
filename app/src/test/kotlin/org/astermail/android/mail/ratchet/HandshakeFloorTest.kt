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

import org.astermail.android.BuildConfig
import org.astermail.android.mail.PostQuantumSendGate
import org.astermail.android.mail.post_quantum_send_gate
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HandshakeFloorTest {

    @After
    fun teardown() {
        HandshakeFloorSwitch.enforced_override = null
        MinimumHandshakeSwitch.enforced_override = null
        MinimumHandshakeSwitch.since_ms_override = null
        X3dh.require_signed_ratchet_keys = false
    }

    @Test
    fun `the switch follows the build flag until a test overrides it`() {
        assertEquals(BuildConfig.ENFORCE_REMEMBERED_HANDSHAKE_FLOOR, HandshakeFloorSwitch.enforced)
        assertTrue(BuildConfig.ENFORCE_REMEMBERED_HANDSHAKE_FLOOR)
        HandshakeFloorSwitch.enforced_override = false
        assertFalse(HandshakeFloorSwitch.enforced)
    }

    @Test
    fun `the minimum handshake version is off in the build`() {
        assertFalse(BuildConfig.ENFORCE_MINIMUM_HANDSHAKE_VERSION)
        assertEquals(0L, BuildConfig.MINIMUM_HANDSHAKE_SINCE_MS)
        assertFalse(MinimumHandshakeSwitch.enforced)
        assertEquals(0L, MinimumHandshakeSwitch.since_ms)
    }

    @Test
    fun `every version opens while the minimum is off`() {
        for (version in listOf(null, 1, 2, 3, 4, 5)) {
            assertFalse(MinimumHandshake.refuses_opening(version, 2_000_000L, enforced = false, since_ms = 1_000L))
        }
    }

    @Test
    fun `the minimum applies from the configured time`() {
        for (version in listOf(null, 1, 2, 3, 4)) {
            assertTrue(MinimumHandshake.refuses_opening(version, 1_000_000L, enforced = true, since_ms = 1_000L))
            assertTrue(MinimumHandshake.refuses_opening(version, 2_000_000L, enforced = true, since_ms = 1_000L))
            assertFalse(MinimumHandshake.refuses_opening(version, 999_999L, enforced = true, since_ms = 1_000L))
        }
        assertFalse(MinimumHandshake.refuses_opening(HandshakeV5.VERSION, 2_000_000L, enforced = true, since_ms = 1_000L))
    }

    @Test
    fun `the minimum waits for a received time and a configured time`() {
        assertFalse(MinimumHandshake.refuses_opening(3, null, enforced = true, since_ms = 1_000L))
        assertFalse(MinimumHandshake.refuses_opening(3, 2_000_000L, enforced = true, since_ms = 0L))
    }

    @Test
    fun `switch off keeps the legacy first contact minimum`() {
        HandshakeFloorSwitch.enforced_override = false
        assertEquals(X3dh.VERSION_LEGACY, X3dh.minimum_sender_version())
        assertEquals(X3dh.VERSION_LEGACY, X3dh.negotiated_sender_version(null))
        assertEquals(X3dh.VERSION_LEGACY, X3dh.negotiated_sender_version(X3dh.VERSION_LEGACY))
        assertFalse(X3dh.session_below_minimum(X3dh.VERSION_LEGACY))
    }

    @Test
    fun `switch on raises the first contact minimum to the transcript bound version`() {
        HandshakeFloorSwitch.enforced_override = true
        assertEquals(X3dh.VERSION_TRANSCRIPT_BOUND, X3dh.minimum_sender_version())
        assertEquals(X3dh.VERSION_TRANSCRIPT_BOUND, X3dh.negotiated_sender_version(null))
        assertEquals(X3dh.VERSION_TRANSCRIPT_BOUND, X3dh.negotiated_sender_version(X3dh.VERSION_LEGACY))
        assertEquals(X3dh.VERSION_KEY_BOUND, X3dh.negotiated_sender_version(X3dh.VERSION_KEY_BOUND))
    }

    @Test
    fun `the signed key policy still wins over the first contact minimum`() {
        HandshakeFloorSwitch.enforced_override = true
        X3dh.require_signed_ratchet_keys = true
        assertEquals(X3dh.VERSION_MAX, X3dh.minimum_sender_version())
    }

    @Test
    fun `a started handshake below the remembered version is refused only with the switch on`() {
        assertFalse(HandshakeFloor.refuses_started_version(false, X3dh.VERSION_KEY_BOUND, X3dh.VERSION_ONE_TIME_BOUND))
        assertTrue(HandshakeFloor.refuses_started_version(true, X3dh.VERSION_KEY_BOUND, X3dh.VERSION_ONE_TIME_BOUND))
        assertTrue(HandshakeFloor.refuses_started_version(true, X3dh.VERSION_KEY_BOUND, HandshakeV5.VERSION))
        assertFalse(HandshakeFloor.refuses_started_version(true, HandshakeV5.VERSION, HandshakeV5.VERSION))
        assertFalse(HandshakeFloor.refuses_started_version(true, X3dh.VERSION_KEY_BOUND, X3dh.VERSION_KEY_BOUND))
        assertFalse(HandshakeFloor.refuses_started_version(true, X3dh.VERSION_TRANSCRIPT_BOUND, 0))
    }

    @Test
    fun `switch off remembers the negotiated version without a signature`() {
        assertEquals(X3dh.VERSION_KEY_BOUND, HandshakeFloor.version_to_remember(false, false, false, X3dh.VERSION_KEY_BOUND))
        assertEquals(HandshakeV5.VERSION, HandshakeFloor.version_to_remember(false, true, false, X3dh.VERSION_KEY_BOUND))
    }

    @Test
    fun `switch on remembers a version only when the account signature covers the post quantum key`() {
        assertNull(HandshakeFloor.version_to_remember(true, false, false, X3dh.VERSION_KEY_BOUND))
        assertNull(HandshakeFloor.version_to_remember(true, false, true, X3dh.VERSION_KEY_BOUND))
        assertNull(HandshakeFloor.version_to_remember(true, true, false, X3dh.VERSION_KEY_BOUND))
        assertEquals(HandshakeV5.VERSION, HandshakeFloor.version_to_remember(true, true, true, X3dh.VERSION_KEY_BOUND))
    }

    @Test
    fun `a classical fallback is refused for a contact with a seen post quantum signature only with the switch on`() {
        assertFalse(HandshakeFloor.refuses_classical(false, false, true))
        assertTrue(HandshakeFloor.refuses_classical(true, false, true))
        assertFalse(HandshakeFloor.refuses_classical(true, false, false))
        assertFalse(HandshakeFloor.refuses_classical(true, true, true))
    }

    @Test
    fun `switch off accepts a replacement entry bound on first owner contact`() {
        assertTrue(HandshakeFloor.accepts_replacement_entry(false, OwnerPinStatus.OK))
        assertTrue(HandshakeFloor.accepts_replacement_entry(false, OwnerPinStatus.FIRST))
        assertFalse(HandshakeFloor.accepts_replacement_entry(false, OwnerPinStatus.CHANGED))
        assertFalse(HandshakeFloor.accepts_replacement_entry(false, null))
    }

    @Test
    fun `switch on accepts a replacement entry only when the pinned owner key signs it`() {
        assertTrue(HandshakeFloor.accepts_replacement_entry(true, OwnerPinStatus.OK))
        assertFalse(HandshakeFloor.accepts_replacement_entry(true, OwnerPinStatus.FIRST))
        assertFalse(HandshakeFloor.accepts_replacement_entry(true, OwnerPinStatus.CHANGED))
        assertFalse(HandshakeFloor.accepts_replacement_entry(true, null))
    }

    @Test
    fun `the send gate refuses a contact that would lose post quantum protection`() = runTest {
        val coverage = PostQuantumCoverage(
            missing = listOf("b@aster.cx"),
            refused = listOf("b@aster.cx"),
        )
        assertEquals(PostQuantumSendGate.Refused(listOf("b@aster.cx")), post_quantum_send_gate(coverage) { emptyList() })
    }

    @Test
    fun `the send gate still prompts when nothing is refused`() = runTest {
        val coverage = PostQuantumCoverage(missing = listOf("b@aster.cx"))
        assertEquals(PostQuantumSendGate.Prompt(coverage), post_quantum_send_gate(coverage) { emptyList() })
    }

    @Test
    fun `the pgp fallback is refused before consent when a recipient refuses classical sealing`() = runTest {
        var sealed_with_pgp = false
        val result = runCatching {
            seal_internal_body_granted(
                recipients = listOf("b@aster.cx"),
                allow_non_post_quantum = true,
                seal_ratchet = { throw UnverifiedPrekeyBundleException("b@aster.cx") },
                seal_pgp = {
                    sealed_with_pgp = true
                    "pgp"
                },
            )
        }
        assertEquals("pgp", result.getOrThrow())
        assertTrue(sealed_with_pgp)

        sealed_with_pgp = false
        val refused = runCatching {
            kotlinx.coroutines.withContext(PostQuantumConsent(mapOf("b@aster.cx" to NO_BUNDLE_IDENTITY))) {
                seal_internal_body(
                    recipients = listOf("b@aster.cx"),
                    allow_non_post_quantum = true,
                    seal_ratchet = { throw UnverifiedPrekeyBundleException("b@aster.cx") },
                    seal_pgp = {
                        sealed_with_pgp = true
                        "pgp"
                    },
                    refuses_classical = { true },
                )
            }
        }.exceptionOrNull()
        assertTrue(refused is HandshakeFloorRefusedException)
        assertFalse(sealed_with_pgp)
    }
    @Test
    fun `a refused handshake leaves no derived material behind`() {
        val result = X3dh.SenderResult(
            shared_secret = ByteArray(32) { 7 },
            ephemeral_public_raw = ByteArray(32) { 8 },
            pq_ciphertext = ByteArray(16) { 9 },
            pq_key_id = 1,
            session_binding = ByteArray(32) { 10 },
        )
        HandshakeFloor.discard_started(result)
        assertTrue(result.shared_secret.all { it == 0.toByte() })
        assertTrue(result.ephemeral_public_raw.all { it == 0.toByte() })
        assertTrue(result.pq_ciphertext!!.all { it == 0.toByte() })
        assertTrue(result.session_binding!!.all { it == 0.toByte() })
        val source = java.io.File("src/main/kotlin/org/astermail/android/mail/ratchet/RatchetEncryptor.kt").readText()
        val refusal = source.substringAfter("HandshakeFloor.refuses_started_version(").substringBefore("DoubleRatchet.init_sender(")
        assertTrue(refusal.contains("HandshakeFloor.discard_started(x3dh_result)"))
    }

    @Test
    fun `a recovery copy is judged by its bound header version`() {
        for (version in listOf(null, 1, 2)) {
            assertTrue(MinimumHandshake.refuses_recovery_copy(version, 1_000_000L, enforced = true, since_ms = 1_000L))
            assertFalse(MinimumHandshake.refuses_recovery_copy(version, 999_999L, enforced = true, since_ms = 1_000L))
            assertFalse(MinimumHandshake.refuses_recovery_copy(version, null, enforced = true, since_ms = 1_000L))
            assertFalse(MinimumHandshake.refuses_recovery_copy(version, 2_000_000L, enforced = false, since_ms = 1_000L))
            assertFalse(MinimumHandshake.refuses_recovery_copy(version, 2_000_000L, enforced = true, since_ms = 0L))
        }
        assertFalse(
            MinimumHandshake.refuses_recovery_copy(
                HandshakeV5.HEADER_VERSION_BOUND,
                2_000_000L,
                enforced = true,
                since_ms = 1_000L,
            ),
        )
    }
}

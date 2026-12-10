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

package org.astermail.android.mail

import kotlinx.coroutines.test.runTest
import org.astermail.android.R
import org.astermail.android.mail.ratchet.HandshakeFloor
import org.astermail.android.mail.ratchet.HandshakeFloorRefusedException
import org.astermail.android.mail.ratchet.HandshakeFloorSwitch
import org.astermail.android.mail.ratchet.PostQuantumCoverage
import org.astermail.android.mail.ratchet.PostQuantumUnavailableException
import org.astermail.android.mail.ratchet.UnverifiedPrekeyBundleException
import org.astermail.android.mail.ratchet.seal_internal_body
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ReactionHandshakeRefusalTest {

    private val recipient = "friend@astermail.org"

    @After
    fun teardown() {
        HandshakeFloorSwitch.enforced_override = null
    }

    private suspend fun seal_reaction_failure(): Throwable {
        try {
            seal_internal_body(
                recipients = listOf(recipient),
                allow_non_post_quantum = false,
                seal_ratchet = { throw UnverifiedPrekeyBundleException(recipient) },
                seal_pgp = { "sealed" },
                refuses_classical = {
                    HandshakeFloor.refuses_classical(HandshakeFloorSwitch.enforced, is_own = false, pq_signed_seen = true)
                },
            )
        } catch (t: Throwable) {
            return t
        }
        fail("the reaction body sealed")
        throw IllegalStateException()
    }

    @Test
    fun `a refused reaction shows the handshake message with the switch on`() = runTest {
        HandshakeFloorSwitch.enforced_override = true
        val raw = seal_reaction_failure()
        assertTrue(raw is HandshakeFloorRefusedException)
        val surfaced = E2eEncryptionException("refused", raw)
        assertEquals(R.string.e2e_handshake_floor_refused, reaction_refusal_message(raw))
        assertEquals(R.string.e2e_handshake_floor_refused, reaction_refusal_message(surfaced))
        assertTrue(is_handshake_floor_refusal(IllegalStateException("wrapped", surfaced)))
    }

    @Test
    fun `a refused recipient in the coverage check shows the handshake message instead of the prompt`() {
        HandshakeFloorSwitch.enforced_override = true
        val missing = PostQuantumUnavailableException(listOf(recipient))
        val coverage = PostQuantumCoverage(missing = listOf(recipient), refused = listOf(recipient))
        assertEquals(R.string.e2e_handshake_floor_refused, reaction_refusal_message(missing, coverage))
    }

    @Test
    fun `with the switch off a reaction still reaches the post quantum prompt`() = runTest {
        HandshakeFloorSwitch.enforced_override = false
        val raw = seal_reaction_failure()
        assertTrue(raw is PostQuantumUnavailableException)
        assertNull(reaction_refusal_message(raw))
        assertNull(reaction_refusal_message(raw, PostQuantumCoverage(missing = listOf(recipient))))
        assertNull(reaction_refusal_message(IllegalStateException("reaction failed")))
    }
}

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

import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.astermail.android.crypto.storage_rotation.LANE_REPLAY_FIELD
import org.astermail.android.crypto.storage_rotation.VaultDraft
import org.astermail.android.crypto.storage_rotation.VaultEdit
import org.astermail.android.crypto.storage_rotation.VaultUpdateOutcome
import org.astermail.android.crypto.storage_rotation.VaultUpdater
import org.astermail.android.crypto.storage_rotation.VaultUpdates
import org.astermail.android.storage.SessionKeyStore
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Test

class LaneReplayVaultTest {
    private val sender = "bob@astermail.org"
    private val far_future = System.currentTimeMillis() + 10L * 365 * 24 * 60 * 60 * 1000

    private fun vault_holding(lane: JSONObject): Pair<LaneReplayVault, JSONObject> {
        val stored = JSONObject().put(LANE_REPLAY_FIELD, lane)
        val draft = VaultDraft(stored, mockk(relaxed = true))
        val updater = mockk<VaultUpdater>()
        coEvery { updater.latest() } returns draft
        coEvery { updater.update(any(), any()) } coAnswers {
            val edit = secondArg<suspend (VaultDraft) -> VaultEdit>()
            edit(draft)
            VaultUpdateOutcome.Unchanged(stored)
        }
        val updates = mockk<VaultUpdates>()
        every { updates.session() } returns updater
        val keys = SessionKeyStore(null).also { it.put_user_id("user1") }
        return LaneReplayVault(updates, keys) to stored
    }

    private fun latest_time(lane: JSONObject): Long {
        var latest = 0L
        lane.keys().forEach { name ->
            val record = lane.getJSONObject(name)
            latest = maxOf(latest, record.optLong("f"))
            val entries = record.optJSONArray("e") ?: JSONArray()
            for (index in 0 until entries.length()) latest = maxOf(latest, entries.getJSONObject(index).optLong("t"))
        }
        return latest
    }

    @Test
    fun `a far-future synced floor is read back clamped and written back clamped`() = runTest {
        val lane = JSONObject()
            .put(LaneReplay.GLOBAL_FLOOR_KEY, JSONObject().put("f", far_future))
            .put(
                sender,
                JSONObject().put("f", far_future).put(
                    "e",
                    JSONArray().put(JSONObject().put("k", "nonce").put("m", "msg").put("t", far_future)),
                ),
            )
        val (vault, stored) = vault_holding(lane)
        val limit = System.currentTimeMillis() + LaneReplay.FUTURE_MS + 60_000L

        val record = vault.record(sender)!!
        assertTrue(record.f <= limit)
        assertTrue(record.e.all { it.t <= limit })

        vault.flush()

        val written = stored.getJSONObject(LANE_REPLAY_FIELD)
        assertTrue(latest_time(written) in 1..limit)
    }
}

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

import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class LaneReplayTest {

    @Before
    fun set_up() {
        mockkStatic(android.util.Base64::class)
        every { android.util.Base64.encodeToString(any(), any()) } answers {
            java.util.Base64.getEncoder().encodeToString(firstArg())
        }
        every { android.util.Base64.decode(any<String>(), any()) } answers {
            java.util.Base64.getMimeDecoder().decode(firstArg<String>())
        }
    }

    @After
    fun tear_down() {
        unmockkStatic(android.util.Base64::class)
    }

    private fun full_record(count: Int): LaneReplayRecord = LaneReplayRecord(
        0,
        (1..count).map { LaneReplayEntry("k$it", "m$it", it.toLong()) },
    )

    @Test
    fun a_new_lane_is_fresh_and_recorded() {
        val claim = LaneReplay.claim(LaneReplay.EMPTY, "k", "m", 10)

        assertEquals(LaneFreshness.FRESH, claim.freshness)
        assertTrue(claim.changed)
        assertEquals(listOf(LaneReplayEntry("k", "m", 10)), claim.record.e)
    }

    @Test
    fun the_same_message_stays_fresh_and_another_message_is_a_replay() {
        val stored = LaneReplay.claim(LaneReplay.EMPTY, "k", "m", 10).record

        val again = LaneReplay.claim(stored, "k", "m", 10)
        val copy = LaneReplay.claim(stored, "k", "other", 10)

        assertEquals(LaneFreshness.FRESH, again.freshness)
        assertFalse(again.changed)
        assertEquals(LaneFreshness.REPLAYED, copy.freshness)
        assertFalse(copy.changed)
    }

    @Test
    fun eviction_raises_the_floor_to_the_highest_dropped_send_time() {
        val capped = LaneReplay.cap(full_record(LaneReplay.MAX_ENTRIES + 3))

        assertEquals(LaneReplay.MAX_ENTRIES, capped.e.size)
        assertEquals(3L, capped.f)
        assertEquals("k4", capped.e.first().k)
    }

    @Test
    fun an_evicted_lane_comes_back_as_a_replay() {
        val stored = LaneReplay.claim(full_record(LaneReplay.MAX_ENTRIES), "late", "m_late", 5_000).record

        assertEquals(1L, stored.f)
        assertFalse(stored.e.any { it.k == "k1" })
        assertEquals(LaneFreshness.REPLAYED, LaneReplay.claim(stored, "k1", "m1", 1).freshness)
        assertEquals(LaneFreshness.FRESH, LaneReplay.claim(stored, "k2", "m2", 2).freshness)
        assertEquals(LaneFreshness.FRESH, LaneReplay.claim(stored, "new", "m_new", 6_000).freshness)
    }

    @Test
    fun a_lane_at_or_below_the_floor_is_a_replay() {
        val stored = LaneReplayRecord(100, emptyList())

        assertEquals(LaneFreshness.REPLAYED, LaneReplay.claim(stored, "k", "m", 100).freshness)
        assertEquals(LaneFreshness.REPLAYED, LaneReplay.claim(stored, "k", "m", 99).freshness)
        assertEquals(LaneFreshness.FRESH, LaneReplay.claim(stored, "k", "m", 101).freshness)
    }

    @Test
    fun merging_keeps_the_primary_entry_and_the_higher_floor() {
        val primary = LaneReplayRecord(2, listOf(LaneReplayEntry("k", "mine", 5)))
        val secondary = LaneReplayRecord(7, listOf(LaneReplayEntry("k", "theirs", 6), LaneReplayEntry("j", "m", 8)))

        val merged = LaneReplay.merge(primary, secondary)

        assertEquals(7L, merged.f)
        assertEquals(listOf(LaneReplayEntry("k", "mine", 5), LaneReplayEntry("j", "m", 8)), merged.e)
    }

    @Test
    fun merging_two_full_records_moves_the_floor() {
        val left = full_record(LaneReplay.MAX_ENTRIES)
        val right = LaneReplayRecord(
            0,
            (1..LaneReplay.MAX_ENTRIES).map { LaneReplayEntry("r$it", "m$it", 2_000L + it) },
        )

        val merged = LaneReplay.merge(left, right)

        assertEquals(LaneReplay.MAX_ENTRIES, merged.e.size)
        assertEquals(LaneReplay.MAX_ENTRIES.toLong(), merged.f)
    }

    @Test
    fun stored_records_drop_malformed_and_duplicate_entries() {
        val stored = JSONObject()
            .put("f", 3)
            .put(
                "e",
                JSONArray()
                    .put(JSONObject().put("k", "a").put("m", "m").put("t", 4))
                    .put(JSONObject().put("k", "a").put("m", "x").put("t", 5))
                    .put(JSONObject().put("k", "b").put("m", "m").put("t", 1.5))
                    .put(JSONObject().put("k", "").put("m", "m").put("t", 4))
                    .put(JSONObject().put("k", "c").put("m", "m").put("t", -2))
                    .put("junk"),
            )

        val record = LaneReplay.normalize(stored.toString())

        assertEquals(3L, record.f)
        assertEquals(listOf(LaneReplayEntry("a", "m", 4)), record.e)
        assertEquals(LaneReplay.EMPTY, LaneReplay.normalize("not json"))
    }

    private fun crowded_map(senders: Int, entries: Int): JSONObject {
        val map = JSONObject()
        for (sender in 0 until senders) {
            val address = "s$sender".padEnd(240, 'x') + "@example.org"
            val list = JSONArray()
            for (index in 0 until entries) {
                list.put(
                    JSONObject()
                        .put("k", "%024d".format(sender * 100_000 + index))
                        .put("m", "%024d".format(index))
                        .put("t", 1_790_000_000_000L + index * 1_000L + sender),
                )
            }
            map.put(address, JSONObject().put("f", 0).put("e", list))
        }
        return map
    }

    private fun stored_entries(map: JSONObject): Int =
        map.keys().asSequence().sumOf { LaneReplay.normalize(map.opt(it)).e.size }

    private fun stored_senders(map: JSONObject): Int = map.keys().asSequence().count { it != "*" }

    @Test
    fun many_senders_keep_the_stored_record_well_under_the_backup_limit() {
        val merged = LaneReplay.merge_maps(crowded_map(300, 220), null)

        assertTrue(stored_entries(merged) <= 4096)
        assertTrue(stored_senders(merged) <= 256)
        assertTrue(merged.toString().toByteArray(Charsets.UTF_8).size < 1_000_000)
    }

    @Test
    fun capping_never_lets_a_dropped_lane_come_back_fresh() {
        val input = crowded_map(270, 20)
        val merged = LaneReplay.merge_maps(input, null)
        val shared = LaneReplay.normalize(merged.opt("*")).f

        assertTrue(stored_entries(merged) <= 4096)
        assertTrue(stored_senders(merged) <= 256)
        for (sender in input.keys()) {
            val kept = LaneReplay.normalize(merged.opt(sender))
            val floor = maxOf(kept.f, shared)
            val kept_keys = kept.e.mapTo(HashSet()) { it.k }
            for (entry in LaneReplay.normalize(input.opt(sender)).e) {
                assertTrue(entry.k in kept_keys || entry.t <= floor)
                val claim = LaneReplay.claim(LaneReplayRecord(floor, kept.e), entry.k, "planted", entry.t)
                assertEquals(LaneFreshness.REPLAYED, claim.freshness)
            }
        }
        val again = LaneReplay.merge_maps(merged, input)
        assertEquals(merged.toString().length, LaneReplay.merge_maps(again, null).toString().length)
    }

    @Test
    fun keys_are_short_hashes_of_the_conversation_and_lane_nonce() {
        val key = LaneReplay.key("conv", "nonce")

        assertEquals(24, key.length)
        assertFalse(key == LaneReplay.key("conv", "other"))
        assertFalse(key == LaneReplay.key("other", "nonce"))
    }

    private fun second_opening(snonce: String): LaneFreshness {
        val first = LaneReplay.claim(LaneReplay.EMPTY, LaneReplay.key("conv", honest_nonce), "m1", 10)
        return LaneReplay.claim(first.record, LaneReplay.key("conv", snonce), "m2", 10).freshness
    }

    private val honest_nonce = "q83vEjRWeJCrze8SNFZ4kA=="

    @Test
    fun an_unchanged_lane_nonce_under_a_new_item_is_a_repeat() {
        assertEquals(LaneFreshness.REPLAYED, second_opening(honest_nonce))
    }

    @Test
    fun a_lane_nonce_with_a_line_break_under_a_new_item_is_a_repeat() {
        assertEquals(LaneFreshness.REPLAYED, second_opening(honest_nonce.take(8) + "\n" + honest_nonce.drop(8)))
    }

    @Test
    fun a_lane_nonce_without_padding_under_a_new_item_is_a_repeat() {
        assertEquals(LaneFreshness.REPLAYED, second_opening(honest_nonce.trimEnd('=')))
    }

    @Test
    fun a_session_start_message_is_first_the_first_time_it_is_opened() {
        val claim = LaneReplay.claim_bootstrap(LaneReplay.EMPTY, "k", "m", 10)

        assertEquals(BootstrapClaim.FIRST, claim.claim)
        assertTrue(claim.changed)
        assertEquals(listOf(LaneReplayEntry("k", "m", 10)), claim.record.e)
    }

    @Test
    fun a_session_start_message_opened_again_under_its_own_id_is_the_same_message() {
        val stored = LaneReplay.claim_bootstrap(LaneReplay.EMPTY, "k", "m", 10).record

        val claim = LaneReplay.claim_bootstrap(stored, "k", "m", 20)

        assertEquals(BootstrapClaim.SAME_MESSAGE, claim.claim)
        assertFalse(claim.changed)
    }

    @Test
    fun a_session_start_message_opened_again_under_another_id_is_replayed() {
        val stored = LaneReplay.claim_bootstrap(LaneReplay.EMPTY, "k", "m", 10).record

        val claim = LaneReplay.claim_bootstrap(stored.to_json().toString(), "k", "other", 20)

        assertEquals(BootstrapClaim.REPLAYED, claim.claim)
    }

    @Test
    fun an_undecided_start_read_again_stays_undecided() {
        val first = LaneReplay.claim_bootstrap(LaneReplayRecord(5, emptyList()), "k", "m", 10)

        assertEquals(BootstrapClaim.UNKNOWN, first.claim)
        assertTrue(first.changed)

        val again = LaneReplay.claim_bootstrap(first.record.to_json().toString(), "k", "m", 20)

        assertEquals(BootstrapClaim.UNKNOWN, again.claim)
        assertFalse(again.changed)
        assertEquals(
            BootstrapClaim.REPLAYED,
            LaneReplay.claim_bootstrap(again.record, "k", "other", 30).claim,
        )
    }

    @Test
    fun session_start_records_are_kept_past_a_year() {
        val stored = LaneReplay.claim_bootstrap(LaneReplay.EMPTY, "k", "m", 10).record
        val later = 11 + 2 * 365L * 24 * 60 * 60 * 1000

        val claim = LaneReplay.claim_bootstrap(stored, "k", "other", later)

        assertEquals(BootstrapClaim.REPLAYED, claim.claim)
        assertEquals(listOf(LaneReplayEntry("k", "m", 10)), claim.record.e)
    }

    @Test
    fun a_full_record_raises_its_floor_and_never_calls_an_unknown_start_first_again() {
        var record: Any? = LaneReplay.EMPTY
        for (index in 0 until LaneReplay.MAX_ENTRIES) {
            val claim = LaneReplay.claim_bootstrap(record, "k$index", "m$index", 10L + index)
            assertEquals(BootstrapClaim.FIRST, claim.claim)
            record = claim.record
        }
        val overflow = LaneReplay.claim_bootstrap(record, "k-new", "m-new", 5_000)

        assertEquals(BootstrapClaim.FIRST, overflow.claim)
        assertEquals(10L, overflow.record.f)
        assertFalse(overflow.record.e.any { it.k == "k0" })

        val evicted = LaneReplay.claim_bootstrap(overflow.record.to_json().toString(), "k0", "m-again", 6_000)

        assertEquals(BootstrapClaim.UNKNOWN, evicted.claim)

        val replay_of_that = LaneReplay.claim_bootstrap(evicted.record, "k0", "m-third", 7_000)

        assertEquals(BootstrapClaim.REPLAYED, replay_of_that.claim)
    }

    @Test
    fun an_unconfirmed_start_does_not_push_out_recorded_ones() {
        var record: Any? = LaneReplay.EMPTY
        for (index in 0 until LaneReplay.MAX_ENTRIES) {
            record = LaneReplay.claim_bootstrap(record, "k$index", "m$index", 10L + index).record
        }
        val unconfirmed = LaneReplay.claim_bootstrap(record, "k-new", "m-new", 5_000, may_evict = false)

        assertEquals(BootstrapClaim.UNKNOWN, unconfirmed.claim)
        assertTrue(unconfirmed.changed)
        assertEquals(0L, unconfirmed.record.f)
        assertTrue(LaneReplay.holds_pending(unconfirmed.record, "m-new"))
        assertEquals(
            BootstrapClaim.UNKNOWN,
            LaneReplay.claim_bootstrap(unconfirmed.record.to_json().toString(), "k-new", "m-new", 6_000, may_evict = false).claim,
        )
        assertEquals(
            BootstrapClaim.REPLAYED,
            LaneReplay.claim_bootstrap(unconfirmed.record, "k0", "m-other", 6_000).claim,
        )

        val roomy = LaneReplay.claim_bootstrap(LaneReplay.EMPTY, "k", "m", 10, may_evict = false)

        assertEquals(BootstrapClaim.FIRST, roomy.claim)
        assertTrue(roomy.changed)
    }

    @Test
    fun a_record_with_a_floor_still_recognizes_what_it_holds() {
        val stored = LaneReplayRecord(50, listOf(LaneReplayEntry("k", "m", 60)))

        assertEquals(BootstrapClaim.SAME_MESSAGE, LaneReplay.claim_bootstrap(stored, "k", "m", 70).claim)
        assertEquals(BootstrapClaim.REPLAYED, LaneReplay.claim_bootstrap(stored, "k", "x", 70).claim)
        assertEquals(BootstrapClaim.UNKNOWN, LaneReplay.claim_bootstrap(stored, "other", "x", 70).claim)
    }

    @Test
    fun the_old_session_start_key_covers_every_field_it_was_built_from() {
        val base = LaneReplay.legacy_bootstrap_key("id", "eph", null, "dh", "0")

        assertEquals(base, LaneReplay.legacy_bootstrap_key("id", "eph", "", "dh", "0"))
        assertTrue(base != LaneReplay.legacy_bootstrap_key("other", "eph", null, "dh", "0"))
        assertTrue(base != LaneReplay.legacy_bootstrap_key("id", "other", null, "dh", "0"))
        assertTrue(base != LaneReplay.legacy_bootstrap_key("id", "eph", "ct", "dh", "0"))
        assertTrue(base != LaneReplay.legacy_bootstrap_key("id", "eph", null, "other", "0"))
        assertTrue(base != LaneReplay.legacy_bootstrap_key("id", "eph", null, "dh", "1"))
    }

    @Test
    fun vault_record_includes_the_padded_spelling_an_older_build_wrote() = runTest {
        val legacy = LaneReplay.claim(LaneReplay.EMPTY, "k-old", "m-old", 100L).record
        val current = LaneReplay.claim(LaneReplay.EMPTY, "k-new", "m-new", 200L).record
        val vault = MemoryLaneReplayVault(
            linkedMapOf("bob@astermail.org\u0085" to legacy, "bob@astermail.org" to current),
        )

        val merged = vault.record_with_legacy_spelling("Bob@astermail.org\u0085")
        assertEquals(setOf("k-old", "k-new"), merged?.e?.map { it.k }?.toSet())
        assertEquals(
            setOf("k-old", "k-new"),
            vault.record_with_legacy_spelling("bob@astermail.org")?.e?.map { it.k }?.toSet(),
        )
        assertEquals(
            LaneFreshness.REPLAYED,
            LaneReplay.claim(merged, "k-old", "m-other", 300L).freshness,
        )
    }

    @Test
    fun vault_record_for_a_plain_sender_includes_a_padded_spelling_only_an_older_build_wrote() = runTest {
        val legacy = LaneReplay.claim(LaneReplay.EMPTY, "k-old", "m-old", 100L).record
        val control = LaneReplay.claim(LaneReplay.EMPTY, "k-control", "m-control", 100L).record
        val vault = MemoryLaneReplayVault(
            linkedMapOf("\u0085bob@astermail.org" to legacy, "\u001cbob@astermail.org" to control),
        )

        val merged = vault.record_with_legacy_spelling("bob@astermail.org")
        assertEquals(setOf("k-old"), merged?.e?.map { it.k }?.toSet())
        assertEquals(
            LaneFreshness.REPLAYED,
            LaneReplay.claim(merged, "k-old", "m-other", 300L).freshness,
        )
        assertEquals(
            setOf("k-control", "k-old"),
            vault.record_with_legacy_spelling("\u001cbob@astermail.org")?.e?.map { it.k }?.toSet(),
        )
    }

    @Test
    fun vault_writes_for_a_builtin_sender_land_on_the_canonical_id() = runTest {
        val record = LaneReplay.claim(LaneReplay.EMPTY, "k-new", "m-new", 100L).record
        val vault = MemoryLaneReplayVault()

        vault.queue_for_sender("\u0085A.Lias+news@astermail.org", record)
        vault.queue_for_sender("ab@corp.example", record)

        assertEquals(listOf("alias@astermail.org", "ab@corp.example"), vault.queued.map { it.first })
    }

    @Test
    fun vault_reads_merge_a_canonical_write_with_the_spelling_an_older_build_wrote() = runTest {
        val legacy = LaneReplay.claim(LaneReplay.EMPTY, "k-old", "m-old", 100L).record
        val vault = MemoryLaneReplayVault(linkedMapOf("a.lias@astermail.org" to legacy))
        vault.queue_for_sender("a.lias@astermail.org", LaneReplay.claim(LaneReplay.EMPTY, "k-new", "m-new", 200L).record)

        assertEquals(listOf("alias@astermail.org"), vault.queued.map { it.first })
        for (spelling in listOf("a.lias@astermail.org", "alias@astermail.org", "\u0085a.lias@astermail.org")) {
            assertEquals(spelling, setOf("k-old", "k-new"), vault.record_with_legacy_spelling(spelling)?.e?.map { it.k }?.toSet())
        }
    }

    @Test
    fun vault_reads_keep_dotted_custom_domain_mailboxes_apart() = runTest {
        val record = LaneReplay.claim(LaneReplay.EMPTY, "k-dotted", "m-dotted", 100L).record
        val vault = MemoryLaneReplayVault()
        vault.queue_for_sender("a.b@corp.example", record)

        assertEquals(setOf("k-dotted"), vault.record_with_legacy_spelling("a.b@corp.example")?.e?.map { it.k }?.toSet())
        assertEquals(emptySet<String>(), vault.record_with_legacy_spelling("ab@corp.example")?.e?.map { it.k }?.toSet())
    }

    @Test
    fun a_send_time_far_in_the_future_is_undecided_and_not_recorded() {
        val now = System.currentTimeMillis()
        val ahead = LaneReplay.claim(LaneReplay.EMPTY, "k1", "m1", now + 30 * DAY_MS)

        assertEquals(LaneFreshness.UNKNOWN, ahead.freshness)
        assertFalse(ahead.changed)
        assertEquals(LaneFreshness.FRESH, LaneReplay.claim(ahead.record, "k2", "m2", now).freshness)
    }

    @Test
    fun a_stored_floor_far_in_the_future_is_clamped_to_a_day_ahead() {
        val now = System.currentTimeMillis()
        val stored = JSONObject().put("f", now + 365 * DAY_MS).put("e", JSONArray())
        val claimed = LaneReplay.claim(stored, "k1", "m1", now)

        assertEquals(LaneFreshness.REPLAYED, claimed.freshness)
        assertTrue(claimed.record.f in now..now + DAY_MS + SLACK_MS)
    }

    @Test
    fun future_send_times_in_a_synced_copy_raise_the_floor_at_most_a_day_ahead() {
        val now = System.currentTimeMillis()
        val crowded = JSONObject()
        for (sender in 0..LaneReplay.MAX_SENDERS) {
            crowded.put(
                "s$sender@example.org",
                LaneReplayRecord(0, listOf(LaneReplayEntry("k$sender", "m$sender", now + 3650 * DAY_MS))).to_json(),
            )
        }

        val merged = LaneReplay.merge_maps(crowded, JSONObject())
        val honest = LaneReplay.sender_record(merged, "honest@example.org")

        assertTrue(honest.f in now..now + DAY_MS + SLACK_MS)
    }

    @Test
    fun an_invalid_send_time_is_undecided_and_not_recorded() {
        val stored = LaneReplayRecord(100, emptyList())
        val claimed = LaneReplay.claim(stored, "k", "m", -1)

        assertEquals(LaneFreshness.UNKNOWN, claimed.freshness)
        assertFalse(claimed.changed)
        assertTrue(claimed.record.e.isEmpty())
    }

    @Test
    fun stored_entry_times_far_in_the_future_are_clamped_to_a_day_ahead() {
        val now = System.currentTimeMillis()
        val ahead = LaneReplayRecord(0, listOf(LaneReplayEntry("k1", "m1", now + 365 * DAY_MS)))

        val settled = LaneReplay.settle_times(ahead.to_json())
        val merged = LaneReplay.merge_maps(JSONObject().put("a@example.org", ahead.to_json()), JSONObject())

        assertTrue(settled.e.single().t in now..now + DAY_MS + SLACK_MS)
        assertTrue(LaneReplay.sender_record(merged, "a@example.org").e.single().t in now..now + DAY_MS + SLACK_MS)
    }

    @Test
    fun merging_never_lowers_a_synced_floor() {
        val now = System.currentTimeMillis()
        val local = JSONObject().put("*", LaneReplayRecord(now - DAY_MS, emptyList()).to_json())
        val synced = JSONObject().put("*", LaneReplayRecord(now - 1_000, emptyList()).to_json())
        val ahead = JSONObject().put("*", LaneReplayRecord(now + 365 * DAY_MS, emptyList()).to_json())

        assertEquals(now - 1_000, LaneReplay.global_floor(LaneReplay.merge_maps(local, synced)))
        assertTrue(LaneReplay.global_floor(LaneReplay.merge_maps(local, ahead)) in now..now + DAY_MS + SLACK_MS)
    }

    private companion object {
        const val DAY_MS = 24L * 60 * 60 * 1000
        const val SLACK_MS = 60_000L
    }

    @Test
    fun a_message_seen_through_the_session_is_a_replay_under_another_item() {
        val seeded = LaneReplay.seed(LaneReplay.EMPTY, "k", "m", 10)

        assertEquals(LaneSeed.RECORDED, seeded.seed)
        assertTrue(seeded.changed)
        val stored = seeded.record.to_json().toString()
        assertEquals(LaneFreshness.FRESH, LaneReplay.claim(stored, "k", "m", 10).freshness)
        assertEquals(LaneFreshness.REPLAYED, LaneReplay.claim(stored, "k", "other", 10).freshness)
        assertEquals(LaneSeed.SAME, LaneReplay.seed(stored, "k", "m", 10).seed)
        assertEquals(LaneSeed.CONFLICT, LaneReplay.seed(stored, "k", "other", 10).seed)
        assertEquals(LaneSeed.BELOW_FLOOR, LaneReplay.seed(LaneReplayRecord(50, emptyList()), "k", "m", 50).seed)
    }

    @Test
    fun openings_from_an_unvouched_key_never_raise_the_floor_or_push_out_vouched_entries() {
        var record: Any? = LaneReplay.EMPTY
        for (index in 0 until LaneReplay.MAX_ENTRIES) {
            record = LaneReplay.claim(record, "v$index", "m$index", 10L + index).record
        }
        for (index in 0 until 3 * LaneReplay.MAX_ENTRIES) {
            record = LaneReplay.claim_bootstrap(record, "f$index", "x$index", 50_000L + index, may_evict = false).record
            record = LaneReplay.claim(record, "g$index", "y$index", 60_000L + index, vouched = false).record
        }
        val flooded = LaneReplay.normalize((record as LaneReplayRecord).to_json().toString())

        assertEquals(0L, flooded.f)
        assertEquals(LaneReplay.MAX_ENTRIES, flooded.e.count { !it.u })
        assertTrue(flooded.e.size <= LaneReplay.MAX_ENTRIES + LaneReplay.UNVOUCHED_SLACK)
        assertEquals(LaneFreshness.REPLAYED, LaneReplay.claim(flooded, "v0", "other", 10).freshness)
        assertEquals(LaneFreshness.FRESH, LaneReplay.claim(flooded, "honest", "m", 20).freshness)
    }

    @Test
    fun pending_markers_outlast_resolved_entries_when_the_record_is_full() {
        val pending = LaneReplayEntry("p", LaneReplay.pending("mp"), 1)
        val record = LaneReplayRecord(0, listOf(pending) + full_record(LaneReplay.MAX_ENTRIES).e)

        val capped = LaneReplay.claim(record, "new", "m", 5_000).record

        assertTrue(capped.e.any { it.k == "p" })
        assertFalse(capped.e.any { it.k == "k2" })
        assertEquals(2L, capped.f)
    }

    @Test
    fun the_total_bound_drops_unvouched_entries_first_without_raising_a_floor() {
        val honest = LaneReplayRecord(0, (1..LaneReplay.MAX_ENTRIES).map { LaneReplayEntry("h$it", "m$it", it.toLong()) })
        val senders = LinkedHashMap<String, LaneReplayRecord>()
        senders["honest@x"] = honest
        for (sender in 0 until 4) {
            senders["s$sender@x"] = LaneReplayRecord(
                0,
                (1..LaneReplay.MAX_ENTRIES).map { LaneReplayEntry("u$sender-$it", "m$it", 100_000L + it, u = true) },
            )
        }

        val (kept, _) = LaneReplay.bound(senders, 0)

        assertEquals(0L, kept.getValue("honest@x").f)
        assertEquals(LaneReplay.MAX_ENTRIES, kept.getValue("honest@x").e.size)
        kept.filterKeys { it != "honest@x" }.values.forEach { assertEquals(0L, it.f) }
    }

    @Test
    fun dropping_a_sender_seen_only_through_unvouched_openings_leaves_the_global_floor() {
        val senders = LinkedHashMap<String, LaneReplayRecord>()
        senders["forged@x"] = LaneReplayRecord(0, listOf(LaneReplayEntry("f", "m", 5, u = true)))
        for (index in 0 until LaneReplay.MAX_SENDERS) {
            senders["s$index@x"] = LaneReplayRecord(0, listOf(LaneReplayEntry("k$index", "m", 100L + index)))
        }

        val (kept, global) = LaneReplay.bound(senders, 0)

        assertFalse(kept.containsKey("forged@x"))
        assertEquals(0L, global)
    }
}

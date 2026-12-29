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

package org.astermail.android.crypto.storage_rotation

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.astermail.android.auth.STORAGE_REKEY_PENDING
import org.astermail.android.crypto.StorageWriteKey
import org.astermail.android.storage.SessionKeyStore
import org.astermail.android.storage.fake_prefs
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val ROW_DELETE_PATH = "/crypto/v1/ratchet/plaintexts/delete"

class EscrowHoldLedgerTest {

    private class EscrowServer(rows: List<JsonObject>) : ResealApi {
        val rows = LinkedHashMap<String, JsonObject>().also { map -> rows.forEach { map[it["message_id"]!!.jsonPrimitive.content] = it } }
        val deleted = ArrayList<String>()
        val upserts = ArrayList<String>()

        override suspend fun get(path: String): ApiReply = when {
            path.startsWith(ESCROW_LIST_PATH) -> ApiReply(200, json_object("entries" to JsonArray(rows.values.toList())))
            else -> ApiReply(404)
        }

        override suspend fun post(path: String, body: JsonElement): ApiReply {
            val obj = body as JsonObject
            when (path) {
                ESCROW_UPSERT_PATH -> {
                    val id = obj["message_id"]!!.jsonPrimitive.content
                    upserts.add(id)
                    rows[id] = obj
                }
                ROW_DELETE_PATH -> (obj["message_ids"] as JsonArray).forEach {
                    val id = it.jsonPrimitive.content
                    deleted.add(id)
                    rows.remove(id)
                }
            }
            return ApiReply(200, json_object("ok" to true))
        }

        override suspend fun put(path: String, body: JsonElement): ApiReply = ApiReply(200, json_object("ok" to true))
    }

    private val new_key = ByteArray(32) { (it + 40).toByte() }
    private val old_key = ByteArray(32) { (it + 70).toByte() }
    private val foreign_key = ByteArray(32) { (it + 5).toByte() }
    private val day = 24L * 60 * 60 * 1000
    private val start = 1_800_000_000_000L

    private fun view() = VaultKeyView(
        data_kek = encode_b64(new_key),
        data_kek_random = true,
        storage_rekey_state = null,
        prior_keys = emptyList(),
        legacy_keks = listOf(encode_b64(old_key)),
    )

    private fun escrow_row(message_id: String, base: ByteArray, text: String): JsonObject {
        val sealed = gcm_seal(derive_escrow_key(base), text.toByteArray(Charsets.UTF_8), escrow_aad_v2(message_id))
        return json_object(
            "message_id" to message_id,
            "encrypted_plaintext" to sealed.ciphertext,
            "plaintext_nonce" to sealed.nonce,
        )
    }

    private class Harness(val server: EscrowServer, val holds: MemoryHoldLedgerStore = MemoryHoldLedgerStore()) {
        var retired = 0
        var clock = 0L
    }

    private suspend fun pass(h: Harness, at: Long, fresh: Boolean = true): ResealRunResult {
        h.clock = at
        return run_public_constant_verify(
            view = view(),
            api = h.server,
            store = MemoryProgressStore(),
            use_pending = { false },
            use_seq = { 0L },
            clear_use = {},
            retire = { h.retired += 1; true },
            still_current = { true },
            sleep = {},
            steps = listOf(escrow_step),
            escrow_holds = EscrowHoldTracker(h.holds, vault_fresh = fresh, now = { h.clock }),
        )
    }

    private fun foreign_harness(): Harness = Harness(EscrowServer(listOf(escrow_row("foreign", foreign_key, "foreign copy"))))

    private fun ledger(h: Harness): EscrowHoldLedger = decode_hold_ledger(h.holds.raw)!!

    private fun hold_of(h: Harness, id: String): EscrowHold? = decode_hold_ledger(h.holds.raw)?.holds?.get(escrow_hold_id(id))

    @Test
    fun two_passes_past_thirty_days_still_block_retirement() = runBlocking {
        val h = foreign_harness()
        val original = h.server.rows["foreign"]

        assertEquals(1, pass(h, start).blocked_total)
        val second = pass(h, start + 31 * day)

        assertEquals(1, second.blocked_total)
        assertEquals(PUBLIC_CONSTANT_VERIFY_BLOCKED, second.reason)
        assertEquals(0, h.retired)
        assertEquals(original, h.server.rows["foreign"])
    }

    @Test
    fun a_third_pass_past_thirty_days_after_a_fresh_fetch_stops_blocking_without_deleting() = runBlocking {
        val h = foreign_harness()
        val original = h.server.rows["foreign"]

        pass(h, start)
        pass(h, start + 10 * day)
        val third = pass(h, start + 31 * day)

        assertEquals(ResealRunStatus.DONE, third.status)
        assertEquals(0, third.blocked_total)
        assertNull(third.reason)
        assertEquals(1, h.retired)
        assertTrue(h.server.deleted.isEmpty())
        assertTrue(h.server.upserts.isEmpty())
        assertEquals(original, h.server.rows["foreign"])
        assertNull(h.holds.raw)
    }

    @Test
    fun twenty_nine_days_still_block_and_thirty_days_settle() = runBlocking {
        val h = foreign_harness()

        pass(h, start)
        pass(h, start + day)
        val early = pass(h, start + 29 * day)
        assertEquals(1, early.blocked_total)
        assertEquals(0, h.retired)

        val almost = pass(h, start + ESCROW_HOLD_MIN_AGE_MS - 1)
        assertEquals(1, almost.blocked_total)
        assertEquals(0, h.retired)

        val due = pass(h, start + 30 * day)
        assertEquals(0, due.blocked_total)
        assertEquals(1, h.retired)
    }

    @Test
    fun passes_without_a_fresh_vault_fetch_keep_blocking() = runBlocking {
        val h = foreign_harness()

        pass(h, start, fresh = false)
        pass(h, start + 10 * day, fresh = false)
        pass(h, start + 31 * day, fresh = false)
        val stale = pass(h, start + 60 * day, fresh = false)

        assertEquals(1, stale.blocked_total)
        assertEquals(0, h.retired)
        assertFalse(hold_of(h, "foreign")!!.fresh)

        val fresh = pass(h, start + 61 * day, fresh = true)
        assertEquals(0, fresh.blocked_total)
        assertEquals(1, h.retired)
    }

    @Test
    fun a_row_whose_content_changes_restarts_its_record() = runBlocking {
        val h = foreign_harness()

        pass(h, start)
        pass(h, start + 10 * day)
        h.server.rows["foreign"] = escrow_row("foreign", foreign_key, "rewritten copy")
        val changed = pass(h, start + 31 * day)

        assertEquals(1, changed.blocked_total)
        assertEquals(0, h.retired)
        assertEquals(start + 31 * day, hold_of(h, "foreign")!!.first_held_ms)
        assertEquals(1, hold_of(h, "foreign")!!.passes)
    }

    @Test
    fun a_row_that_becomes_readable_drops_its_record_and_starts_over_if_it_turns_unreadable() = runBlocking {
        val h = foreign_harness()
        val foreign = h.server.rows["foreign"]!!

        pass(h, start)
        pass(h, start + 10 * day)
        h.server.rows["foreign"] = escrow_row("foreign", new_key, "readable copy")
        val readable = pass(h, start + 20 * day)
        assertEquals(0, readable.blocked_total)
        assertNull(hold_of(h, "foreign"))

        h.server.rows["foreign"] = foreign
        h.retired = 0
        val back = pass(h, start + 31 * day)
        assertEquals(1, back.blocked_total)
        assertEquals(0, h.retired)
        assertEquals(1, hold_of(h, "foreign")!!.passes)
        assertEquals(start + 31 * day, hold_of(h, "foreign")!!.first_held_ms)
    }

    @Test
    fun a_row_seen_readable_in_a_pass_that_does_not_finish_still_restarts_its_record() = runBlocking {
        val h = foreign_harness()
        val foreign = h.server.rows["foreign"]!!

        pass(h, start)
        pass(h, start + 10 * day)
        h.server.rows["foreign"] = escrow_row("foreign", new_key, "readable copy")
        val unfinished = run_public_constant_verify(
            view = view(),
            api = h.server,
            store = MemoryProgressStore(),
            use_pending = { false },
            use_seq = { 0L },
            clear_use = {},
            retire = { h.retired += 1; true },
            still_current = { true },
            sleep = {},
            steps = listOf(escrow_step, ScriptedInterrupt),
            escrow_holds = EscrowHoldTracker(h.holds, vault_fresh = true, now = { start + 20 * day }),
        )
        assertEquals(ResealRunStatus.INTERRUPTED, unfinished.status)
        assertNull(hold_of(h, "foreign"))

        h.server.rows["foreign"] = foreign
        val back = pass(h, start + 31 * day)
        assertEquals(1, back.blocked_total)
        assertEquals(0, h.retired)
        assertEquals(1, hold_of(h, "foreign")!!.passes)
    }

    private object ScriptedInterrupt : ResealStep {
        override val name: String = "interrupt"
        override suspend fun run(ctx: ResealContext): StepResult = StepResult.INTERRUPTED
    }

    @Test
    fun a_corrupt_ledger_keeps_the_row_blocking_and_restarts_the_clock() = runBlocking {
        val h = foreign_harness()

        pass(h, start)
        pass(h, start + 10 * day)
        h.holds.raw = "{not json"
        val corrupt = pass(h, start + 31 * day)

        assertEquals(1, corrupt.blocked_total)
        assertEquals(0, h.retired)
        assertEquals(start + 31 * day, hold_of(h, "foreign")!!.first_held_ms)
    }

    @Test
    fun a_corrupt_entry_keeps_the_row_blocking() = runBlocking {
        val bad_entries = listOf(
            EscrowHold(first_held_ms = start + 365 * day, passes = 9, last_pass = 0, fresh = true, digest = "x"),
            EscrowHold(first_held_ms = 0, passes = 9, last_pass = 0, fresh = true, digest = "x"),
            EscrowHold(first_held_ms = start - 90 * day, passes = 9, last_pass = 50, fresh = true, digest = "x"),
            EscrowHold(first_held_ms = start - 90 * day, passes = 0, last_pass = 0, fresh = true, digest = "x"),
            EscrowHold(first_held_ms = start - 90 * day, passes = 9, last_pass = 0, fresh = true, digest = ""),
        )
        for (bad in bad_entries) {
            val h = foreign_harness()
            pass(h, start - 90 * day)
            val book = ledger(h)
            val row = h.server.rows["foreign"]!!
            val digest = escrow_hold_digest(row["encrypted_plaintext"]!!.jsonPrimitive.content, row["plaintext_nonce"]!!.jsonPrimitive.content)
            val planted = if (bad.digest == "x") bad.copy(digest = digest) else bad
            book.holds[escrow_hold_id("foreign")] = planted
            h.holds.raw = encode_hold_ledger(book)

            val result = pass(h, start)

            assertEquals(planted.toString(), 1, result.blocked_total)
            assertEquals(planted.toString(), 0, h.retired)
        }
    }

    @Test
    fun a_ledger_from_another_storage_key_is_not_trusted() = runBlocking {
        val h = foreign_harness()

        pass(h, start)
        pass(h, start + 10 * day)
        val book = ledger(h)
        h.holds.raw = encode_hold_ledger(book.copy(key_id = "other-key"))
        val third = pass(h, start + 31 * day)

        assertEquals(1, third.blocked_total)
        assertEquals(0, h.retired)
    }

    @Test
    fun an_interrupted_pass_does_not_count_twice() = runBlocking {
        val h = foreign_harness()

        pass(h, start)
        val tracker = EscrowHoldTracker(h.holds, vault_fresh = true, now = { start + 31 * day })
        tracker.open(storage_key_id(new_key))
        val row = h.server.rows["foreign"]!!
        val ct = row["encrypted_plaintext"]!!.jsonPrimitive.content
        val nonce = row["plaintext_nonce"]!!.jsonPrimitive.content
        assertFalse(tracker.observe_unreadable("foreign", ct, nonce))
        assertFalse(tracker.observe_unreadable("foreign", ct, nonce))
        tracker.save()
        assertEquals(2, hold_of(h, "foreign")!!.passes)

        val resumed = EscrowHoldTracker(h.holds, vault_fresh = true, now = { start + 32 * day })
        resumed.open(storage_key_id(new_key))
        assertFalse(resumed.observe_unreadable("foreign", ct, nonce))
        resumed.save()
        assertEquals(2, hold_of(h, "foreign")!!.passes)
    }

    @Test
    fun rows_missing_from_a_finished_pass_are_pruned() = runBlocking {
        val h = Harness(
            EscrowServer(listOf(escrow_row("a", foreign_key, "a copy"), escrow_row("b", foreign_key, "b copy"))),
        )

        pass(h, start)
        assertNotNull(hold_of(h, "a"))
        assertNotNull(hold_of(h, "b"))
        h.server.rows.remove("b")
        pass(h, start + day)

        assertNotNull(hold_of(h, "a"))
        assertNull(hold_of(h, "b"))
        assertTrue(h.server.deleted.isEmpty())
    }

    @Test
    fun the_ledger_is_bounded_and_rows_past_the_cap_keep_blocking() {
        val holds = MemoryHoldLedgerStore()
        var clock = start
        val key_id = storage_key_id(new_key)
        val ids = (0..MAX_ESCROW_HOLDS).map { "row-$it" }
        repeat(3) { round ->
            clock = start + round * 15 * day + if (round == 2) day else 0
            val tracker = EscrowHoldTracker(holds, vault_fresh = true, now = { clock })
            tracker.open(key_id)
            val settled = ids.map { tracker.observe_unreadable(it, "ct-$it", "n-$it") }
            if (round == 2) {
                assertEquals(MAX_ESCROW_HOLDS, settled.count { it })
                assertFalse(settled.last())
            } else {
                assertTrue(settled.none { it })
            }
            tracker.finish_pass()
        }
        val book = decode_hold_ledger(holds.raw)!!
        assertEquals(MAX_ESCROW_HOLDS, book.holds.size)
        assertNull(book.holds[escrow_hold_id(ids.last())])
        assertTrue(holds.raw!!.length < 100 * MAX_ESCROW_HOLDS)
    }

    @Test
    fun a_ledger_that_cannot_be_read_from_storage_fails_safe() = runBlocking {
        val failing = object : HoldLedgerStore {
            override fun load(): String? = throw IllegalStateException("unavailable")
            override fun save(raw: String) = Unit
            override fun clear() = Unit
        }
        val server = EscrowServer(listOf(escrow_row("foreign", foreign_key, "foreign copy")))
        var retired = 0
        repeat(4) { round ->
            val result = run_public_constant_verify(
                view = view(),
                api = server,
                store = MemoryProgressStore(),
                use_pending = { false },
                use_seq = { 0L },
                clear_use = {},
                retire = { retired += 1; true },
                still_current = { true },
                sleep = {},
                steps = listOf(escrow_step),
                escrow_holds = EscrowHoldTracker(failing, vault_fresh = true, now = { start + round * 31 * day }),
            )
            assertEquals(1, result.blocked_total)
        }
        assertEquals(0, retired)
    }

    @Test
    fun without_a_ledger_every_unreadable_row_blocks() = runBlocking {
        val server = EscrowServer(listOf(escrow_row("foreign", foreign_key, "foreign copy")))
        var retired = 0
        repeat(4) {
            val result = run_public_constant_verify(
                view = view(),
                api = server,
                store = MemoryProgressStore(),
                use_pending = { false },
                use_seq = { 0L },
                clear_use = {},
                retire = { retired += 1; true },
                still_current = { true },
                sleep = {},
                steps = listOf(escrow_step),
            )
            assertEquals(1, result.blocked_total)
        }
        assertEquals(0, retired)
    }

    @Test
    fun a_normal_pass_keeps_unreadable_rows_and_ignores_the_ledger() = runBlocking {
        val server = EscrowServer(listOf(escrow_row("foreign", foreign_key, "foreign copy")))
        val holds = MemoryHoldLedgerStore()
        run_storage_reseal(
            view = view(),
            api = server,
            store = MemoryProgressStore(),
            finish = { StorageRekeyFinish.DONE },
            still_current = { true },
            sleep = {},
            steps = listOf(escrow_step),
            sweep = true,
            escrow_holds = EscrowHoldTracker(holds, vault_fresh = true, now = { start }),
        )
        assertTrue(server.deleted.isEmpty())
        assertTrue("foreign" in server.rows)
        assertTrue(decode_hold_ledger(holds.raw)?.holds.isNullOrEmpty())
    }

    private suspend fun verify_with(h: Harness, at: Long, steps: List<ResealStep>, materials: () -> List<String?>): ResealRunResult {
        h.clock = at
        return run_public_constant_verify(
            view = view(),
            api = h.server,
            store = MemoryProgressStore(),
            use_pending = { false },
            use_seq = { 0L },
            clear_use = {},
            retire = { h.retired += 1; true },
            still_current = { true },
            sleep = {},
            identity_materials = materials,
            steps = steps,
            escrow_holds = EscrowHoldTracker(h.holds, vault_fresh = true, now = { h.clock }),
        )
    }

    @Test
    fun a_row_sealed_under_a_placeholder_identity_known_only_to_the_fetched_vault_is_read_and_never_held() = runBlocking {
        val material = " Undefined"
        val local = listOf<String?>("live_identity")
        val vault = JSONObject()
            .put("identity_key", "live_identity")
            .put("previous_keys", JSONArray().put(material))
        val variant = StorageWriteKey.placeholder_variant_keys(listOf(material)).first()
        val h = Harness(EscrowServer(listOf(escrow_row("variant", variant, "variant copy"))))

        val first = verify_with(h, start, listOf(escrow_step)) { verify_identity_materials(local, vault) }

        assertEquals(0, first.blocked_total)
        assertEquals(1, first.counts.resealed)
        assertEquals(listOf("variant"), h.server.upserts)
        assertTrue(h.server.deleted.isEmpty())
        assertEquals(1, h.retired)
        assertNull(h.holds.raw)
    }

    @Test
    fun verify_identity_materials_adds_the_fetched_vault_keys_to_the_local_ones() {
        val vault = JSONObject()
            .put("identity_key", "vault_live")
            .put("previous_keys", JSONArray().put("vault_prev"))
            .put("legacy_identity_keys", JSONArray().put("vault_legacy"))

        val merged = verify_identity_materials(listOf("local_live", null), vault)

        assertTrue(merged.containsAll(listOf("local_live", null, "vault_live", "vault_prev", "vault_legacy")))
    }

    @Test
    fun the_ledger_is_cleared_once_the_constants_retire() = runBlocking {
        val h = foreign_harness()

        pass(h, start)
        pass(h, start + 10 * day)
        assertNotNull(h.holds.raw)
        pass(h, start + 31 * day)

        assertEquals(1, h.retired)
        assertNull(h.holds.raw)
    }

    @Test
    fun the_ledger_survives_when_retirement_is_refused() = runBlocking {
        val h = foreign_harness()

        pass(h, start)
        pass(h, start + 10 * day)
        h.clock = start + 31 * day
        val refused = run_public_constant_verify(
            view = view(),
            api = h.server,
            store = MemoryProgressStore(),
            use_pending = { false },
            use_seq = { 0L },
            clear_use = {},
            retire = { false },
            still_current = { true },
            sleep = {},
            steps = listOf(escrow_step),
            escrow_holds = EscrowHoldTracker(h.holds, vault_fresh = true, now = { h.clock }),
        )

        assertEquals(PUBLIC_CONSTANT_RETIRE_REFUSED, refused.reason)
        assertEquals(3, hold_of(h, "foreign")!!.passes)
    }

    @Test
    fun the_prefs_ledger_key_is_removed_after_retirement() = runBlocking {
        val prefs = fake_prefs()
        val key = PUBLIC_CONSTANT_ESCROW_HOLDS + "_user"
        val server = EscrowServer(listOf(escrow_row("foreign", foreign_key, "foreign copy")))
        var retired = 0
        for (at in listOf(start, start + 10 * day, start + 31 * day)) {
            assertEquals(0, retired)
            run_public_constant_verify(
                view = view(),
                api = server,
                store = MemoryProgressStore(),
                use_pending = { false },
                use_seq = { 0L },
                clear_use = {},
                retire = { retired += 1; true },
                still_current = { true },
                sleep = {},
                steps = listOf(escrow_step),
                escrow_holds = EscrowHoldTracker(PrefsHoldLedgerStore(prefs, key), vault_fresh = true, now = { at }),
            )
            if (retired == 0) assertNotNull(prefs.values[key])
        }

        assertEquals(1, retired)
        assertFalse(prefs.values.containsKey(key))
    }

    private class CountingHoldLedgerStore(var raw: String? = null) : HoldLedgerStore {
        var saves = 0
        override fun load(): String? = raw
        override fun save(raw: String) {
            saves += 1
            this.raw = raw
        }
        override fun clear() {
            raw = null
        }
    }

    @Test
    fun observing_a_row_already_counted_in_this_pass_does_not_rewrite_the_ledger() {
        val holds = CountingHoldLedgerStore()
        val key_id = storage_key_id(new_key)
        val tracker = EscrowHoldTracker(holds, vault_fresh = true, now = { start })
        tracker.open(key_id)
        assertFalse(tracker.observe_unreadable("foreign", "ct", "nonce"))
        tracker.save()
        assertEquals(1, holds.saves)

        assertFalse(tracker.observe_unreadable("foreign", "ct", "nonce"))
        tracker.save()
        assertEquals(1, holds.saves)

        val resumed = EscrowHoldTracker(holds, vault_fresh = true, now = { start + day })
        resumed.open(key_id)
        assertFalse(resumed.observe_unreadable("foreign", "ct", "nonce"))
        resumed.save()
        assertEquals(1, holds.saves)
    }

    @Test
    fun a_held_row_that_opens_under_the_old_key_in_an_unfinished_pass_drops_its_record() = runBlocking {
        val h = foreign_harness()
        val foreign = h.server.rows["foreign"]!!

        pass(h, start)
        pass(h, start + 10 * day)
        assertNotNull(hold_of(h, "foreign"))
        h.server.rows["foreign"] = escrow_row("foreign", old_key, "old key copy")
        val unfinished = verify_with(h, start + 20 * day, listOf(escrow_step, ScriptedInterrupt)) { emptyList() }

        assertEquals(ResealRunStatus.INTERRUPTED, unfinished.status)
        assertEquals(listOf("foreign"), h.server.upserts)
        assertNull(hold_of(h, "foreign"))

        h.server.rows["foreign"] = foreign
        val back = pass(h, start + 31 * day)
        assertEquals(1, back.blocked_total)
        assertEquals(0, h.retired)
        assertEquals(1, hold_of(h, "foreign")!!.passes)
    }

    private fun plant_foreign(h: Harness, hold: (String) -> EscrowHold, filler: Int = 0, at_pass: Long? = null) {
        val book = ledger(h)
        if (at_pass != null) book.pass = at_pass
        val row = h.server.rows["foreign"]!!
        val digest = escrow_hold_digest(row["encrypted_plaintext"]!!.jsonPrimitive.content, row["plaintext_nonce"]!!.jsonPrimitive.content)
        book.holds[escrow_hold_id("foreign")] = hold(digest)
        repeat(filler) {
            book.holds[escrow_hold_id("filler-$it")] = EscrowHold(first_held_ms = start - 90 * day, passes = 1, last_pass = 0, fresh = true, digest = "f")
        }
        h.holds.raw = encode_hold_ledger(book)
    }

    @Test
    fun an_inflated_pass_count_keeps_the_row_blocking() = runBlocking {
        val h = foreign_harness()
        pass(h, start - 90 * day)
        assertEquals(1L, ledger(h).pass)
        plant_foreign(h, { EscrowHold(first_held_ms = start - 90 * day, passes = 9, last_pass = 0, fresh = true, digest = it) })

        val result = pass(h, start)

        assertEquals(1, result.blocked_total)
        assertEquals(0, h.retired)
        assertEquals(1, hold_of(h, "foreign")!!.passes)
    }

    @Test
    fun a_pass_count_within_the_bound_still_settles() = runBlocking {
        val h = foreign_harness()
        pass(h, start - 90 * day)
        val book = ledger(h)
        book.pass = 2
        h.holds.raw = encode_hold_ledger(book)
        plant_foreign(h, { EscrowHold(first_held_ms = start - 90 * day, passes = 2, last_pass = 1, fresh = true, digest = it) })

        val result = pass(h, start)

        assertEquals(0, result.blocked_total)
        assertEquals(1, h.retired)
        assertTrue(h.server.deleted.isEmpty())
    }

    @Test
    fun an_oversized_ledger_is_not_trusted() = runBlocking {
        val h = foreign_harness()
        pass(h, start - 90 * day)
        plant_foreign(h, { EscrowHold(first_held_ms = start - 90 * day, passes = 2, last_pass = 1, fresh = true, digest = it) }, filler = MAX_ESCROW_HOLDS, at_pass = 2)
        assertTrue(ledger(h).holds.size > MAX_ESCROW_HOLDS)

        val result = pass(h, start)

        assertEquals(1, result.blocked_total)
        assertEquals(0, h.retired)
        assertEquals(1, ledger(h).holds.size)
        assertEquals(1, hold_of(h, "foreign")!!.passes)
    }

    @Test
    fun a_ledger_at_the_cap_is_still_trusted() = runBlocking {
        val h = foreign_harness()
        pass(h, start - 90 * day)
        plant_foreign(h, { EscrowHold(first_held_ms = start - 90 * day, passes = 2, last_pass = 1, fresh = true, digest = it) }, filler = MAX_ESCROW_HOLDS - 1, at_pass = 2)
        assertEquals(MAX_ESCROW_HOLDS, ledger(h).holds.size)

        val result = pass(h, start)

        assertEquals(0, result.blocked_total)
        assertEquals(1, h.retired)
    }

    @Test
    fun a_row_readable_only_through_a_local_legacy_key_is_resealed_and_never_held() = runBlocking {
        val local_kek = ByteArray(32) { (it + 120).toByte() }
        val h = Harness(EscrowServer(listOf(escrow_row("local", local_kek, "local copy"))))
        h.clock = start

        val result = run_public_constant_verify(
            view = view(),
            api = h.server,
            store = MemoryProgressStore(),
            use_pending = { false },
            use_seq = { 0L },
            clear_use = {},
            retire = { h.retired += 1; true },
            still_current = { true },
            sleep = {},
            steps = listOf(escrow_step),
            escrow_holds = EscrowHoldTracker(h.holds, vault_fresh = true, now = { h.clock }),
            extra_old_keys = listOf(local_kek),
        )

        assertEquals(0, result.blocked_total)
        assertEquals(1, result.counts.resealed)
        assertEquals(listOf("local"), h.server.upserts)
        assertTrue(h.server.deleted.isEmpty())
        assertEquals(1, h.retired)
        assertNull(hold_of(h, "local"))
    }

    @Test
    fun without_the_local_legacy_key_that_row_is_held() = runBlocking {
        val local_kek = ByteArray(32) { (it + 120).toByte() }
        val h = Harness(EscrowServer(listOf(escrow_row("local", local_kek, "local copy"))))

        val result = pass(h, start)

        assertEquals(1, result.blocked_total)
        assertEquals(0, h.retired)
        assertNotNull(hold_of(h, "local"))
    }

    @Test
    fun verify_identity_materials_keeps_both_vault_identity_fields_when_they_differ() {
        val vault = JSONObject()
            .put("identity_key", "vault_identity")
            .put("identity_private_key", "vault_private")

        val merged = verify_identity_materials(emptyList(), vault)

        assertTrue(merged.containsAll(listOf("vault_identity", "vault_private")))
        assertFalse(merged.contains(""))
    }

    private val sweep_key = ByteArray(32) { (it + 200).toByte() }

    private suspend fun sweep_with(server: EscrowServer, materials: () -> List<String?>, extra: List<ByteArray> = emptyList()): ResealRunResult =
        run_legacy_key_sweep(
            set_aside = { true },
            view = view(),
            api = server,
            store = MemoryProgressStore(),
            held_moves = MemoryProgressStore(),
            legacy_keys = listOf(sweep_key),
            retire = { true },
            still_current = { true },
            sleep = {},
            steps = listOf(escrow_step),
            constant_materials = materials,
            extra_old_keys = extra,
        )

    private fun vault_only_placeholder(): Pair<JSONObject, EscrowServer> {
        val material = " Undefined"
        val vault = JSONObject()
            .put("identity_key", "live_identity")
            .put("previous_keys", JSONArray().put(material))
        val variant = StorageWriteKey.placeholder_variant_keys(listOf(material)).first()
        return vault to EscrowServer(listOf(escrow_row("variant", variant, "variant copy")))
    }

    @Test
    fun the_legacy_sweep_keeps_a_row_sealed_under_a_placeholder_identity_known_only_to_the_fetched_vault() = runBlocking {
        val store = SessionKeyStore(null)
        val (vault, server) = vault_only_placeholder()
        val before = server.rows["variant"]

        sweep_with(server, { reseal_identity_materials(store, vault) })

        assertTrue(server.deleted.isEmpty())
        assertEquals(before, server.rows["variant"])
    }

    @Test
    fun the_main_reseal_keeps_a_row_sealed_under_a_placeholder_identity_known_only_to_the_fetched_vault() = runBlocking {
        val store = SessionKeyStore(null)
        val (vault, server) = vault_only_placeholder()
        val before = server.rows["variant"]

        run_storage_reseal(
            view = view().copy(storage_rekey_state = STORAGE_REKEY_PENDING),
            api = server,
            store = MemoryProgressStore(),
            finish = { StorageRekeyFinish.DONE },
            still_current = { true },
            sleep = {},
            steps = listOf(escrow_step),
            constant_materials = { reseal_identity_materials(store, vault) },
        )

        assertTrue(server.deleted.isEmpty())
        assertEquals(before, server.rows["variant"])
    }

    @Test
    fun local_materials_alone_keep_that_row_too() = runBlocking {
        val store = SessionKeyStore(null)
        val (_, server) = vault_only_placeholder()
        val before = server.rows["variant"]

        sweep_with(server, { StorageWriteKey.stored_identity_materials(store) })

        assertTrue(server.deleted.isEmpty())
        assertEquals(before, server.rows["variant"])
    }

    private fun account_kek_store(): Pair<SessionKeyStore, EscrowServer> {
        val account_kek = ByteArray(32) { (it + 150).toByte() }
        val store = SessionKeyStore(null)
        assertTrue(store.put_account_keks(listOf(encode_b64(account_kek)), store.account_kek_generation()))
        return store to EscrowServer(listOf(escrow_row("account", account_kek, "account copy")))
    }

    @Test
    fun the_legacy_sweep_leaves_an_account_key_row_untouched() = runBlocking {
        val (store, server) = account_kek_store()
        val before = server.rows["account"]

        run_legacy_key_sweep(
            set_aside = { true },
            view = view(),
            api = server,
            store = MemoryProgressStore(),
            held_moves = MemoryProgressStore(),
            legacy_keys = listOf(sweep_key),
            retire = { true },
            still_current = { true },
            sleep = {},
            steps = listOf(escrow_step),
            extra_old_keys = reseal_extra_keks(store),
            held_old_keys = reseal_held_keks(store),
        )

        assertTrue(server.upserts.isEmpty())
        assertTrue(server.deleted.isEmpty())
        assertEquals(before, server.rows["account"])
    }

    @Test
    fun the_main_reseal_leaves_an_account_key_row_untouched() = runBlocking {
        val (store, server) = account_kek_store()
        val before = server.rows["account"]

        run_storage_reseal(
            view = view().copy(storage_rekey_state = STORAGE_REKEY_PENDING),
            api = server,
            store = MemoryProgressStore(),
            finish = { StorageRekeyFinish.DONE },
            still_current = { true },
            sleep = {},
            steps = listOf(escrow_step),
            extra_old_keys = reseal_extra_keks(store),
            held_old_keys = reseal_held_keks(store),
        )

        assertTrue(server.upserts.isEmpty())
        assertTrue(server.deleted.isEmpty())
        assertEquals(before, server.rows["account"])
    }

    @Test
    fun verify_counts_an_account_key_escrow_row_as_readable_and_never_holds_it() = runBlocking {
        val (store, server) = account_kek_store()
        val h = Harness(server)
        val before = server.rows["account"]
        h.clock = start
        val result = run_public_constant_verify(
            view = view(),
            api = server,
            store = MemoryProgressStore(),
            use_pending = { false },
            use_seq = { 0L },
            clear_use = {},
            retire = { h.retired += 1; true },
            still_current = { true },
            sleep = {},
            steps = listOf(escrow_step),
            escrow_holds = EscrowHoldTracker(h.holds, vault_fresh = true, now = { h.clock }),
            extra_old_keys = reseal_extra_keks(store),
            held_old_keys = reseal_held_keks(store),
        )

        assertEquals(ResealRunStatus.DONE, result.status)
        assertEquals(0, result.blocked_total)
        assertEquals(1, h.retired)
        assertNull(hold_of(h, "account"))
        assertTrue(server.upserts.isEmpty())
        assertTrue(server.deleted.isEmpty())
        assertEquals(before, server.rows["account"])
    }

    @Test
    fun key_assembly_zeroes_every_copy_when_construction_throws() {
        val held = ByteArray(32) { (it + 150).toByte() }
        val seen = ArrayList<ByteArray>()
        val failed = runCatching {
            assemble_reseal_keys(
                view(),
                emptyList(),
                emptyList(),
                false,
                emptyList(),
                listOf(held),
            ) { raw, old, probe, _, readable ->
                seen.add(raw)
                seen.addAll(old)
                seen.addAll(probe)
                seen.addAll(readable)
                throw IllegalStateException("boom")
            }
        }

        assertTrue(failed.isFailure)
        assertTrue(seen.size >= 3)
        assertTrue(seen.all { copy -> copy.all { it == 0.toByte() } })
        assertTrue(held.any { it != 0.toByte() })
    }

    @Test
    fun a_throwing_identity_source_fails_the_pass_with_keys_unavailable() = runBlocking {
        val server = EscrowServer(listOf(escrow_row("row", old_key, "copy")))

        val result = run_storage_reseal(
            view = view().copy(storage_rekey_state = STORAGE_REKEY_PENDING),
            api = server,
            store = MemoryProgressStore(),
            finish = { StorageRekeyFinish.DONE },
            still_current = { true },
            sleep = {},
            steps = listOf(escrow_step),
            constant_materials = { throw IllegalStateException("unavailable") },
        )

        assertEquals(ResealRunStatus.FAILED, result.status)
        assertEquals("keys_unavailable", result.reason)
        assertTrue(server.upserts.isEmpty())
        assertTrue(server.deleted.isEmpty())
    }

    @Test
    fun the_legacy_sweep_reseals_a_row_readable_only_through_a_local_legacy_key() = runBlocking {
        val local_kek = ByteArray(32) { (it + 120).toByte() }
        val store = SessionKeyStore(null)
        store.put_legacy_keks(listOf(encode_b64(local_kek)))
        val server = EscrowServer(listOf(escrow_row("local", local_kek, "local copy")))

        val extra = reseal_extra_keks(store)
        sweep_with(server, { emptyList() }, extra)

        assertEquals(listOf("local"), server.upserts)
        assertTrue(server.deleted.isEmpty())
    }

    @Test
    fun reseal_extra_keks_drops_keys_of_the_wrong_size() {
        val good = ByteArray(32) { (it + 90).toByte() }
        val store = SessionKeyStore(null)
        store.put_legacy_keks(listOf(encode_b64(ByteArray(16) { 7 }), encode_b64(good)))

        val extra = reseal_extra_keks(store)

        assertEquals(1, extra.size)
        assertTrue(extra[0].contentEquals(good))
    }

    @Test
    fun a_pass_count_ahead_of_its_last_pass_keeps_the_row_blocking() = runBlocking {
        val h = foreign_harness()
        pass(h, start - 90 * day)
        assertEquals(1L, ledger(h).pass)
        plant_foreign(h, { EscrowHold(first_held_ms = start - 90 * day, passes = 2, last_pass = 0, fresh = true, digest = it) })

        val result = pass(h, start)

        assertEquals(1, result.blocked_total)
        assertEquals(0, h.retired)
        assertEquals(1, hold_of(h, "foreign")!!.passes)
    }
}

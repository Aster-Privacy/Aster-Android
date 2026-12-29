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
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.astermail.android.auth.STORAGE_REKEY_PENDING
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HeldFieldMixedRowTest {

    private fun key(seed: Int): ByteArray = ByteArray(32) { (seed + it).toByte() }

    private val old_key = key(10)
    private val fresh_key = key(130)
    private val account_key = key(170)

    private fun view(): VaultKeyView = VaultKeyView(
        data_kek = encode_b64(fresh_key),
        data_kek_random = true,
        storage_rekey_state = STORAGE_REKEY_PENDING,
        prior_keys = listOf(encode_b64(old_key)),
        legacy_keks = emptyList(),
    )

    private val empty_page: JsonObject = json_object("items" to JsonArray(emptyList()), "has_more" to false)

    private class RouteServer(
        private val reply: (String) -> ApiReply? = { null },
        private val route: (String) -> JsonElement?,
    ) : ResealApi {
        val posts = mutableListOf<Pair<String, JsonObject>>()

        override suspend fun get(path: String): ApiReply {
            val data = route(path) ?: return ApiReply(404)
            return ApiReply(200, data)
        }

        override suspend fun post(path: String, body: JsonElement): ApiReply {
            posts.add(path to (body as JsonObject))
            return reply(path) ?: ApiReply(200, json_object("ok" to true))
        }

        override suspend fun put(path: String, body: JsonElement): ApiReply = ApiReply(200, json_object("ok" to true))

        fun items(path: String, field: String): List<JsonObject> = posts
            .filter { it.first == path }
            .flatMap { (it.second[field] as? JsonArray)?.map { e -> e as JsonObject } ?: emptyList() }
    }

    private fun JsonObject.text(name: String): String? = (this[name] as? JsonPrimitive)?.contentOrNull

    private fun sealed(key: ByteArray, text: String): SealedValue = gcm_seal(key, text.toByteArray(Charsets.UTF_8))

    private fun opens_to(entry: JsonObject, ct: String, nonce: String, key: ByteArray, expected: String) {
        val opened = gcm_open(key, decode_b64(entry.text(ct))!!, decode_b64(entry.text(nonce))!!)
        assertNotNull(opened)
        assertEquals(expected, String(opened!!, Charsets.UTF_8))
    }

    private fun reseal(server: RouteServer, step: ResealStep) = runBlocking {
        run_storage_reseal(
            view = view(),
            api = server,
            store = MemoryProgressStore(),
            finish = { StorageRekeyFinish.DONE },
            still_current = { true },
            sleep = {},
            steps = listOf(step),
            held_old_keys = listOf(account_key),
        )
    }

    private fun alias_server(alias: JsonObject, reply: (String) -> ApiReply? = { null }) = alias_server_of({ alias }, reply)

    private fun alias_page(rows: List<JsonObject>): JsonObject = json_object("aliases" to JsonArray(rows), "has_more" to false)

    private fun listing_server(
        active: (String) -> JsonObject,
        deleted: () -> JsonObject = { alias_page(emptyList()) },
        reply: (String) -> ApiReply?,
    ) = RouteServer(reply) { path ->
        when {
            path.startsWith("/addresses/v1/aliases?") -> active(path)
            path.startsWith("/addresses/v1/aliases/deleted") -> deleted()
            path.startsWith("/addresses/v1/aliases/ghost") -> alias_page(emptyList())
            path == "/addresses/v1/domains" -> json_object("domains" to JsonArray(emptyList()))
            else -> null
        }
    }

    private fun alias_server_of(alias: () -> JsonObject?, reply: (String) -> ApiReply?) =
        listing_server({ alias_page(listOfNotNull(alias())) }, reply = reply)

    private fun alias_row(local_key: ByteArray, hash_key: ByteArray, extra: Map<String, SealedValue>): JsonObject {
        val local = sealed(local_key, "jane")
        val pairs = mutableListOf<Pair<String, Any?>>(
            "id" to "al1",
            "domain" to "aster.cx",
            "encrypted_local_part" to local.ciphertext,
            "local_part_nonce" to local.nonce,
            "alias_address_hash" to sign_with(derive_hmac_key(hash_key, ALIAS_HMAC_INFO), "jane@aster.cx"),
        )
        for ((name, value) in extra) {
            pairs.add("encrypted_$name" to value.ciphertext)
            pairs.add("${name}_nonce" to value.nonce)
        }
        return json_object(*pairs.toTypedArray())
    }

    private fun alias_entries(server: RouteServer) = server.items(USER_REKEY_PATH, "re_encrypted_aliases")

    @Test
    fun an_alias_with_a_held_display_name_still_reseals_its_stale_local_part() {
        val alias = alias_row(old_key, fresh_key, mapOf("display_name" to sealed(account_key, "Jane")))
        val server = alias_server(alias)
        reseal(server, aliases_step)

        val entry = alias_entries(server).single()
        opens_to(entry, "encrypted_local_part", "local_part_nonce", fresh_key, "jane")
        assertEquals(alias.text("alias_address_hash"), entry.text("alias_address_hash"))
        assertNull(entry["encrypted_display_name"])
        assertNull(entry["display_name_nonce"])
    }

    @Test
    fun an_alias_with_a_held_local_part_keeps_its_bytes_while_stale_websites_reseal() {
        val alias = alias_row(account_key, account_key, mapOf("websites" to sealed(old_key, "[]")))
        val server = alias_server(alias)
        val result = reseal(server, aliases_step)

        val entry = alias_entries(server).single()
        assertEquals(alias.text("encrypted_local_part"), entry.text("encrypted_local_part"))
        assertEquals(alias.text("local_part_nonce"), entry.text("local_part_nonce"))
        assertEquals(alias.text("alias_address_hash"), entry.text("alias_address_hash"))
        opens_to(entry, "encrypted_websites", "websites_nonce", fresh_key, "[]")
        assertEquals(0, result.counts.unreadable)
    }

    @Test
    fun an_alias_with_a_held_local_part_and_an_old_key_hash_is_resigned_under_the_new_key() {
        val alias = alias_row(account_key, old_key, emptyMap())
        val server = alias_server(alias)
        reseal(server, aliases_step)

        val entry = alias_entries(server).single()
        assertEquals(alias.text("encrypted_local_part"), entry.text("encrypted_local_part"))
        assertEquals(
            sign_with(derive_hmac_key(fresh_key, ALIAS_HMAC_INFO), "jane@aster.cx"),
            entry.text("alias_address_hash"),
        )
    }

    private fun attachment_server(attachment: JsonObject) = RouteServer { path ->
        when {
            path.startsWith("/contacts/v1?") ->
                json_object("items" to JsonArray(listOf(json_object("id" to "c1"))), "has_more" to false)
            path == "/contacts/v1/c1/attachments" ->
                json_object("items" to JsonArray(listOf(attachment)))
            path == "/contacts/v1/c1/attachments/t1" -> attachment
            else -> null
        }
    }

    private fun attachment_row(data_key: ByteArray, meta_key: ByteArray): JsonObject {
        val data = sealed(data_key, "attachment-bytes")
        val meta = sealed(meta_key, "{\"name\":\"card.pdf\"}")
        return json_object(
            "id" to "t1",
            "encrypted_data" to data.ciphertext,
            "data_nonce" to data.nonce,
            "encrypted_meta" to meta.ciphertext,
            "meta_nonce" to meta.nonce,
        )
    }

    private fun attachment_entries(server: RouteServer) = server.items(STORAGE_REKEY_PATH, "contact_attachments")

    @Test
    fun an_attachment_with_held_metadata_still_reseals_its_stale_data() {
        val row = attachment_row(old_key, account_key)
        val server = attachment_server(row)
        reseal(server, contact_extras_step)

        val entry = attachment_entries(server).single()
        opens_to(entry, "encrypted_data", "data_nonce", fresh_key, "attachment-bytes")
        assertEquals(row.text("encrypted_meta"), entry.text("encrypted_meta"))
        assertEquals(row.text("meta_nonce"), entry.text("meta_nonce"))
    }

    @Test
    fun an_attachment_with_current_metadata_still_reseals_its_stale_data() {
        val row = attachment_row(old_key, fresh_key)
        val server = attachment_server(row)
        reseal(server, contact_extras_step)

        val entry = attachment_entries(server).single()
        opens_to(entry, "encrypted_data", "data_nonce", fresh_key, "attachment-bytes")
        assertEquals(row.text("encrypted_meta"), entry.text("encrypted_meta"))
        assertEquals(row.text("meta_nonce"), entry.text("meta_nonce"))
    }

    private val note_email = "bob@example.com"

    private fun note_server(note: JsonObject) = RouteServer { path ->
        when {
            path.startsWith(PROFILE_NOTES_PATH) -> json_object("notes" to JsonArray(listOf(note)), "has_more" to false)
            path.startsWith("/contacts/v1?") -> {
                val record = sealed(fresh_key, "{\"emails\":[\"$note_email\"]}")
                json_object(
                    "items" to JsonArray(
                        listOf(json_object("id" to "c1", "encrypted_data" to record.ciphertext, "data_nonce" to record.nonce)),
                    ),
                    "has_more" to false,
                )
            }
            else -> empty_page
        }
    }

    private fun note_row(token_key: ByteArray): JsonObject {
        val body = sealed(account_key, "remember the birthday")
        return json_object(
            "id" to "n1",
            "email_token" to sign_with(derive_hmac_key(token_key, PROFILE_NOTES_HMAC_INFO), note_email),
            "encrypted_note" to body.ciphertext,
            "note_nonce" to body.nonce,
        )
    }

    @Test
    fun a_held_profile_note_with_an_old_key_token_counts_as_unreadable_and_is_not_written() {
        val server = note_server(note_row(old_key))
        val result = reseal(server, profile_notes_step)

        assertTrue(server.posts.none { it.first == STORAGE_REKEY_PATH })
        assertEquals(1, result.counts.unreadable)
        assertEquals(0, result.counts.current)
    }

    @Test
    fun a_held_profile_note_with_a_current_token_counts_as_current() {
        val server = note_server(note_row(fresh_key))
        val result = reseal(server, profile_notes_step)

        assertTrue(server.posts.none { it.first == STORAGE_REKEY_PATH })
        assertEquals(0, result.counts.unreadable)
        assertEquals(1, result.counts.current)
    }

    @Test
    fun the_legacy_sweep_does_not_retire_while_a_held_note_still_needs_the_old_token_key() = runBlocking {
        val legacy_key = key(50)
        val server = note_server(note_row(legacy_key))
        var retired = false
        val result = run_legacy_key_sweep(
            set_aside = { true },
            view = view(),
            api = server,
            store = MemoryProgressStore(),
            legacy_keys = listOf(legacy_key),
            retire = {
                retired = true
                true
            },
            still_current = { true },
            sleep = {},
            steps = listOf(profile_notes_step),
            held_old_keys = listOf(account_key),
            held_moves = MemoryProgressStore(),
        )

        assertFalse(retired)
        assertEquals(ResealRunStatus.INTERRUPTED, result.status)
        assertEquals(LEGACY_KEY_HELD_STALE, result.reason)
    }

    private class SweepOutcome(val result: ResealRunResult, val retired: Boolean)

    private fun legacy_sweep(
        server: RouteServer,
        step: ResealStep,
        legacy_key: ByteArray,
        held_moves: ProgressStore = MemoryProgressStore(),
        sweep_view: VaultKeyView = view(),
    ): SweepOutcome = runBlocking {
        var retired = false
        val result = run_legacy_key_sweep(
            set_aside = { true },
            view = sweep_view,
            api = server,
            store = MemoryProgressStore(),
            legacy_keys = listOf(legacy_key),
            retire = {
                retired = true
                true
            },
            still_current = { true },
            sleep = {},
            steps = listOf(step),
            held_old_keys = listOf(account_key),
            held_moves = held_moves,
        )
        SweepOutcome(result, retired)
    }

    @Test
    fun the_legacy_sweep_keeps_the_key_while_a_held_note_token_rests_on_a_prior_key_it_does_not_sweep() {
        val outcome = legacy_sweep(note_server(note_row(old_key)), profile_notes_step, key(50))

        assertFalse(outcome.retired)
        assertEquals(LEGACY_KEY_ROWS_UNREADABLE, outcome.result.reason)
        assertEquals(0, outcome.result.held_stale)
    }

    @Test
    fun the_legacy_sweep_reports_the_held_note_count_when_it_holds_the_key() {
        val legacy_key = key(50)
        val outcome = legacy_sweep(note_server(note_row(legacy_key)), profile_notes_step, legacy_key)

        assertFalse(outcome.retired)
        assertEquals(LEGACY_KEY_HELD_STALE, outcome.result.reason)
        assertEquals(1, outcome.result.held_stale)
    }

    @Test
    fun a_rejected_row_blocks_legacy_key_retirement() {
        val legacy_key = key(50)
        val alias = alias_row(legacy_key, legacy_key, emptyMap())
        val server = alias_server(alias) { path -> if (path == USER_REKEY_PATH) ApiReply(400) else null }
        val outcome = legacy_sweep(server, aliases_step, legacy_key)

        assertFalse(outcome.retired)
        assertEquals(ResealRunStatus.INTERRUPTED, outcome.result.status)
        assertEquals(LEGACY_KEY_SWEEP_BLOCKED, outcome.result.reason)
        assertEquals(1, outcome.result.counts.rejected)
    }

    @Test
    fun a_rejected_mail_token_move_blocks_legacy_key_retirement() {
        val legacy_key = key(50)
        val alias = alias_row(legacy_key, legacy_key, emptyMap())
        val server = alias_server(alias) { path -> if (path == MAIL_TOKENS_PATH) ApiReply(400) else null }
        val outcome = legacy_sweep(server, aliases_step, legacy_key)

        assertTrue(server.posts.any { it.first == MAIL_TOKENS_PATH })
        assertFalse(outcome.retired)
        assertEquals(LEGACY_KEY_SWEEP_BLOCKED, outcome.result.reason)
        assertEquals(1, outcome.result.counts.rejected)
    }

    @Test
    fun a_rejected_mail_token_move_still_blocks_once_the_row_is_current() {
        val legacy_key = key(50)
        val held = MemoryProgressStore()
        var row = alias_row(legacy_key, legacy_key, emptyMap())
        val reject = { path: String -> if (path == MAIL_TOKENS_PATH) ApiReply(400) else null }
        val first = legacy_sweep(alias_server_of({ row }, reject), aliases_step, legacy_key, held)
        assertFalse(first.retired)

        row = alias_row(fresh_key, fresh_key, emptyMap())
        val server = alias_server_of({ row }, reject)
        val second = legacy_sweep(server, aliases_step, legacy_key, held)

        assertFalse(second.retired)
        assertEquals(LEGACY_KEY_SWEEP_BLOCKED, second.result.reason)
        assertEquals(1, second.result.counts.rejected)
        val move = server.posts.single { it.first == MAIL_TOKENS_PATH }.second
        assertEquals(sign_with(derive_hmac_key(legacy_key, ALIAS_HMAC_INFO), "jane@aster.cx"), move.text("from_hash"))
        assertNotNull(held.snapshot())
    }

    @Test
    fun a_held_mail_token_move_that_succeeds_later_lets_the_key_retire() {
        val legacy_key = key(50)
        val held = MemoryProgressStore()
        var row = alias_row(legacy_key, legacy_key, emptyMap())
        val reject = { path: String -> if (path == MAIL_TOKENS_PATH) ApiReply(400) else null }
        assertFalse(legacy_sweep(alias_server_of({ row }, reject), aliases_step, legacy_key, held).retired)

        row = alias_row(fresh_key, fresh_key, emptyMap())
        val server = alias_server_of({ row }) { null }
        val second = legacy_sweep(server, aliases_step, legacy_key, held)

        assertTrue(second.retired)
        assertEquals(ResealRunStatus.DONE, second.result.status)
        assertEquals(1, server.posts.count { it.first == MAIL_TOKENS_PATH })
        assertNull(held.snapshot())
    }

    private fun hash_of(key: ByteArray): String = sign_with(derive_hmac_key(key, ALIAS_HMAC_INFO), "jane@aster.cx")

    private fun rotated_view(rotated_key: ByteArray): VaultKeyView = VaultKeyView(
        data_kek = encode_b64(rotated_key),
        data_kek_random = true,
        storage_rekey_state = STORAGE_REKEY_PENDING,
        prior_keys = listOf(encode_b64(fresh_key), encode_b64(old_key)),
        legacy_keks = emptyList(),
    )

    private val reject_moves = { path: String -> if (path == MAIL_TOKENS_PATH) ApiReply(400) else null }

    private fun hold_a_rejected_move(legacy_key: ByteArray, held: ProgressStore) {
        val row = alias_row(legacy_key, legacy_key, emptyMap())
        assertFalse(legacy_sweep(alias_server_of({ row }, reject_moves), aliases_step, legacy_key, held).retired)
    }

    private fun owned_server(row: () -> JsonObject?, on_rekey: () -> Unit = {}): RouteServer {
        lateinit var server: RouteServer
        server = alias_server_of(row) { path ->
            when (path) {
                USER_REKEY_PATH -> {
                    on_rekey()
                    null
                }
                MAIL_TOKENS_PATH -> {
                    val wanted = server.posts.last().second.text("to_hash")
                    if (wanted != null && wanted == row()?.text("alias_address_hash")) null else ApiReply(400)
                }
                else -> null
            }
        }
        return server
    }

    @Test
    fun a_held_mail_token_move_follows_the_row_to_its_rotated_hash() {
        val legacy_key = key(50)
        val rotated_key = key(200)
        val held = MemoryProgressStore()
        hold_a_rejected_move(legacy_key, held)

        val row = alias_row(rotated_key, rotated_key, emptyMap())
        val server = owned_server({ row })
        val second = legacy_sweep(server, aliases_step, legacy_key, held, rotated_view(rotated_key))

        assertTrue(second.retired)
        assertEquals(ResealRunStatus.DONE, second.result.status)
        val move = server.posts.single { it.first == MAIL_TOKENS_PATH }.second
        assertEquals(hash_of(legacy_key), move.text("from_hash"))
        assertEquals(hash_of(rotated_key), move.text("to_hash"))
        assertNull(held.snapshot())
    }

    private fun with_id(row: JsonObject, id: String): JsonObject = JsonObject(row + ("id" to JsonPrimitive(id)))

    private fun assert_move_kept(outcome: SweepOutcome, server: RouteServer, held: MemoryProgressStore, reason: String) {
        assertFalse(outcome.retired)
        assertEquals(ResealRunStatus.INTERRUPTED, outcome.result.status)
        assertEquals(reason, outcome.result.reason)
        assertTrue(server.posts.none { it.first == MAIL_TOKENS_PATH })
        assertNotNull(held.snapshot()?.hash_moves?.singleOrNull())
    }

    @Test
    fun a_held_mail_token_move_for_a_vanished_row_keeps_the_move_and_the_key() {
        val legacy_key = key(50)
        val held = MemoryProgressStore()
        hold_a_rejected_move(legacy_key, held)

        val server = alias_server_of({ null }, reject_moves)
        val second = legacy_sweep(server, aliases_step, legacy_key, held)

        assert_move_kept(second, server, held, HELD_MOVE_UNMATCHED)
        assertEquals(1, second.result.counts.skipped)
        assertEquals(0, second.result.counts.unreadable)
    }

    @Test
    fun a_held_mail_token_move_follows_a_trashed_alias_by_its_original_id() {
        val legacy_key = key(50)
        val trashed_hash = hash_of(key(200))
        val held = MemoryProgressStore()
        hold_a_rejected_move(legacy_key, held)

        val trashed = json_object("id" to "del7", "original_alias_id" to "al1", "alias_address_hash" to trashed_hash)
        lateinit var server: RouteServer
        server = listing_server({ alias_page(emptyList()) }, { alias_page(listOf(trashed)) }) { path ->
            if (path == MAIL_TOKENS_PATH && server.posts.last().second.text("to_hash") != trashed_hash) ApiReply(400) else null
        }
        val second = legacy_sweep(server, aliases_step, legacy_key, held)

        assertTrue(second.retired)
        assertEquals(ResealRunStatus.DONE, second.result.status)
        val move = server.posts.single { it.first == MAIL_TOKENS_PATH }.second
        assertEquals(hash_of(legacy_key), move.text("from_hash"))
        assertEquals(trashed_hash, move.text("to_hash"))
        assertNull(held.snapshot())
    }

    @Test
    fun a_held_mail_token_move_for_a_restored_alias_with_a_new_id_keeps_the_key() {
        val legacy_key = key(50)
        val held = MemoryProgressStore()
        hold_a_rejected_move(legacy_key, held)

        val restored = with_id(alias_row(fresh_key, fresh_key, emptyMap()), "al9")
        val server = alias_server_of({ restored }) { null }
        val second = legacy_sweep(server, aliases_step, legacy_key, held)

        assert_move_kept(second, server, held, HELD_MOVE_UNMATCHED)
    }

    @Test
    fun a_capped_alias_listing_keeps_the_held_move_and_the_key() {
        val legacy_key = key(50)
        val held = MemoryProgressStore()
        hold_a_rejected_move(legacy_key, held)

        val row = alias_row(fresh_key, fresh_key, emptyMap())
        val full_page = json_object("aliases" to JsonArray(List(1000) { row }), "has_more" to true)
        val server = listing_server({ full_page }, reply = { null })
        val second = legacy_sweep(server, aliases_step, legacy_key, held)

        assert_move_kept(second, server, held, "aliases_list:page_limit")
    }

    @Test
    fun an_unpaged_deleted_listing_keeps_the_held_move_and_the_key() {
        val legacy_key = key(50)
        val held = MemoryProgressStore()
        hold_a_rejected_move(legacy_key, held)

        val row = alias_row(fresh_key, fresh_key, emptyMap())
        val unpaged = json_object("aliases" to JsonArray(emptyList()))
        val server = listing_server({ alias_page(listOf(row)) }, { unpaged }, reply = { null })
        val second = legacy_sweep(server, aliases_step, legacy_key, held)

        assert_move_kept(second, server, held, "held_moves_listing_incomplete")
    }

    @Test
    fun a_held_mail_token_move_the_step_makes_owned_again_retires_in_the_same_pass() {
        val legacy_key = key(50)
        val held = MemoryProgressStore()
        hold_a_rejected_move(legacy_key, held)

        val fresh_row = alias_row(fresh_key, fresh_key, emptyMap())
        var row = alias_row(legacy_key, legacy_key, emptyMap())
        val server = owned_server({ row }) { row = fresh_row }
        val second = legacy_sweep(server, aliases_step, legacy_key, held)

        assertTrue(second.retired)
        assertEquals(ResealRunStatus.DONE, second.result.status)
        assertEquals(0, second.result.counts.rejected)
        assertNull(held.snapshot())
    }

    private class FlakyStore(val inner: MemoryProgressStore) : ProgressStore {
        var broken = false
        override fun load(): ResealProgress? = if (broken) throw IllegalStateException("unreadable") else inner.load()
        override fun save(progress: ResealProgress) = inner.save(progress)
        override fun clear() = inner.clear()
    }

    @Test
    fun an_unreadable_held_move_store_keeps_the_legacy_key() {
        val legacy_key = key(50)
        val store = FlakyStore(MemoryProgressStore())
        hold_a_rejected_move(legacy_key, store)
        store.broken = true

        val row = alias_row(legacy_key, legacy_key, emptyMap())
        val server = alias_server_of({ row }) { null }
        val second = legacy_sweep(server, aliases_step, legacy_key, store)

        assertFalse(second.retired)
        assertEquals(ResealRunStatus.INTERRUPTED, second.result.status)
        assertEquals(HELD_MOVES_UNAVAILABLE, second.result.reason)
        assertTrue(server.posts.isEmpty())
        assertNotNull(store.inner.snapshot())
    }

    @Test
    fun a_held_move_store_without_prefs_keeps_the_legacy_key() {
        val legacy_key = key(50)
        val store = PrefsProgressStore(null, "user1")

        val row = alias_row(legacy_key, legacy_key, emptyMap())
        val server = alias_server_of({ row }) { null }
        val second = legacy_sweep(server, aliases_step, legacy_key, store)

        assertFalse(second.retired)
        assertEquals(ResealRunStatus.INTERRUPTED, second.result.status)
        assertEquals(HELD_MOVES_UNAVAILABLE, second.result.reason)
        assertTrue(server.posts.isEmpty())
    }

    @Test
    fun a_row_no_known_key_opens_blocks_legacy_key_retirement() {
        val legacy_key = key(50)
        val alias = alias_row(key(90), key(90), emptyMap())
        val outcome = legacy_sweep(alias_server(alias), aliases_step, legacy_key)

        assertFalse(outcome.retired)
        assertEquals(LEGACY_KEY_ROWS_UNREADABLE, outcome.result.reason)
        assertEquals(1, outcome.result.counts.unreadable)
    }

    @Test
    fun a_resigned_held_hash_queues_its_mail_token_move() {
        val alias = alias_row(account_key, old_key, emptyMap())
        val server = alias_server(alias)
        reseal(server, aliases_step)

        val move = server.posts.single { it.first == MAIL_TOKENS_PATH }.second
        assertEquals(alias.text("alias_address_hash"), move.text("from_hash"))
        assertEquals(sign_with(derive_hmac_key(fresh_key, ALIAS_HMAC_INFO), "jane@aster.cx"), move.text("to_hash"))
    }

    @Test
    fun key_construction_zeroes_every_derived_key_when_a_derivation_throws() {
        val captured = mutableListOf<ByteArray>()
        var calls = 0
        val failure = runCatching {
            ResealKeys(
                key(1),
                listOf(key(2), key(3)),
                listOf(key(4)),
                false,
                listOf(key(5)),
            ) { derived ->
                captured.add(derived)
                calls += 1
                if (calls == 6) throw IllegalStateException("derive")
            }
        }.exceptionOrNull()

        assertTrue(failure is IllegalStateException)
        assertEquals(6, captured.size)
        for (derived in captured) assertTrue(derived.all { it == 0.toByte() })
    }

    @Test
    fun key_construction_keeps_every_derived_key_when_it_succeeds() {
        val captured = mutableListOf<ByteArray>()
        val keys = ResealKeys(key(1), listOf(key(2)), listOf(key(4)), false, listOf(key(5))) { captured.add(it) }

        assertEquals(10, captured.size)
        assertTrue(captured.all { derived -> derived.any { it != 0.toByte() } })
        keys.dispose()
    }
}

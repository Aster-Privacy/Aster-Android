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
import kotlinx.serialization.json.jsonPrimitive
import org.astermail.android.auth.STORAGE_REKEY_PENDING
import org.astermail.android.crypto.StorageWriteKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val ROW_DELETE_PATH = "/crypto/v1/ratchet/plaintexts/delete"

class PublicConstantVerifyTest {

    private class FakeApi(
        private val routes: Map<String, JsonElement> = emptyMap(),
        private val missing: (String) -> Boolean = { false },
        private val status: (String) -> Int? = { null },
        private val answer: (String) -> JsonElement? = { null },
    ) : ResealApi {
        val posts = ArrayList<Pair<String, JsonElement>>()

        override suspend fun get(path: String): ApiReply {
            if (missing(path)) return ApiReply(404)
            status(path)?.let { return ApiReply(it) }
            answer(path)?.let { return ApiReply(200, it) }
            val hit = routes.entries.firstOrNull { path.startsWith(it.key) }
                ?: empty_lists.entries.firstOrNull { path.startsWith(it.key) }
                ?: return ApiReply(404)
            return ApiReply(200, hit.value)
        }

        private val empty_lists = mapOf(
            PROBE_LABELS_PATH to json_object("labels" to JsonArray(emptyList()), "has_more" to false),
            PROBE_TAGS_PATH to json_object("tags" to JsonArray(emptyList()), "has_more" to false),
            "$PROBE_SCHEDULED_PATH?" to json_object("items" to JsonArray(emptyList()), "total" to 0L),
        )

        override suspend fun post(path: String, body: JsonElement): ApiReply {
            posts.add(path to body)
            return ApiReply(200, json_object("ok" to true))
        }

        override suspend fun put(path: String, body: JsonElement): ApiReply = ApiReply(200, json_object("ok" to true))
    }

    private class UseTracker {
        var pending = false
        var seq = 0L

        fun note() {
            seq += 1
            pending = true
        }

        fun clear(seen: Long) {
            if (seen == seq) pending = false
        }
    }

    private class FixedStep(
        private val result: StepResult,
        private val unreadable: Int = 0,
        private val before: () -> Unit = {},
    ) : ResealStep {
        override val name: String = "fixed"

        override suspend fun run(ctx: ResealContext): StepResult {
            before()
            ctx.counts.unreadable += unreadable
            ctx.persist()
            return result
        }
    }

    private val new_key = ByteArray(32) { (it + 40).toByte() }
    private val old_key = ByteArray(32) { (it + 70).toByte() }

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

    private suspend fun verify(
        api: ResealApi,
        store: ProgressStore,
        steps: List<ResealStep>,
        uses: UseTracker = UseTracker(),
        retire: () -> Boolean = { true },
        materials: List<String?> = emptyList(),
    ) = run_public_constant_verify(
        view = view(),
        api = api,
        store = store,
        use_pending = { uses.pending },
        use_seq = { uses.seq },
        clear_use = uses::clear,
        retire = retire,
        still_current = { true },
        sleep = {},
        identity_materials = { materials },
        steps = steps,
    )

    @Test
    fun a_constant_escrow_row_is_rewritten_under_the_real_key() = runBlocking {
        val constant = StorageWriteKey.public_mail_kek_raws().first()
        val entries = listOf(escrow_row("planted", constant, "planted copy"), escrow_row("mine", old_key, "my copy"))
        val api = FakeApi(mapOf(ESCROW_LIST_PATH to json_object("entries" to JsonArray(entries))))
        var retired = 0

        val result = verify(api, MemoryProgressStore(), listOf(escrow_step), retire = { retired += 1; true })

        assertEquals(ResealRunStatus.DONE, result.status)
        val upserts = api.posts.filter { it.first == ESCROW_UPSERT_PATH }.map { it.second as JsonObject }
        assertEquals(setOf("planted", "mine"), upserts.map { it["message_id"]!!.jsonPrimitive.content }.toSet())
        for (body in upserts) {
            val id = body["message_id"]!!.jsonPrimitive.content
            val opened = gcm_open(
                derive_escrow_key(new_key),
                decode_b64(body["encrypted_plaintext"]!!.jsonPrimitive.content)!!,
                decode_b64(body["plaintext_nonce"]!!.jsonPrimitive.content)!!,
                escrow_aad_v2(id),
            )
            assertNotNull(opened)
        }
        assertTrue(api.posts.none { it.first == ROW_DELETE_PATH })
        assertEquals(1, retired)
    }

    @Test
    fun blocked_rows_from_an_earlier_part_of_the_pass_keep_the_marker_off() = runBlocking {
        val store = MemoryProgressStore()
        var retired = 0

        val first = verify(FakeApi(), store, listOf(FixedStep(StepResult.INTERRUPTED, unreadable = 2)), retire = { retired += 1; true })
        assertEquals(ResealRunStatus.INTERRUPTED, first.status)
        assertEquals(2, store.snapshot()!!.blocked)

        val second = verify(FakeApi(), store, listOf(FixedStep(StepResult.DONE)), retire = { retired += 1; true })

        assertEquals(ResealRunStatus.DONE, second.status)
        assertEquals(PUBLIC_CONSTANT_VERIFY_BLOCKED, second.reason)
        assertEquals(0, retired)
    }

    private class ScriptedStep(override val name: String, private val results: MutableList<StepResult>) : ResealStep {
        var runs = 0

        override suspend fun run(ctx: ResealContext): StepResult {
            val progress = step_progress(ctx, name)
            if (progress.done) return StepResult.DONE
            runs += 1
            val result = results.removeAt(0)
            if (result == StepResult.DONE) return mark_step_done(ctx, progress)
            ctx.persist()
            return result
        }
    }

    @Test
    fun a_pass_resumed_with_no_new_constant_use_retires() = runBlocking {
        val store = MemoryProgressStore()
        val first_step = ScriptedStep("first", mutableListOf(StepResult.DONE))
        val second_step = ScriptedStep("second", mutableListOf(StepResult.INTERRUPTED, StepResult.DONE))
        var retired = 0

        val first = verify(FakeApi(), store, listOf(first_step, second_step), retire = { retired += 1; true })
        assertEquals(ResealRunStatus.INTERRUPTED, first.status)
        assertEquals(0, retired)

        val second = verify(FakeApi(), store, listOf(first_step, second_step), retire = { retired += 1; true })

        assertEquals(ResealRunStatus.DONE, second.status)
        assertTrue(second.full_pass)
        assertEquals(1, first_step.runs)
        assertEquals(2, second_step.runs)
        assertEquals(1, retired)
    }

    @Test
    fun a_constant_use_between_resumes_restarts_the_pass() = runBlocking {
        val store = MemoryProgressStore()
        val uses = UseTracker()
        val first_step = ScriptedStep("first", mutableListOf(StepResult.DONE, StepResult.DONE, StepResult.DONE))
        val second_step = ScriptedStep("second", mutableListOf(StepResult.INTERRUPTED, StepResult.DONE, StepResult.DONE))
        var retired = 0

        verify(FakeApi(), store, listOf(first_step, second_step), uses, retire = { retired += 1; true })
        uses.note()
        val second = verify(FakeApi(), store, listOf(first_step, second_step), uses, retire = { retired += 1; true })

        assertEquals(ResealRunStatus.DONE, second.status)
        assertEquals(2, first_step.runs)
        assertEquals(PUBLIC_CONSTANT_VERIFY_BLOCKED, second.reason)
        assertEquals(0, retired)

        verify(FakeApi(), store, listOf(first_step, second_step), uses, retire = { retired += 1; true })
        assertEquals(3, first_step.runs)
        assertEquals(1, retired)
    }

    @Test
    fun a_constant_hit_is_never_promoted_ahead_of_the_real_keys() {
        val real = ByteArray(32) { 5 }
        val constant = StorageWriteKey.public_mail_kek_raws().first()
        val sealed = gcm_seal(constant, "x".toByteArray(Charsets.UTF_8))
        val keys = mutableListOf(real, constant.copyOf())

        val opened = open_with_any(keys, decode_b64(sealed.ciphertext)!!, decode_b64(sealed.nonce)!!)

        assertEquals("x", opened?.toString(Charsets.UTF_8))
        assertTrue(keys.first().contentEquals(real))
    }

    @Test
    fun a_constant_use_noted_before_the_pass_keeps_the_marker_off_for_that_pass() = runBlocking {
        val uses = UseTracker()
        uses.note()
        var retired = 0

        val first = verify(FakeApi(), MemoryProgressStore(), listOf(FixedStep(StepResult.DONE)), uses, retire = { retired += 1; true })

        assertEquals(PUBLIC_CONSTANT_VERIFY_BLOCKED, first.reason)
        assertEquals(0, retired)
        assertFalse(uses.pending)

        verify(FakeApi(), MemoryProgressStore(), listOf(FixedStep(StepResult.DONE)), uses, retire = { retired += 1; true })
        assertEquals(1, retired)
    }

    @Test
    fun a_constant_use_during_the_pass_keeps_the_marker_off() = runBlocking {
        val uses = UseTracker()
        var retired = 0

        val result = verify(
            FakeApi(),
            MemoryProgressStore(),
            listOf(FixedStep(StepResult.DONE, before = uses::note)),
            uses,
            retire = { retired += 1; true },
        )

        assertEquals(PUBLIC_CONSTANT_VERIFY_BLOCKED, result.reason)
        assertEquals(0, retired)
        assertTrue(uses.pending)
    }

    @Test
    fun a_retirement_that_was_not_saved_is_not_reported_as_done() = runBlocking {
        val result = verify(FakeApi(), MemoryProgressStore(), listOf(FixedStep(StepResult.DONE)), retire = { false })

        assertEquals(ResealRunStatus.INTERRUPTED, result.status)
        assertEquals(PUBLIC_CONSTANT_RETIRE_REFUSED, result.reason)
    }

    private fun sealed_fields(key: ByteArray, field: String, nonce_field: String): Array<Pair<String, Any?>> {
        val sealed = gcm_seal(key, "value".toByteArray(Charsets.UTF_8))
        return arrayOf(field to sealed.ciphertext, nonce_field to sealed.nonce)
    }

    private suspend fun probe_retires(routes: Map<String, JsonElement>): Boolean = probe_retires(FakeApi(routes))

    private suspend fun probe_retires(api: FakeApi, materials: List<String?> = emptyList()): Boolean {
        var retired = 0
        verify(api, MemoryProgressStore(), listOf(PublicConstantProbeStep { materials }), retire = { retired += 1; true })
        return retired == 1
    }

    private fun sha256_of(text: String): ByteArray =
        java.security.MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))

    @Test
    fun scheduled_mail_sealed_under_a_stored_placeholder_variant_blocks_the_marker() = runBlocking {
        val variant = sha256_of(" Undefined " + "astermail-scheduled-v1")
        assertTrue(StorageWriteKey.public_mail_kek_raws().none { it.contentEquals(variant) })

        assertFalse(probe_retires(FakeApi(scheduled_routes(variant)), listOf(" Undefined ")))
        assertFalse(probe_retires(FakeApi(scheduled_routes(sha256_of("NULL" + "astermail-scheduled-v1"))), listOf(null, "NULL")))
        assertTrue(probe_retires(FakeApi(scheduled_routes(new_key)), listOf(" Undefined ")))
    }

    private class EscrowServer(rows: List<JsonObject>) : ResealApi {
        val rows = LinkedHashMap<String, JsonObject>().also { map -> rows.forEach { map[it["message_id"]!!.jsonPrimitive.content] = it } }
        val deleted = ArrayList<String>()

        override suspend fun get(path: String): ApiReply = when {
            path.startsWith(ESCROW_LIST_PATH) -> ApiReply(200, json_object("entries" to JsonArray(rows.values.toList())))
            path.startsWith(PROBE_LABELS_PATH) -> ApiReply(200, json_object("labels" to JsonArray(emptyList()), "has_more" to false))
            path.startsWith(PROBE_TAGS_PATH) -> ApiReply(200, json_object("tags" to JsonArray(emptyList()), "has_more" to false))
            path.startsWith("$PROBE_SCHEDULED_PATH?") -> ApiReply(200, json_object("items" to JsonArray(emptyList()), "total" to 0L))
            else -> ApiReply(404)
        }

        override suspend fun post(path: String, body: JsonElement): ApiReply {
            val obj = body as JsonObject
            when (path) {
                ESCROW_UPSERT_PATH -> rows[obj["message_id"]!!.jsonPrimitive.content] = obj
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

    @Test
    fun data_sealed_under_a_stored_placeholder_variant_is_resealed_and_then_retires() = runBlocking {
        val variant = StorageWriteKey.placeholder_variant_keys(listOf(" Undefined ")).first()
        val server = EscrowServer(listOf(escrow_row("variant", variant, "variant copy"), escrow_row("mine", old_key, "my copy")))
        val steps = listOf(escrow_step, PublicConstantProbeStep { listOf(" Undefined ") })
        var retired = 0

        val result = verify(server, MemoryProgressStore(), steps, retire = { retired += 1; true }, materials = listOf(" Undefined "))

        assertEquals(ResealRunStatus.DONE, result.status)
        assertEquals(1, retired)
        assertTrue(server.deleted.isEmpty())
        for ((id, row) in server.rows) {
            val opened = gcm_open(
                derive_escrow_key(new_key),
                decode_b64(row["encrypted_plaintext"]!!.jsonPrimitive.content)!!,
                decode_b64(row["plaintext_nonce"]!!.jsonPrimitive.content)!!,
                escrow_aad_v2(id),
            )
            assertNotNull(opened)
        }
        assertEquals("variant copy", gcm_open(
            derive_escrow_key(new_key),
            decode_b64(server.rows["variant"]!!["encrypted_plaintext"]!!.jsonPrimitive.content)!!,
            decode_b64(server.rows["variant"]!!["plaintext_nonce"]!!.jsonPrimitive.content)!!,
            escrow_aad_v2("variant"),
        )?.toString(Charsets.UTF_8))

        val again = verify(server, MemoryProgressStore(), steps, retire = { retired += 1; true }, materials = listOf(" Undefined "))
        assertEquals(ResealRunStatus.DONE, again.status)
        assertEquals(0, again.counts.resealed)
        assertEquals(2, retired)
    }

    @Test
    fun data_under_a_placeholder_variant_the_pass_cannot_open_keeps_the_marker_off() = runBlocking {
        val variant = StorageWriteKey.placeholder_variant_keys(listOf(" Undefined ")).first()
        val server = EscrowServer(listOf(escrow_row("variant", variant, "variant copy")))
        var retired = 0

        val original = server.rows["variant"]

        verify(server, MemoryProgressStore(), listOf(escrow_step), retire = { retired += 1; true })

        assertEquals(0, retired)
        assertTrue(server.deleted.isEmpty())
        assertEquals(original, server.rows["variant"])
    }

    private fun opens_under_new_escrow(server: EscrowServer, id: String): String? {
        val row = server.rows[id] ?: return null
        return gcm_open(
            derive_escrow_key(new_key),
            decode_b64(row["encrypted_plaintext"]!!.jsonPrimitive.content)!!,
            decode_b64(row["plaintext_nonce"]!!.jsonPrimitive.content)!!,
            escrow_aad_v2(id),
        )?.toString(Charsets.UTF_8)
    }

    private suspend fun assert_verify_reseals_variant(server: EscrowServer) {
        val steps = listOf(escrow_step, PublicConstantProbeStep { listOf(" Undefined ") })
        var retired = 0
        val result = verify(server, MemoryProgressStore(), steps, retire = { retired += 1; true }, materials = listOf(" Undefined "))
        assertEquals(ResealRunStatus.DONE, result.status)
        assertEquals(1, retired)
        assertTrue(server.deleted.isEmpty())
        assertEquals("variant copy", opens_under_new_escrow(server, "variant"))
    }

    @Test
    fun a_normal_pass_keeps_a_placeholder_variant_row_for_the_verify_pass() = runBlocking {
        val variant = StorageWriteKey.placeholder_variant_keys(listOf(" Undefined ")).first()
        val server = EscrowServer(listOf(escrow_row("variant", variant, "variant copy"), escrow_row("mine", old_key, "my copy")))
        val original = server.rows["variant"]

        val result = run_storage_reseal(
            view = view().copy(storage_rekey_state = STORAGE_REKEY_PENDING),
            api = server,
            store = MemoryProgressStore(),
            finish = { StorageRekeyFinish.DONE },
            still_current = { true },
            sleep = {},
            steps = listOf(escrow_step),
            constant_materials = { listOf(" Undefined ") },
        )

        assertEquals(ResealRunStatus.DONE, result.status)
        assertTrue(server.deleted.isEmpty())
        assertEquals(original, server.rows["variant"])
        assertEquals("my copy", opens_under_new_escrow(server, "mine"))
        assert_verify_reseals_variant(server)
    }

    @Test
    fun a_legacy_sweep_keeps_a_placeholder_variant_row_for_the_verify_pass() = runBlocking {
        val variant = StorageWriteKey.placeholder_variant_keys(listOf(" Undefined ")).first()
        val legacy = ByteArray(32) { (it + 110).toByte() }
        val server = EscrowServer(listOf(escrow_row("variant", variant, "variant copy"), escrow_row("legacy", legacy, "legacy copy")))
        val original = server.rows["variant"]

        val result = run_legacy_key_sweep(
            set_aside = { true },
            view = view(),
            api = server,
            store = MemoryProgressStore(),
            held_moves = MemoryProgressStore(),
            legacy_keys = listOf(legacy.copyOf()),
            retire = { true },
            still_current = { true },
            sleep = {},
            steps = listOf(escrow_step),
            constant_materials = { listOf(" Undefined ") },
        )

        assertEquals(LEGACY_KEY_ROWS_UNREADABLE, result.reason)
        assertTrue(server.deleted.isEmpty())
        assertEquals(original, server.rows["variant"])
        assertEquals("legacy copy", opens_under_new_escrow(server, "legacy"))
        assert_verify_reseals_variant(server)
    }

    @Test
    fun old_key_collection_never_admits_a_placeholder_variant() {
        val materials = listOf(" Undefined ")
        val variant = StorageWriteKey.placeholder_variant_keys(materials).first()
        val listed = view().copy(prior_keys = listOf(encode_b64(variant)))

        val collected = collect_old_storage_raws(listed, listOf(variant.copyOf()), emptyList(), materials)

        assertEquals(1, collected.size)
        assertTrue(collected.single().contentEquals(old_key))
        assertTrue(collected.none { it.contentEquals(variant) })
    }

    @Test
    fun a_normal_pass_handed_a_placeholder_variant_as_an_old_key_does_not_reseal_with_it() = runBlocking {
        val variant = StorageWriteKey.placeholder_variant_keys(listOf(" Undefined ")).first()
        val server = EscrowServer(listOf(escrow_row("variant", variant, "variant copy")))
        val original = server.rows["variant"]

        run_storage_reseal(
            view = view().copy(storage_rekey_state = STORAGE_REKEY_PENDING),
            api = server,
            store = MemoryProgressStore(),
            finish = { StorageRekeyFinish.DONE },
            still_current = { true },
            sleep = {},
            steps = listOf(escrow_step),
            extra_old_keys = listOf(variant.copyOf()),
            constant_materials = { listOf(" Undefined ") },
        )

        assertTrue(server.deleted.isEmpty())
        assertEquals(original, server.rows["variant"])
    }

    @Test
    fun placeholder_variant_keys_cover_only_unset_materials_the_constants_miss() {
        assertTrue(StorageWriteKey.placeholder_variant_keys(listOf("undefined", "", "null", null)).isEmpty())
        assertTrue(StorageWriteKey.placeholder_variant_keys(listOf("a-real-identity-key")).isEmpty())
        val keys = StorageWriteKey.placeholder_variant_keys(listOf(" Undefined ", " Undefined "))
        assertEquals(StorageWriteKey.PUBLIC_CONSTANT_CONTEXTS.size, keys.size)
        assertTrue(keys.any { it.contentEquals(sha256_of(" Undefined astermail-preferences-v1")) })
    }

    @Test
    fun constant_sealed_preferences_block_the_marker() = runBlocking {
        val constant = StorageWriteKey.public_mail_kek_raws().first()
        val preferences = json_object(*sealed_fields(constant, "encrypted_preferences", "preferences_nonce"))

        assertFalse(probe_retires(mapOf(PROBE_PREFERENCES_PATH to preferences)))
    }

    @Test
    fun a_constant_sealed_recovery_email_blocks_the_marker() = runBlocking {
        val constant = StorageWriteKey.public_mail_kek_raws().last()
        val recovery = json_object(*sealed_fields(constant, "encrypted_email", "email_nonce"))

        assertFalse(probe_retires(mapOf(PROBE_RECOVERY_EMAIL_PATH to recovery)))
    }

    @Test
    fun a_constant_sealed_label_or_tag_field_blocks_the_marker() = runBlocking {
        val constant = StorageWriteKey.public_mail_kek_raws()[1]
        val label = json_object("id" to "l1", *sealed_fields(constant, "encrypted_color", "color_nonce"))
        val labels = json_object("labels" to JsonArray(listOf(label)), "has_more" to false)
        assertFalse(probe_retires(mapOf(PROBE_LABELS_PATH to labels)))

        val tag = json_object("id" to "t1", *sealed_fields(constant, "encrypted_name", "name_nonce"))
        val tags = json_object("tags" to JsonArray(listOf(tag)), "has_more" to false)
        assertFalse(probe_retires(mapOf(PROBE_TAGS_PATH to tags)))
    }

    @Test
    fun a_constant_sealed_subscription_cache_blocks_the_marker() = runBlocking {
        val constant = StorageWriteKey.public_mail_kek_raws()[2]
        val cache = json_object(*sealed_fields(constant, "encrypted_subscriptions", "subscriptions_nonce"))

        assertFalse(probe_retires(mapOf(PROBE_SUBSCRIPTIONS_PATH to cache)))
    }

    @Test
    fun a_label_page_that_is_not_an_object_keeps_the_marker_off() = runBlocking {
        assertFalse(probe_retires(mapOf(PROBE_LABELS_PATH to JsonArray(emptyList()))))
    }

    @Test
    fun a_missing_label_listing_keeps_the_marker_off() = runBlocking {
        assertFalse(probe_retires(FakeApi(missing = { it.startsWith(PROBE_LABELS_PATH) })))
    }

    @Test
    fun a_missing_later_tag_page_keeps_the_marker_off() = runBlocking {
        val tag = json_object("id" to "t1", *sealed_fields(new_key, "encrypted_name", "name_nonce"))
        val routes = mapOf(PROBE_TAGS_PATH to json_object("tags" to JsonArray(listOf(tag)), "has_more" to true))

        assertFalse(probe_retires(FakeApi(routes, missing = { it.startsWith(PROBE_TAGS_PATH) && !it.endsWith("offset=0") })))
    }

    @Test
    fun data_under_real_keys_lets_the_marker_set() = runBlocking {
        val label = json_object("id" to "l1", *sealed_fields(new_key, "encrypted_name", "name_nonce"))
        val routes = mapOf(
            PROBE_PREFERENCES_PATH to json_object(*sealed_fields(new_key, "encrypted_preferences", "preferences_nonce")),
            PROBE_LABELS_PATH to json_object("labels" to JsonArray(listOf(label)), "has_more" to false),
        )

        assertTrue(probe_retires(routes))
    }

    private fun sweep(
        status: ResealRunStatus = ResealRunStatus.DONE,
        reason: String? = null,
        full_pass: Boolean = true,
        blocked: Int = 0,
        incomplete: List<String> = emptyList(),
    ) = ResealRunResult(status, StepCounts(), reason, incomplete, full_pass = full_pass, blocked_total = blocked)

    @Test
    fun the_envelope_sweep_must_finish_a_clean_pass_before_the_marker() {
        assertTrue(envelope_pass_clean(false, sweep()))
        assertFalse(envelope_pass_clean(false, sweep(full_pass = false)))
        assertFalse(envelope_pass_clean(true, sweep(blocked = 1)))
        assertFalse(envelope_pass_clean(true, sweep(full_pass = false, blocked = 1)))
        assertFalse(envelope_pass_clean(false, sweep(incomplete = listOf("sent"))))
        assertTrue(envelope_pass_clean(true, sweep(reason = ENVELOPE_V2_NOT_DUE_REASON, full_pass = false)))
        assertFalse(envelope_pass_clean(false, sweep(reason = ENVELOPE_V2_NOT_DUE_REASON, full_pass = false)))
        assertFalse(envelope_pass_clean(true, sweep(ResealRunStatus.INTERRUPTED, blocked = 3)))
        assertFalse(public_constant_verify_due(false, true, true, true, envelope_clean = false, mail_retired = true))
        assertTrue(public_constant_verify_due(false, true, true, true, envelope_clean = true, mail_retired = true))
        assertFalse(public_constant_verify_due(false, false, true, true, envelope_clean = true, mail_retired = true))
        assertFalse(public_constant_verify_due(true, true, true, true, envelope_clean = true, mail_retired = true))
    }

    @Test
    fun the_verify_pass_waits_for_the_mail_key_upgrade() {
        assertFalse(public_constant_verify_due(false, true, true, true, envelope_clean = true, mail_retired = false))
    }

    private fun scheduled_routes(
        key: ByteArray,
        status: String? = "pending",
        ephemeral: String? = null,
        total: Long? = 1,
        with_detail: Boolean = true,
    ): Map<String, JsonElement> {
        val detail = json_object(*sealed_fields(key, "encrypted_envelope", "envelope_nonce"), "ephemeral_key" to ephemeral)
        val summary = if (status == null) json_object("id" to "s1") else json_object("id" to "s1", "status" to status)
        val list = if (total == null) {
            json_object("items" to JsonArray(listOf(summary)))
        } else {
            json_object("items" to JsonArray(listOf(summary)), "total" to total)
        }
        val routes = linkedMapOf<String, JsonElement>()
        if (with_detail) routes["$PROBE_SCHEDULED_PATH/s1"] = detail
        routes[PROBE_SCHEDULED_PATH] = list
        return routes
    }

    @Test
    fun a_missing_scheduled_listing_keeps_the_marker_off() = runBlocking {
        assertFalse(probe_retires(FakeApi(missing = { it.startsWith("$PROBE_SCHEDULED_PATH?") })))
    }

    @Test
    fun an_empty_scheduled_listing_lets_the_marker_set() = runBlocking {
        assertTrue(probe_retires(emptyMap()))
    }

    @Test
    fun a_scheduled_item_with_no_status_counts_as_pending() = runBlocking {
        val constant = StorageWriteKey.public_mail_kek_raws().first()

        assertFalse(probe_retires(scheduled_routes(constant, status = null)))
        assertTrue(probe_retires(scheduled_routes(new_key, status = null)))
    }

    @Test
    fun a_scheduled_listing_with_no_total_keeps_the_marker_off() = runBlocking {
        assertFalse(probe_retires(scheduled_routes(new_key, total = null)))
    }

    @Test
    fun a_scheduled_item_whose_detail_is_missing_keeps_the_marker_off() = runBlocking {
        assertFalse(probe_retires(scheduled_routes(new_key, with_detail = false)))
    }

    @Test
    fun a_scheduled_listing_that_changes_during_the_probe_keeps_the_marker_off() = runBlocking {
        var listings = 0
        val routes = scheduled_routes(new_key)
        val api = FakeApi(routes) { path ->
            if (!path.startsWith("$PROBE_SCHEDULED_PATH?")) return@FakeApi null
            listings += 1
            val item = json_object("id" to "s1", "status" to "pending")
            json_object("items" to JsonArray(listOf(item)), "total" to if (listings == 1) 1 else 2)
        }

        assertFalse(probe_retires(api))
        assertTrue(listings >= 2)
    }

    @Test
    fun constant_sealed_scheduled_mail_blocks_the_marker() = runBlocking {
        val constant = StorageWriteKey.public_mail_kek_raws().first()

        assertFalse(probe_retires(scheduled_routes(constant)))
        assertFalse(probe_retires(scheduled_routes(constant, status = "failed")))
    }

    @Test
    fun scheduled_mail_that_is_sent_wrapped_or_under_a_real_key_lets_the_marker_set() = runBlocking {
        val constant = StorageWriteKey.public_mail_kek_raws().first()

        assertTrue(probe_retires(scheduled_routes(new_key)))
        assertTrue(probe_retires(scheduled_routes(constant, status = "sent")))
        assertTrue(probe_retires(scheduled_routes(constant, ephemeral = "ZXBo")))
    }

    @Test
    fun a_scheduled_list_that_never_ends_keeps_the_marker_off() = runBlocking {
        val list = json_object(
            "items" to JsonArray(listOf(json_object("id" to "s1", "status" to "sent"))),
            "total" to Long.MAX_VALUE,
        )

        assertFalse(probe_retires(mapOf(PROBE_SCHEDULED_PATH to list)))
    }

    private val probe_blob_paths = listOf(PROBE_PREFERENCES_PATH, PROBE_RECOVERY_EMAIL_PATH, PROBE_SUBSCRIPTIONS_PATH)

    @Test
    fun only_a_not_found_blob_counts_as_missing() = runBlocking {
        for (path in probe_blob_paths) {
            assertTrue(path, probe_retires(FakeApi(status = { if (it == path) 404 else null })))
            for (code in listOf(400, 405, 410, 422)) {
                assertFalse("$path $code", probe_retires(FakeApi(status = { if (it == path) code else null })))
            }
        }
    }

    @Test
    fun a_blob_reply_that_is_not_an_object_keeps_the_marker_off() = runBlocking {
        for (path in probe_blob_paths) {
            assertFalse(path, probe_retires(FakeApi(answer = { if (it == path) JsonArray(emptyList()) else null })))
            assertFalse(path, probe_retires(FakeApi(answer = { if (it == path) JsonPrimitive("x") else null })))
        }
    }

    private fun list_page_retires(path: String, page: JsonElement): Boolean = runBlocking {
        probe_retires(FakeApi(answer = { if (it.startsWith("$path?")) page else null }))
    }

    @Test
    fun a_malformed_label_or_tag_page_keeps_the_marker_off() {
        for ((path, key) in listOf(PROBE_LABELS_PATH to "labels", PROBE_TAGS_PATH to "tags")) {
            assertTrue(key, list_page_retires(path, json_object(key to JsonArray(emptyList()), "has_more" to false)))
            assertFalse(key, list_page_retires(path, json_object()))
            assertFalse(key, list_page_retires(path, json_object("has_more" to false)))
            assertFalse(key, list_page_retires(path, json_object(key to "none", "has_more" to false)))
            assertFalse(key, list_page_retires(path, json_object(key to json_object(), "has_more" to false)))
            assertFalse(key, list_page_retires(path, json_object(key to JsonArray(listOf(JsonPrimitive(1))), "has_more" to false)))
            val mixed = JsonArray(listOf(json_object("id" to "a"), JsonPrimitive("b")))
            assertFalse(key, list_page_retires(path, json_object(key to mixed, "has_more" to false)))
            assertFalse(key, list_page_retires(path, json_object(key to JsonArray(emptyList()), "has_more" to "false")))
        }
    }

    @Test
    fun a_label_or_tag_page_with_no_more_flag_keeps_the_marker_off() {
        for ((path, key) in listOf(PROBE_LABELS_PATH to "labels", PROBE_TAGS_PATH to "tags")) {
            assertFalse(key, list_page_retires(path, json_object(key to JsonArray(emptyList()))))
            assertFalse(key, list_page_retires(path, json_object(key to JsonArray(listOf(json_object("id" to "a"))))))
        }
    }

    @Test
    fun an_empty_label_or_tag_page_that_says_more_follow_keeps_the_marker_off() {
        for ((path, key) in listOf(PROBE_LABELS_PATH to "labels", PROBE_TAGS_PATH to "tags")) {
            assertFalse(key, list_page_retires(path, json_object(key to JsonArray(emptyList()), "has_more" to true)))
        }
    }

    @Test
    fun a_scheduled_listing_with_no_item_list_keeps_the_marker_off() {
        assertTrue(list_page_retires(PROBE_SCHEDULED_PATH, json_object("items" to JsonArray(emptyList()), "total" to 0L)))
        assertFalse(list_page_retires(PROBE_SCHEDULED_PATH, json_object("total" to 3L)))
        assertFalse(list_page_retires(PROBE_SCHEDULED_PATH, json_object("total" to 0L)))
        assertFalse(list_page_retires(PROBE_SCHEDULED_PATH, json_object("items" to "none", "total" to 0L)))
        assertFalse(list_page_retires(PROBE_SCHEDULED_PATH, json_object("items" to json_object(), "total" to 0L)))
        val mixed = JsonArray(listOf(json_object("id" to "s1", "status" to "sent"), JsonPrimitive(1)))
        assertFalse(list_page_retires(PROBE_SCHEDULED_PATH, json_object("items" to mixed, "total" to 2L)))
        assertFalse(list_page_retires(PROBE_SCHEDULED_PATH, json_object("items" to JsonArray(emptyList()), "total" to -1L)))
    }

    @Test
    fun an_empty_scheduled_page_short_of_the_total_keeps_the_marker_off() {
        assertFalse(list_page_retires(PROBE_SCHEDULED_PATH, json_object("items" to JsonArray(emptyList()), "total" to 3L)))
    }
}

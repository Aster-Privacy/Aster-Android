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
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import org.astermail.android.api.ApiError
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class RecoveryBackupCoverageTest {

    private class CountingApi(vararg replies: ApiReply) : ResealApi {
        val queue = ArrayDeque(replies.toList())
        val posts = ArrayList<String>()

        override suspend fun get(path: String): ApiReply = ApiReply(200)
        override suspend fun post(path: String, body: JsonElement): ApiReply {
            posts.add(path)
            return queue.removeFirstOrNull() ?: ApiReply(200)
        }
        override suspend fun put(path: String, body: JsonElement): ApiReply = ApiReply(200)
    }

    private class Record(var keys: Set<String>? = null)

    private val built_backup = json_object(
        "recovery_share" to "share",
        "encrypted_recovery_key" to "wrapped",
    )

    private fun vault(vararg keys: String): JSONObject {
        val listed = JSONArray()
        keys.forEach { listed.put(it) }
        return JSONObject()
            .put("recovery_codes", JSONArray().put("code-1"))
            .put("keys", listed)
    }

    private fun listed_keys(vault: JSONObject): Set<String> {
        val listed = vault.optJSONArray("keys") ?: return emptySet()
        return (0 until listed.length()).map { listed.getString(it) }.toSet()
    }

    private fun draft(vault: JSONObject) = VaultDraft(vault, ServerVaultSnapshot("sealed", "nonce", "sha-1"))

    private fun builder(
        record: Record,
        storage_key_due: Boolean = false,
        server_stale: Boolean = false,
        at_cap: Boolean = false,
        inner: RecoveryBackupBuilder = RecoveryBackupBuilder { built_backup },
    ) = CoverageBackupBuilder(
        inner = inner,
        vault_keys = { listed_keys(it) },
        recorded = { record.keys },
        record = { record.keys = it },
        storage_key_due = { storage_key_due },
        server_stale = server_stale,
        vault_at_cap = { at_cap },
    )

    private fun dropped_key() = ApiError.Conflict("conflict", BACKUP_DROPS_PUBLISHED_KEY_CODE)

    @Test
    fun coverage_is_stale_when_the_vault_gained_keys() {
        assertEquals(BackupCoverage.STALE, backup_coverage(null, setOf("a")))
        assertEquals(BackupCoverage.STALE, backup_coverage(emptySet(), setOf("a")))
        assertEquals(BackupCoverage.STALE, backup_coverage(setOf("a"), setOf("a", "b")))
    }

    @Test
    fun coverage_is_current_when_nothing_was_added() {
        assertEquals(BackupCoverage.CURRENT, backup_coverage(setOf("a", "b"), setOf("b", "a")))
        assertEquals(BackupCoverage.CURRENT, backup_coverage(null, emptySet()))
        assertEquals(BackupCoverage.CURRENT, backup_coverage(emptySet(), emptySet()))
    }

    @Test
    fun coverage_refuses_a_vault_that_lacks_a_recorded_key() {
        assertEquals(BackupCoverage.WOULD_SHRINK, backup_coverage(setOf("a", "b"), setOf("a")))
        assertEquals(BackupCoverage.WOULD_SHRINK, backup_coverage(setOf("a", "b"), setOf("a", "c")))
        assertEquals(BackupCoverage.WOULD_SHRINK, backup_coverage(setOf("a"), emptySet()))
    }

    @Test
    fun recorded_keys_survive_an_encode_and_decode() {
        assertEquals(setOf("a", "b"), decode_backup_keys(encode_backup_keys(setOf("b", "a"))))
        assertEquals(emptySet<String>(), decode_backup_keys(encode_backup_keys(emptySet())))
        assertNull(decode_backup_keys(null))
    }

    @Test
    fun a_retry_waits_for_the_delay() {
        assertTrue(backup_retry_allowed(null, 10L))
        assertFalse(backup_retry_allowed(20L, 10L))
        assertTrue(backup_retry_allowed(20L, 20L))
    }

    @Test
    fun a_first_inbound_key_refreshes_the_backup() = runBlocking {
        val record = Record()
        val api = CountingApi()
        val result = refresh_recovery_backup(api, { draft(vault("identity")) }, builder = builder(record))
        assertEquals(BackupRefresh.REFRESHED, result)
        assertEquals(listOf(RECOVERY_BACKUP_PATH), api.posts)
        assertEquals(setOf("identity"), record.keys)
    }

    @Test
    fun a_rotated_inbound_key_refreshes_the_backup() = runBlocking {
        val record = Record(setOf("identity"))
        val api = CountingApi()
        val result = refresh_recovery_backup(api, { draft(vault("identity", "rotated")) }, builder = builder(record))
        assertEquals(BackupRefresh.REFRESHED, result)
        assertEquals(1, api.posts.size)
        assertEquals(setOf("identity", "rotated"), record.keys)
    }

    @Test
    fun the_catch_up_runs_once() = runBlocking {
        val record = Record()
        val api = CountingApi()
        val first = builder(record)
        assertEquals(BackupRefresh.REFRESHED, refresh_recovery_backup(api, { draft(vault("identity")) }, builder = first))
        assertFalse(first.declined)
        val second = builder(record)
        assertEquals(BackupRefresh.FAILED, refresh_recovery_backup(api, { draft(vault("identity")) }, builder = second))
        assertTrue(second.declined)
        assertEquals(1, api.posts.size)
    }

    @Test
    fun a_vault_with_fewer_keys_never_replaces_the_backup() = runBlocking {
        val record = Record(setOf("identity", "rotated"))
        val api = CountingApi()
        val guarded = builder(record)
        val result = refresh_recovery_backup(api, { draft(vault("rotated")) }, builder = guarded)
        assertEquals(BackupRefresh.FAILED, result)
        assertTrue(guarded.declined)
        assertTrue(api.posts.isEmpty())
        assertEquals(setOf("identity", "rotated"), record.keys)
    }

    @Test
    fun a_rejected_save_records_nothing() = runBlocking {
        val record = Record()
        val api = CountingApi(ApiReply(409, null, RECOVERY_CODES_CHANGED_CODE))
        val result = refresh_recovery_backup(api, { draft(vault("identity")) }, builder = builder(record))
        assertEquals(BackupRefresh.CODES_CHANGED, result)
        assertNull(record.keys)
    }

    @Test
    fun a_failed_build_records_nothing() = runBlocking {
        val record = Record()
        val api = CountingApi()
        val guarded = builder(record, inner = RecoveryBackupBuilder { null })
        val result = refresh_recovery_backup(api, { draft(vault("identity")) }, builder = guarded)
        assertEquals(BackupRefresh.FAILED, result)
        assertFalse(guarded.declined)
        assertTrue(api.posts.isEmpty())
        assertNull(record.keys)
    }

    @Test
    fun a_due_storage_key_still_refreshes_a_covered_backup() = runBlocking {
        val record = Record(setOf("identity"))
        val api = CountingApi()
        val guarded = builder(record, storage_key_due = true)
        val result = refresh_recovery_backup(api, { draft(vault("identity")) }, builder = guarded)
        assertEquals(BackupRefresh.REFRESHED, result)
        assertEquals(1, api.posts.size)
        assertEquals(setOf("identity"), record.keys)
    }

    @Test
    fun the_saved_callback_reaches_the_wrapped_builder() = runBlocking {
        val saved = ArrayList<JsonObject>()
        val inner = object : RecoveryBackupBuilder {
            override fun build(vault: JSONObject): JsonObject = built_backup
            override fun saved(built: JsonObject) {
                saved.add(built)
            }
        }
        val record = Record()
        refresh_recovery_backup(CountingApi(), { draft(vault("identity")) }, builder = builder(record, inner = inner))
        assertEquals(listOf(built_backup), saved)
    }

    @Test
    fun a_server_report_refreshes_a_backup_the_device_thinks_is_covered() = runBlocking {
        val record = Record(setOf("identity"))
        val api = CountingApi()
        val guarded = builder(record, server_stale = true)
        val result = refresh_recovery_backup(api, { draft(vault("identity")) }, builder = guarded)
        assertEquals(BackupRefresh.REFRESHED, result)
        assertEquals(1, api.posts.size)
    }

    @Test
    fun a_server_report_never_replaces_the_backup_with_fewer_keys() = runBlocking {
        val record = Record(setOf("identity", "rotated"))
        val api = CountingApi()
        val guarded = builder(record, server_stale = true)
        val result = refresh_recovery_backup(api, { draft(vault("rotated")) }, builder = guarded)
        assertEquals(BackupRefresh.FAILED, result)
        assertTrue(guarded.declined)
        assertTrue(api.posts.isEmpty())
    }

    @Test
    fun a_backup_that_would_drop_a_published_key_is_reported_and_not_recorded() = runBlocking {
        val record = Record()
        val api = CountingApi(ApiReply(409, null, BACKUP_DROPS_PUBLISHED_KEY_CODE))
        val result = refresh_recovery_backup(api, { draft(vault("identity")) }, builder = builder(record))
        assertEquals(BackupRefresh.DROPS_PUBLISHED_KEY, result)
        assertEquals(1, api.posts.size)
        assertNull(record.keys)
    }

    @Test
    fun the_server_coverage_field_is_optional() {
        val covered = json_object(BACKUP_COVERS_PUBLISHED_KEYS_FIELD to true)
        val missing = json_object(BACKUP_COVERS_PUBLISHED_KEYS_FIELD to false)
        assertEquals(true, server_backup_coverage(ApiReply(200, covered)))
        assertEquals(false, server_backup_coverage(ApiReply(200, missing)))
        assertNull(server_backup_coverage(ApiReply(200, json_object("total" to 8))))
        assertNull(server_backup_coverage(ApiReply(200)))
        assertNull(server_backup_coverage(ApiReply(500, missing)))
        assertNull(server_backup_coverage(ApiReply(null)))
    }

    @Test
    fun a_due_storage_key_never_writes_a_vault_with_fewer_keys() = runBlocking {
        val record = Record(setOf("identity", "rotated"))
        val api = CountingApi()
        val guarded = builder(record, storage_key_due = true)
        val result = refresh_recovery_backup(api, { draft(vault("rotated")) }, builder = guarded)
        assertEquals(BackupRefresh.FAILED, result)
        assertTrue(guarded.declined)
        assertTrue(api.posts.isEmpty())
        assertEquals(setOf("identity", "rotated"), record.keys)
    }

    @Test
    fun coverage_allows_keys_the_full_vault_let_go() {
        assertEquals(BackupCoverage.STALE, backup_coverage(setOf("old", "kept"), setOf("kept", "new"), true))
        assertEquals(BackupCoverage.WOULD_SHRINK, backup_coverage(setOf("old", "kept"), setOf("kept", "new"), false))
        assertEquals(BackupCoverage.CURRENT, backup_coverage(setOf("old", "kept"), setOf("kept"), true))
        assertEquals(BackupCoverage.WOULD_SHRINK, backup_coverage(setOf("old"), emptySet(), true))
    }

    @Test
    fun a_vault_reaches_its_key_cap_at_the_retention_limit() {
        val entries = JSONArray()
        repeat(3) { entries.put(JSONObject().put("ratchet_identity_public", "key-$it")) }
        val held = JSONObject().put("ratchet_previous_keys", entries)
        assertTrue(vault_at_key_cap(held, cap = 3))
        assertFalse(vault_at_key_cap(held, cap = 4))
        assertFalse(vault_at_key_cap(JSONObject(), cap = 3))
    }

    @Test
    fun a_full_vault_that_gained_a_key_refreshes_and_replaces_the_record() = runBlocking {
        val record = Record(setOf("old", "kept"))
        val api = CountingApi()
        val guarded = builder(record, at_cap = true)
        val result = refresh_recovery_backup(api, { draft(vault("kept", "new")) }, builder = guarded)
        assertEquals(BackupRefresh.REFRESHED, result)
        assertEquals(1, api.posts.size)
        assertEquals(setOf("kept", "new"), record.keys)
    }

    @Test
    fun a_vault_below_its_cap_that_lost_a_key_is_still_refused() = runBlocking {
        val record = Record(setOf("old", "kept"))
        val api = CountingApi()
        val guarded = builder(record)
        val result = refresh_recovery_backup(api, { draft(vault("kept", "new")) }, builder = guarded)
        assertEquals(BackupRefresh.FAILED, result)
        assertTrue(api.posts.isEmpty())
        assertEquals(setOf("old", "kept"), record.keys)
    }

    @Test
    fun a_backup_written_without_a_key_list_is_refreshed_later() {
        assertEquals(emptySet<String>(), written_backup_keys(null))
        assertEquals(setOf("a", "b"), written_backup_keys(listOf("a", "b", "a")))
        assertEquals(BackupCoverage.STALE, backup_coverage(written_backup_keys(null), setOf("a")))
        assertEquals(BackupCoverage.CURRENT, backup_coverage(written_backup_keys(listOf("a")), setOf("a")))
    }

    @Test
    fun a_write_that_succeeds_is_not_repeated() = runBlocking {
        val calls = ArrayList<Boolean>()
        val result = write_with_local_keys({ IllegalStateException("uncovered") }) { fold ->
            calls.add(fold)
            "written"
        }
        assertEquals("written", result)
        assertEquals(listOf(false), calls)
    }

    @Test
    fun a_write_that_would_drop_a_key_is_repeated_once_with_the_local_keys() = runBlocking {
        val calls = ArrayList<Boolean>()
        val result = write_with_local_keys({ IllegalStateException("uncovered") }) { fold ->
            calls.add(fold)
            if (!fold) throw dropped_key()
            "written"
        }
        assertEquals("written", result)
        assertEquals(listOf(false, true), calls)
    }

    @Test
    fun a_write_that_still_drops_a_key_fails_without_a_third_try() = runBlocking {
        val calls = ArrayList<Boolean>()
        val uncovered = IllegalStateException("uncovered")
        val thrown = runCatching {
            write_with_local_keys<String>({ uncovered }) { fold ->
                calls.add(fold)
                throw dropped_key()
            }
        }.exceptionOrNull()
        assertSame(uncovered, thrown)
        assertEquals(listOf(false, true), calls)
    }

    @Test
    fun another_conflict_is_passed_on_unchanged() = runBlocking {
        val calls = ArrayList<Boolean>()
        val other = ApiError.Conflict("conflict", VAULT_CHANGED_CODE)
        val thrown = runCatching {
            write_with_local_keys<String>({ IllegalStateException("uncovered") }) { fold ->
                calls.add(fold)
                throw other
            }
        }.exceptionOrNull()
        assertSame(other, thrown)
        assertEquals(listOf(false), calls)
    }

    @Test
    fun backup_fingerprints_are_omitted_when_there_are_none() {
        assertNull(backup_key_fingerprints(JSONObject()) { emptyList() })
        assertNull(backup_key_fingerprints(JSONObject()) { error("underivable") })
        assertEquals(listOf("a"), backup_key_fingerprints(JSONObject()) { listOf("a") })
    }

    private class OutdatedApi(private val status: ApiReply, vararg replies: ApiReply) : ResealApi {
        val queue = ArrayDeque(replies.toList())
        val posts = ArrayList<String>()
        val gets = ArrayList<String>()

        override suspend fun get(path: String): ApiReply {
            gets.add(path)
            return status
        }
        override suspend fun post(path: String, body: JsonElement): ApiReply {
            posts.add(path)
            return queue.removeFirstOrNull() ?: ApiReply(200)
        }
        override suspend fun put(path: String, body: JsonElement): ApiReply = ApiReply(200)
    }

    private class GenerationBuilder(private val built: JsonObject, private val local_floor: Long = 0L) : RecoveryBackupBuilder {
        val generations = ArrayList<Long>()
        override fun build(vault: JSONObject): JsonObject = built
        override fun note_server_generation(generation: Long) {
            generations.add(generation)
        }
        override fun reaches_server_floor(vault: JSONObject, generation: Long) =
            org.astermail.android.auth.backup_floor_within_reach(
                maxOf(local_floor, org.astermail.android.auth.RecoveryBackupVaultFields.generation(vault)),
                generation,
            )
    }

    @Test
    fun an_outdated_backup_is_rebuilt_above_the_server_generation() = runBlocking {
        val status = ApiReply(200, json_object(BACKUP_GENERATION_FIELD to 9L, BACKUP_UPDATED_AT_FIELD to "2026-11-01T00:00:00Z"))
        val api = OutdatedApi(status, ApiReply(409, null, RECOVERY_BACKUP_OUTDATED_CODE))
        val inner = GenerationBuilder(built_backup)
        val result = refresh_recovery_backup(api, { draft(vault("identity")) }, builder = builder(Record(), inner = inner))

        assertEquals(BackupRefresh.REFRESHED, result)
        assertEquals(2, api.posts.size)
        assertEquals(listOf(RECOVERY_CODES_STATUS_PATH), api.gets)
        assertEquals(listOf(9L), inner.generations)
    }

    @Test
    fun an_outdated_backup_without_a_server_generation_fails() = runBlocking {
        val api = OutdatedApi(ApiReply(500), ApiReply(409, null, RECOVERY_BACKUP_OUTDATED_CODE))
        val inner = GenerationBuilder(built_backup)
        val result = refresh_recovery_backup(api, { draft(vault("identity")) }, builder = builder(Record(), inner = inner))

        assertEquals(BackupRefresh.FAILED, result)
        assertEquals(1, api.posts.size)
        assertTrue(inner.generations.isEmpty())
    }

    @Test
    fun the_server_generation_and_unbound_state_are_read_from_the_status() {
        val unbound = kotlinx.serialization.json.buildJsonObject {
            put(BACKUP_GENERATION_FIELD, kotlinx.serialization.json.JsonNull)
            put(BACKUP_UPDATED_AT_FIELD, kotlinx.serialization.json.JsonPrimitive("2026-11-01T00:00:00Z"))
        }
        val no_backup = kotlinx.serialization.json.buildJsonObject {
            put(BACKUP_GENERATION_FIELD, kotlinx.serialization.json.JsonNull)
            put(BACKUP_UPDATED_AT_FIELD, kotlinx.serialization.json.JsonNull)
        }
        val bound = json_object(BACKUP_GENERATION_FIELD to 4L, BACKUP_UPDATED_AT_FIELD to "2026-11-01T00:00:00Z")
        val old_server = json_object(BACKUP_UPDATED_AT_FIELD to "2026-11-01T00:00:00Z")

        assertEquals(4L, server_backup_generation(ApiReply(200, bound)))
        assertNull(server_backup_generation(ApiReply(200, unbound)))
        assertNull(server_backup_generation(ApiReply(200, old_server)))
        assertNull(server_backup_generation(ApiReply(500, bound)))
        val too_large = json_object(BACKUP_GENERATION_FIELD to (1L shl 60), BACKUP_UPDATED_AT_FIELD to "2026-11-01T00:00:00Z")
        assertEquals(0L, server_backup_generation(ApiReply(200, too_large)))
        assertTrue(server_backup_unbound(ApiReply(200, unbound)))
        assertFalse(server_backup_unbound(ApiReply(200, no_backup)))
        assertFalse(server_backup_unbound(ApiReply(200, bound)))
        assertFalse(server_backup_unbound(ApiReply(200, old_server)))
        assertFalse(server_backup_unbound(ApiReply(500, unbound)))
    }

    @Test
    fun the_server_generation_reaches_the_wrapped_builder() {
        val inner = GenerationBuilder(built_backup)
        builder(Record(), inner = inner).note_server_generation(12L)
        assertEquals(listOf(12L), inner.generations)
    }

    private fun refusal(code: String, floor: Long?) = ApiReply(
        409,
        kotlinx.serialization.json.buildJsonObject {
            put("code", kotlinx.serialization.json.JsonPrimitive(code))
            if (floor != null) {
                put(BACKUP_GENERATION_FIELD, kotlinx.serialization.json.JsonPrimitive(floor))
                put("details", json_object(BACKUP_GENERATION_FIELD to floor))
            }
        },
        code,
    )

    @Test
    fun a_step_limit_refusal_rebases_on_the_floor_in_its_body() = runBlocking {
        val lagging = ApiReply(200, json_object(BACKUP_GENERATION_FIELD to 1L, BACKUP_UPDATED_AT_FIELD to "2026-11-01T00:00:00Z"))
        val api = OutdatedApi(lagging, refusal(RECOVERY_BACKUP_GENERATION_TOO_FAR_CODE, 2000L))
        val inner = GenerationBuilder(built_backup)
        val result = refresh_recovery_backup(api, { draft(vault("identity")) }, builder = builder(Record(), inner = inner))

        assertEquals(BackupRefresh.REFRESHED, result)
        assertEquals(2, api.posts.size)
        assertTrue(api.gets.isEmpty())
        assertEquals(listOf(2000L), inner.generations)
    }

    @Test
    fun a_device_far_ahead_of_the_server_floor_stops_after_one_write() = runBlocking {
        val lagging = ApiReply(200, json_object(BACKUP_GENERATION_FIELD to 1L, BACKUP_UPDATED_AT_FIELD to "2026-11-01T00:00:00Z"))
        val api = OutdatedApi(lagging, refusal(RECOVERY_BACKUP_GENERATION_TOO_FAR_CODE, 5L))
        val inner = GenerationBuilder(built_backup, local_floor = 3000L)
        val result = refresh_recovery_backup(api, { draft(vault("identity")) }, builder = builder(Record(), inner = inner))

        assertEquals(BackupRefresh.FAILED, result)
        assertEquals(1, api.posts.size)
        assertEquals(listOf(5L), inner.generations)
    }

    @Test
    fun a_vault_far_ahead_of_the_server_floor_stops_after_one_write() = runBlocking {
        val lagging = ApiReply(200, json_object(BACKUP_GENERATION_FIELD to 1L, BACKUP_UPDATED_AT_FIELD to "2026-11-01T00:00:00Z"))
        val api = OutdatedApi(lagging, refusal(RECOVERY_BACKUP_GENERATION_TOO_FAR_CODE, 5L))
        val inner = GenerationBuilder(built_backup)
        val ahead = vault("identity").put(org.astermail.android.auth.RecoveryBackupVaultFields.GENERATION, 3000L)
        val result = refresh_recovery_backup(api, { draft(ahead) }, builder = builder(Record(), inner = inner))

        assertEquals(BackupRefresh.FAILED, result)
        assertEquals(1, api.posts.size)
    }

    @Test
    fun an_unbound_server_backup_asks_for_a_reseal_once_this_device_writes_bound_backups() {
        val unbound = json_object(
            BACKUP_GENERATION_FIELD to 7L,
            BACKUP_BOUND_FIELD to false,
            BACKUP_UPDATED_AT_FIELD to "2026-11-01T00:00:00Z",
        )
        val bound = json_object(
            BACKUP_GENERATION_FIELD to 7L,
            BACKUP_BOUND_FIELD to true,
            BACKUP_UPDATED_AT_FIELD to "2026-11-01T00:00:00Z",
        )
        assertTrue(status_requests_reseal(ApiReply(200, unbound), writes_bound = true))
        assertFalse(status_requests_reseal(ApiReply(200, unbound), writes_bound = false))
        assertFalse(status_requests_reseal(ApiReply(200, bound), writes_bound = true))
        assertFalse(status_requests_reseal(ApiReply(500, unbound), writes_bound = true))
    }

    @Test
    fun a_device_within_one_step_of_the_server_floor_still_rebases() = runBlocking {
        val lagging = ApiReply(200, json_object(BACKUP_GENERATION_FIELD to 1L, BACKUP_UPDATED_AT_FIELD to "2026-11-01T00:00:00Z"))
        val api = OutdatedApi(lagging, refusal(RECOVERY_BACKUP_GENERATION_TOO_FAR_CODE, 2000L))
        val inner = GenerationBuilder(built_backup, local_floor = 2500L)
        val result = refresh_recovery_backup(api, { draft(vault("identity")) }, builder = builder(Record(), inner = inner))

        assertEquals(BackupRefresh.REFRESHED, result)
        assertEquals(2, api.posts.size)
    }

    @Test
    fun the_reach_check_reaches_the_wrapped_builder() {
        val inner = GenerationBuilder(built_backup, local_floor = 3000L)
        assertFalse(builder(Record(), inner = inner).reaches_server_floor(vault("identity"), 5L))
        assertTrue(builder(Record(), inner = inner).reaches_server_floor(vault("identity"), 2000L))
    }

    @Test
    fun an_outdated_refusal_prefers_its_own_floor_over_a_lagging_status() = runBlocking {
        val lagging = ApiReply(200, json_object(BACKUP_GENERATION_FIELD to 1L, BACKUP_UPDATED_AT_FIELD to "2026-11-01T00:00:00Z"))
        val api = OutdatedApi(lagging, refusal(RECOVERY_BACKUP_OUTDATED_CODE, 2000L))
        val inner = GenerationBuilder(built_backup)
        val result = refresh_recovery_backup(api, { draft(vault("identity")) }, builder = builder(Record(), inner = inner))

        assertEquals(BackupRefresh.REFRESHED, result)
        assertTrue(api.gets.isEmpty())
        assertEquals(listOf(2000L), inner.generations)
    }

    @Test
    fun a_refusal_with_no_generation_anywhere_stops_after_one_write() = runBlocking {
        val no_generation = ApiReply(
            200,
            kotlinx.serialization.json.buildJsonObject {
                put(BACKUP_GENERATION_FIELD, kotlinx.serialization.json.JsonNull)
                put(BACKUP_UPDATED_AT_FIELD, kotlinx.serialization.json.JsonPrimitive("2026-11-01T00:00:00Z"))
            },
        )
        val api = OutdatedApi(no_generation, refusal(RECOVERY_BACKUP_OUTDATED_CODE, null))
        val inner = GenerationBuilder(built_backup)
        val result = refresh_recovery_backup(api, { draft(vault("identity")) }, builder = builder(Record(), inner = inner))

        assertEquals(BackupRefresh.FAILED, result)
        assertEquals(1, api.posts.size)
        assertEquals(listOf(RECOVERY_CODES_STATUS_PATH), api.gets)
        assertTrue(inner.generations.isEmpty())
    }

    @Test
    fun a_refresh_against_a_server_that_reports_no_generation_still_writes() = runBlocking {
        val api = OutdatedApi(ApiReply(200, json_object(BACKUP_UPDATED_AT_FIELD to "2026-11-01T00:00:00Z")))
        val inner = GenerationBuilder(built_backup)
        val result = refresh_recovery_backup(api, { draft(vault("identity")) }, builder = builder(Record(), inner = inner))

        assertEquals(BackupRefresh.REFRESHED, result)
        assertEquals(1, api.posts.size)
        assertTrue(inner.generations.isEmpty())
    }

    @Test
    fun the_refusal_floor_is_read_from_the_body_or_its_details() {
        assertEquals(2000L, refused_backup_floor(refusal(RECOVERY_BACKUP_OUTDATED_CODE, 2000L)))
        assertNull(refused_backup_floor(refusal(RECOVERY_BACKUP_OUTDATED_CODE, null)))
        assertNull(refused_backup_floor(refusal(RECOVERY_BACKUP_OUTDATED_CODE, 0L)))
        val details_only = ApiReply(409, json_object("details" to json_object(BACKUP_GENERATION_FIELD to 77L)), RECOVERY_BACKUP_OUTDATED_CODE)
        assertEquals(77L, refused_backup_floor(details_only))
        assertNull(refused_backup_floor(ApiReply(409, null, RECOVERY_BACKUP_OUTDATED_CODE)))
    }

    @Test
    fun the_bound_flag_in_the_status_wins_over_the_generation() {
        val unbound_with_floor = json_object(
            BACKUP_GENERATION_FIELD to 7L,
            BACKUP_BOUND_FIELD to false,
            BACKUP_UPDATED_AT_FIELD to "2026-11-01T00:00:00Z",
        )
        val bound = json_object(
            BACKUP_GENERATION_FIELD to 7L,
            BACKUP_BOUND_FIELD to true,
            BACKUP_UPDATED_AT_FIELD to "2026-11-01T00:00:00Z",
        )
        assertTrue(server_backup_unbound(ApiReply(200, unbound_with_floor)))
        assertFalse(server_backup_unbound(ApiReply(200, bound)))
        assertFalse(server_backup_unbound(ApiReply(500, unbound_with_floor)))
    }
}

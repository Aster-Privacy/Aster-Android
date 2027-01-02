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


package org.astermail.android.auth

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InactiveKeyRestoreTest {

    private val added_at = "2026-08-27T00:00:00Z"

    private fun keks(array: JSONArray): List<String> =
        (0 until array.length()).map { array.getJSONObject(it).getString("k") }

    @Test
    fun harvests_the_archived_data_kek_first() {
        val old_vault = JSONObject()
            .put("data_kek", "archived")
            .put("vault_format", MASTER_KEY_VAULT_FORMAT)

        assertEquals(listOf("archived", "derived"), harvest_storage_keks(old_vault) { listOf("derived") })
    }

    @Test
    fun harvests_the_legacy_keks_the_archived_vault_carried() {
        val old_vault = JSONObject()
            .put("data_kek", "archived")
            .put(
                "legacy_keks",
                JSONArray()
                    .put(JSONObject().put("k", "older").put("added_at", added_at))
                    .put(JSONObject().put("k", "oldest").put("added_at", added_at)),
            )

        assertEquals(
            listOf("archived", "older", "oldest", "derived"),
            harvest_storage_keks(old_vault) { listOf("derived") },
        )
    }

    @Test
    fun skips_the_derived_key_when_the_archived_vault_uses_an_unsupported_kdf() {
        val old_vault = JSONObject()
            .put("data_kek", "archived")
            .put("kdf_version", ROTATABLE_STORAGE_KDF_VERSION + 1)

        assertEquals(listOf("archived"), harvest_storage_keks(old_vault) { listOf("derived") })
    }

    @Test
    fun harvests_the_stretched_and_legacy_keys_for_a_stretched_archived_vault() {
        val old_vault = JSONObject()
            .put("data_kek", "archived")
            .put("kdf_version", ROTATABLE_STORAGE_KDF_VERSION)
        val asked = mutableListOf<Int>()

        val harvested = harvest_storage_keks(old_vault) { version ->
            asked.add(version)
            encoded_password_storage_keys("pw".toByteArray(), version, derive = { _, v -> ByteArray(32) { (v ?: 0).toByte() } })
        }

        assertEquals(listOf(ROTATABLE_STORAGE_KDF_VERSION), asked)
        assertEquals(
            listOf(
                "archived",
                java.util.Base64.getEncoder().encodeToString(ByteArray(32) { 2 }),
                java.util.Base64.getEncoder().encodeToString(ByteArray(32) { 1 }),
            ),
            harvested,
        )
    }

    @Test
    fun encodes_only_the_legacy_key_for_a_legacy_vault() {
        val versions = mutableListOf<Int?>()

        val keys = encoded_password_storage_keys("pw".toByteArray(), SUPPORTED_STORAGE_KDF_VERSION, derive = { _, v ->
            versions.add(v)
            ByteArray(32) { 7 }
        })

        assertEquals(listOf<Int?>(SUPPORTED_STORAGE_KDF_VERSION), versions)
        assertEquals(listOf(java.util.Base64.getEncoder().encodeToString(ByteArray(32) { 7 })), keys)
    }

    @Test
    fun harvests_only_the_derived_key_for_a_legacy_archived_vault() {
        assertEquals(listOf("derived"), harvest_storage_keks(JSONObject()) { listOf("derived") })
    }

    @Test
    fun harvests_nothing_when_no_key_is_available() {
        assertTrue(harvest_storage_keks(JSONObject()).isEmpty())
    }

    @Test
    fun merges_recovered_keks_after_the_ones_the_vault_held() {
        val existing = JSONArray().put(JSONObject().put("k", "held").put("added_at", added_at))

        val merged = merge_legacy_keks_reporting(existing, listOf("recovered"), added_at)

        assertEquals(listOf("held", "recovered"), keks(merged.keks))
        assertEquals(0, merged.dropped)
    }

    @Test
    fun merges_without_duplicating_a_kek_the_vault_already_held() {
        val existing = JSONArray().put(JSONObject().put("k", "held").put("added_at", added_at))

        val merged = merge_legacy_keks(existing, listOf("held", "recovered"), added_at)

        assertEquals(listOf("held", "recovered"), keks(merged))
    }

    @Test
    fun keeps_every_merged_kek_without_dropping_any() {
        val existing = JSONArray()
        for (i in 0 until 80) {
            existing.put(JSONObject().put("k", "held_$i").put("added_at", added_at))
        }

        val merged = merge_legacy_keks_reporting(existing, listOf("recovered", "held_0"), added_at)

        assertEquals(81, merged.keks.length())
        assertEquals("held_0", merged.keks.getJSONObject(0).getString("k"))
        assertEquals("recovered", merged.keks.getJSONObject(80).getString("k"))
        assertEquals(0, merged.dropped)
    }

    @Test
    fun retains_the_archived_ratchet_identity_and_its_history() {
        val old_vault = JSONObject()
            .put("ratchet_identity_key", "ik")
            .put("ratchet_identity_public", "ipub")
            .put("ratchet_signed_prekey", "spk")
            .put("ratchet_signed_prekey_public", "spkpub")
            .put("ratchet_pq_identity_seed", "seed")
            .put(
                "ratchet_previous_keys",
                JSONArray().put(JSONObject().put("ratchet_identity_public", "older_pub")),
            )

        val retained = retain_previous_ratchet_keys(old_vault)

        assertEquals(2, retained.size)
        assertEquals("ipub", retained[0].getString("ratchet_identity_public"))
        assertEquals("seed", retained[0].getString("ratchet_pq_identity_seed"))
        assertEquals("older_pub", retained[1].getString("ratchet_identity_public"))
    }

    @Test
    fun retains_nothing_when_the_archived_vault_has_no_complete_identity() {
        val old_vault = JSONObject().put("ratchet_identity_key", "ik")

        assertTrue(retain_previous_ratchet_keys(old_vault).isEmpty())
    }

    @Test
    fun merges_previous_ratchet_keys_without_duplicates() {
        val existing = JSONArray().put(JSONObject().put("ratchet_identity_public", "a"))
        val recovered = listOf(
            JSONObject().put("ratchet_identity_public", "a"),
            JSONObject().put("ratchet_identity_public", "b"),
        )

        val merged = merge_previous_ratchet_keys(existing, recovered)

        assertEquals(2, merged.length())
        assertEquals("a", merged.getJSONObject(0).getString("ratchet_identity_public"))
        assertEquals("b", merged.getJSONObject(1).getString("ratchet_identity_public"))
    }

    @Test
    fun keeps_every_recovered_ratchet_key_past_the_rotation_cap() {
        val existing = JSONArray()
        for (i in 0 until 32) {
            existing.put(JSONObject().put("ratchet_identity_public", "pub_$i"))
        }

        val merged = merge_previous_ratchet_keys_reporting(
            existing,
            listOf(
                JSONObject().put("ratchet_identity_public", "pub_0"),
                JSONObject().put("ratchet_identity_public", "extra"),
            ),
        )

        assertEquals(33, merged.keys.length())
        assertEquals("extra", merged.keys.getJSONObject(32).getString("ratchet_identity_public"))
        assertEquals(0, merged.dropped)
    }

    private fun large_sets(name: String, count: Int): List<JSONObject> = (0 until count).map {
        JSONObject()
            .put("ratchet_identity_public", "$name-$it")
            .put("ratchet_identity_key", "$name-$it-key".padEnd(5500, '.'))
    }

    private fun names(keys: JSONArray): List<String> =
        (0 until keys.length()).map { keys.getJSONObject(it).getString("ratchet_identity_public") }

    @Test
    fun adds_the_newest_restored_sets_that_fit_next_to_every_held_set() {
        val held = JSONArray(large_sets("held", 84))
        val merged = merge_previous_ratchet_keys_reporting(held, large_sets("archived", 10))
        val added = names(merged.keys).drop(84)

        assertEquals(names(held), names(merged.keys).take(84))
        assertTrue(added.isNotEmpty())
        assertEquals(added.indices.map { "archived-$it" }, added)
        assertEquals(10 - added.size, merged.dropped)
        assertTrue(merged.keys.toString().length <= 480 * 1024 + 2)

        val again = merge_previous_ratchet_keys_reporting(merged.keys, large_sets("archived", 10))
        assertEquals(names(merged.keys), names(again.keys))
        assertEquals(merged.dropped, again.dropped)
    }

    @Test
    fun shares_the_room_between_two_archives_that_are_too_large_together() {
        val groups = listOf(large_sets("first", 50), large_sets("second", 50))
        val merged = merge_previous_ratchet_keys_reporting(JSONArray(large_sets("held", 1)), newest_sets_first(groups))
        val kept = names(merged.keys)

        for (name in listOf("first", "second")) {
            val added = kept.filter { it.startsWith(name) }
            assertTrue(added.size > 40)
            assertEquals(added.indices.map { "$name-$it" }, added)
        }
        assertEquals("held-0", kept.first())
        assertTrue(merged.dropped > 0)
    }

    @Test
    fun restores_every_set_when_the_history_stays_under_the_limit() {
        val merged = merge_previous_ratchet_keys_reporting(JSONArray(large_sets("held", 40)), large_sets("archived", 40))

        assertEquals(80, merged.keys.length())
        assertEquals(0, merged.dropped)
    }

    @Test
    fun keeps_post_quantum_entries_that_carry_no_identity_key() {
        val merged = merge_previous_ratchet_keys(
            JSONArray().put(JSONObject().put("ratchet_identity_public", "a")),
            listOf(
                JSONObject().put("ratchet_pq_identity_key", "pq_secret").put("ratchet_pq_identity_public", "pq_pub"),
                JSONObject().put("ratchet_pq_identity_public", "pq_pub"),
            ),
        )

        assertEquals(2, merged.length())
        assertEquals("pq_secret", merged.getJSONObject(1).getString("ratchet_pq_identity_key"))
    }

    @Test
    fun keeps_a_rotated_signed_prekey_under_the_same_identity() {
        val merged = merge_previous_ratchet_keys(
            JSONArray().put(JSONObject().put("ratchet_identity_public", "a").put("ratchet_signed_prekey_public", "spk1")),
            listOf(JSONObject().put("ratchet_identity_public", "a").put("ratchet_signed_prekey_public", "spk2")),
        )

        assertEquals(2, merged.length())
    }

    private fun private_jwk(name: String): String = JSONObject()
        .put("kty", "EC")
        .put("crv", "P-256")
        .put("d", java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(name.padEnd(32, '.').toByteArray()))
        .toString()

    private fun full_set(): JSONObject = JSONObject()
        .put("ratchet_identity_key", private_jwk("identity"))
        .put("ratchet_identity_public", "shared")
        .put("ratchet_signed_prekey", private_jwk("prekey"))
        .put("ratchet_signed_prekey_public", "shared_prekey")

    private val private_fields = listOf("ratchet_identity_key", "ratchet_signed_prekey")

    private fun texts(keys: JSONArray): List<String> =
        (0 until keys.length()).map { keys.getJSONObject(it).toString() }

    @Test
    fun keeps_the_restored_copy_when_a_held_private_key_differs() {
        for (field in private_fields) {
            val held = full_set().put(field, private_jwk("other"))
            val merged = merge_previous_ratchet_keys_reporting(JSONArray().put(held), listOf(full_set()))

            assertEquals(field, listOf(held.toString(), full_set().toString()), texts(merged.keys))
            assertEquals(field, 0, merged.dropped)

            val again = merge_previous_ratchet_keys_reporting(merged.keys, listOf(full_set()))
            assertEquals(field, texts(merged.keys), texts(again.keys))
        }
    }

    @Test
    fun reports_a_restored_copy_that_has_no_room_when_a_held_private_key_differs() {
        for (field in private_fields) {
            val held = JSONArray(listOf(full_set().put(field, private_jwk("other"))) + large_sets("held", 99))
            val merged = merge_previous_ratchet_keys_reporting(held, listOf(full_set()))

            assertEquals(field, texts(held), texts(merged.keys))
            assertEquals(field, 1, merged.dropped)
        }
    }

    @Test
    fun reports_a_restored_set_that_has_only_a_signed_prekey() {
        val unnamed = JSONObject().put("ratchet_signed_prekey", private_jwk("prekey"))
        val merged = merge_previous_ratchet_keys_reporting(JSONArray(), listOf(full_set(), unnamed, JSONObject()))

        assertEquals(listOf(full_set().toString()), texts(merged.keys))
        assertEquals(1, merged.dropped)
    }

    @Test
    fun a_held_set_that_has_only_a_signed_prekey_stays_in_the_history() {
        val unnamed = JSONObject().put("ratchet_signed_prekey", private_jwk("other"))
        val merged = merge_previous_ratchet_keys_reporting(JSONArray().put(unnamed), listOf(full_set(), unnamed))

        assertEquals(setOf(full_set().toString(), unnamed.toString()), texts(merged.keys).toSet())
        assertEquals(0, merged.dropped)
    }

    @Test
    fun an_archived_current_set_with_missing_fields_is_restored_or_reported() {
        fun without(vararg fields: String) = full_set().apply { fields.forEach { remove(it) } }
        val pq_only = JSONObject().put("ratchet_pq_identity_key", "pq").put("ratchet_pq_identity_public", "pq_public")
        val cases = listOf(
            without("ratchet_signed_prekey", "ratchet_signed_prekey_public") to 0,
            without("ratchet_signed_prekey_public") to 0,
            without("ratchet_identity_public") to 0,
            pq_only to 0,
            without("ratchet_identity_key", "ratchet_identity_public") to 1,
        )
        for ((current, dropped) in cases) {
            val name = current.keys().asSequence().toList().toString()
            val earlier = full_set().put("ratchet_identity_key", private_jwk("earlier")).put("ratchet_identity_public", "earlier")
                .put("ratchet_signed_prekey", private_jwk("earlier_prekey"))
            val archive = JSONObject(current.toString()).put("ratchet_previous_keys", JSONArray().put(earlier))
            val restored = archived_ratchet_keys(archive)
            assertEquals(name, listOf(current.toString(), earlier.toString()), restored.map { it.toString() })

            val merged = merge_previous_ratchet_keys_reporting(JSONArray(), restored)
            assertEquals(name, dropped, merged.dropped)
            assertEquals(name, dropped == 0, current.toString() in texts(merged.keys))
            assertTrue(name, earlier.toString() in texts(merged.keys))
        }
        assertTrue(archived_ratchet_keys(JSONObject().put("ratchet_identity_public", "public")).isEmpty())
        assertEquals(1, archived_ratchet_keys(full_set()).size)
    }

    @Test
    fun a_stored_set_with_another_private_key_does_not_count_as_stored() {
        fun vault(set: JSONObject) = recovered_vault().put("ratchet_previous_keys", JSONArray().put(set))

        assertTrue(holds_recovered_keys(vault(full_set()), vault(full_set())))
        for (field in private_fields) {
            val stored = vault(full_set().put(field, private_jwk("other")))
            org.junit.Assert.assertFalse(field, holds_recovered_keys(stored, vault(full_set())))
        }
    }

    @Test
    fun a_later_merge_keeps_both_copies_when_a_private_key_differs() {
        for (field in private_fields) {
            val other = JSONArray().put(full_set().put(field, private_jwk("other")))
            val merged = org.astermail.android.mail.ratchet.merge_retained_ratchet_keys(
                other.toString(),
                JSONArray().put(full_set()).toString(),
            )

            assertEquals(field, 2, JSONArray(merged).length())
        }
    }

    private fun recovered_vault(missing: String? = null): org.json.JSONObject {
        fun texts(name: String) = org.json.JSONArray(
            if (missing == name) listOf("${name}_a") else listOf("${name}_a", "${name}_b"),
        )
        fun keks(name: String) = org.json.JSONArray(
            (if (missing == name) listOf("${name}_a") else listOf("${name}_a", "${name}_b"))
                .map { org.json.JSONObject().put("k", it) },
        )
        val ratchet = org.json.JSONArray(
            (if (missing == "ratchet_previous_keys") listOf("r1") else listOf("r1", "r2"))
                .map { org.json.JSONObject().put("ratchet_identity_public", it) },
        )
        return org.json.JSONObject()
            .put("previous_keys", texts("previous_keys"))
            .put("legacy_identity_keys", texts("legacy_identity_keys"))
            .put("unswept_server_known_keks", texts("unswept_server_known_keks"))
            .put("ratchet_previous_keys", ratchet)
            .put("legacy_keks", keks("legacy_keks"))
            .put("set_aside_storage_keks", keks("set_aside_storage_keks"))
    }

    @Test
    fun restored_keys_count_as_stored_when_the_server_holds_all_of_them() {
        org.junit.Assert.assertTrue(holds_recovered_keys(recovered_vault(), recovered_vault()))
        org.junit.Assert.assertFalse(holds_recovered_keys(null, recovered_vault()))
    }

    @Test
    fun one_missing_entry_in_any_list_means_the_keys_are_not_stored() {
        listOf(
            "previous_keys",
            "legacy_identity_keys",
            "ratchet_previous_keys",
            "legacy_keks",
            "set_aside_storage_keks",
            "unswept_server_known_keks",
        ).forEach { name ->
            org.junit.Assert.assertFalse(name, holds_recovered_keys(recovered_vault(name), recovered_vault()))
        }
    }

    @Test
    fun a_storage_key_moved_aside_or_made_current_still_counts_as_stored() {
        val stored = recovered_vault("legacy_keks").put("data_kek", "legacy_keks_b")
        org.junit.Assert.assertTrue(holds_recovered_keys(stored, recovered_vault()))

        val moved = recovered_vault("legacy_keks")
        moved.getJSONArray("set_aside_storage_keks").put(org.json.JSONObject().put("k", "legacy_keks_b"))
        org.junit.Assert.assertTrue(holds_recovered_keys(moved, recovered_vault()))
    }
}

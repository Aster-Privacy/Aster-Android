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

import java.util.Base64
import org.astermail.android.api.keys.VaultHistoryEntry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultHistoryFoldTest {
    private val now = "2026-12-08T00:00:00Z"

    private fun key(fill: Int): String = Base64.getEncoder().encodeToString(ByteArray(32) { fill.toByte() })

    private fun ratchet_vault(identity_public: String): JSONObject = JSONObject()
        .put("ratchet_identity_key", "priv-$identity_public")
        .put("ratchet_identity_public", identity_public)
        .put("ratchet_signed_prekey", "spk-$identity_public")
        .put("ratchet_signed_prekey_public", "spk-pub-$identity_public")

    private fun pgp(name: String): String = "-----BEGIN PGP PRIVATE KEY BLOCK-----\n$name"

    private val identity: (String) -> String = { armored ->
        if (armored.startsWith("-----BEGIN PGP PRIVATE KEY")) "fp:" + armored.substringAfter("\n").substringBefore("#") else "raw:$armored"
    }

    private fun entry(id: String) = VaultHistoryEntry(encrypted_vault = id, vault_nonce = "n")

    @Test
    fun `history that cannot all be opened gives no result`() {
        val opened = JSONObject().put("data_kek", key(1))
        assertNull(open_history_entries(null) { opened })
        assertNull(open_history_entries(listOf(entry("a"), entry("b"))) { if (it.encrypted_vault == "b") error("wrong password") else opened })
        assertNull(open_history_entries(listOf(entry("a"))) { null })
        assertEquals(0, open_history_entries(emptyList()) { opened }!!.size)
        assertEquals(2, open_history_entries(listOf(entry("a"), entry("b"))) { opened }!!.size)
    }

    @Test
    fun `an empty history counts as absorbed`() {
        assertTrue(history_covered_by(JSONObject(), emptyList(), { true }, identity))
    }

    @Test
    fun `older ratchet keys are folded in and then covered`() {
        val vault = ratchet_vault("current")
        val archived = listOf(ratchet_vault("older"))

        assertFalse(history_covered_by(vault, archived, { false }, identity))
        fold_vault_history(vault, archived, now, identity)

        assertTrue(known_ratchet_identities(vault).contains("older"))
        assertTrue(history_covered_by(vault, archived, { false }, identity))
    }

    @Test
    fun `a ratchet entry without an identity is never covered`() {
        val vault = ratchet_vault("current")
        val archived = listOf(
            JSONObject().put(
                "ratchet_previous_keys",
                JSONArray().put(JSONObject().put("ratchet_pq_identity_seed", "seed")),
            ),
        )

        fold_vault_history(vault, archived, now, identity)

        assertFalse(history_covered_by(vault, archived, { false }, identity))
    }

    @Test
    fun `older storage keys are carried and retired keys stay out`() {
        val vault = JSONObject()
            .put("data_kek", key(1))
            .put("retired_storage_kek_ids", JSONArray().put(retired_storage_kek_id(ByteArray(32) { 3 })))
        val archived = listOf(
            JSONObject()
                .put("data_kek", key(2))
                .put("storage_rekey", JSONObject().put("prior_keys", JSONArray().put(key(1))))
                .put("legacy_keks", JSONArray().put(JSONObject().put("k", key(3)))),
        )

        assertFalse(history_covered_by(vault, archived, { false }, identity))
        assertEquals(1, carry_missing_storage_keys(vault, archived, now))

        val legacy = vault.getJSONArray("legacy_keks")
        assertEquals(1, legacy.length())
        assertEquals(key(2), legacy.getJSONObject(0).getString("k"))
        assertEquals(now, legacy.getJSONObject(0).getString("added_at"))
        assertTrue(history_covered_by(vault, archived, { false }, identity))
    }

    @Test
    fun `retired key ids match the shared format`() {
        assertEquals("UrovuE733j3v3hpZ3P0XmP+7Oyl6pEMYgRv/nabrs1E=", retired_storage_kek_id(ByteArray(32)))
        assertFalse(retired_storage_kek_id(ByteArray(32)) == retired_storage_kek_id(ByteArray(32) { 1 }))
    }

    @Test
    fun `another text of a held key is kept as a legacy text`() {
        val vault = JSONObject().put("identity_key", pgp("AA#new"))
        val archived = listOf(JSONObject().put("identity_key", pgp("AA#old")))

        assertFalse(history_covered_by(vault, archived, { false }, identity))
        fold_vault_history(vault, archived, now, identity)

        assertEquals(listOf(pgp("AA#old")), json_strings(vault.getJSONArray("legacy_identity_keys")))
        assertTrue(history_covered_by(vault, archived, { false }, identity))
    }

    @Test
    fun `an older key that still unlocks and is missing blocks the flag`() {
        val vault = JSONObject().put("identity_key", pgp("AA"))
        val archived = listOf(JSONObject().put("previous_keys", JSONArray().put(pgp("BB"))))

        assertFalse(history_covered_by(vault, archived, { true }, identity))
        assertTrue(history_covered_by(vault, archived, { false }, identity))
    }

    @Test
    fun `keys dropped after the fold are no longer kept`() {
        val vault = ratchet_vault("current").put("data_kek", key(1))
        val archived = listOf(ratchet_vault("older").put("data_kek", key(2)))

        assertFalse(history_kept_by(vault, archived))
        fold_vault_history(vault, archived, now, identity)
        assertTrue(history_kept_by(vault, archived))

        vault.remove("legacy_keks")
        assertFalse(history_kept_by(vault, archived))
    }

    @Test
    fun `the flag is sent only when the history is covered`() {
        assertEquals(true, vault_history_absorbed_field(true))
        assertNull(vault_history_absorbed_field(false))
    }
}

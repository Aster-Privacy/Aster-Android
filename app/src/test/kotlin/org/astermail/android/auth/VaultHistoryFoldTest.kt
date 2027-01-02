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
import org.astermail.android.crypto.PgpDecryptor
import org.astermail.android.crypto.PgpEncryptor
import org.astermail.android.crypto.PgpKeyGenerator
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

    private fun stored(fill: Int) = VaultHistoryEntry(Base64.getEncoder().encodeToString(byteArrayOf(fill.toByte(), 7, 7)), "bm9uY2U=")

    private fun digest(entry: VaultHistoryEntry): String = Base64.getEncoder().encodeToString(
        java.security.MessageDigest.getInstance("SHA-256").digest(Base64.getDecoder().decode(entry.encrypted_vault)),
    )

    @Test
    fun `storage keys that still have items to move are carried over`() {
        val vault = ratchet_vault("current")
        val archived = ratchet_vault("older").put("unswept_server_known_keks", JSONArray(listOf(key(9))))

        fold_vault_history(vault, listOf(archived), now, identity, { true })

        assertEquals(key(9), vault.getJSONArray("unswept_server_known_keks").getString(0))
    }

    @Test
    fun `only the history rows that open are returned`() {
        val opened = JSONObject().put("data_kek", key(1))
        assertNull(open_history_rows(null) { opened })
        val rows = open_history_rows(listOf(entry("a"), entry("b"), entry("c"))) {
            when (it.encrypted_vault) {
                "b" -> error("wrong password")
                "c" -> null
                else -> opened
            }
        }!!
        assertEquals(listOf("a"), rows.map { it.entry.encrypted_vault })
        assertEquals(0, open_history_rows(emptyList()) { opened }!!.size)
        assertEquals(2, open_history_rows(listOf(entry("a"), entry("b"))) { opened }!!.size)
    }

    @Test
    fun `rows that open are folded and listed while rows that do not open are left out`() {
        val vault = ratchet_vault("current").put("data_kek", key(1))
        val good = stored(1)
        val locked = stored(2)
        val rows = open_history_rows(listOf(good, locked)) {
            if (it == locked) error("wrong password") else ratchet_vault("older").put("data_kek", key(2))
        }!!

        val covered = fold_and_cover_history_rows(vault, rows, now, { false }, identity = identity)

        assertTrue(known_ratchet_identities(vault).contains("older"))
        assertEquals(listOf(digest(good)), absorbed_history_rows_field(covered) { history_kept_by(vault, listOf(it)) })
        assertEquals(true, vault_history_absorbed_field(absorbed_history_rows_field(covered) { true } != null))
    }

    @Test
    fun `a limited history lists only rows whose keys the new vault carries`() {
        val carried = stored(1)
        val beyond = stored(2)
        val dead = stored(3)
        val opened = mapOf(
            carried to JSONObject().put("identity_key", pgp("AA")),
            beyond to JSONObject().put("previous_keys", JSONArray().put(pgp("BB"))),
            dead to JSONObject().put("previous_keys", JSONArray().put(pgp("CC"))),
        )
        val unlocks = { armored: String -> !armored.endsWith("CC") }

        val full = JSONObject().put("identity_key", pgp("AA"))
        val full_rows = fold_and_cover_history_rows(full, open_history_rows(opened.keys.toList()) { opened.getValue(it) }!!, now, unlocks, 1, identity)
        assertFalse(full.has("previous_keys"))
        assertEquals(listOf(digest(carried)), absorbed_history_rows_field(full_rows) { history_kept_by(full, listOf(it)) })

        val open_slot = JSONObject().put("identity_key", pgp("AA"))
        val open_rows = fold_and_cover_history_rows(open_slot, open_history_rows(opened.keys.toList()) { opened.getValue(it) }!!, now, unlocks, 5, identity)
        assertEquals(listOf(digest(carried)), absorbed_history_rows_field(open_rows) { history_kept_by(open_slot, listOf(it)) })

        val nothing = JSONObject().put("identity_key", pgp("ZZ"))
        val none = fold_and_cover_history_rows(nothing, open_history_rows(listOf(dead)) { opened.getValue(it) }!!, now, unlocks, 1, identity)
        assertNull(absorbed_history_rows_field(none) { true })
        assertNull(vault_history_absorbed_field(absorbed_history_rows_field(none) { true } != null))
    }

    @Test
    fun `a change sends only the digests of rows it proved covered`() {
        val source = java.io.File("src/main/kotlin/org/astermail/android/auth/AuthRepository.kt").readText()
        assertTrue(source.contains("vault_history_absorbed_sha256 = absorbed_history_digests,"))
        assertTrue(source.contains("vault_history_absorbed = vault_history_absorbed_field(absorbed_history_digests != null),"))
        assertTrue(source.contains("absorbed_history_rows_field(covered_history_rows)"))
        assertFalse(source.contains("open_history_entries("))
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
        fold_vault_history(vault, archived, now, identity, { false })

        assertTrue(known_ratchet_identities(vault).contains("older"))
        assertTrue(history_covered_by(vault, archived, { false }, identity))
    }

    private fun JSONObject.with_pq(name: String): JSONObject = this
        .put("ratchet_pq_identity_key", "$name-secret")
        .put("ratchet_pq_identity_public", "$name-public")

    private fun previous_secrets(vault: JSONObject): List<String> =
        vault.optJSONArray("ratchet_previous_keys")?.let { array ->
            (0 until array.length()).map { array.getJSONObject(it).optString("ratchet_pq_identity_key") }
        }.orEmpty()

    @Test
    fun `an archived post-quantum secret of a known identity is folded in and then covered`() {
        val vault = ratchet_vault("current").with_pq("held")
        val archived = listOf(ratchet_vault("current").with_pq("earlier"))

        assertFalse(history_covered_by(vault, archived, { false }, identity))
        fold_vault_history(vault, archived, now, identity, { false })

        assertEquals(listOf("earlier-secret"), previous_secrets(vault))
        val kept = vault.getJSONArray("ratchet_previous_keys").getJSONObject(0)
        assertEquals("priv-current", kept.getString("ratchet_identity_key"))
        assertEquals("held-secret", vault.getString("ratchet_pq_identity_key"))
        assertTrue(history_covered_by(vault, archived, { false }, identity))
    }

    @Test
    fun `an archived entry with only a post-quantum secret is folded in and then covered`() {
        val vault = ratchet_vault("current").with_pq("held")
        val archived = listOf(
            JSONObject().put("ratchet_previous_keys", JSONArray().put(JSONObject().with_pq("unnamed"))),
            JSONObject().with_pq("partial").put("identity_key", "left out"),
        )

        assertFalse(history_covered_by(vault, archived.take(1), { false }, identity))
        assertFalse(history_kept_by(vault, archived.drop(1)))
        assertEquals(2, fold_ratchet_history(vault, archived))

        assertEquals(listOf("unnamed-secret", "partial-secret"), previous_secrets(vault))
        assertFalse(vault.getJSONArray("ratchet_previous_keys").toString().contains("left out"))
        assertTrue(history_kept_by(vault, archived))
    }

    @Test
    fun `an archived set without a signed prekey keeps its identity`() {
        val vault = ratchet_vault("current").with_pq("held")
        val archived = ratchet_vault("current").with_pq("earlier")
        archived.remove("ratchet_signed_prekey")
        archived.remove("ratchet_signed_prekey_public")

        assertEquals(1, fold_ratchet_history(vault, listOf(archived)))

        val kept = vault.getJSONArray("ratchet_previous_keys").getJSONObject(0)
        assertEquals("priv-current", kept.getString("ratchet_identity_key"))
        assertEquals("current", kept.getString("ratchet_identity_public"))
        assertEquals("earlier-secret", kept.getString("ratchet_pq_identity_key"))
    }

    @Test
    fun `an archived identity without a signed prekey is folded in and then covered`() {
        for (archived in listOf(ratchet_vault("older"), ratchet_vault("older").with_pq("held"))) {
            archived.remove("ratchet_signed_prekey")
            archived.remove("ratchet_signed_prekey_public")
            val vault = ratchet_vault("current").with_pq("held")

            assertFalse(history_kept_by(vault, listOf(archived)))
            assertEquals(1, fold_ratchet_history(vault, listOf(archived)))

            val kept = vault.getJSONArray("ratchet_previous_keys").getJSONObject(0)
            assertEquals("priv-older", kept.getString("ratchet_identity_key"))
            assertTrue(history_kept_by(vault, listOf(archived)))
            assertEquals(0, fold_ratchet_history(vault, listOf(archived)))
        }
    }

    @Test
    fun `another signed prekey of a known identity is folded in and then covered`() {
        val vault = ratchet_vault("current")
        val archived = ratchet_vault("current")
            .put("ratchet_signed_prekey", "spk-earlier")
            .put("ratchet_signed_prekey_public", "spk-pub-earlier")

        assertFalse(history_kept_by(vault, listOf(archived)))
        assertEquals(1, fold_ratchet_history(vault, listOf(archived)))

        val kept = vault.getJSONArray("ratchet_previous_keys").getJSONObject(0)
        assertEquals("spk-earlier", kept.getString("ratchet_signed_prekey"))
        assertEquals("spk-current", vault.getString("ratchet_signed_prekey"))
        assertTrue(history_kept_by(vault, listOf(archived)))
        assertEquals(0, fold_ratchet_history(vault, listOf(archived)))
    }

    @Test
    fun `several archives check each post-quantum secret once`() {
        val checked = mutableListOf<String>()
        val reader = org.astermail.android.mail.ratchet.PqSecretReader(
            expand = { null },
            verify = { secret ->
                checked.add(secret)
                "same-public"
            },
        )
        val vault = ratchet_vault("current").with_pq("same")
        val rows = open_history_rows((1..4).map(::stored)) {
            ratchet_vault("current").with_pq("same").put("ratchet_pq_identity_key", "other-secret")
        }!!

        val covered = fold_and_cover_history_rows(vault, rows, now, { false }, identity = identity, reader = reader)

        assertEquals(4, covered.size)
        assertEquals(checked.distinct(), checked)
        assertTrue(checked.contains("other-secret"))
    }

    @Test
    fun `post-quantum secrets that are already held add nothing`() {
        val vault = ratchet_vault("current").with_pq("held")
        vault.put("ratchet_previous_keys", JSONArray().put(JSONObject().with_pq("earlier")))
        val before = vault.toString()
        val archived = listOf(ratchet_vault("current").with_pq("earlier"), JSONObject().with_pq("held"))

        assertEquals(0, fold_ratchet_history(vault, archived))
        assertEquals(before, vault.toString())
        assertTrue(history_kept_by(vault, archived))
    }

    @Test
    fun `a ratchet entry without any private key is never covered`() {
        val vault = ratchet_vault("current")
        val entry = JSONObject().put("ratchet_pq_identity_public", "unnamed-public")
        val archived = listOf(JSONObject().put("ratchet_previous_keys", JSONArray().put(entry)))

        fold_vault_history(vault, archived, now, identity, { false })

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
        fold_vault_history(vault, archived, now, identity, { false })

        assertEquals(listOf(pgp("AA#old")), json_strings(vault.getJSONArray("legacy_identity_keys")))
        assertTrue(history_covered_by(vault, archived, { false }, identity))
    }

    @Test
    fun `an older key that still unlocks and is missing blocks the flag`() {
        val vault = JSONObject().put("identity_key", pgp("AA"))
        val archived = listOf(JSONObject().put("previous_keys", JSONArray().put(pgp("BB"))))

        assertFalse(history_covered_by(vault, archived, { true }, identity))
    }

    @Test
    fun `an older key missing from the new vault blocks the flag even when it does not unlock`() {
        val vault = JSONObject().put("identity_key", pgp("AA"))
        val archived = listOf(JSONObject().put("previous_keys", JSONArray().put(pgp("BB"))))

        assertFalse(history_covered_by(vault, archived, { false }, identity))
        assertFalse(fold_and_check_history(vault, archived, now, { false }, identity = identity))
        assertNull(vault_history_absorbed_field(false))
        assertFalse(fold_and_check_history(vault, archived, now, { false }, key_history_limit = 1, identity = identity))
    }

    @Test
    fun `keys dropped after the fold are no longer kept`() {
        val vault = ratchet_vault("current").put("data_kek", key(1))
        val archived = listOf(ratchet_vault("older").put("data_kek", key(2)))

        assertFalse(history_kept_by(vault, archived))
        fold_vault_history(vault, archived, now, identity, { false })
        assertTrue(history_kept_by(vault, archived))

        vault.remove("legacy_keks")
        assertFalse(history_kept_by(vault, archived))
    }

    @Test
    fun `the flag is sent only when the history is covered`() {
        assertEquals(true, vault_history_absorbed_field(true))
        assertNull(vault_history_absorbed_field(false))
    }

    @Test
    fun `an older key that still unlocks is folded and the flag is sent`() {
        val vault = JSONObject().put("identity_key", pgp("AA"))
        val archived = listOf(JSONObject().put("previous_keys", JSONArray().put(pgp("BB"))))

        assertFalse(history_covered_by(vault, archived, { true }, identity))
        val covered = fold_and_check_history(vault, archived, now, { true }, identity = identity)

        assertTrue(covered)
        assertEquals(listOf(pgp("BB")), json_strings(vault.getJSONArray("previous_keys")))
        assertEquals(true, vault_history_absorbed_field(covered))
    }

    @Test
    fun `an older key that cannot be opened keeps the flag off`() {
        val vault = JSONObject().put("identity_key", pgp("AA"))
        val archived = listOf(JSONObject().put("previous_keys", JSONArray().put(pgp("BB"))))

        val covered = fold_and_check_history(vault, archived, now, { error("unreadable key") }, identity = identity)

        assertFalse(covered)
        assertFalse(vault.has("previous_keys"))
        assertNull(vault_history_absorbed_field(covered))

        val unopened = open_history_rows(listOf(entry("a"))) { error("wrong password") }!!
        assertNull(absorbed_history_rows_field(fold_and_cover_history_rows(vault, unopened, now, { true })) { true })
    }

    @Test
    fun `a full key history limit never counts a dropped key that unlocks as covered`() {
        val vault = JSONObject().put("identity_key", pgp("AA"))
        val archived = listOf(JSONObject().put("previous_keys", JSONArray().put(pgp("BB"))))

        val covered = fold_and_check_history(vault, archived, now, { true }, key_history_limit = 1, identity = identity)

        assertFalse(covered)
        assertFalse(vault.has("previous_keys"))
        assertFalse(row_covered_by(vault, archived.single(), { true }, identity, key_history_limit = 1))
    }

    @Test
    fun `a limit with room left does not count a skipped key as covered`() {
        val vault = JSONObject().put("identity_key", pgp("AA"))
        val archived = listOf(JSONObject().put("previous_keys", JSONArray().put(pgp("BB"))))

        assertFalse(fold_and_check_history(vault, archived, now, { true }, key_history_limit = 3, identity = identity))
        assertFalse(vault.has("previous_keys"))
    }

    @Test
    fun `a folded older key decrypts with the new password`() {
        val old_password = "current password one".toCharArray()
        val new_password = "next password two".toCharArray()
        val current = PgpKeyGenerator.generate("User", "user@astermail.org", old_password)
        val older = PgpKeyGenerator.generate("User", "user@astermail.org", old_password)
        val stranger = PgpKeyGenerator.generate("User", "user@astermail.org", "some other password".toCharArray())
        val to_older = PgpEncryptor.encrypt_to_keys("older hello", listOf(older.armored_public_key))!!
        val vault = JSONObject().put("identity_key", current.armored_private_key)
        val archived = listOf(
            JSONObject()
                .put("identity_key", older.armored_private_key)
                .put("previous_keys", JSONArray().put(stranger.armored_private_key)),
        )

        val covered = fold_and_check_history(vault, archived, now, { pgp_key_unlocks(it, old_password) })

        assertFalse(covered)
        assertNull(vault_history_absorbed_field(covered))
        reprotect_vault_pgp_keys(vault, old_password, new_password)

        val folded = json_strings(vault.getJSONArray("previous_keys"))
            .single { pgp_key_identity(it) == pgp_key_identity(older.armored_private_key) }
        assertEquals("older hello", PgpDecryptor.decrypt(to_older, folded, new_password))
        assertNull(PgpDecryptor.decrypt(to_older, folded, old_password))
        assertTrue(
            json_strings(vault.optJSONArray("previous_keys")).none {
                pgp_key_identity(it) == pgp_key_identity(stranger.armored_private_key)
            },
        )
    }

    @Test
    fun `with the history switch off a password change never fetches history`() = kotlinx.coroutines.runBlocking {
        var opened = 0
        val history = vault_history_for_change<List<JSONObject>>(false) { opened += 1; listOf(JSONObject()) }
        assertNull(history)
        assertEquals(0, opened)
        assertNull(vault_history_absorbed_field(false))
        val source = java.io.File("src/main/kotlin/org/astermail/android/auth/AuthRepository.kt").readText()
        assertTrue(source.contains("vault_history_for_change(fold_vault_history()) { open_vault_history(current_password_bytes) }"))
        assertEquals(1, Regex("""open_vault_history\(""").findAll(source).count() - 1)
    }

    @Test
    fun `with the history switch on a password change fetches history once`() = kotlinx.coroutines.runBlocking {
        var opened = 0
        val history = vault_history_for_change<List<JSONObject>>(true) { opened += 1; listOf(JSONObject()) }
        assertEquals(1, history?.size)
        assertEquals(1, opened)
    }
    @Test
    fun `an absorbed history lists the digest of every covered row it replaced`() {
        val first = byteArrayOf(1, 2, 3)
        val second = byteArrayOf(4, 5, 6)
        val rows = listOf(
            VaultHistoryEntry(java.util.Base64.getEncoder().encodeToString(first), "bm9uY2U="),
            VaultHistoryEntry(java.util.Base64.getEncoder().encodeToString(second), "bm9uY2U="),
            VaultHistoryEntry(java.util.Base64.getEncoder().encodeToString(first), "bm9uY2U="),
        )
        val sha = { raw: ByteArray ->
            java.util.Base64.getEncoder().encodeToString(java.security.MessageDigest.getInstance("SHA-256").digest(raw))
        }
        val opened = { list: List<VaultHistoryEntry> -> list.map { OpenedHistoryRow(it, JSONObject()) } }
        assertEquals(listOf(sha(first), sha(second)), absorbed_history_rows_field(opened(rows)) { true })
        assertNull(absorbed_history_rows_field(opened(rows)) { false })
        assertEquals(listOf(sha(first)), absorbed_history_rows_field(opened(rows.take(1))) { true })
        assertNull(absorbed_history_rows_field(emptyList()) { true })
        assertNull(absorbed_history_rows_field(opened(listOf(VaultHistoryEntry("not base64 %", "bm9uY2U=")))) { true })
        assertNull(absorbed_history_rows_field(opened(List(101) { rows[0] })) { true })
    }

    @Test
    fun `a change request without an absorbed history sends no digest list`() {
        val json = kotlinx.serialization.json.Json { explicitNulls = false; encodeDefaults = true }
        val body = json.encodeToString(
            org.astermail.android.api.settings.ChangePasswordRequest.serializer(),
            org.astermail.android.api.settings.ChangePasswordRequest(
                current_password_hash = "a",
                new_password_hash = "b",
                new_password_salt = "c",
                new_encrypted_vault = "d",
                new_vault_nonce = "e",
                vault_history_absorbed = vault_history_absorbed_field(false),
                vault_history_absorbed_sha256 = absorbed_history_rows_field(emptyList()) { true },
            ),
        )
        assertFalse(body.contains("vault_history_absorbed"))
    }
}

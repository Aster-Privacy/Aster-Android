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

import android.util.Base64
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import org.astermail.android.crypto.ratchet.RatchetCrypto
import org.astermail.android.storage.SessionKeyStore
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class RatchetKeyRetentionTest {

    @Before
    fun setup() {
        mockkStatic(Base64::class)
        every { Base64.encodeToString(any(), any()) } answers {
            java.util.Base64.getEncoder().encodeToString(firstArg<ByteArray>())
        }
        every { Base64.decode(any<String>(), any()) } answers {
            java.util.Base64.getDecoder().decode(firstArg<String>())
        }
    }

    @After
    fun teardown() {
        unmockkStatic(Base64::class)
    }

    private fun jwk_of(kp: RatchetCrypto.EcKeyPair): String = RatchetCrypto.p256_private_to_jwk(kp.private_key)

    private fun store_with(identity: String, spk: String, pq: String? = null): SessionKeyStore {
        val store = SessionKeyStore(null)
        store.put_ratchet_keys(identity, "${identity}_public", spk, "${spk}_public")
        pq?.let { store.put_ratchet_pq_identity(it, "${it}_public") }
        return store
    }

    private fun previous(store: SessionKeyStore): JSONArray = JSONArray(store.get_ratchet_previous_keys_json() ?: "[]")

    private fun identity_tags(store: SessionKeyStore): List<String> {
        val entries = previous(store)
        return (0 until entries.length()).map { entries.getJSONObject(it).getString("ratchet_identity_key") }
    }

    @Test
    fun `replacing the identity keeps the full local key set`() {
        val store = store_with("id_a", "spk_a", "pq_a")
        retain_local_ratchet_keys(store, "id_b", "spk_b", "pq_b_public")
        val entry = previous(store).getJSONObject(0)
        assertEquals("id_a", entry.getString("ratchet_identity_key"))
        assertEquals("id_a_public", entry.getString("ratchet_identity_public"))
        assertEquals("spk_a", entry.getString("ratchet_signed_prekey"))
        assertEquals("spk_a_public", entry.getString("ratchet_signed_prekey_public"))
        assertEquals("pq_a", entry.getString("ratchet_pq_identity_key"))
        assertEquals("pq_a_public", entry.getString("ratchet_pq_identity_public"))
    }

    @Test
    fun `same keys retain nothing`() {
        val store = store_with("id_a", "spk_a", "pq_a")
        retain_local_ratchet_keys(store, "id_a", "spk_a", "pq_a_public")
        assertNull(store.get_ratchet_previous_keys_json())
    }

    @Test
    fun `absent incoming values retain nothing`() {
        val store = store_with("id_a", "spk_a")
        retain_local_ratchet_keys(store, null, null, null)
        assertNull(store.get_ratchet_previous_keys_json())
    }

    @Test
    fun `replacing only the signed prekey keeps the old one`() {
        val store = store_with("id_a", "spk_a")
        retain_local_ratchet_keys(store, "id_a", "spk_b", null)
        assertEquals("spk_a", previous(store).getJSONObject(0).getString("ratchet_signed_prekey"))
    }

    @Test
    fun `replacing only the pq identity keeps the old one`() {
        val store = store_with("id_a", "spk_a", "pq_a")
        retain_local_ratchet_keys(store, null, null, "pq_b_public")
        assertEquals("pq_a", previous(store).getJSONObject(0).getString("ratchet_pq_identity_key"))
    }

    @Test
    fun `retaining twice does not duplicate`() {
        val store = store_with("id_a", "spk_a")
        retain_local_ratchet_keys(store, "id_b", "spk_b", null)
        retain_local_ratchet_keys(store, "id_b", "spk_b", null)
        assertEquals(1, previous(store).length())
    }

    @Test
    fun `existing previous keys are kept`() {
        val store = store_with("id_b", "spk_b")
        store.put_ratchet_previous_keys("[{\"ratchet_identity_key\":\"id_a\"}]")
        retain_local_ratchet_keys(store, "id_c", "spk_c", null)
        assertEquals(listOf("id_b", "id_a"), identity_tags(store))
    }

    @Test
    fun `merge fills missing fields from a duplicate`() {
        val merged = merge_retained_ratchet_keys(
            "[{\"ratchet_identity_key\":\"id_a\"}]",
            "[{\"ratchet_identity_key\":\"id_a\",\"ratchet_signed_prekey\":\"spk_a\",\"ratchet_signed_prekey_public\":\"spk_a_public\"}]",
        )
        val entries = JSONArray(merged)
        assertEquals(1, entries.length())
        assertEquals("spk_a", entries.getJSONObject(0).getString("ratchet_signed_prekey"))
    }

    @Test
    fun `merge keeps entries from every source`() {
        val merged = merge_retained_ratchet_keys(
            "[{\"ratchet_identity_key\":\"id_a\"}]",
            null,
            "not json",
            "[{\"ratchet_identity_key\":\"id_b\"},{\"ratchet_pq_identity_seed\":\"seed_c\"}]",
        )
        assertEquals(3, JSONArray(merged).length())
    }

    @Test
    fun `merge of nothing is null`() {
        assertNull(merge_retained_ratchet_keys(null, "[]", "  "))
    }

    @Test
    fun `merge keeps a long history of small sets`() {
        val many = JSONArray()
        repeat(max_retained_ratchet_key_sets + 10) { many.put(JSONObject().put("ratchet_identity_key", "id_$it")) }
        assertEquals(max_retained_ratchet_key_sets + 10, JSONArray(merge_retained_ratchet_keys(many.toString())).length())
    }

    @Test
    fun `a history over the byte budget drops only repeated keys`() {
        val padding = "x".repeat(20 * 1024)
        fun entry(identity: Int, prekey: String) = JSONObject()
            .put("ratchet_identity_key", "id_$identity")
            .put("ratchet_signed_prekey", prekey)
            .put("ratchet_signed_prekey_public", padding)
        val count = max_retained_ratchet_key_sets + 20
        val distinct = (0 until count).map { entry(it, "spk_$it") }
        val repeated = entry(0, "spk_1")

        val kept = cap_retained_ratchet_keys(distinct + repeated)
        assertEquals((0 until count).map { "id_$it" }, kept.map { it.getString("ratchet_identity_key") })
        assertEquals((0 until count).map { "spk_$it" }, kept.map { it.getString("ratchet_signed_prekey") })
    }

    @Test
    fun `a replaced set and the sets of two devices all stay next to a full history`() {
        fun sets(name: String, count: Int) = JSONArray().also { list ->
            repeat(count) {
                list.put(
                    JSONObject()
                        .put("ratchet_identity_key", "${name}_$it")
                        .put("ratchet_signed_prekey", "${name}_spk_$it".padEnd(5500, '.')),
                )
            }
        }
        val held = sets("held", 87)
        val merged = merge_retained_ratchet_keys(
            sets("replaced", 1).toString(),
            sets("device", 2).toString(),
            held.toString(),
        )
        val entries = JSONArray(merged)
        val names = (0 until entries.length()).map { entries.getJSONObject(it).getString("ratchet_identity_key") }

        assertEquals(listOf("replaced_0", "device_0", "device_1") + (0 until 87).map { "held_$it" }, names)
        assertEquals(merged, merge_retained_ratchet_keys(merged, held.toString()))
    }

    private fun pq_entry(identity: String, secret: ByteArray, public_key: ByteArray): JSONObject = JSONObject()
        .put("ratchet_identity_key", identity)
        .put("ratchet_signed_prekey", "x".repeat(20 * 1024))
        .put("ratchet_pq_identity_key", RatchetCrypto.b64_encode(secret))
        .put("ratchet_pq_identity_public", RatchetCrypto.b64_encode(public_key))

    @Test
    fun `a damaged PQ secret does not count as a copy of a good one`() {
        val pair = RatchetCrypto.ml_kem_768_generate_keypair()
        val damaged = pair.secret_key.copyOf().also { it[7] = (it[7].toInt() xor 1).toByte() }
        val good_secret = RatchetCrypto.b64_encode(pair.secret_key)
        val damaged_secret = RatchetCrypto.b64_encode(damaged)

        fun kept_secrets(first: ByteArray, last: ByteArray): List<String> {
            val entries = listOf(pq_entry("id_first", first, pair.public_key)) +
                (1..max_retained_ratchet_key_sets).map {
                    JSONObject().put("ratchet_identity_key", "id_$it").put("ratchet_signed_prekey", "x".repeat(20 * 1024))
                } +
                pq_entry("id_first", last, pair.public_key)
            return cap_retained_ratchet_keys(entries).mapNotNull {
                it.optString("ratchet_pq_identity_key", "").takeIf(String::isNotBlank)
            }
        }

        assertEquals(listOf(damaged_secret, good_secret), kept_secrets(damaged, pair.secret_key))
        assertEquals(listOf(good_secret), kept_secrets(pair.secret_key, damaged))
        assertEquals(listOf(good_secret), kept_secrets(pair.secret_key, pair.secret_key))
    }

    @Test
    fun `different PQ secrets are kept without deriving a key`() {
        var derived = 0
        val reader = PqSecretReader(
            expand = { derived += 1; null },
            verify = { derived += 1; null },
        )
        val entries = (1..200).map {
            JSONObject()
                .put("ratchet_pq_identity_key", "key_$it")
                .put("ratchet_pq_identity_seed", "seed_$it")
                .put("ratchet_pq_identity_public", "public_$it")
        }

        assertEquals(200, keep_dropped_pq_secrets(entries.take(32), entries.drop(32), reader).size)
        assertEquals(0, derived)
    }

    @Test
    fun `each PQ secret is read once when many entries name one key`() {
        var derived = 0
        val reader = PqSecretReader(
            expand = { derived += 1; null },
            verify = { derived += 1; null },
        )
        val entries = (1..200).map {
            JSONObject()
                .put("ratchet_pq_identity_key", "key_$it")
                .put("ratchet_pq_identity_public", "public")
        }

        assertEquals(200, keep_dropped_pq_secrets(entries.take(32), entries.drop(32), reader).size)
        assertEquals(200, derived)
    }

    @Test
    fun `a working seed is kept apart from a damaged key in either order`() {
        val seed_only = JSONObject()
            .put("ratchet_identity_key", "id")
            .put("ratchet_pq_identity_public", "public")
            .put("ratchet_pq_identity_seed", "seed")
        val damaged = JSONObject()
            .put("ratchet_identity_key", "id")
            .put("ratchet_pq_identity_public", "public")
            .put("ratchet_pq_identity_key", "damaged")
        val damaged_with_seed = JSONObject(damaged.toString()).put("ratchet_pq_identity_seed", "other_seed")

        fun merged(vararg entries: JSONObject): List<JSONObject> {
            val source = JSONArray().also { array -> entries.forEach { array.put(it) } }
            val result = JSONArray(merge_retained_ratchet_keys(source.toString()))
            return (0 until result.length()).map { result.getJSONObject(it) }
        }

        for (order in listOf(merged(seed_only, damaged), merged(damaged, seed_only))) {
            assertEquals(2, order.size)
            assertEquals("", order.single { it.has("ratchet_pq_identity_seed") }.optString("ratchet_pq_identity_key"))
        }
        val with_seed = JSONObject(damaged.toString()).put("ratchet_pq_identity_seed", "seed")
        assertEquals(
            setOf("seed", "other_seed"),
            merged(with_seed, damaged_with_seed).map { it.getString("ratchet_pq_identity_seed") }.toSet(),
        )
    }

    @Test
    fun `merge over the byte budget keeps every PQ secret`() {
        val count = max_retained_ratchet_key_sets + 20
        val many = JSONArray()
        repeat(count) {
            many.put(
                JSONObject()
                    .put("ratchet_identity_key", "id_$it")
                    .put("ratchet_signed_prekey", "x".repeat(10 * 1024))
                    .put("ratchet_pq_identity_key", "pq_$it"),
            )
        }
        val kept = entries_of(JSONArray(merge_retained_ratchet_keys(many.toString())))
        assertEquals(count, kept.count { it.has("ratchet_identity_key") })
        assertEquals((0 until count).map { "pq_$it" }, kept.map { it.getString("ratchet_pq_identity_key") })
    }

    @Test
    fun `merge keeps a PQ secret held only by a copy without it elsewhere`() {
        val without_secret = JSONObject()
            .put("ratchet_identity_key", "id_old")
            .put("ratchet_pq_identity_public", "pqpub_old")
        val with_secret = JSONObject(without_secret.toString()).put("ratchet_pq_identity_key", "pq_old")
        val kept = entries_of(JSONArray(merge_retained_ratchet_keys(
            JSONArray().put(without_secret).toString(),
            JSONArray().put(with_secret).toString(),
        )))
        assertTrue(kept.any { it.optString("ratchet_pq_identity_key") == "pq_old" })
    }

    @Test
    fun `trimming keeps a dropped PQ secret as a PQ-only entry`() {
        val kept = keep_dropped_pq_secrets(
            listOf(JSONObject().put("ratchet_identity_key", "id_a").put("ratchet_pq_identity_key", "pq_a")),
            listOf(
                JSONObject().put("ratchet_identity_key", "id_b").put("ratchet_pq_identity_key", "pq_a"),
                JSONObject()
                    .put("ratchet_identity_key", "id_c")
                    .put("ratchet_pq_identity_key", "pq_c")
                    .put("ratchet_pq_identity_public", "pqpub_c"),
            ),
        )
        assertEquals(2, kept.size)
        assertEquals("pq_c", kept[1].getString("ratchet_pq_identity_key"))
        assertEquals("pqpub_c", kept[1].getString("ratchet_pq_identity_public"))
        assertFalse(kept[1].has("ratchet_identity_key"))
    }

    private fun vault_for(identity: RatchetCrypto.EcKeyPair, spk: RatchetCrypto.EcKeyPair): JSONObject = JSONObject()
        .put("ratchet_identity_key", jwk_of(identity))
        .put("ratchet_signed_prekey", jwk_of(spk))
        .put("ratchet_signed_prekey_public", RatchetCrypto.b64_encode(spk.public_raw))

    private fun holds(vault: JSONObject, identity: RatchetCrypto.EcKeyPair, spk: RatchetCrypto.EcKeyPair, pq: String? = null) =
        vault_holds_ratchet_keys(
            vault,
            RatchetCrypto.b64_encode(identity.public_raw),
            RatchetCrypto.b64_encode(spk.public_raw),
            pq,
        )

    @Test
    fun `vault holding the keys allows the upload`() {
        val identity = RatchetCrypto.generate_p256_keypair()
        val spk = RatchetCrypto.generate_p256_keypair()
        assertTrue(holds(vault_for(identity, spk), identity, spk))
    }

    @Test
    fun `vault with another identity blocks the upload`() {
        val identity = RatchetCrypto.generate_p256_keypair()
        val spk = RatchetCrypto.generate_p256_keypair()
        assertFalse(holds(vault_for(RatchetCrypto.generate_p256_keypair(), spk), identity, spk))
    }

    @Test
    fun `vault with no ratchet keys blocks the upload`() {
        val identity = RatchetCrypto.generate_p256_keypair()
        val spk = RatchetCrypto.generate_p256_keypair()
        assertFalse(holds(JSONObject(), identity, spk))
    }

    @Test
    fun `vault with another signed prekey blocks the upload`() {
        val identity = RatchetCrypto.generate_p256_keypair()
        val spk = RatchetCrypto.generate_p256_keypair()
        assertFalse(holds(vault_for(identity, RatchetCrypto.generate_p256_keypair()), identity, spk))
    }

    @Test
    fun `vault missing the pq identity blocks a pq upload`() {
        val identity = RatchetCrypto.generate_p256_keypair()
        val spk = RatchetCrypto.generate_p256_keypair()
        val vault = vault_for(identity, spk)
        assertFalse(holds(vault, identity, spk, "pq_public"))
        vault.put("ratchet_pq_identity_public", "pq_public")
        assertFalse(holds(vault, identity, spk, "pq_public"))
        vault.put("ratchet_pq_identity_seed", "seed")
        assertTrue(holds(vault, identity, spk, "pq_public"))
    }

    @Test
    fun `applying a vault with new keys keeps the replaced local keys`() {
        val store = store_with("id_a", "spk_a", "pq_a")
        store.put_ratchet_previous_keys("[{\"ratchet_identity_key\":\"id_old\"}]")
        val vault = JSONObject()
            .put("ratchet_identity_key", "id_b")
            .put("ratchet_signed_prekey", "spk_b")
            .put("ratchet_signed_prekey_public", "spk_b_public")
            .put("ratchet_pq_identity_key", "pq_b")
            .put("ratchet_pq_identity_public", "pq_b_public")
            .put("ratchet_previous_keys", JSONArray().put(JSONObject().put("ratchet_identity_key", "id_vault_old")))
        apply_vault_ratchet_keys(parse_vault_ratchet_keys(vault), store)
        assertEquals("id_b", store.get_ratchet_identity_jwk())
        assertEquals(setOf("id_a", "id_old", "id_vault_old"), identity_tags(store).toSet())
    }
    private fun vault_identity_tags(vault: JSONObject): Set<String> {
        val entries = vault.optJSONArray("ratchet_previous_keys") ?: JSONArray()
        return (0 until entries.length()).map { entries.getJSONObject(it).getString("ratchet_identity_key") }.toSet()
    }

    @Test
    fun `a password change keeps device keys the vault does not hold`() {
        val store = store_with("id_local", "spk_local", "pq_local")
        store.put_ratchet_previous_keys("[{\"ratchet_identity_key\":\"id_local_old\"}]")
        val vault = JSONObject()
            .put("ratchet_identity_key", "id_vault")
            .put("ratchet_previous_keys", JSONArray().put(JSONObject().put("ratchet_identity_key", "id_vault_old")))
        fold_local_ratchet_keys_into_vault(vault, store)
        assertEquals(setOf("id_vault_old", "id_local", "id_local_old"), vault_identity_tags(vault))
        val local_entry = (0 until vault.getJSONArray("ratchet_previous_keys").length())
            .map { vault.getJSONArray("ratchet_previous_keys").getJSONObject(it) }
            .first { it.getString("ratchet_identity_key") == "id_local" }
        assertEquals("spk_local", local_entry.getString("ratchet_signed_prekey"))
        assertEquals("pq_local", local_entry.getString("ratchet_pq_identity_key"))
    }

    @Test
    fun `a password change does not copy the current vault keys into previous keys`() {
        val identity = RatchetCrypto.generate_p256_keypair()
        val spk = RatchetCrypto.generate_p256_keypair()
        val store = SessionKeyStore(null)
        store.put_ratchet_keys(
            jwk_of(identity),
            RatchetCrypto.b64_encode(identity.public_raw),
            jwk_of(spk),
            RatchetCrypto.b64_encode(spk.public_raw),
        )
        val vault = vault_for(identity, spk)
        fold_local_ratchet_keys_into_vault(vault, store)
        assertFalse(vault.has("ratchet_previous_keys"))
    }

    private fun real_store(identity: RatchetCrypto.EcKeyPair, spk: RatchetCrypto.EcKeyPair): SessionKeyStore {
        val store = SessionKeyStore(null)
        store.put_ratchet_keys(
            jwk_of(identity),
            RatchetCrypto.b64_encode(identity.public_raw),
            jwk_of(spk),
            RatchetCrypto.b64_encode(spk.public_raw),
        )
        return store
    }

    private fun entries_of(array: JSONArray?): List<JSONObject> =
        (0 until (array?.length() ?: 0)).map { array!!.getJSONObject(it) }

    @Test
    fun `a vault signed prekey for the same identity is adopted and the local one is kept`() {
        val identity = RatchetCrypto.generate_p256_keypair()
        val local_spk = RatchetCrypto.generate_p256_keypair()
        val vault_spk = RatchetCrypto.generate_p256_keypair()
        val store = real_store(identity, local_spk)
        val vault = vault_for(identity, vault_spk)

        val adopted = vault_signed_prekey_to_adopt(vault, store)
        assertEquals(jwk_of(vault_spk), adopted?.jwk)
        assertEquals(RatchetCrypto.b64_encode(vault_spk.public_raw), adopted?.public_b64)

        fold_local_ratchet_keys_into_vault(vault, store)
        assertTrue(adopt_vault_signed_prekey(store, adopted!!))

        assertEquals(jwk_of(vault_spk), vault.getString("ratchet_signed_prekey"))
        assertTrue(entries_of(vault.optJSONArray("ratchet_previous_keys")).any {
            it.optString("ratchet_signed_prekey") == jwk_of(local_spk)
        })
        assertEquals(jwk_of(vault_spk), store.get_ratchet_signed_prekey_jwk())
        assertEquals(RatchetCrypto.b64_encode(vault_spk.public_raw), store.get_ratchet_signed_prekey_public_b64())
        assertEquals(jwk_of(identity), store.get_ratchet_identity_jwk())
        assertEquals(jwk_of(local_spk), previous(store).getJSONObject(0).getString("ratchet_signed_prekey"))
        assertTrue(holds(vault, identity, vault_spk))
    }

    @Test
    fun `a vault signed prekey without its public key is derived before adoption`() {
        val identity = RatchetCrypto.generate_p256_keypair()
        val vault_spk = RatchetCrypto.generate_p256_keypair()
        val store = real_store(identity, RatchetCrypto.generate_p256_keypair())
        val vault = vault_for(identity, vault_spk)
        vault.remove("ratchet_signed_prekey_public")
        assertEquals(
            RatchetCrypto.b64_encode(vault_spk.public_raw),
            vault_signed_prekey_to_adopt(vault, store)?.public_b64,
        )
    }

    @Test
    fun `a matching vault signed prekey is not adopted`() {
        val identity = RatchetCrypto.generate_p256_keypair()
        val spk = RatchetCrypto.generate_p256_keypair()
        assertNull(vault_signed_prekey_to_adopt(vault_for(identity, spk), real_store(identity, spk)))
    }

    @Test
    fun `a vault signed prekey for another identity is not adopted`() {
        val store = real_store(RatchetCrypto.generate_p256_keypair(), RatchetCrypto.generate_p256_keypair())
        val vault = vault_for(RatchetCrypto.generate_p256_keypair(), RatchetCrypto.generate_p256_keypair())
        assertNull(vault_signed_prekey_to_adopt(vault, store))
    }

    @Test
    fun `merge keeps every signed prekey of one identity`() {
        val merged = merge_retained_ratchet_keys(
            "[{\"ratchet_identity_key\":\"id_a\",\"ratchet_signed_prekey\":\"spk_a\",\"ratchet_signed_prekey_public\":\"spk_a_public\"}]",
            "[{\"ratchet_identity_key\":\"id_a\",\"ratchet_signed_prekey\":\"spk_b\",\"ratchet_signed_prekey_public\":\"spk_b_public\"}]",
        )
        val prekeys = entries_of(JSONArray(merged)).map { it.getString("ratchet_signed_prekey") }
        assertEquals(listOf("spk_a", "spk_b"), prekeys)
    }

    @Test
    fun `retaining a replaced signed prekey for one identity keeps every earlier one`() {
        val store = store_with("id_a", "spk_a")
        retain_local_ratchet_keys(store, "id_a", "spk_b", null)
        store.put_ratchet_keys("id_a", "id_a_public", "spk_b", "spk_b_public")
        retain_local_ratchet_keys(store, "id_a", "spk_c", null)
        val prekeys = entries_of(previous(store)).map { it.getString("ratchet_signed_prekey") }
        assertEquals(listOf("spk_b", "spk_a"), prekeys)
    }

    @Test
    fun `receiver key set tags tell signed prekeys of one identity apart`() {
        val first = receiver_key_set_tag("id_public", "id_jwk", "spk_a_public", "spk_jwk")
        val second = receiver_key_set_tag("id_public", "id_jwk", "spk_b_public", "spk_jwk")
        assertFalse(first == second)
        assertEquals(first, receiver_key_set_tag("id_public", "id_jwk", "spk_a_public", "spk_jwk"))
    }

    @Test
    fun `receiver key set tags tell two copies with other private keys apart`() {
        val first = receiver_key_set_tag("id_public", "id_jwk", "spk_public", "spk_jwk")
        assertFalse(first == receiver_key_set_tag("id_public", "other_jwk", "spk_public", "spk_jwk"))
        assertFalse(first == receiver_key_set_tag("id_public", "id_jwk", "spk_public", "other_jwk"))
    }

    @Test
    fun `two copies with other private keys settle on the same history in either order`() {
        val good = JSONObject()
            .put("ratchet_identity_key", "id_jwk")
            .put("ratchet_identity_public", "id_public")
            .put("ratchet_signed_prekey", "spk_jwk")
            .put("ratchet_signed_prekey_public", "spk_public")
        fun texts(merged: String?) = entries_of(JSONArray(merged)).map { it.toString() }
        for (field in listOf("ratchet_identity_key", "ratchet_signed_prekey")) {
            val other = JSONObject(good.toString()).put(field, "other_jwk")
            val ours = JSONArray().put(good).toString()
            val theirs = JSONArray().put(other).toString()
            val merged = merge_retained_ratchet_keys(ours, theirs)

            assertEquals(2, texts(merged).size)
            assertEquals(texts(merged).toSet(), texts(merge_retained_ratchet_keys(theirs, ours)).toSet())
            assertEquals(texts(merged), texts(merge_retained_ratchet_keys(merged, merged)))
            assertEquals(texts(merged), texts(merge_retained_ratchet_keys(merged, theirs)))
            assertEquals(texts(merged), texts(merge_retained_ratchet_keys(merged, ours)))
        }
    }

    @Test
    fun `a long history never trims either copy of a private key`() {
        fun entry(name: String, jwk: String) = JSONObject()
            .put("ratchet_identity_key", jwk)
            .put("ratchet_identity_public", name)
            .put("ratchet_signed_prekey", "$name-spk")
            .put("ratchet_signed_prekey_public", "$name-spk-public")
        val held = (0 until 120).map { entry("held-$it", "held-$it".padEnd(5500, '.')) }
        val copies = listOf(entry("shared", "other"), entry("shared", "good"))
        val kept = cap_retained_ratchet_keys(held + copies).map { it.toString() }

        assertTrue(kept.containsAll(copies.map { it.toString() }))
    }

    @Test
    fun `replacing the vault signed prekey for the same identity keeps the old one in the vault`() {
        val vault = JSONObject()
            .put("ratchet_identity_key", "id_a")
            .put("ratchet_signed_prekey", "spk_a")
            .put("ratchet_signed_prekey_public", "spk_a_public")
            .put("ratchet_previous_keys", JSONArray().put(
                JSONObject().put("ratchet_identity_key", "id_a")
                    .put("ratchet_signed_prekey", "spk_old")
                    .put("ratchet_signed_prekey_public", "spk_old_public"),
            ))
        retain_vault_key_set(vault, "id_a", "spk_b")
        val prekeys = entries_of(vault.getJSONArray("ratchet_previous_keys")).map { it.getString("ratchet_signed_prekey") }
        assertEquals(listOf("spk_a", "spk_old"), prekeys)
    }

    @Test
    fun `an unchanged vault key set is not retained`() {
        val vault = JSONObject()
            .put("ratchet_identity_key", "id_a")
            .put("ratchet_signed_prekey", "spk_a")
        retain_vault_key_set(vault, "id_a", "spk_a")
        assertFalse(vault.has("ratchet_previous_keys"))
    }

    @Test
    fun `a local pq pair is kept in the vault before a fresh pair replaces it`() {
        val store = store_with("id_a", "spk_a", "pq_a")
        val vault = JSONObject()
            .put("ratchet_identity_key", "id_a")
            .put("ratchet_pq_identity_seed", "seed_vault")
        retain_vault_pq_identity(vault)
        retain_local_pq_identity_in_vault(vault, store)
        val kept = entries_of(vault.getJSONArray("ratchet_previous_keys"))
        assertTrue(kept.any { it.optString("ratchet_pq_identity_seed") == "seed_vault" })
        assertTrue(
            kept.any {
                it.optString("ratchet_pq_identity_key") == "pq_a" &&
                    it.optString("ratchet_pq_identity_public") == "pq_a_public"
            },
        )
    }

    @Test
    fun `a local pq secret without its public key is kept before a fresh pair replaces it`() {
        val store = store_with("id_a", "spk_a")
        store.put_ratchet_pq_identity("pq_a", null)
        val vault = JSONObject().put("ratchet_identity_key", "id_a")
        retain_local_pq_identity_in_vault(vault, store)
        val kept = entries_of(vault.getJSONArray("ratchet_previous_keys"))
        assertEquals(listOf("pq_a"), kept.map { it.getString("ratchet_pq_identity_key") })
    }

    @Test
    fun `the retention cap matches the other clients`() {
        assertEquals(32, max_retained_ratchet_key_sets)
    }

    @Test
    fun `a password change keeps the local set first when the vault list is full`() {
        val store = store_with("id_local", "spk_local", "pq_local")
        val full = JSONArray()
        repeat(max_retained_ratchet_key_sets) { full.put(JSONObject().put("ratchet_identity_key", "id_vault_$it")) }
        val vault = JSONObject()
            .put("ratchet_identity_key", "id_vault")
            .put("ratchet_previous_keys", full)
        fold_local_ratchet_keys_into_vault(vault, store)
        val kept = vault.getJSONArray("ratchet_previous_keys")
        assertEquals(max_retained_ratchet_key_sets + 1, kept.length())
        assertEquals("id_local", kept.getJSONObject(0).getString("ratchet_identity_key"))
    }

    @Test
    fun `a merge keeps a set that has only a signed prekey`() {
        val unnamed = JSONObject().put("ratchet_signed_prekey", "spk_alone")
        val vault = JSONArray().put(JSONObject().put("ratchet_identity_key", "id_a").put("ratchet_signed_prekey", "spk_a")).put(unnamed)
        val merged = merge_retained_ratchet_keys(vault.toString(), JSONArray().put(unnamed).toString())
        val kept = entries_of(JSONArray(merged)).map { it.getString("ratchet_signed_prekey") }
        assertEquals(listOf("spk_a", "spk_alone"), kept)
        assertEquals(merged, merge_retained_ratchet_keys(merged, vault.toString()))
    }

    private fun large_entries(name: String, count: Int): List<JSONObject> = (0 until count).map {
        JSONObject()
            .put("ratchet_identity_key", "${name}_$it".padEnd(5500, '.'))
            .put("ratchet_identity_public", "${name}_$it")
    }

    @Test
    fun `a password change adds the device sets that fit next to every vault set`() {
        fun names(vault: JSONObject) = entries_of(vault.optJSONArray("ratchet_previous_keys"))
            .map { it.optString("ratchet_identity_public") }
        fun bytes(vault: JSONObject) = vault.toString().toByteArray(Charsets.UTF_8).size

        for ((held, expected) in listOf(5 to 20, 100 to 32, 140 to 0)) {
            val count = if (held == 5) 20 else 150
            val store = SessionKeyStore(null)
            store.put_ratchet_previous_keys(JSONArray(large_entries("device", count)).toString())
            val vault = JSONObject()
                .put("ratchet_identity_key", "id_vault")
                .put("ratchet_previous_keys", JSONArray(large_entries("held", held)))
            val before = bytes(vault)
            fold_fitting_local_ratchet_keys_into_vault(vault, store)

            val kept = names(vault)
            assertEquals((0 until held).map { "held_$it" }, kept.filter { it.startsWith("held_") })
            val added = kept.filter { it.startsWith("device_") }
            assertEquals((0 until added.size).map { "device_$it" }, added)
            assertTrue("$held held, ${added.size} added", kotlin.math.abs(added.size - expected) <= 1)
            assertTrue(bytes(vault) <= maxOf(before, vault_max_bytes))
        }
    }

    @Test
    fun `a password change keeps the local set when the device history does not fit`() {
        val store = store_with("id_local", "spk_local")
        store.put_ratchet_previous_keys(JSONArray(large_entries("device", 150)).toString())
        val vault = JSONObject().put("ratchet_identity_key", "id_vault")
        fold_fitting_local_ratchet_keys_into_vault(vault, store)
        val kept = entries_of(vault.getJSONArray("ratchet_previous_keys"))
        assertEquals("id_local", kept.first().getString("ratchet_identity_key"))
        assertTrue(kept.size in 2..149)
    }

    @Test
    fun `retained key set comparison sees a new entry`() {
        val before = JSONArray().put(JSONObject().put("ratchet_identity_key", "id_a"))
        assertTrue(retained_key_sets_equal(before, JSONArray(before.toString())))
        assertTrue(retained_key_sets_equal(null, JSONArray()))
        val after = JSONArray(merge_retained_ratchet_keys(
            "[{\"ratchet_identity_key\":\"id_b\"}]",
            before.toString(),
        ))
        assertFalse(retained_key_sets_equal(before, after))
    }
}

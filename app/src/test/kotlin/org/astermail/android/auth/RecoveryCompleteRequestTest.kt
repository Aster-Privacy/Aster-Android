//
// Aster Communications Inc.
//
// Copyright (c) 2026 Aster Communications Inc.
//
// This file is part of this project.
//
// This program is free software: you can redistribute it and/or modify
// it under the terms of the AGPLv3 as published by
// the Free Software Foundation, either version 3 of the License, or
// (at your option) any later version.
//
// This program is distributed in the hope that it will be useful,
// but WITHOUT ANY WARRANTY; without even the implied warranty of
// MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
// AGPLv3 for more details.
//
// You should have received a copy of the AGPLv3
// along with this program. If not, see <https://www.gnu.org/licenses/>.
//

package org.astermail.android.auth

import org.astermail.android.crypto.PgpDecryptor
import org.astermail.android.crypto.PgpEncryptor
import org.astermail.android.crypto.PgpKeyGenerator
import org.astermail.android.crypto.storage_rotation.VAULT_GENERATION_FIELD
import org.astermail.android.crypto.storage_rotation.vault_generation
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecoveryCompleteRequestTest {
    private fun stored_vault(generation: Long): ByteArray =
        JSONObject()
            .put("identity_private_key", "raw-native-identity")
            .put(VAULT_GENERATION_FIELD, generation)
            .toString()
            .toByteArray(Charsets.UTF_8)

    private fun request_for(vault: RecoveryUploadVault) = recovery_complete_request(
        recovery_token = "token",
        password_hash = "hash",
        password_hash_v2 = "hash_v2",
        password_salt = "salt",
        encrypted_vault = "vault",
        vault_nonce = "nonce",
        shares = emptyList(),
        backup = RecoveryBackupFields("backup", "backup_nonce", "backup_salt"),
        vault = vault,
        vault_kdf_iterations = null,
    )

    private fun written_generation(vault: RecoveryUploadVault): Long =
        vault_generation(JSONObject(String(vault.plain, Charsets.UTF_8)))

    @Test
    fun recovered_request_carries_the_generation_past_the_server_write_count() {
        val vault = recovery_upload_vault(
            stored_vault(4),
            listOf("AAAA-BBBB"),
            "new password".toCharArray(),
            null,
            9L,
        )
        assertEquals(10L, written_generation(vault))
        assertEquals(10L, request_for(vault).vault_generation)
    }

    @Test
    fun recovered_request_carries_the_generation_past_the_stored_vault() {
        val vault = recovery_upload_vault(
            stored_vault(4),
            listOf("AAAA-BBBB"),
            "new password".toCharArray(),
            null,
            null,
        )
        assertEquals(5L, written_generation(vault))
        assertEquals(5L, request_for(vault).vault_generation)
    }

    @Test
    fun recovered_request_reports_the_keys_its_backup_holds() {
        val vault = RecoveryUploadVault(
            plain = ByteArray(0),
            backup_plain = ByteArray(0),
            vault_format = 1,
            identity_locked = false,
            vault_generation = null,
            backup_key_fingerprints = listOf("first", "second"),
        )
        assertEquals(listOf("first", "second"), request_for(vault).backup_key_fingerprints)
    }

    @Test
    fun recovered_request_omits_the_key_list_when_the_backup_has_none() {
        val vault = RecoveryUploadVault(
            plain = ByteArray(0),
            backup_plain = ByteArray(0),
            vault_format = 1,
            identity_locked = false,
            vault_generation = null,
        )
        assertEquals(null, request_for(vault).backup_key_fingerprints)
    }

    private val forgotten = "forgotten password one".toCharArray()
    private val current = "brand new password two".toCharArray()

    private fun upload(identity: String, previous: CharArray?) = recovery_upload_vault(
        JSONObject()
            .put("identity_key", identity)
            .put("ratchet_identity_key", "ratchet-secret")
            .put("data_kek", "storage-key")
            .toString()
            .toByteArray(Charsets.UTF_8),
        listOf("AAAA-BBBB"),
        current,
        previous,
        null,
        address = "alice@example.test",
    )

    @Test
    fun a_reset_without_the_previous_password_sends_a_key_the_new_password_opens() {
        val locked = PgpKeyGenerator.generate("alice", "alice@example.test", forgotten)
        val result = upload(locked.armored_private_key, null)
        val request = request_for(result)
        val decoder = java.util.Base64.getDecoder()
        val published = String(decoder.decode(request.new_identity_key), Charsets.UTF_8)
        val vault = JSONObject(String(result.plain, Charsets.UTF_8))
        val mail = PgpEncryptor.encrypt_to_keys("hello", listOf(published))!!

        assertTrue(result.identity_locked)
        assertEquals(published, request.new_pgp_key?.public_key_armored)
        assertEquals("hello", PgpDecryptor.decrypt(mail, vault_identity_key(vault), current))
        assertEquals("ratchet-secret", vault.getString("ratchet_identity_key"))
        assertEquals("storage-key", vault.getString("data_kek"))
        assertEquals(4, vault.getJSONArray("legacy_keks").length())
        assertTrue(
            read_unlocked_keys(JSONObject(String(result.backup_plain, Charsets.UTF_8)))
                .containsKey(vault_identity_key(vault)),
        )
    }

    @Test
    fun the_locked_key_stays_and_opens_earlier_mail_with_the_previous_password() {
        val locked = PgpKeyGenerator.generate("alice", "alice@example.test", forgotten)
        val earlier = PgpEncryptor.encrypt_to_keys("earlier", listOf(locked.armored_public_key))!!
        val vault = JSONObject(String(upload(locked.armored_private_key, null).plain, Charsets.UTF_8))
        val previous = json_strings(vault.getJSONArray("previous_keys"))

        assertEquals(listOf(locked.armored_private_key), previous)
        assertEquals("earlier", PgpDecryptor.decrypt(earlier, previous.single(), forgotten))
    }

    @Test
    fun the_new_prekey_is_signed_by_the_new_identity() {
        val locked = PgpKeyGenerator.generate("alice", "alice@example.test", forgotten)
        val request = request_for(upload(locked.armored_private_key, null))
        val decoder = java.util.Base64.getDecoder()
        val identity = org.bouncycastle.openpgp.PGPPublicKeyRing(
            org.bouncycastle.openpgp.PGPUtil.getDecoderStream(decoder.decode(request.new_identity_key).inputStream()),
            org.bouncycastle.openpgp.operator.bc.BcKeyFingerprintCalculator(),
        ).publicKey
        val signature = (
            org.bouncycastle.openpgp.PGPObjectFactory(
                org.bouncycastle.openpgp.PGPUtil.getDecoderStream(
                    decoder.decode(request.new_signed_prekey_signature).inputStream(),
                ),
                org.bouncycastle.openpgp.operator.bc.BcKeyFingerprintCalculator(),
            ).nextObject() as org.bouncycastle.openpgp.PGPSignatureList
            )[0]
        signature.init(org.bouncycastle.openpgp.operator.bc.BcPGPContentVerifierBuilderProvider(), identity)
        signature.update(decoder.decode(request.new_signed_prekey))

        assertTrue(signature.verify())
    }

    @Test
    fun a_reset_with_the_previous_password_keeps_the_same_keys() {
        val key = PgpKeyGenerator.generate("alice", "alice@example.test", forgotten)
        val result = upload(key.armored_private_key, forgotten)
        val request = request_for(result)

        assertNull(request.new_identity_key)
        assertNull(request.new_signed_prekey)
        assertNull(request.new_signed_prekey_signature)
        assertNull(request.new_pgp_key)
        assertEquals(
            pgp_key_identity(key.armored_private_key),
            pgp_key_identity(vault_identity_key(JSONObject(String(result.plain, Charsets.UTF_8)))),
        )
    }
}

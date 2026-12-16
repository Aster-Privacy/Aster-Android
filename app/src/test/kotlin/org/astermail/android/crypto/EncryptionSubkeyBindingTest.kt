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

package org.astermail.android.crypto

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.Security
import org.bouncycastle.bcpg.ArmoredOutputStream
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.openpgp.PGPEncryptedDataList
import org.bouncycastle.openpgp.PGPPublicKey
import org.bouncycastle.openpgp.PGPPublicKeyRing
import org.bouncycastle.openpgp.PGPPublicKeyEncryptedData
import org.bouncycastle.openpgp.PGPSignature
import org.bouncycastle.openpgp.PGPUtil
import org.bouncycastle.openpgp.jcajce.JcaPGPObjectFactory
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

class EncryptionSubkeyBindingTest {

    private lateinit var vectors: JSONObject

    @Before
    fun set_up() {
        if (Security.getProvider(BouncyCastleProvider.PROVIDER_NAME) == null) {
            Security.addProvider(BouncyCastleProvider())
        }
        val stream = checkNotNull(
            javaClass.classLoader?.getResourceAsStream("encryption_subkey_vectors.json"),
        )
        vectors = JSONObject(stream.bufferedReader().use { it.readText() })
    }

    private fun key(name: String): String = vectors.getJSONObject(name).getString("key")

    private fun expected(name: String): String = vectors.getJSONObject(name).getString("expected")

    private fun hex(key_id: Long): String = "%016x".format(key_id)

    private fun recipient_key_ids(armored_message: String): List<String> {
        val stream = PGPUtil.getDecoderStream(ByteArrayInputStream(armored_message.toByteArray(Charsets.UTF_8)))
        val factory = JcaPGPObjectFactory(stream)
        var next = factory.nextObject()
        while (next != null && next !is PGPEncryptedDataList) next = factory.nextObject()
        val list = checkNotNull(next as? PGPEncryptedDataList)
        return list.encryptedDataObjects.asSequence()
            .filterIsInstance<PGPPublicKeyEncryptedData>()
            .map { hex(it.keyID) }
            .toList()
    }

    private fun assert_encrypts(name: String) {
        val armored = key(name)
        val wanted = expected(name)
        val selected = PgpEncryptor.select_encryption_key(armored)
        assertNotNull(name, selected)
        assertEquals(name, wanted, hex(selected!!.keyID))
        val message = PgpEncryptor.encrypt_to_keys("hello", listOf(armored))
        assertNotNull(name, message)
        assertEquals(name, listOf(wanted), recipient_key_ids(message!!))
    }

    private fun assert_refuses(name: String) {
        val armored = key(name)
        assertEquals(name, "", expected(name))
        assertNull(name, PgpEncryptor.select_encryption_key(armored))
        assertFalse(name, PgpEncryptor.can_encrypt_to(armored))
        assertNull(name, PgpEncryptor.encrypt_to_keys("hello", listOf(armored)))
        assertNull(name, PgpEncryptor.encrypt_bytes_binary(byteArrayOf(1, 2, 3), listOf(armored)))
    }

    private fun without_self_signatures(armored_key: String): String {
        val stream = PGPUtil.getDecoderStream(ByteArrayInputStream(armored_key.toByteArray(Charsets.UTF_8)))
        val ring = JcaPGPObjectFactory(stream).nextObject() as PGPPublicKeyRing
        val stripped = ring.publicKeys.asSequence().map { original ->
            var key = original
            original.signatures.asSequence().filterIsInstance<PGPSignature>().toList().forEach { signature ->
                key = PGPPublicKey.removeCertification(key, signature) ?: key
            }
            original.userIDs.asSequence().toList().forEach { user_id ->
                key = PGPPublicKey.removeCertification(key, user_id) ?: key
            }
            key
        }.toList()
        val out = ByteArrayOutputStream()
        ArmoredOutputStream(out).use { PGPPublicKeyRing(stripped).encode(it) }
        return out.toString(Charsets.UTF_8.name())
    }

    private fun assert_refuses_stripped(name: String) {
        val armored = without_self_signatures(key(name))
        assertNull(name, PgpEncryptor.select_encryption_key(armored))
        assertFalse(name, PgpEncryptor.can_encrypt_to(armored))
        assertNull(name, PgpEncryptor.encrypt_to_keys("hello", listOf(armored)))
    }

    @Test
    fun gnupg_rsa_key_stripped_of_self_signatures_is_refused() = assert_refuses_stripped("rsa_sha1_binding")

    @Test
    fun rsa_primary_stripped_of_self_signatures_is_refused() = assert_refuses_stripped("rsa_primary_without_subkeys")

    @Test
    fun web_curve25519_key_stripped_of_self_signatures_is_refused() = assert_refuses_stripped("web_honest_web_curve25519")

    @Test
    fun web_curve25519_key_encrypts_to_its_bound_subkey() = assert_encrypts("web_honest_web_curve25519")

    @Test
    fun web_rsa_key_encrypts_to_its_bound_subkey() = assert_encrypts("web_honest_web_rsa")

    @Test
    fun android_style_key_encrypts_to_its_bound_subkey() = assert_encrypts("web_honest_android_style")

    @Test
    fun bare_subkey_placed_before_the_user_id_is_refused() {
        val armored = key("web_inserted_bare_subkey_before_honest")
        assertNull(PgpEncryptor.select_encryption_key(armored))
        assertFalse(PgpEncryptor.can_encrypt_to(armored))
        assertNull(PgpEncryptor.encrypt_to_keys("hello", listOf(armored)))
    }

    @Test
    fun ecdsa_p256_binding_is_accepted() = assert_encrypts("ecdsa_p256")

    @Test
    fun ecdsa_p384_binding_is_accepted() = assert_encrypts("ecdsa_p384")

    @Test
    fun ecdsa_p521_binding_is_accepted() = assert_encrypts("ecdsa_p521")

    @Test
    fun sha1_binding_is_accepted() = assert_encrypts("rsa_sha1_binding")

    @Test
    fun rsa_primary_without_subkeys_is_used_directly() = assert_encrypts("rsa_primary_without_subkeys")

    @Test
    fun appended_unbound_subkey_is_refused() {
        assert_refuses("web_primary_only_with_appended_bare_subkey")
        assert_refuses("unbound_subkey_appended")
    }

    @Test
    fun binding_with_a_copied_issuer_is_refused() = assert_refuses("web_appended_subkey_with_forged_issuer_binding")

    @Test
    fun subkey_bound_by_another_primary_is_refused() {
        assert_refuses("web_appended_subkey_bound_by_another_primary")
        assert_refuses("subkey_bound_by_other_primary_appended")
    }

    @Test
    fun second_certificate_after_a_signing_primary_is_ignored() =
        assert_refuses("second_certificate_after_signing_primary")

    @Test
    fun second_certificate_after_an_rsa_primary_falls_back_to_that_primary() =
        assert_encrypts("second_certificate_after_rsa_primary")

    @Test
    fun second_certificate_after_a_bound_subkey_is_ignored() =
        assert_encrypts("second_certificate_after_bound_subkey")

    @Test
    fun subkey_bound_without_encryption_flags_is_refused() = assert_refuses("web_subkey_bound_without_encrypt_flags")

    @Test
    fun sign_only_subkey_is_refused() = assert_refuses("sign_only_subkey")

    @Test
    fun sign_only_subkey_with_a_copied_encryption_binding_is_refused() =
        assert_refuses("sign_only_subkey_with_copied_encryption_binding")

    @Test
    fun newest_bound_encryption_subkey_wins_over_a_copied_binding() =
        assert_encrypts("newest_bound_subkey_wins_over_copied_binding")

    @Test
    fun revoked_encryption_subkey_is_refused() = assert_refuses("web_revoked_encryption_subkey")

    @Test
    fun expired_encryption_subkey_is_refused() = assert_refuses("web_expired_encryption_subkey")

    @Test
    fun revoked_primary_is_refused() = assert_refuses("revoked_primary")
}

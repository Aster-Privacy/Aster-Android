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

import org.astermail.android.crypto.AuthSaltCollisionException
import org.astermail.android.crypto.CryptoNative
import org.astermail.android.crypto.VaultSaltLoginCheck
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultSaltLoginCheckTest {

    private val password = "correct horse".toByteArray()
    private val plaintext = "{}".toByteArray()

    @After
    fun tear_down() = VaultSaltLoginCheck.reset()

    private fun sealed() = CryptoNative.encrypt_vault_with_password(plaintext, password.copyOf())

    private fun salt_of(vault: CryptoNative.VaultEnvelope) = vault.encrypted_vault.copyOfRange(0, 16)

    private fun open(vault: CryptoNative.VaultEnvelope) = CryptoNative.open_vault_with_password(
        vault.encrypted_vault,
        vault.vault_nonce,
        password.copyOf(),
        allow_unbound = true,
    ).plaintext

    @Test
    fun `an unseen vault salt that matches a saved login salt is refused`() {
        val vault = sealed()
        val salt = salt_of(vault)
        VaultSaltLoginCheck.bind({ it.contentEquals(salt) }, { emptyList() })

        assertThrows(AuthSaltCollisionException::class.java) { open(vault) }
    }

    @Test
    fun `a remembered vault salt opens even when a login salt matches`() {
        val vault = sealed()
        val salt = salt_of(vault)
        VaultSaltLoginCheck.bind({ it.contentEquals(salt) }, { listOf(salt) })

        assertArrayEquals(plaintext, open(vault))
    }

    @Test
    fun `a vault salt that matches no login salt opens`() {
        val vault = sealed()
        VaultSaltLoginCheck.bind({ false }, { emptyList() })

        assertArrayEquals(plaintext, open(vault))
    }

    @Test
    fun `a replaced login salt stays known`() {
        val old_salt = ByteArray(16) { 3 }
        val new_salt = ByteArray(32) { 4 }
        val records = LoginSaltRule.put_records(emptyList(), listOf("account_key"), old_salt)
        val seen = LoginSaltRule.remember_seen(
            emptyList(),
            LoginSaltRule.replaced_salts(records, listOf("account_key")) + new_salt,
        )
        val replaced = LoginSaltRule.put_records(records, listOf("account_key"), new_salt)

        assertTrue(LoginSaltRule.contains_salt(replaced, seen, old_salt))
        assertFalse(LoginSaltRule.contains_salt(replaced, seen, ByteArray(16) { 5 }))
    }
}

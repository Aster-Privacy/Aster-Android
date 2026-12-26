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

import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkConstructor
import io.mockk.unmockkAll
import org.bouncycastle.openpgp.operator.PBESecretKeyDecryptor
import org.bouncycastle.openpgp.operator.jcajce.JcePBESecretKeyDecryptorBuilder
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PgpTransientUnlockTest {

    @After
    fun teardown() {
        unmockkAll()
        PgpDecryptor.clear_caches()
    }

    @Test
    fun a_passing_failure_while_unlocking_is_not_remembered() {
        val passphrase = "correct horse".toCharArray()
        val key = PgpKeyGenerator.generate("Me", "me@example.com", passphrase)
        val armored = PgpEncryptor.encrypt_to_keys("hello", listOf(key.armored_public_key))!!
        PgpDecryptor.clear_caches()
        val failing = mockk<PBESecretKeyDecryptor>()
        every { failing.makeKeyFromPassPhrase(any(), any()) } throws OutOfMemoryError("derivation")
        mockkConstructor(JcePBESecretKeyDecryptorBuilder::class)
        val builder = mockk<JcePBESecretKeyDecryptorBuilder>()
        every { builder.build(any()) } returns failing
        every { anyConstructed<JcePBESecretKeyDecryptorBuilder>().setProvider(any<String>()) } returns builder

        assertNull(PgpDecryptor.decrypt(armored, key.armored_private_key, passphrase))
        unmockkAll()

        assertEquals("hello", PgpDecryptor.decrypt(armored, key.armored_private_key, passphrase))
    }
}

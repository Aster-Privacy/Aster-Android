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

package org.astermail.android.guard

import java.io.InputStream
import java.io.OutputStream
import java.security.Key
import java.security.KeyStoreException
import java.security.KeyStoreSpi
import java.security.Provider
import java.security.Security
import java.security.UnrecoverableKeyException
import java.security.cert.Certificate
import java.util.Collections
import java.util.Date
import java.util.Enumeration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test

class GuardActionKeyLookupTest {
    private class fake_key_store(val listed: Boolean, val read_key: () -> Key?) : KeyStoreSpi() {
        override fun engineGetKey(alias: String?, password: CharArray?): Key? = read_key()
        override fun engineContainsAlias(alias: String?): Boolean = listed
        override fun engineLoad(stream: InputStream?, password: CharArray?) = Unit
        override fun engineStore(stream: OutputStream?, password: CharArray?) = Unit
        override fun engineGetCertificateChain(alias: String?): Array<Certificate>? = null
        override fun engineGetCertificate(alias: String?): Certificate? = null
        override fun engineGetCreationDate(alias: String?): Date? = null
        override fun engineSetKeyEntry(alias: String?, key: Key?, password: CharArray?, chain: Array<out Certificate>?) = Unit
        override fun engineSetKeyEntry(alias: String?, key: ByteArray?, chain: Array<out Certificate>?) = Unit
        override fun engineSetCertificateEntry(alias: String?, cert: Certificate?) = Unit
        override fun engineDeleteEntry(alias: String?) = Unit
        override fun engineAliases(): Enumeration<String> = Collections.emptyEnumeration()
        override fun engineSize(): Int = 0
        override fun engineIsKeyEntry(alias: String?): Boolean = listed
        override fun engineIsCertificateEntry(alias: String?): Boolean = false
        override fun engineGetCertificateAlias(cert: Certificate?): String? = null
    }

    @Suppress("DEPRECATION")
    private class fake_provider(store: () -> KeyStoreSpi) : Provider(PROVIDER, 1.0, PROVIDER) {
        init {
            putService(
                object : Service(this, "KeyStore", "AndroidKeyStore", "fake_key_store", null, null) {
                    override fun newInstance(parameter: Any?): Any = store()
                },
            )
        }
    }

    private lateinit var store: KeyStoreSpi

    @Before
    fun set_up() {
        Security.insertProviderAt(fake_provider { store }, 1)
    }

    @After
    fun tear_down() {
        Security.removeProvider(PROVIDER)
    }

    @Test
    fun a_key_store_that_cannot_answer_does_not_count_as_a_lost_key() {
        for (listed in listOf(false, true)) {
            val busy = UnrecoverableKeyException("no answer").apply { initCause(KeyStoreException("busy")) }
            store = fake_key_store(listed) { throw busy }
            val thrown = assertThrows(UnrecoverableKeyException::class.java) { GuardActionKey.prepare_signature("alias") }
            assertSame(busy, thrown)
        }
    }

    @Test
    fun a_missing_key_counts_as_lost() {
        store = fake_key_store(listed = false) { null }
        assertEquals(guard_sign_prep.key_lost, GuardActionKey.prepare_signature("alias"))
    }

    @Test
    fun an_invalidated_key_counts_as_lost() {
        store = fake_key_store(listed = true) { throw UnrecoverableKeyException("changed") }
        assertEquals(guard_sign_prep.key_lost, GuardActionKey.prepare_signature("alias"))
    }

    private companion object {
        const val PROVIDER = "guard_test_provider"
    }
}

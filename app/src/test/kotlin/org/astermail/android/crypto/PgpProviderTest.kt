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

package org.astermail.android.crypto

import java.security.Provider
import java.security.Security
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Test

class PgpProviderTest {

    private class FreshCryptoLoader(parent: ClassLoader) : ClassLoader(parent) {
        override fun loadClass(name: String, resolve: Boolean): Class<*> {
            if (!name.startsWith("org.astermail.android.crypto.")) return super.loadClass(name, resolve)
            return synchronized(this) {
                findLoadedClass(name) ?: run {
                    val bytes = parent.getResourceAsStream(name.replace('.', '/') + ".class")
                        ?.use { it.readBytes() }
                        ?: throw ClassNotFoundException(name)
                    defineClass(name, bytes, 0, bytes.size)
                }
            }
        }
    }

    @Test
    fun `reading writing and importing keys share one crypto provider`() {
        val before = Security.getProvider(BouncyCastleProvider.PROVIDER_NAME)
        try {
            val loader = FreshCryptoLoader(checkNotNull(javaClass.classLoader))
            var first: Provider? = null
            for (name in listOf("PgpDecryptor", "PgpSigner", "PgpEncryptor", "PgpKeyGenerator", "ExternalPgpKeyCodec")) {
                Class.forName("org.astermail.android.crypto.$name", true, loader)
                val installed = Security.getProvider(BouncyCastleProvider.PROVIDER_NAME)
                assertNotNull(installed)
                if (first == null) first = installed else assertSame(name, first, installed)
            }
        } finally {
            Security.removeProvider(BouncyCastleProvider.PROVIDER_NAME)
            if (before != null) Security.addProvider(before)
        }
    }
}

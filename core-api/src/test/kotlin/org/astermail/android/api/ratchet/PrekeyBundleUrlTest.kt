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

package org.astermail.android.api.ratchet

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PrekeyBundleUrlTest {

    @Test
    fun `crypto version is one`() {
        assertEquals(1, CRYPTO_VERSION)
    }

    @Test
    fun `account bundle url carries the crypto version`() {
        assertEquals(
            "https://x.test/api/crypto/v1/ratchet/prekey-bundle/bob?email=bob%40x.test&crypto_version=1",
            prekey_bundle_url("https://x.test", "bob", "bob%40x.test", address_scoped = false),
        )
    }

    @Test
    fun `address scoped bundle url carries the crypto version`() {
        assertEquals(
            "https://x.test/api/crypto/v1/ratchet/prekey-bundle/bob?email=al%40x.test&scope=address&crypto_version=1",
            prekey_bundle_url("https://x.test", "bob", "al%40x.test", address_scoped = true),
        )
    }

    @Test
    fun `every bundle fetch goes through the shared url builder`() {
        val source = File("src/main/kotlin/org/astermail/android/api/ratchet/RatchetApi.kt").readText()
        val bundle_gets = Regex("""http\.get\(([^\n]*)""").findAll(source)
            .map { it.groupValues[1] }
            .filter { it.contains("prekey-bundle") || it.contains("prekey_bundle_url(") }
            .toList()
        val fetches = bundle_gets.filterNot { it.contains("/history") }
        assertEquals(2, fetches.size)
        assertTrue(fetches.all { it.startsWith("prekey_bundle_url(") })
        assertTrue(fetches.any { it.contains("address_scoped = false") })
        assertTrue(fetches.any { it.contains("address_scoped = true") })
        assertEquals(1, Regex("prekey-bundle/\\\$username_enc\\?").findAll(source).count())
    }
}

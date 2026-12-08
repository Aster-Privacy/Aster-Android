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

package org.astermail.android.storage_prime

import android.content.SharedPreferences
import org.astermail.android.storage.InMemoryPrefs
import org.astermail.android.storage.SealedPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SealedPrefsPrimeTest {

    private class counting_prefs(private val inner: InMemoryPrefs = InMemoryPrefs()) : SharedPreferences by inner {
        var reads = 0
        override fun getAll(): MutableMap<String, *> {
            reads += 1
            return inner.all
        }
    }

    @Test
    fun a_primed_store_answers_has_sealed_values_without_reading_the_file() {
        val prefs = counting_prefs()
        prefs.edit().putString("k", "ls1:abc").commit()
        SealedPrefs.prime(prefs)
        val reads_after_prime = prefs.reads
        val store = SealedPrefs(prefs, "store")
        assertTrue(store.has_sealed_values())
        assertEquals(reads_after_prime, prefs.reads)
    }

    @Test
    fun a_write_after_priming_is_seen() {
        val prefs = counting_prefs()
        prefs.edit().putString("k", "plain").commit()
        SealedPrefs.prime(prefs)
        val store = SealedPrefs(prefs, "store")
        assertFalse(store.has_sealed_values())
        prefs.edit().putString("k", "ls1:abc").commit()
        assertTrue(store.has_sealed_values())
    }
}

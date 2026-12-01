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

import android.content.SharedPreferences
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.test.runTest
import org.astermail.android.storage.SecurePrefs
import org.astermail.android.storage.SessionKeyStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ConsumedPrekeyLogTest {

    private val values = mutableMapOf<String, Any?>()
    private var unreadable: (String) -> Boolean = { false }
    private var writes = 0
    private lateinit var store: RatchetIdentityPinStore

    private fun fake_prefs(): SharedPreferences {
        val editor = mockk<SharedPreferences.Editor>()
        every { editor.putString(any(), any()) } answers {
            if (firstArg<String>().contains("used_")) writes++
            values[firstArg()] = secondArg<String?>()
            editor
        }
        every { editor.remove(any()) } answers {
            if (firstArg<String>().contains("used_")) writes++
            values.remove(firstArg<String>())
            editor
        }
        every { editor.commit() } returns true
        every { editor.apply() } returns Unit
        val prefs = mockk<SharedPreferences>()
        every { prefs.edit() } returns editor
        every { prefs.getString(any(), any()) } answers {
            if (unreadable(firstArg())) throw SecurityException("unreadable")
            values[firstArg()] as? String ?: secondArg<String?>()
        }
        every { prefs.getBoolean(any(), any()) } answers { values[firstArg()] as? Boolean ?: secondArg<Boolean>() }
        every { prefs.contains(any()) } answers { values.containsKey(firstArg<String>()) }
        every { prefs.all } answers { values.toMap() }
        return prefs
    }

    @Before
    fun setup() {
        mockkObject(SecurePrefs)
        every { SecurePrefs.open(any(), any()) } returns fake_prefs()
        store = RatchetIdentityPinStore(mockk(relaxed = true), SessionKeyStore(null))
    }

    @After
    fun teardown() {
        unmockkObject(SecurePrefs)
    }

    @Test
    fun `an unreadable consumed order refuses to record a one time prekey`() = runTest {
        unreadable = { it.contains("ecused_order") }

        val result = runCatching { store.record_ec_prekey_consumed(7, "eph") }

        assertTrue(result.isFailure || result.getOrNull() == false)
        assertEquals(0, writes)
    }

    @Test
    fun `an unreadable consumed entry refuses to record a one time prekey`() = runTest {
        unreadable = { it.contains("ecused_7") }

        val result = runCatching { store.record_ec_prekey_consumed(7, "eph") }

        assertTrue(result.isFailure || result.getOrNull() == false)
        assertEquals(0, writes)
    }

    @Test
    fun `an unreadable post quantum consumed entry refuses to record`() = runTest {
        unreadable = { it.contains("pqused_3") }

        val result = runCatching { store.record_pq_prekey_consumed(3, "eph") }

        assertTrue(result.isFailure || result.getOrNull() == false)
        assertEquals(0, writes)
    }

    @Test
    fun `a readable log records the first use and refuses a different ephemeral key`() = runTest {
        assertTrue(store.record_ec_prekey_consumed(7, "eph"))
        assertTrue(store.record_ec_prekey_consumed(7, "eph"))
        assertEquals(false, store.record_ec_prekey_consumed(7, "other"))
        assertEquals("eph", store.ec_prekey_consumer(7))
    }
}

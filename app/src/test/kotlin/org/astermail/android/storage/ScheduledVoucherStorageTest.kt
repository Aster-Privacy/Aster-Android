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

package org.astermail.android.storage

import android.content.Context
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkAll
import java.security.MessageDigest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ScheduledVoucherStorageTest {

    private val secure = HashMap<String, fake_prefs>()
    private val plain = HashMap<String, fake_prefs>()
    private lateinit var context: Context

    @Before
    fun setup() {
        mockkObject(SecurePrefs)
        every { SecurePrefs.open(any(), any()) } answers { secure.getOrPut(secondArg()) { fake_prefs() } }
        context = mockk(relaxed = true)
        every { context.applicationContext } returns context
        every { context.getSharedPreferences(any(), any()) } answers { plain.getOrPut(firstArg()) { fake_prefs() } }
    }

    @After
    fun teardown() {
        unmockkAll()
    }

    private fun digest_of(text: String): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))

    private fun store_for(user_id: String): SessionKeyStore =
        SessionKeyStore(context).also { it.put_user_id(user_id) }

    @Test
    fun a_voucher_survives_a_restart_in_keystore_backed_prefs() {
        store_for("user-a").vouch_scheduled_write("s1", digest_of("sealed"))

        val restarted = store_for("user-a")

        assertTrue(restarted.scheduled_write_vouched("s1", digest_of("sealed")))
        assertFalse(restarted.scheduled_write_vouched("s1", digest_of("other")))
        assertFalse(restarted.scheduled_write_vouched("s2", digest_of("sealed")))
        assertTrue(plain.values.none { prefs -> prefs.values.keys.any { it.contains("user-a") } })
    }

    @Test
    fun a_voucher_belongs_to_the_account_that_wrote_it() {
        store_for("user-a").vouch_scheduled_write("s1", digest_of("sealed"))

        assertFalse(store_for("user-b").scheduled_write_vouched("s1", digest_of("sealed")))
    }

    @Test
    fun vouchers_are_capped_and_the_oldest_go_first() {
        val store = store_for("user-a")
        val total = SessionKeyStore.max_scheduled_vouchers + 3
        for (index in 0 until total) store.vouch_scheduled_write("s$index", digest_of("sealed-$index"))

        val restarted = store_for("user-a")

        for (index in 0 until 3) assertFalse(restarted.scheduled_write_vouched("s$index", digest_of("sealed-$index")))
        for (index in 3 until total) assertTrue(restarted.scheduled_write_vouched("s$index", digest_of("sealed-$index")))
        val saved = org.json.JSONArray(secure.getValue(SessionKeyStore.scheduled_untagged_prefs_name).values["vouchers:user-a"] as String)
        assertEquals(SessionKeyStore.max_scheduled_vouchers, saved.length())
    }

    @Test
    fun a_rewrite_of_the_same_id_replaces_its_voucher() {
        val store = store_for("user-a")
        store.vouch_scheduled_write("s1", digest_of("first"))
        store.vouch_scheduled_write("s1", digest_of("second"))

        val restarted = store_for("user-a")

        assertFalse(restarted.scheduled_write_vouched("s1", digest_of("first")))
        assertTrue(restarted.scheduled_write_vouched("s1", digest_of("second")))
    }

    @Test
    fun a_dropped_voucher_stays_dropped_after_a_restart() {
        val store = store_for("user-a")
        store.vouch_scheduled_write("s1", digest_of("sealed"))
        store.drop_scheduled_voucher("s1")

        assertFalse(store_for("user-a").scheduled_write_vouched("s1", digest_of("sealed")))
    }
}

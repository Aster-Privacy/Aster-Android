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

package org.astermail.android.notifications

import android.content.SharedPreferences
import kotlinx.coroutines.runBlocking
import org.astermail.android.api.ApiError
import org.astermail.android.api.auth.RefreshOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeadSessionGateTest {
    private class MemoryPrefs : SharedPreferences {
        val values = java.util.concurrent.ConcurrentHashMap<String, Any>()

        override fun getAll(): MutableMap<String, *> = HashMap(values)
        override fun getString(key: String?, defValue: String?): String? = values[key] as? String ?: defValue
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = defValues
        override fun getInt(key: String?, defValue: Int): Int = values[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = values[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = values[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = values[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = values.containsKey(key)
        override fun registerOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) = Unit

        override fun edit(): SharedPreferences.Editor = MemoryEditor(values)
    }

    private class MemoryEditor(private val target: MutableMap<String, Any>) : SharedPreferences.Editor {
        private val puts = linkedMapOf<String, Any>()
        private val removals = mutableListOf<String>()

        private fun put(key: String?, value: Any?): SharedPreferences.Editor {
            if (key == null) return this
            if (value == null) removals.add(key) else puts[key] = value
            return this
        }

        override fun putString(key: String?, value: String?) = put(key, value)
        override fun putStringSet(key: String?, values: MutableSet<String>?) = put(key, values)
        override fun putInt(key: String?, value: Int) = put(key, value)
        override fun putLong(key: String?, value: Long) = put(key, value)
        override fun putFloat(key: String?, value: Float) = put(key, value)
        override fun putBoolean(key: String?, value: Boolean) = put(key, value)
        override fun remove(key: String?): SharedPreferences.Editor {
            if (key != null) removals.add(key)
            return this
        }
        override fun clear(): SharedPreferences.Editor {
            target.clear()
            return this
        }
        override fun commit(): Boolean {
            apply()
            return true
        }
        override fun apply() {
            removals.forEach { target.remove(it) }
            target.putAll(puts)
        }
    }

    private val prefs = MemoryPrefs()
    private val start = 1_800_000_000_000L

    private fun poll_day(token: String, from_ms: Long, network: () -> Unit): Int {
        var polls = 0
        var now = from_ms
        while (now < from_ms + DeadSessionGate.RECHECK_MS) {
            if (!DeadSessionGate.is_paused(prefs, token, now)) {
                polls += 1
                network()
            }
            now += 15L * 60L * 1000L
        }
        return polls
    }

    @Test
    fun a_confirmed_dead_session_stops_background_polling_until_the_daily_recheck() = runBlocking {
        val dead = DeadSessionGate.confirm_dead(
            refresh = { RefreshOutcome.AuthFailed },
            me = { throw ApiError.UnauthorizedError },
        )
        assertTrue(dead)
        DeadSessionGate.mark_dead(prefs, "refresh-a", start)

        var requests = 0
        assertEquals(0, poll_day("refresh-a", start + 1, network = { requests += 1 }))
        assertEquals(0, requests)

        assertFalse(DeadSessionGate.is_paused(prefs, "refresh-a", start + DeadSessionGate.RECHECK_MS))
        assertFalse(DeadSessionGate.is_paused(prefs, "refresh-b", start + 1))
    }

    @Test
    fun a_temporary_refresh_failure_or_a_working_session_is_never_marked_dead() = runBlocking {
        assertFalse(
            DeadSessionGate.confirm_dead(
                refresh = { RefreshOutcome.Transient },
                me = { throw ApiError.UnauthorizedError },
            ),
        )
        assertFalse(
            DeadSessionGate.confirm_dead(
                refresh = { RefreshOutcome.AuthFailed },
                me = { },
            ),
        )
        assertFalse(
            DeadSessionGate.confirm_dead(
                refresh = { RefreshOutcome.AuthFailed },
                me = { throw ApiError.NetworkError },
            ),
        )
        assertFalse(DeadSessionGate.is_paused(prefs, "refresh-a", start))
    }
}

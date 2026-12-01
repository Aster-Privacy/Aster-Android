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

import org.astermail.android.api.ratchet.RatchetIdentityHistoryEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SenderKeyRetirementTest {
    private val old_key = "b2xkLWtleQ=="
    private val new_key = "bmV3LWtleQ=="
    private val newer_key = "bmV3ZXIta2V5"
    private val grace = SenderKeyRetirement.RETIREMENT_GRACE_US

    private val old_last = 1_790_000_000_000_000L
    private val new_first = old_last + 7_200_000_000L

    private fun at(epoch_us: Long): String =
        java.time.Instant.ofEpochSecond(epoch_us / 1_000_000L, (epoch_us % 1_000_000L) * 1_000L)
            .atOffset(java.time.ZoneOffset.UTC)
            .toString()

    private val history = listOf(
        RatchetIdentityHistoryEntry(newer_key, at(new_first + 86_400_000_000L), at(new_first + 90_000_000_000L)),
        RatchetIdentityHistoryEntry(new_key, at(new_first), at(new_first + 86_400_000_000L)),
        RatchetIdentityHistoryEntry(old_key, at(old_last - 86_400_000_000L), at(old_last)),
    )

    @Test
    fun `server timestamps parse with either offset form and keep microseconds`() {
        assertEquals(1_790_000_000_123_456L, SenderKeyRetirement.published_at_us("2026-09-21T14:13:20.123456+00:00"))
        assertEquals(1_790_000_000_123_456L, SenderKeyRetirement.published_at_us("2026-09-21T14:13:20.123456Z"))
        assertEquals(1_790_000_000_000_000L, SenderKeyRetirement.published_at_us("2026-09-21T16:13:20+02:00"))
        assertNull(SenderKeyRetirement.published_at_us("yesterday"))
        assertNull(SenderKeyRetirement.published_at_us(""))
        assertNull(SenderKeyRetirement.published_at_us(null))
    }

    @Test
    fun `a key retires when its next successor is first published`() {
        assertEquals(new_first, SenderKeyRetirement.retired_at_us(old_key, history))
        assertEquals(new_first + 86_400_000_000L, SenderKeyRetirement.retired_at_us(new_key, history))
    }

    @Test
    fun `a key with no later successor retires at its last publication`() {
        val alone = listOf(RatchetIdentityHistoryEntry(old_key, at(old_last - 1L), at(old_last)))

        assertEquals(old_last, SenderKeyRetirement.retired_at_us(old_key, alone))
    }

    @Test
    fun `a history key confirms only until its retirement plus the grace`() {
        assertEquals(SenderKeyStanding.IN_WINDOW, SenderKeyRetirement.history_standing(old_key, history, old_last - 1L))
        assertEquals(SenderKeyStanding.IN_WINDOW, SenderKeyRetirement.history_standing(old_key, history, new_first + grace))
        assertEquals(SenderKeyStanding.RETIRED, SenderKeyRetirement.history_standing(old_key, history, new_first + grace + 1L))
    }

    @Test
    fun `a history key confirms only from its first publication minus the grace`() {
        val old_first = old_last - 86_400_000_000L

        assertEquals(SenderKeyStanding.IN_WINDOW, SenderKeyRetirement.history_standing(old_key, history, old_first - grace))
        assertEquals(SenderKeyStanding.RETIRED, SenderKeyRetirement.history_standing(old_key, history, old_first - grace - 1L))
        assertEquals(SenderKeyStanding.IN_WINDOW, SenderKeyRetirement.history_standing(old_key, history, old_first))
    }

    @Test
    fun `a key published more than once opens its window at its earliest first publication`() {
        val republished = history + RatchetIdentityHistoryEntry(old_key, at(old_last - 3_600_000_000L), at(old_last))
        val old_first = old_last - 86_400_000_000L

        assertEquals(SenderKeyStanding.IN_WINDOW, SenderKeyRetirement.history_standing(old_key, republished, old_first - grace))
        assertEquals(SenderKeyStanding.RETIRED, SenderKeyRetirement.history_standing(old_key, republished, old_first - grace - 1L))
    }

    @Test
    fun `an unreadable first publication of the key is undated`() {
        val unreadable = listOf(
            RatchetIdentityHistoryEntry(new_key, at(new_first), at(new_first + 86_400_000_000L)),
            RatchetIdentityHistoryEntry(old_key, "not a time", at(old_last)),
        )
        val missing = listOf(RatchetIdentityHistoryEntry(old_key, null, at(old_last)))
        val one_unreadable = history + RatchetIdentityHistoryEntry(old_key, "", at(old_last))

        assertEquals(SenderKeyStanding.UNDATED, SenderKeyRetirement.history_standing(old_key, unreadable, old_last))
        assertEquals(SenderKeyStanding.UNDATED, SenderKeyRetirement.history_standing(old_key, missing, old_last))
        assertEquals(SenderKeyStanding.UNDATED, SenderKeyRetirement.history_standing(old_key, one_unreadable, old_last))
    }

    @Test
    fun `an unreadable first publication of a successor is skipped`() {
        val unreadable_successor = listOf(
            RatchetIdentityHistoryEntry(new_key, "not a time", at(new_first + 86_400_000_000L)),
            RatchetIdentityHistoryEntry(old_key, at(old_last - 86_400_000_000L), at(old_last)),
        )

        assertEquals(old_last, SenderKeyRetirement.retired_at_us(old_key, unreadable_successor))
        assertEquals(SenderKeyStanding.IN_WINDOW, SenderKeyRetirement.history_standing(old_key, unreadable_successor, old_last + grace))
        assertEquals(SenderKeyStanding.RETIRED, SenderKeyRetirement.history_standing(old_key, unreadable_successor, old_last + grace + 1L))
    }

    @Test
    fun `a missing receive time or publication time is undated and never confirms`() {
        val undated = listOf(
            RatchetIdentityHistoryEntry(new_key, at(new_first), at(new_first)),
            RatchetIdentityHistoryEntry(old_key, at(old_last - 1L), null),
        )

        assertEquals(SenderKeyStanding.UNDATED, SenderKeyRetirement.history_standing(old_key, history, null))
        assertEquals(SenderKeyStanding.UNDATED, SenderKeyRetirement.history_standing(old_key, undated, old_last))
        assertEquals(false, SenderKeyRetirement.confirms(SenderKeyStanding.UNDATED))
        assertEquals(true, SenderKeyRetirement.is_retired(SenderKeyStanding.UNDATED))
    }

    @Test
    fun `a key the history does not list is unlisted`() {
        assertEquals(SenderKeyStanding.UNLISTED, SenderKeyRetirement.history_standing("b3RoZXI=", history, old_last))
        assertEquals(SenderKeyStanding.UNLISTED, SenderKeyRetirement.history_standing(old_key, emptyList(), old_last))
    }

    @Test
    fun `only the current key and an in-window history key confirm`() {
        assertEquals(
            listOf(SenderKeyStanding.CURRENT, SenderKeyStanding.IN_WINDOW),
            SenderKeyStanding.values().filter { SenderKeyRetirement.confirms(it) },
        )
        assertEquals(
            listOf(SenderKeyStanding.RETIRED, SenderKeyStanding.UNDATED),
            SenderKeyStanding.values().filter { SenderKeyRetirement.is_retired(it) },
        )
    }

    @Test
    fun `the current key retires mail received before its first publication minus the grace`() {
        val new_entry_first = new_first

        assertEquals(SenderKeyStanding.RETIRED, SenderKeyRetirement.current_standing(new_key, history, new_entry_first - grace - 1L))
        assertEquals(SenderKeyStanding.CURRENT, SenderKeyRetirement.current_standing(new_key, history, new_entry_first - grace))
        assertEquals(SenderKeyStanding.CURRENT, SenderKeyRetirement.current_standing(new_key, history, new_entry_first))
    }

    @Test
    fun `the current key stays current when the history does not date it`() {
        val unreadable = listOf(RatchetIdentityHistoryEntry(new_key, "yesterday", at(new_first)))

        assertEquals(SenderKeyStanding.CURRENT, SenderKeyRetirement.current_standing(new_key, emptyList(), 0L))
        assertEquals(SenderKeyStanding.CURRENT, SenderKeyRetirement.current_standing(new_key, unreadable, 0L))
        assertEquals(SenderKeyStanding.CURRENT, SenderKeyRetirement.current_standing("dW5saXN0ZWQ=", history, 0L))
    }
}

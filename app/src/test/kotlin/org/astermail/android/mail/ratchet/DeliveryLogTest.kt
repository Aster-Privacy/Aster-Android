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

import io.mockk.unmockkAll
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class DeliveryLogTest {
    @Before
    fun setup() {
        stub_android_base64()
    }

    @After
    fun teardown() {
        unmockkAll()
    }

    @Test
    fun `delivery keys match the web client`() {
        assertEquals("/zDrooa5w33gmhGDrvfCjg", DeliveryLog.key("AAECAwQFBgcICQoL", "c2VhbGVkIGJvZHkgYnl0ZXM="))
        assertEquals("JawhEbnuvu3Fden/hmSDvQ", DeliveryLog.item("msg_live"))
        assertEquals("7RkB8Rt6", DeliveryLog.sender_tag("BAcdefIdentityKey=="))
        assertEquals(DeliveryLog.UNATTRIBUTED, DeliveryLog.sender_tag(null))
    }

    @Test
    fun `a delivery without sealed bytes has no key`() {
        assertNull(DeliveryLog.key("", "c2VhbGVkIGJvZHkgYnl0ZXM="))
        assertNull(DeliveryLog.key("AAECAwQFBgcICQoL", null))
    }

    @Test
    fun `entries pack in the web layout`() {
        val entry = DeliveryEntry("/zDrooa5w33gmhGDrvfCjg", "JawhEbnuvu3Fden/hmSDvQ", "7RkB8Rt6", 1765000000)
        val packed = DeliveryLog.pack(entry)

        assertEquals("/zDrooa5w33gmhGDrvfCjgJawhEbnuvu3Fden/hmSDvQ7RkB8Rt61fCyD0", packed)
        assertEquals(entry, DeliveryLog.unpack(packed))
        assertNull(DeliveryLog.unpack(packed.dropLast(1)))
    }

    @Test
    fun `the same sealed bytes under another item read as a repeat`() {
        val entries = DeliveryLog.read(null)
        val key = DeliveryLog.key("AAECAwQFBgcICQoL", "c2VhbGVkIGJvZHkgYnl0ZXM=")!!

        assertEquals(DeliveryVerdict.FIRST, DeliveryLog.judge(entries, key, DeliveryLog.item("a"), "7RkB8Rt6", 10, true).verdict)
        val stored = DeliveryLog.read(DeliveryLog.write(entries))
        assertEquals(DeliveryVerdict.SAME_ITEM, DeliveryLog.judge(stored, key, DeliveryLog.item("a"), "7RkB8Rt6", 20, true).verdict)
        assertEquals(DeliveryVerdict.REPEAT, DeliveryLog.judge(stored, key, DeliveryLog.item("b"), "7RkB8Rt6", 20, false).verdict)
    }

    @Test
    fun `a lookup without recording leaves the log untouched`() {
        val entries = DeliveryLog.read(null)
        val judged = DeliveryLog.judge(entries, "k".repeat(22), "m".repeat(22), "s".repeat(8), 10, false)

        assertEquals(DeliveryVerdict.FIRST, judged.verdict)
        assertTrue(entries.isEmpty())
    }

    @Test
    fun `the earliest record of a delivery wins`() {
        val entries = DeliveryLog.read(null)
        DeliveryLog.settle(entries, DeliveryEntry("k".repeat(22), "b".repeat(22), "s".repeat(8), 20))
        DeliveryLog.settle(entries, DeliveryEntry("k".repeat(22), "a".repeat(22), "s".repeat(8), 30))
        DeliveryLog.settle(entries, DeliveryEntry("k".repeat(22), "c".repeat(22), "s".repeat(8), 10))

        assertEquals("c".repeat(22), entries["k".repeat(22)]!!.m)
    }

    @Test
    fun `one sender flooding the log only pushes out its own entries`() {
        val entries = DeliveryLog.read(null)
        val target = (0 until 20).map { index -> DeliveryLog.item("target_$index").take(22) }
        target.forEachIndexed { index, key ->
            DeliveryLog.settle(entries, DeliveryEntry(key, DeliveryLog.item("o$index"), "targetAA", index.toLong()))
        }
        val flood = (0 until DeliveryLog.LOCAL_LIMIT).map { index -> DeliveryLog.item("flood_$index").take(22) }
        flood.forEachIndexed { index, key ->
            DeliveryLog.settle(entries, DeliveryEntry(key, DeliveryLog.item("n$index"), "floodAAA", 1000L + index))
        }

        val kept = DeliveryLog.read(DeliveryLog.write(entries))

        assertTrue(target.all { it in kept })
        assertEquals(DeliveryLog.LOCAL_LIMIT / 8, kept.values.count { it.s == "floodAAA" })
        assertTrue(flood.last() in kept)
    }

    @Test
    fun `a log under its limit keeps every entry from one sender`() {
        val entries = DeliveryLog.read(null)
        val target = DeliveryLog.item("target").take(22)
        DeliveryLog.settle(entries, DeliveryEntry(target, DeliveryLog.item("first"), "claimedA", 1L))
        repeat(DeliveryLog.LOCAL_LIMIT / 8) { index ->
            DeliveryLog.settle(entries, DeliveryEntry(DeliveryLog.item("copy_$index").take(22), DeliveryLog.item("c$index"), "claimedA", 100L + index))
        }

        val kept = DeliveryLog.read(DeliveryLog.write(entries))

        assertTrue(target in kept)
        assertEquals(DeliveryLog.LOCAL_LIMIT / 8 + 1, kept.size)
    }

    @Test
    fun `a full log keeps each senders newest entries`() {
        val entries = DeliveryLog.read(null)
        repeat(3) { index ->
            DeliveryLog.settle(entries, DeliveryEntry(DeliveryLog.item("target_$index"), DeliveryLog.item("t$index"), "targetAA", index.toLong()))
        }
        repeat(3) { sender ->
            repeat(4) { index ->
                DeliveryLog.settle(
                    entries,
                    DeliveryEntry(DeliveryLog.item("flood_${sender}_$index"), DeliveryLog.item("f${sender}_$index"), "f" + sender.toString().padStart(7, '0'), 100L + sender * 10 + index),
                )
            }
        }

        val kept = DeliveryLog.cap(entries, 10, sender_limit = 4, floor = 2)

        assertEquals(10, kept.size)
        assertEquals(listOf(1L, 2L), kept.filter { it.s == "targetAA" }.map { it.t }.sorted())
    }

    @Test
    fun `many sender tags cannot push out a newer sender`() {
        val entries = DeliveryLog.read(null)
        repeat(20) { index ->
            val tag = "a" + index.toString().padStart(7, '0')
            DeliveryLog.settle(entries, DeliveryEntry(DeliveryLog.item("many_$index"), DeliveryLog.item("x$index"), tag, index.toLong()))
        }
        val target = (0 until 5).map { index -> DeliveryLog.item("target_$index") }
        target.forEachIndexed { index, key ->
            DeliveryLog.settle(entries, DeliveryEntry(key, DeliveryLog.item("t$index"), "zzzzzzzz", 100L + index))
        }

        val kept = DeliveryLog.cap(entries, 10, sender_limit = 10)

        assertEquals(10, kept.size)
        assertTrue(target.all { key -> kept.any { it.k == key } })
        assertTrue(kept.filter { it.s != "zzzzzzzz" }.all { it.t >= 15 })
    }
}

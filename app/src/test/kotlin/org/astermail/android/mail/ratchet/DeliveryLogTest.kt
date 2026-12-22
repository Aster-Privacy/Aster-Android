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

import org.junit.Assert.assertNotEquals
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
        assertEquals(DeliveryLog.LOCAL_LIMIT - target.size, kept.values.count { it.s == "floodAAA" })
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
    fun `a full log drops only the overflow from the oldest entries of the largest group`() {
        val entries = DeliveryLog.read(null)
        repeat(6) { index ->
            DeliveryLog.settle(entries, DeliveryEntry(DeliveryLog.item("large_$index"), DeliveryLog.item("l$index"), "largeAAA", index.toLong()))
        }
        repeat(5) { index ->
            DeliveryLog.settle(entries, DeliveryEntry(DeliveryLog.item("small_$index"), DeliveryLog.item("s$index"), "smallAAA", 10L + index))
        }

        val kept = DeliveryLog.cap(entries, 10)

        assertEquals(10, kept.size)
        assertEquals((1L..5L).toList(), kept.filter { it.s == "largeAAA" }.map { it.t }.sorted())
        assertEquals(5, kept.count { it.s == "smallAAA" })
    }

    @Test
    fun `a full log keeps a sender's delivery when another group floods it`() {
        val entries = DeliveryLog.read(null)
        repeat(DeliveryLog.LOCAL_LIMIT) { index ->
            val tag = DeliveryLog.sender_tag("held_${index % 64}")
            DeliveryLog.settle(entries, DeliveryEntry(DeliveryLog.item("held_$index").take(22), DeliveryLog.item("h$index"), tag, index.toLong()))
        }
        val stored = DeliveryLog.read(DeliveryLog.write(entries))
        assertEquals(DeliveryLog.LOCAL_LIMIT, stored.size)
        val target = DeliveryLog.item("target").take(22)
        DeliveryLog.settle(stored, DeliveryEntry(target, DeliveryLog.item("first"), DeliveryLog.group_tag(null, "Sender@Example.org"), 10_000L))
        repeat(DeliveryLog.LOCAL_LIMIT / 8) { index ->
            DeliveryLog.settle(stored, DeliveryEntry(DeliveryLog.item("copy_$index").take(22), DeliveryLog.item("c$index"), DeliveryLog.group_tag(null, "other@example.org"), 10_001L + index))
        }

        val kept = DeliveryLog.read(DeliveryLog.write(stored))

        assertTrue(target in kept)
        assertEquals(DeliveryLog.LOCAL_LIMIT, kept.size)
        assertEquals(DeliveryLog.group_tag(null, "sender@example.org"), DeliveryLog.group_tag(null, " SENDER@example.org "))
        assertTrue(DeliveryLog.group_tag("pinned", "sender@example.org") != DeliveryLog.group_tag(null, "sender@example.org"))
    }

    @Test
    fun `many sender groups still keep the newest entries of each sender`() {
        val entries = DeliveryLog.read(null)
        repeat(20) { index ->
            val tag = "a" + index.toString().padStart(7, '0')
            DeliveryLog.settle(entries, DeliveryEntry(DeliveryLog.item("many_$index"), DeliveryLog.item("x$index"), tag, index.toLong()))
        }
        val target = (0 until 5).map { index -> DeliveryLog.item("target_$index") }
        target.forEachIndexed { index, key ->
            DeliveryLog.settle(entries, DeliveryEntry(key, DeliveryLog.item("t$index"), "zzzzzzzz", 100L + index))
        }

        val kept = DeliveryLog.cap(entries, 10)

        assertEquals(10, kept.size)
        assertTrue(kept.any { it.k == target.last() })
        assertTrue(kept.filter { it.s != "zzzzzzzz" }.all { it.t >= 11 })
    }

    private val identity = "BGsX0fLhLEJH+Lzm5WOkQPJ3A32BLeszoPShOUXYmMKWT+NC4v4af5uO5+tKfA+eFivOM1drMV7Oy7ZAaDe/UfU="
    private val header_point = "BHzyexiNA09+ilI4AwS1GsPAiWnid/IbNaYLSPxHZpl4B3dVENuO0EApPZrGn3Qw27p9reY86YIpngS3nSJ4c9E="
    private val nonce = "AAECAwQFBgcICQoL"

    @Test
    fun `positions match the web client`() {
        assertEquals("LIZkcw6ZQlsiAJ3wjwY5pw", DeliveryLog.position(identity, header_point, 7, nonce))
        assertNotEquals("LIZkcw6ZQlsiAJ3wjwY5pw", DeliveryLog.position(identity, header_point, 8, nonce))
    }

    @Test
    fun `both spellings of a point share one position`() {
        val other = java.util.Base64.getDecoder().decode(header_point)
        for (index in 33 until 65) other[index] = (other[index].toInt() xor 0x55).toByte()

        assertEquals(
            DeliveryLog.position(identity, header_point, 7, nonce),
            DeliveryLog.position(identity, java.util.Base64.getEncoder().encodeToString(other), 7, nonce),
        )
    }

    @Test
    fun `a malformed point or nonce has no position`() {
        val point = java.util.Base64.getDecoder().decode(identity)
        val short = java.util.Base64.getEncoder().encodeToString(point.copyOf(64))
        val compressed = java.util.Base64.getEncoder().encodeToString(point.copyOf().also { it[0] = 2 })

        assertNull(DeliveryLog.position(short, header_point, 7, nonce))
        assertNull(DeliveryLog.position(identity, compressed, 7, nonce))
        assertNull(DeliveryLog.position(identity, header_point, 7, "AAEC"))
        assertNull(DeliveryLog.position(identity, "%%%", 7, nonce))
        assertNull(DeliveryLog.position(null, header_point, 7, nonce))
        assertNull(DeliveryLog.position(identity, header_point, -1, nonce))
    }

    @Test
    fun `a held position decides for other bytes and fills in the new key`() {
        val entries = DeliveryLog.read(null)
        val position = DeliveryLog.position(identity, header_point, 7, nonce)!!
        val first_key = "k".repeat(22)
        val second_key = "j".repeat(22)
        val first_item = DeliveryLog.item("a")
        val second_item = DeliveryLog.item("b")
        val tag = "s".repeat(8)

        assertEquals(DeliveryVerdict.FIRST, DeliveryLog.judge(entries, first_key, first_item, tag, 10, true, position).verdict)
        assertEquals(DeliveryVerdict.SAME_ITEM, DeliveryLog.judge(entries, first_key, first_item, tag, 11, true, position).verdict)
        assertEquals(DeliveryVerdict.REPEAT, DeliveryLog.judge(entries, second_key, second_item, tag, 20, true, position).verdict)
        assertEquals(DeliveryEntry(second_key, first_item, tag, 10), entries[second_key])
        assertEquals(DeliveryVerdict.REPEAT, DeliveryLog.judge(entries, second_key, second_item, tag, 30, false).verdict)
    }

    @Test
    fun `a claim without the key stores the position only`() {
        val entries = DeliveryLog.read(null)
        val position = DeliveryLog.position(identity, header_point, 7, nonce)!!
        val key = "k".repeat(22)
        val tag = "s".repeat(8)

        val judged = DeliveryLog.judge(entries, key, DeliveryLog.item("a"), tag, 10, true, position, claims_key = false)

        assertEquals(DeliveryVerdict.FIRST, judged.verdict)
        assertEquals(setOf(position), entries.keys.toSet())
        assertEquals(
            DeliveryVerdict.REPEAT,
            DeliveryLog.judge(entries, key, DeliveryLog.item("b"), tag, 20, true, position, claims_key = false).verdict,
        )
        assertEquals(setOf(position), entries.keys.toSet())
    }

    @Test
    fun `an entry written before positions gains one for the same item`() {
        val entries = DeliveryLog.read(null)
        val key = "k".repeat(22)
        val item = DeliveryLog.item("a")
        val position = DeliveryLog.position(identity, header_point, 7, nonce)!!
        DeliveryLog.judge(entries, key, item, "s".repeat(8), 10, true)

        assertEquals(DeliveryVerdict.SAME_ITEM, DeliveryLog.judge(entries, key, item, "s".repeat(8), 20, true, position).verdict)
        assertEquals(DeliveryEntry(position, item, "s".repeat(8), 10), entries[position])
    }
}

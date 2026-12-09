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

package org.astermail.android.mail

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class AttachmentKeyRecoveryTest {

    private fun read_key(store: MutableMap<String, ByteArray>, mail_item_id: String): ByteArray =
        store[mail_item_id] ?: throw AttachmentKeyUnavailableException()

    @Test
    fun a_missing_key_is_restored_by_reopening_the_message() = runBlocking {
        val store = mutableMapOf<String, ByteArray>()
        val reopened = mutableListOf<String>()
        val result = with_attachment_key_recovery(
            "item-7",
            rehydrate = { id ->
                reopened += id
                store[id] = byteArrayOf(7)
            },
        ) { read_key(store, "item-7") }
        assertArrayEquals(byteArrayOf(7), result)
        assertEquals(listOf("item-7"), reopened)
    }

    @Test
    fun a_present_key_does_not_reopen_the_message() = runBlocking {
        val store = mutableMapOf("item-7" to byteArrayOf(1))
        val reopened = mutableListOf<String>()
        with_attachment_key_recovery("item-7", rehydrate = { reopened += it }) { read_key(store, "item-7") }
        assertEquals(emptyList<String>(), reopened)
    }

    @Test
    fun a_key_that_stays_missing_reopens_once_and_fails() {
        val reopened = mutableListOf<String>()
        assertThrows(AttachmentKeyUnavailableException::class.java) {
            runBlocking {
                with_attachment_key_recovery("item-7", rehydrate = { reopened += it }) {
                    read_key(mutableMapOf(), "item-7")
                }
            }
        }
        assertEquals(listOf("item-7"), reopened)
    }

    @Test
    fun other_failures_are_not_retried() {
        val reopened = mutableListOf<String>()
        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                with_attachment_key_recovery("item-7", rehydrate = { reopened += it }) {
                    throw IllegalStateException("bad nonce")
                }
            }
        }
        assertEquals(emptyList<String>(), reopened)
    }
}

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

import android.content.Context
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.astermail.android.storage.actions.PendingMailActionDao
import org.astermail.android.storage.actions.PendingMailActionEntity
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PendingDraftRowsTest {
    private val server_id = "11111111-2222-3333-4444-555555555555"

    @Test
    fun a_queued_row_under_a_local_key_is_found_by_its_server_id(): Unit = runBlocking {
        val rows = mutableListOf<PendingMailActionEntity>()
        val dao: PendingMailActionDao = mockk(relaxed = true)
        coEvery { dao.get_all() } answers { rows.toList() }
        coEvery { dao.replace_rows(any(), any()) } answers {
            rows.add(secondArg<PendingMailActionEntity>().copy(id = 1L))
            1L
        }
        coEvery { dao.delete_by_id(any()) } answers {
            val id = firstArg<Long>()
            rows.removeAll { it.id == id }
            Unit
        }
        val context: Context = mockk(relaxed = true)
        val queue = PendingMailActionQueue(dagger.Lazy { dao }, context)
        queue.await_loaded()
        runCatching {
            queue.replace_draft("account", "local-draft", PendingActionPayload(ids = listOf(server_id), key = "local-draft"))
        }

        assertTrue(queue.has_queued_draft(server_id))
        assertTrue(queue.remove_drafts(server_id))
        assertFalse(queue.has_queued_draft("local-draft"))
    }
}

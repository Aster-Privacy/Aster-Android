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

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.astermail.android.api.mail.ThreadMessageItem
import org.astermail.android.api.network.low_network_state
import org.astermail.android.storage.SessionKeyStore
import org.astermail.android.storage.search.MessageBodyDao
import org.astermail.android.storage.search.ThreadSnapshotDao
import org.astermail.android.storage.search.ThreadSnapshotEntity
import org.astermail.android.storage.search.ThreadSnapshotStamp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ThreadCacheOwnerTest {

    private class FakeThreadSnapshotDao : ThreadSnapshotDao {
        val rows = java.util.concurrent.ConcurrentHashMap<String, ThreadSnapshotEntity>()
        override suspend fun get(thread_token: String): ThreadSnapshotEntity? = rows[thread_token]
        override suspend fun stamps(thread_tokens: List<String>): List<ThreadSnapshotStamp> =
            thread_tokens.mapNotNull { token -> rows[token]?.let { ThreadSnapshotStamp(it.thread_token, it.cached_at) } }
        override suspend fun upsert(row: ThreadSnapshotEntity) { rows[row.thread_token] = row }
        override suspend fun delete(thread_token: String) { rows.remove(thread_token) }
        override suspend fun clear_all() { rows.clear() }
        override suspend fun trim_to(keep: Int) = Unit
    }

    @Volatile
    private var active_user = "user_a"

    @Volatile
    private var active_epoch = 1L

    private lateinit var body_dao: MessageBodyDao
    private lateinit var dao: FakeThreadSnapshotDao
    private lateinit var repo: MailRepository

    @Before
    fun setup() {
        low_network_state.reset()
        body_dao = mockk(relaxed = true)
        dao = FakeThreadSnapshotDao()
        val session_key_store = mockk<SessionKeyStore>(relaxed = true)
        every { session_key_store.get_user_id() } answers { active_user }
        every { session_key_store.account_session_epoch() } answers { active_epoch }
        repo = MailRepository(
            mail_api = mockk(relaxed = true),
            send_api = mockk(relaxed = true),
            snooze_api = mockk(relaxed = true),
            labels_api = mockk(relaxed = true),
            keys_api = mockk(relaxed = true),
            session_key_store = session_key_store,
            scheduled_api = mockk(relaxed = true),
            ratchet_decryptor = mockk(relaxed = true),
            ratchet_encryptor = mockk(relaxed = true),
            ratchet_plaintext_cache = mockk(relaxed = true),
            system_folder_bootstrap = mockk(relaxed = true),
            pending_send_dao_provider = dagger.Lazy { mockk(relaxed = true) },
            message_body_dao_provider = dagger.Lazy { body_dao },
            thread_snapshot_dao_provider = dagger.Lazy { dao },
            context = mockk(relaxed = true),
            auth_repository = dagger.Lazy { mockk(relaxed = true) },
        )
    }

    private fun message(id: String) = ThreadMessageDecrypted(
        id = id,
        sender_name = "Sender",
        sender_email = "sender@astermail.org",
        to_label = "me",
        timestamp = "2026-04-26T10:00:00Z",
        body_text = "body $id",
        body_html = "<p>body $id</p>",
        is_encrypted = true,
        is_read = true,
        raw_item = ThreadMessageItem(id = id),
    )

    @Test
    fun `opened thread is kept while the account stays the same`() = runTest {
        repo.persist_opened_thread("t_one", listOf(message("m_one")))

        assertEquals(setOf("t_one"), dao.rows.keys.toSet())
        coVerify(exactly = 1) { body_dao.upsert_all(any()) }
        coVerify(exactly = 0) { body_dao.clear_all() }
    }

    @Test
    fun `opened thread is dropped when the account changes during the save`() = runTest {
        coEvery { body_dao.upsert_all(any()) } coAnswers {
            active_user = "user_b"
            active_epoch = 2L
        }

        repo.persist_opened_thread("t_one", listOf(message("m_one")))

        assertTrue(dao.rows.isEmpty())
        coVerify(exactly = 1) { body_dao.clear_all() }
    }
}

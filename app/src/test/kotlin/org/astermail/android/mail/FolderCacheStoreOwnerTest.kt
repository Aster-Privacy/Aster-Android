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

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.astermail.android.storage.SecurePrefs
import org.astermail.android.storage.search.AsterDatabase
import org.astermail.android.storage.search.FolderRowDao
import org.astermail.android.storage.search.FolderRowEntity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private class MemoryFolderRowDao : FolderRowDao {
    val stored = mutableListOf<FolderRowEntity>()

    override suspend fun rows_for_folder(folder: String, limit: Int) =
        stored.filter { it.folder == folder }.sortedBy { it.position }.take(limit)

    override suspend fun count_for_folder(folder: String) = stored.count { it.folder == folder }

    override suspend fun cached_folders() = stored.map { it.folder }.distinct()

    override suspend fun ids_for_folder(folder: String) = stored.filter { it.folder == folder }.map { it.id }

    override suspend fun insert_all(rows: List<FolderRowEntity>) {
        rows.forEach { row -> stored.removeAll { it.folder == row.folder && it.id == row.id } }
        stored.addAll(rows)
    }

    override suspend fun clear_folder(folder: String) {
        stored.removeAll { it.folder == folder }
    }

    override suspend fun remove_from_folder(folder: String, ids: List<String>) {
        stored.removeAll { it.folder == folder && it.id in ids }
    }

    override suspend fun remove_items(ids: List<String>) {
        stored.removeAll { it.id in ids }
    }

    override suspend fun clear_all() = stored.clear()
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class FolderCacheStoreOwnerTest {

    private val dao = MemoryFolderRowDao()
    private lateinit var store: FolderCacheStore

    @Before
    fun set_up() {
        val database = mockk<AsterDatabase>()
        every { database.folder_row_dao() } returns dao
        org.astermail.android.di.database_open_gate.opened = true
        set_storage_ready(true)
        store = FolderCacheStore({ database }, ApplicationProvider.getApplicationContext())
    }

    @After
    fun tear_down() {
        org.astermail.android.di.database_open_gate.opened = false
        set_storage_ready(false)
    }

    @Suppress("UNCHECKED_CAST")
    private fun set_storage_ready(ready: Boolean) {
        val field = SecurePrefs::class.java.getDeclaredField("_warm_complete").apply { isAccessible = true }
        (field.get(SecurePrefs) as MutableStateFlow<Boolean>).value = ready
    }

    private fun item(id: String) = InboxItem(
        id = id,
        thread_token = null,
        thread_message_count = 1,
        sender_name = "Sender",
        sender_email = "sender@example.com",
        subject = "Subject $id",
        preview = "Preview",
        timestamp = "2026-04-26T10:00:00Z",
        is_read = false,
        is_starred = false,
        is_encrypted = true,
        has_attachments = false,
        is_trashed = false,
        is_archived = false,
        is_spam = false,
        labels = emptyList(),
        raw_item = mockk(relaxed = true),
    )

    @Test
    fun saved_rows_return_only_to_their_account() = runTest {
        store.save("inbox", listOf(item("a1")), 1L, "account_a")
        assertEquals(listOf("a1"), store.rows("inbox", "ACCOUNT_A").map { it.id })
        assertEquals(emptyList<String>(), store.rows("inbox", "account_b").map { it.id })
        assertEquals(emptyList<String>(), store.rows("inbox", null).map { it.id })
    }

    @Test
    fun a_late_save_from_the_previous_account_never_reaches_the_new_one() = runTest {
        store.save("inbox", listOf(item("b1")), 1L, "account_b")
        store.save("inbox", listOf(item("a1")), 2L, "account_a")
        assertEquals(emptyList<String>(), store.rows("inbox", "account_b").map { it.id })
    }

    @Test
    fun every_folder_is_emptied_when_another_account_saves() = runTest {
        store.save("sent", listOf(item("a1")), 1L, "account_a")
        store.save("inbox", listOf(item("b1")), 2L, "account_b")
        assertEquals(listOf("b1"), dao.stored.map { it.id })
        assertEquals(emptyList<String>(), store.rows("sent", "account_b").map { it.id })
    }

    @Test
    fun rows_saved_before_owners_were_recorded_are_not_shown() = runTest {
        store.save("inbox", listOf(item("a1")), 1L, "account_a")
        val context = ApplicationProvider.getApplicationContext<Application>()
        context.getSharedPreferences("aster_folder_cache_meta", 0).edit().clear().commit()
        assertEquals(emptyList<String>(), store.rows("inbox", "account_a").map { it.id })
    }

    @Test
    fun rows_read_ahead_for_one_account_are_not_shown_to_another() = runTest {
        store.save("inbox", listOf(item("a1")), 1L, "account_a")
        store.prefetch("inbox")
        assertEquals(emptyList<String>(), store.rows("inbox", "account_b").map { it.id })
    }
}

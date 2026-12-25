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

package org.astermail.android.subscriptions

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.mockk.every
import io.mockk.mockk
import java.io.File
import kotlinx.coroutines.runBlocking
import org.astermail.android.di.StorageModule
import org.astermail.android.storage.SessionKeyStore
import org.astermail.android.ui.mail.UnsubscribeInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class UnsubscribeInfoCacheTest {

    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val dao = memory_unsubscribe_info_dao()
    private var active_account: String? = "first"
    private val session_key_store = mockk<SessionKeyStore>(relaxed = true) {
        every { get_user_id() } answers { active_account }
    }
    private val unsubscribed_store = mockk<UnsubscribedSendersStore>(relaxed = true) {
        every { token_for(any()) } answers { "token:" + firstArg<String>().hashCode() }
    }
    private val cache = UnsubscribeInfoCache(dagger.Lazy { dao }, unsubscribed_store, session_key_store)
    private val link = "https://lists.example.invalid/leave?id=sample"
    private val info = UnsubscribeInfo(has_unsubscribe = true, unsubscribe_link = link, method = "link")

    private fun prefs_dir() = File(context.dataDir, "shared_prefs")

    @Test
    fun links_are_stored_only_in_the_database() = runBlocking {
        assertTrue(cache.put_all("first", mapOf("news@example.invalid" to info)))
        cache.mark_primed("first")

        assertEquals(link, cache.get("news@example.invalid")?.unsubscribe_link)
        assertTrue(cache.is_primed())
        assertEquals(2, dao.all().size)
        assertTrue(context.getSharedPreferences(RETIRED_INFO_PREFS_FILE, Context.MODE_PRIVATE).all.isEmpty())
        val files = prefs_dir().listFiles().orEmpty()
        assertTrue(files.none { it.readText().contains("lists.example.invalid") })
    }

    @Test
    fun each_account_reads_only_its_own_links() = runBlocking {
        cache.put_all("first", mapOf("news@example.invalid" to info))
        cache.mark_primed("first")

        active_account = "second"

        assertNull(cache.get("news@example.invalid"))
        assertFalse(cache.is_primed())
    }

    @Test
    fun reading_several_senders_returns_only_the_known_ones_of_that_account() = runBlocking {
        cache.put_all("first", mapOf("news@example.invalid" to info))
        val senders = listOf("news@example.invalid", "other@example.invalid", "blank")

        assertEquals(setOf("news@example.invalid"), cache.get_all("first", senders).keys)
        assertEquals(link, cache.get_all("first", senders)["news@example.invalid"]?.unsubscribe_link)
        assertTrue(cache.get_all("second", senders).isEmpty())
        active_account = "second"
        assertTrue(cache.get_all("first", senders).isEmpty())
    }

    @Test
    fun a_scan_that_ends_after_sign_out_stores_nothing() = runBlocking {
        active_account = null
        assertFalse(cache.put_all("first", mapOf("news@example.invalid" to info)))
        cache.mark_primed("first")
        assertTrue(dao.all().isEmpty())

        active_account = "first"
        dao.after_write = { active_account = null }
        assertFalse(cache.put_all("first", mapOf("news@example.invalid" to info)))
        assertTrue(dao.all().isEmpty())
    }

    @Test
    fun a_better_link_replaces_a_weaker_one_and_not_the_reverse() = runBlocking {
        val stronger = info.copy(method = "one-click")
        cache.put_all("first", mapOf("news@example.invalid" to stronger))
        cache.put_all("first", mapOf("news@example.invalid" to info))
        assertEquals("one-click", cache.get("news@example.invalid")?.method)
    }

    @Test
    fun the_retired_preferences_file_is_deleted_at_startup_cleanup() {
        context.getSharedPreferences(RETIRED_INFO_PREFS_FILE, Context.MODE_PRIVATE)
            .edit().putString("info_sample", link).commit()
        val file = File(prefs_dir(), "$RETIRED_INFO_PREFS_FILE.xml")
        assertTrue(file.exists())

        StorageModule.delete_retired_prefs(context)

        assertFalse(file.exists())
        assertTrue(context.getSharedPreferences(RETIRED_INFO_PREFS_FILE, Context.MODE_PRIVATE).all.isEmpty())
    }
}

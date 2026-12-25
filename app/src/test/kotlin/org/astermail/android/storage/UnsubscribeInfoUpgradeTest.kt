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

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.astermail.android.storage.contacts.ContactCacheEntity
import org.astermail.android.storage.search.AsterDatabase
import org.astermail.android.storage.subscriptions.UnsubscribeInfoEntity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val upgrade_database = "unsubscribe_info_upgrade.db"

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class UnsubscribeInfoUpgradeTest {

    private val context: Application = ApplicationProvider.getApplicationContext()

    private fun open() = Room.databaseBuilder(context, AsterDatabase::class.java, upgrade_database)
        .addMigrations(*AsterDatabase.all_migrations)
        .allowMainThreadQueries()
        .build()

    @After
    fun remove_database() {
        context.deleteDatabase(upgrade_database)
    }

    @Test
    fun a_version_27_database_opens_with_its_rows_and_the_new_table() = runBlocking {
        val contact = ContactCacheEntity("first", "one", null, "sealed", "nonce", null, 1, null, null, 4L, 2L)
        open().run {
            contact_cache_dao().upsert(contact)
            openHelper.writableDatabase.execSQL("DROP TABLE unsubscribe_info_cache")
            openHelper.writableDatabase.version = 27
            close()
        }

        val upgraded = open()
        try {
            assertEquals(contact, upgraded.contact_cache_dao().get("first", "one"))
            assertEquals(28, upgraded.openHelper.writableDatabase.version)
            val row = UnsubscribeInfoEntity("first", "token", "payload")
            upgraded.unsubscribe_info_dao().upsert_all(listOf(row))
            assertEquals(row, upgraded.unsubscribe_info_dao().get("first", "token"))
        } finally {
            upgraded.close()
        }
    }
}

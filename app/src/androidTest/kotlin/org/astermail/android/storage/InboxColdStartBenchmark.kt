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

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.astermail.android.design.AsterTheme
import org.astermail.android.mail.InboxItem
import org.astermail.android.mail.folder_cache_row_limit
import org.astermail.android.mail.folder_cache_rows
import org.astermail.android.mail.to_inbox_item
import org.astermail.android.storage.search.AsterDatabase
import org.astermail.android.storage.search.DecryptedMailEntity
import org.astermail.android.ui.mail.EmailRow
import org.astermail.android.ui.mail.inbox_item_to_email
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val BENCH_DB = "inbox_cold_start_bench.db"
private const val BENCH_EMPTY_DB = "inbox_cold_start_bench_empty.db"
private const val BENCH_PLAIN_DB = "inbox_cold_start_bench_plain.db"
private const val BENCH_MESSAGES = 100_000
private const val BENCH_RUNS = 7
private const val BENCH_PAGE = 50
private const val BENCH_TAG = "inbox_bench"

@RunWith(AndroidJUnit4::class)
class InboxColdStartBenchmark {

    @get:Rule
    val compose = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val passphrase = ByteArray(32) { (it * 7 + 3).toByte() }

    @Before
    fun load_cipher() {
        System.loadLibrary("sqlcipher")
        listOf(BENCH_DB, BENCH_EMPTY_DB, BENCH_PLAIN_DB).forEach { context.deleteDatabase(it) }
    }

    @After
    fun remove_databases() {
        listOf(BENCH_DB, BENCH_EMPTY_DB, BENCH_PLAIN_DB).forEach { context.deleteDatabase(it) }
    }

    private fun build(name: String): AsterDatabase =
        Room.databaseBuilder(context, AsterDatabase::class.java, name)
            .openHelperFactory(net.zetetic.database.sqlcipher.SupportOpenHelperFactory(passphrase, null, false))
            .addMigrations(*AsterDatabase.all_migrations)
            .fallbackToDestructiveMigration()
            .build()

    private fun message(index: Int): DecryptedMailEntity {
        val minute = BENCH_MESSAGES - index
        val stamp = String.format(
            java.util.Locale.US,
            "2026-%02d-%02dT%02d:%02d:00Z",
            1 + (minute / 40_000) % 12,
            1 + (minute / 1_440) % 28,
            (minute / 60) % 24,
            minute % 60,
        )
        return DecryptedMailEntity(
            id = "m$index",
            thread_token = "t${index / 3}",
            thread_message_count = 1 + index % 3,
            sender_name = "Sender ${index % 500}",
            sender_email = "sender${index % 500}@example.com",
            subject = "Subject line for message $index about the quarterly plan",
            preview = "Preview text for message $index. ".repeat(4),
            timestamp = stamp,
            is_read = index % 4 != 0,
            is_starred = index % 50 == 0,
            is_encrypted = true,
            has_attachments = index % 9 == 0,
            is_trashed = index % 40 == 1,
            is_archived = index % 5 == 2,
            is_spam = index % 60 == 3,
            labels = if (index % 7 == 0) "label_a,label_b" else "",
            indexed_at = 1L,
        )
    }

    private fun seed(): List<InboxItem> = runBlocking {
        val db = build(BENCH_DB)
        db.openHelper.writableDatabase
        val dao = db.decrypted_mail_dao()
        var start = 0
        while (start < BENCH_MESSAGES) {
            val end = minOf(start + 2_000, BENCH_MESSAGES)
            dao.insert_all((start until end).map { message(it) })
            start = end
        }
        val inbox = (0 until folder_cache_row_limit * 2).map { message(it).to_inbox_item() }
        db.folder_row_dao().insert_all(folder_cache_rows("inbox", inbox, 1L))
        for (folder in listOf("sent", "archive", "starred", "label:a", "label:b")) {
            db.folder_row_dao().insert_all(folder_cache_rows(folder, inbox.reversed(), 1L))
        }
        assertEquals(BENCH_MESSAGES, dao.count())
        db.close()
        inbox
    }

    private fun plan(db: AsterDatabase, sql: String): String =
        db.openHelper.readableDatabase.query("EXPLAIN QUERY PLAN $sql").use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.getString(3)) }.joinToString(" | ")
        }

    private fun summary(label: String, values: List<Long>) {
        val sorted = values.sorted()
        Log.i(
            BENCH_TAG,
            "$label median=${sorted[sorted.size / 2]}ms worst=${sorted.last()}ms best=${sorted.first()}ms runs=$values",
        )
    }

    private fun open_empty_ms(plain: Boolean): Long {
        val name = if (plain) BENCH_PLAIN_DB else BENCH_EMPTY_DB
        val started = SystemClock.elapsedRealtime()
        if (plain) {
            val helper = FrameworkSQLiteOpenHelperFactory().create(
                SupportSQLiteOpenHelper.Configuration.builder(context)
                    .name(name)
                    .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                        override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) = Unit
                        override fun onUpgrade(
                            db: androidx.sqlite.db.SupportSQLiteDatabase,
                            old_version: Int,
                            new_version: Int,
                        ) = Unit
                    })
                    .build(),
            )
            helper.writableDatabase.query("SELECT 1").use { it.moveToFirst() }
            val elapsed = SystemClock.elapsedRealtime() - started
            helper.close()
            return elapsed
        }
        val db = build(name)
        db.openHelper.writableDatabase.query("SELECT 1").use { it.moveToFirst() }
        val elapsed = SystemClock.elapsedRealtime() - started
        db.close()
        return elapsed
    }

    @Test
    fun cold_inbox_load_with_one_hundred_thousand_messages() {
        seed()
        val run = mutableIntStateOf(-1)
        val shown = mutableStateOf<List<InboxItem>>(emptyList())
        compose.setContent {
            AsterTheme {
                key(run.intValue) {
                    LazyColumn {
                        itemsIndexed(shown.value, key = { _, item -> item.id }) { index, item ->
                            EmailRow(
                                email = inbox_item_to_email(item, context = context),
                                on_click = {},
                                on_long_click = {},
                                on_toggle_star = {},
                                is_first = index == 0,
                                is_last = index == shown.value.lastIndex,
                            )
                        }
                    }
                }
            }
        }
        compose.waitForIdle()

        open_empty_ms(plain = true)
        open_empty_ms(plain = false)
        val open_plain = ArrayList<Long>()
        val open_cipher_empty = ArrayList<Long>()
        val open_full = ArrayList<Long>()
        val folder_query = ArrayList<Long>()
        val warm_window_query = ArrayList<Long>()
        val compose_rows = ArrayList<Long>()
        val total = ArrayList<Long>()
        var plans = ""

        repeat(BENCH_RUNS) { index ->
            context.deleteDatabase(BENCH_PLAIN_DB)
            context.deleteDatabase(BENCH_EMPTY_DB)
            open_plain.add(open_empty_ms(plain = true))
            open_cipher_empty.add(open_empty_ms(plain = false))

            val started = SystemClock.elapsedRealtime()
            val db = build(BENCH_DB)
            db.openHelper.writableDatabase
            val opened = SystemClock.elapsedRealtime()
            val rows = runBlocking { db.folder_row_dao().rows_for_folder("inbox", folder_cache_row_limit) }
                .map { it.to_inbox_item() }
            val queried = SystemClock.elapsedRealtime()
            compose.runOnIdle {
                shown.value = rows
                run.intValue = index
            }
            compose.waitForIdle()
            val composed = SystemClock.elapsedRealtime()
            assertEquals(folder_cache_row_limit, rows.size)

            val warm_started = SystemClock.elapsedRealtime()
            val warm = runBlocking { db.decrypted_mail_dao().get_warm_window(BENCH_PAGE) }
            warm_window_query.add(SystemClock.elapsedRealtime() - warm_started)
            assertEquals(BENCH_PAGE, warm.size)

            if (index == 0) {
                plans = "folder_rows: " + plan(
                    db,
                    "SELECT * FROM folder_row_cache WHERE folder = 'inbox' ORDER BY position ASC LIMIT 120",
                ) + " || warm_window: " + plan(
                    db,
                    "SELECT * FROM decrypted_mail_cache WHERE is_trashed = 0 AND is_archived = 0 " +
                        "AND is_spam = 0 ORDER BY timestamp DESC LIMIT 50",
                )
            }
            db.close()

            open_full.add(opened - started)
            folder_query.add(queried - opened)
            compose_rows.add(composed - queried)
            total.add(composed - started)
        }

        summary("open_plain_empty", open_plain)
        summary("open_cipher_empty", open_cipher_empty)
        summary("open_cipher_100k", open_full)
        summary("first_page_query", folder_query)
        summary("compose_rows", compose_rows)
        summary("open_to_first_frame", total)
        summary("warm_window_query_100k", warm_window_query)
        Log.i(BENCH_TAG, "plans $plans")
    }
}

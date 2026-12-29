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

package org.astermail.android.storage.search

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import org.astermail.android.storage.actions.PendingMailActionDao
import org.astermail.android.storage.actions.PendingMailActionEntity
import org.astermail.android.storage.contacts.ContactCacheDao
import org.astermail.android.storage.contacts.ContactCacheEntity
import org.astermail.android.storage.contacts.ContactGroupCacheDao
import org.astermail.android.storage.contacts.ContactGroupCacheEntity
import org.astermail.android.storage.outbox.PendingSendDao
import org.astermail.android.storage.outbox.PendingSendEntity
import org.astermail.android.storage.subscriptions.UnsubscribeInfoDao
import org.astermail.android.storage.subscriptions.UnsubscribeInfoEntity

const val aster_database_version = 30

data class schema_column(val table: String, val name: String, val definition: String)

private const val decrypted_mail_table = "decrypted_mail_cache"
private const val pending_send_table = "pending_send_queue"
private const val folder_row_table = "folder_row_cache"

const val create_folder_row_cache =
    "CREATE TABLE IF NOT EXISTS `folder_row_cache` (" +
        "`folder` TEXT NOT NULL, " +
        "`id` TEXT NOT NULL, " +
        "`position` INTEGER NOT NULL, " +
        "`thread_token` TEXT, " +
        "`thread_message_count` INTEGER NOT NULL, " +
        "`sender_name` TEXT NOT NULL, " +
        "`sender_email` TEXT NOT NULL, " +
        "`subject` TEXT NOT NULL, " +
        "`preview` TEXT NOT NULL, " +
        "`timestamp` TEXT NOT NULL, " +
        "`is_read` INTEGER NOT NULL, " +
        "`is_starred` INTEGER NOT NULL, " +
        "`is_encrypted` INTEGER NOT NULL, " +
        "`has_attachments` INTEGER NOT NULL, " +
        "`attachment_count` INTEGER NOT NULL, " +
        "`is_trashed` INTEGER NOT NULL, " +
        "`is_archived` INTEGER NOT NULL, " +
        "`is_spam` INTEGER NOT NULL, " +
        "`is_pinned` INTEGER NOT NULL, " +
        "`labels` TEXT NOT NULL, " +
        "`tag_tokens` TEXT, " +
        "`category` TEXT NOT NULL, " +
        "`received_on` TEXT, " +
        "`display_sender_name` TEXT, " +
        "`display_sender_email` TEXT, " +
        "`to_addresses` TEXT, " +
        "`routing_token` TEXT, " +
        "`item_type` TEXT, " +
        "`is_external` INTEGER NOT NULL, " +
        "`system_origin` INTEGER NOT NULL, " +
        "`has_recipient_key` INTEGER, " +
        "`cached_at` INTEGER NOT NULL, " +
        "`spf_result` TEXT, " +
        "`dkim_result` TEXT, " +
        "`dmarc_result` TEXT, " +
        "`sender_aligned` INTEGER, " +
        "`sender_verified` INTEGER, " +
        "`sender_verified_domain` TEXT, " +
        "`sender_verification` TEXT, " +
        "`has_unseen_reaction` INTEGER NOT NULL DEFAULT 0, " +
        "`moved_from_sent` INTEGER NOT NULL DEFAULT 0, " +
        "PRIMARY KEY(`folder`, `id`))"

private const val create_pending_send_queue =
    "CREATE TABLE IF NOT EXISTS `pending_send_queue` (" +
        "`id` TEXT NOT NULL, " +
        "`to_json` TEXT NOT NULL, " +
        "`cc_json` TEXT NOT NULL, " +
        "`bcc_json` TEXT NOT NULL, " +
        "`subject` TEXT NOT NULL, " +
        "`body_html` TEXT NOT NULL, " +
        "`sender_email` TEXT, " +
        "`sender_display_name` TEXT, " +
        "`thread_token` TEXT, " +
        "`expires_at` TEXT, " +
        "`expiry_password` TEXT, " +
        "`attachments_json` TEXT NOT NULL, " +
        "`sender_alias_hash` TEXT, " +
        "`suppress_branding` INTEGER, " +
        "`draft_id` TEXT, " +
        "`fire_at_ms` INTEGER NOT NULL, " +
        "`status` TEXT NOT NULL, " +
        "`created_at_ms` INTEGER NOT NULL, " +
        "PRIMARY KEY(`id`))"

const val create_message_body_cache =
    "CREATE TABLE IF NOT EXISTS `message_body_cache` (" +
        "`id` TEXT NOT NULL, " +
        "`body_text` TEXT NOT NULL, " +
        "`body_html` TEXT, " +
        "`built_key` INTEGER NOT NULL, " +
        "`built_html` TEXT, " +
        "`cached_at` INTEGER NOT NULL, " +
        "PRIMARY KEY(`id`))"

const val create_thread_snapshot_cache =
    "CREATE TABLE IF NOT EXISTS `thread_snapshot_cache` (" +
        "`thread_token` TEXT NOT NULL, " +
        "`payload` TEXT NOT NULL, " +
        "`cached_at` INTEGER NOT NULL, " +
        "PRIMARY KEY(`thread_token`))"

const val create_pending_mail_action =
    "CREATE TABLE IF NOT EXISTS `pending_mail_action` (" +
        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
        "`account_id` TEXT NOT NULL, " +
        "`kind` TEXT NOT NULL, " +
        "`payload` TEXT NOT NULL, " +
        "`created_at_ms` INTEGER NOT NULL, " +
        "`attempts` INTEGER NOT NULL)"

const val create_contact_cache =
    "CREATE TABLE IF NOT EXISTS `contact_cache` (" +
        "`account_id` TEXT NOT NULL, " +
        "`id` TEXT NOT NULL, " +
        "`contact_token` TEXT, " +
        "`encrypted_data` TEXT NOT NULL, " +
        "`data_nonce` TEXT NOT NULL, " +
        "`integrity_hash` TEXT, " +
        "`data_version` INTEGER, " +
        "`created_at` TEXT, " +
        "`updated_at` TEXT, " +
        "`change_seq` INTEGER, " +
        "`revision` INTEGER, " +
        "PRIMARY KEY(`account_id`, `id`))"

const val create_unsubscribe_info_cache =
    "CREATE TABLE IF NOT EXISTS `unsubscribe_info_cache` (" +
        "`account_id` TEXT NOT NULL, " +
        "`sender_token` TEXT NOT NULL, " +
        "`payload` TEXT NOT NULL, " +
        "PRIMARY KEY(`account_id`, `sender_token`))"

const val create_contact_group_cache =
    "CREATE TABLE IF NOT EXISTS `contact_group_cache` (" +
        "`account_id` TEXT NOT NULL, " +
        "`id` TEXT NOT NULL, " +
        "`encrypted_name` TEXT NOT NULL, " +
        "`name_nonce` TEXT NOT NULL, " +
        "`contact_count` INTEGER NOT NULL, " +
        "`created_at` TEXT, " +
        "`position` INTEGER NOT NULL, " +
        "PRIMARY KEY(`account_id`, `id`))"

const val create_message_body_index =
    "CREATE TABLE IF NOT EXISTS `message_body_index` (" +
        "`doc_id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
        "`message_id` TEXT NOT NULL, " +
        "`body` TEXT NOT NULL, " +
        "`received_at` INTEGER NOT NULL, " +
        "`indexed_at` INTEGER NOT NULL)"

const val create_message_body_index_id =
    "CREATE UNIQUE INDEX IF NOT EXISTS `index_message_body_index_message_id` ON `message_body_index` (`message_id`)"

const val create_message_body_index_received =
    "CREATE INDEX IF NOT EXISTS `index_message_body_index_received_at` ON `message_body_index` (`received_at`)"

const val create_message_body_fts =
    "CREATE VIRTUAL TABLE IF NOT EXISTS `message_body_fts` USING FTS4(" +
        "`body` TEXT NOT NULL, tokenize=unicode61, content=`message_body_index`, prefix=`2,3`)"

val create_message_body_fts_triggers: List<String> = listOf(
    "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_message_body_fts_BEFORE_UPDATE " +
        "BEFORE UPDATE ON `message_body_index` BEGIN DELETE FROM `message_body_fts` WHERE `docid`=OLD.`rowid`; END",
    "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_message_body_fts_BEFORE_DELETE " +
        "BEFORE DELETE ON `message_body_index` BEGIN DELETE FROM `message_body_fts` WHERE `docid`=OLD.`rowid`; END",
    "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_message_body_fts_AFTER_UPDATE " +
        "AFTER UPDATE ON `message_body_index` BEGIN INSERT INTO `message_body_fts`(`docid`, `body`) VALUES (NEW.`rowid`, NEW.`body`); END",
    "CREATE TRIGGER IF NOT EXISTS room_fts_content_sync_message_body_fts_AFTER_INSERT " +
        "AFTER INSERT ON `message_body_index` BEGIN INSERT INTO `message_body_fts`(`docid`, `body`) VALUES (NEW.`rowid`, NEW.`body`); END",
)

private fun sender_auth_columns(table: String): List<schema_column> = listOf(
    schema_column(table, "spf_result", "TEXT"),
    schema_column(table, "dkim_result", "TEXT"),
    schema_column(table, "dmarc_result", "TEXT"),
    schema_column(table, "sender_aligned", "INTEGER"),
    schema_column(table, "sender_verified", "INTEGER"),
    schema_column(table, "sender_verified_domain", "TEXT"),
    schema_column(table, "sender_verification", "TEXT"),
)

val migration_columns: Map<Int, List<schema_column>> = mapOf(
    3 to listOf(schema_column(decrypted_mail_table, "category", "TEXT NOT NULL DEFAULT 'primary'")),
    5 to listOf(
        schema_column(decrypted_mail_table, "received_on", "TEXT"),
        schema_column(pending_send_table, "sending_started_at_ms", "INTEGER NOT NULL DEFAULT 0"),
    ),
    6 to listOf(schema_column(pending_send_table, "account_id", "TEXT")),
    7 to listOf(
        schema_column(decrypted_mail_table, "display_sender_name", "TEXT"),
        schema_column(decrypted_mail_table, "display_sender_email", "TEXT"),
    ),
    8 to listOf(schema_column(decrypted_mail_table, "to_addresses", "TEXT")),
    9 to listOf(schema_column(decrypted_mail_table, "routing_token", "TEXT")),
    10 to listOf(
        schema_column(decrypted_mail_table, "is_external", "INTEGER NOT NULL DEFAULT 0"),
        schema_column(decrypted_mail_table, "has_recipient_key", "INTEGER"),
    ),
    11 to listOf(
        schema_column(pending_send_table, "allow_non_post_quantum", "INTEGER NOT NULL DEFAULT 0"),
    ),
    12 to listOf(schema_column(decrypted_mail_table, "is_pinned", "INTEGER NOT NULL DEFAULT 0")),
    13 to listOf(schema_column(decrypted_mail_table, "tag_tokens", "TEXT")),
    14 to listOf(schema_column(decrypted_mail_table, "system_origin", "INTEGER NOT NULL DEFAULT 0")),
    19 to sender_auth_columns(decrypted_mail_table) +
        schema_column(decrypted_mail_table, "item_type", "TEXT") +
        sender_auth_columns(folder_row_table),
    20 to listOf(schema_column(folder_row_table, "has_unseen_reaction", "INTEGER NOT NULL DEFAULT 0")),
    21 to listOf(
        schema_column(pending_send_table, "force_pgp", "INTEGER"),
        schema_column(pending_send_table, "pgp_recipients_json", "TEXT"),
    ),
    23 to listOf(schema_column(decrypted_mail_table, "expires_at", "TEXT")),
    25 to listOf(schema_column(pending_send_table, "priority", "TEXT")),
    26 to listOf(schema_column(pending_send_table, "reply_to_id", "TEXT")),
    27 to listOf(schema_column(pending_send_table, "non_post_quantum_consent_json", "TEXT")),
    29 to listOf(schema_column(folder_row_table, "moved_from_sent", "INTEGER NOT NULL DEFAULT 0")),
    30 to listOf(schema_column(pending_send_table, "attach_public_key", "INTEGER")),
)

val migration_statements: Map<Int, List<String>> = mapOf(
    4 to listOf(create_pending_send_queue),
    8 to listOf("DELETE FROM decrypted_mail_cache"),
    10 to listOf("DELETE FROM decrypted_mail_cache"),
    15 to listOf(create_folder_row_cache),
    16 to listOf(create_message_body_cache),
    17 to listOf(create_thread_snapshot_cache),
    18 to listOf(create_pending_mail_action),
    22 to listOf(create_contact_cache, create_contact_group_cache),
    24 to listOf(
        create_message_body_index,
        create_message_body_index_id,
        create_message_body_index_received,
        create_message_body_fts,
    ) + create_message_body_fts_triggers,
    28 to listOf(create_unsubscribe_info_cache),
)

private fun has_table(db: SupportSQLiteDatabase, table: String): Boolean =
    db.query("SELECT name FROM sqlite_master WHERE type = 'table' AND name = ?", arrayOf<Any>(table)).use {
        it.moveToFirst()
    }

private fun has_column(db: SupportSQLiteDatabase, table: String, column: String): Boolean =
    db.query("PRAGMA table_info(`$table`)").use { cursor ->
        val name_index = cursor.getColumnIndex("name")
        if (name_index < 0) return false
        while (cursor.moveToNext()) {
            if (cursor.getString(name_index) == column) return true
        }
        false
    }

private fun add_column_if_absent(db: SupportSQLiteDatabase, column: schema_column) {
    if (!has_table(db, column.table)) return
    if (has_column(db, column.table, column.name)) return
    db.execSQL("ALTER TABLE `${column.table}` ADD COLUMN `${column.name}` ${column.definition}")
}

private fun step_migration(to_version: Int): Migration = object : Migration(to_version - 1, to_version) {
    override fun migrate(db: SupportSQLiteDatabase) {
        for (statement in migration_statements[to_version].orEmpty()) {
            if (statement.startsWith("CREATE")) db.execSQL(statement)
        }
        for (column in migration_columns[to_version].orEmpty()) {
            add_column_if_absent(db, column)
        }
        for (statement in migration_statements[to_version].orEmpty()) {
            if (!statement.startsWith("CREATE")) db.execSQL(statement)
        }
    }
}

@Database(
    entities = [
        DecryptedMailEntity::class,
        PendingSendEntity::class,
        FolderRowEntity::class,
        MessageBodyEntity::class,
        ThreadSnapshotEntity::class,
        PendingMailActionEntity::class,
        ContactCacheEntity::class,
        ContactGroupCacheEntity::class,
        MessageBodyIndexEntity::class,
        MessageBodyFtsEntity::class,
        UnsubscribeInfoEntity::class,
    ],
    version = aster_database_version,
    exportSchema = false,
)
abstract class AsterDatabase : RoomDatabase() {
    abstract fun decrypted_mail_dao(): DecryptedMailDao
    abstract fun pending_send_dao(): PendingSendDao
    abstract fun folder_row_dao(): FolderRowDao
    abstract fun message_body_dao(): MessageBodyDao
    abstract fun thread_snapshot_dao(): ThreadSnapshotDao
    abstract fun pending_mail_action_dao(): PendingMailActionDao
    abstract fun contact_cache_dao(): ContactCacheDao
    abstract fun contact_group_cache_dao(): ContactGroupCacheDao
    abstract fun message_body_index_dao(): MessageBodyIndexDao
    abstract fun unsubscribe_info_dao(): UnsubscribeInfoDao

    companion object {
        val migration_1_2 = step_migration(2)
        val migration_2_3 = step_migration(3)
        val migration_3_4 = step_migration(4)
        val migration_4_5 = step_migration(5)
        val migration_5_6 = step_migration(6)
        val migration_6_7 = step_migration(7)
        val migration_7_8 = step_migration(8)
        val migration_8_9 = step_migration(9)
        val migration_9_10 = step_migration(10)
        val migration_10_11 = step_migration(11)
        val migration_11_12 = step_migration(12)
        val migration_12_13 = step_migration(13)
        val migration_13_14 = step_migration(14)
        val migration_14_15 = step_migration(15)
        val migration_15_16 = step_migration(16)
        val migration_16_17 = step_migration(17)
        val migration_17_18 = step_migration(18)
        val migration_18_19 = step_migration(19)
        val migration_19_20 = step_migration(20)
        val migration_20_21 = step_migration(21)
        val migration_21_22 = step_migration(22)
        val migration_22_23 = step_migration(23)
        val migration_23_24 = step_migration(24)
        val migration_24_25 = step_migration(25)
        val migration_25_26 = step_migration(26)
        val migration_26_27 = step_migration(27)
        val migration_27_28 = step_migration(28)
        val migration_28_29 = step_migration(29)
        val migration_29_30 = step_migration(30)

        val all_migrations: Array<Migration> = arrayOf(
            migration_1_2,
            migration_2_3,
            migration_3_4,
            migration_4_5,
            migration_5_6,
            migration_6_7,
            migration_7_8,
            migration_8_9,
            migration_9_10,
            migration_10_11,
            migration_11_12,
            migration_12_13,
            migration_13_14,
            migration_14_15,
            migration_15_16,
            migration_16_17,
            migration_17_18,
            migration_18_19,
            migration_19_20,
            migration_20_21,
            migration_21_22,
            migration_22_23,
            migration_23_24,
            migration_24_25,
            migration_25_26,
            migration_26_27,
            migration_27_28,
            migration_28_29,
            migration_29_30,
        )
    }
}

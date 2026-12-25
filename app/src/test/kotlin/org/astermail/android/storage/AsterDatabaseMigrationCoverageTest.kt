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

import org.astermail.android.storage.actions.PendingMailActionEntity
import org.astermail.android.storage.contacts.ContactCacheEntity
import org.astermail.android.storage.contacts.ContactGroupCacheEntity
import org.astermail.android.storage.outbox.PendingSendEntity
import org.astermail.android.storage.search.AsterDatabase
import org.astermail.android.storage.search.DecryptedMailEntity
import org.astermail.android.storage.search.FolderRowEntity
import org.astermail.android.storage.search.MessageBodyEntity
import org.astermail.android.storage.search.MessageBodyIndexEntity
import org.astermail.android.storage.search.ThreadSnapshotEntity
import org.astermail.android.storage.search.aster_database_version
import org.astermail.android.storage.search.create_contact_cache
import org.astermail.android.storage.search.create_contact_group_cache
import org.astermail.android.storage.search.create_folder_row_cache
import org.astermail.android.storage.search.create_message_body_cache
import org.astermail.android.storage.search.create_message_body_fts
import org.astermail.android.storage.search.create_message_body_fts_triggers
import org.astermail.android.storage.search.create_message_body_index
import org.astermail.android.storage.search.create_pending_mail_action
import org.astermail.android.storage.search.create_thread_snapshot_cache
import org.astermail.android.storage.search.create_unsubscribe_info_cache
import org.astermail.android.storage.search.migration_columns
import org.astermail.android.storage.search.migration_statements
import org.astermail.android.storage.subscriptions.UnsubscribeInfoEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AsterDatabaseMigrationCoverageTest {

    private val decrypted_mail_table = "decrypted_mail_cache"
    private val pending_send_table = "pending_send_queue"
    private val folder_row_table = "folder_row_cache"
    private val message_body_table = "message_body_cache"
    private val thread_snapshot_table = "thread_snapshot_cache"
    private val pending_mail_action_table = "pending_mail_action"
    private val contact_cache_table = "contact_cache"
    private val contact_group_cache_table = "contact_group_cache"
    private val unsubscribe_info_table = "unsubscribe_info_cache"

    private val decrypted_mail_baseline = listOf(
        "id",
        "thread_token",
        "thread_message_count",
        "sender_name",
        "sender_email",
        "subject",
        "preview",
        "timestamp",
        "is_read",
        "is_starred",
        "is_encrypted",
        "has_attachments",
        "is_trashed",
        "is_archived",
        "is_spam",
        "labels",
        "indexed_at",
    )

    private fun entity_columns(type: Class<*>): List<String> =
        type.declaredFields.filterNot { it.isSynthetic }.map { it.name }

    private fun added_columns(table: String): List<String> =
        migration_columns.entries.sortedBy { it.key }
            .flatMap { entry -> entry.value.filter { it.table == table }.map { it.name } }

    private fun created_columns(statement: String, table: String = pending_send_table): List<String> =
        Regex("`([a-z_]+)`").findAll(statement)
            .map { it.groupValues[1] }
            .filterNot { it == table }
            .distinct()
            .toList()

    @Test
    fun every_shipped_database_version_has_a_migration_path_forward() {
        val steps = AsterDatabase.all_migrations.map { it.startVersion to it.endVersion }

        assertEquals((1 until aster_database_version).map { it to it + 1 }, steps)
    }

    @Test
    fun every_decrypted_mail_column_is_created_by_a_migration() {
        val expected = entity_columns(DecryptedMailEntity::class.java).sorted()
        val actual = (decrypted_mail_baseline + added_columns(decrypted_mail_table)).sorted()

        assertEquals(expected, actual)
    }

    @Test
    fun every_pending_send_column_is_created_by_a_migration() {
        val create = migration_statements.getValue(4).first { it.startsWith("CREATE") }
        val expected = entity_columns(PendingSendEntity::class.java).sorted()
        val actual = (created_columns(create) + added_columns(pending_send_table)).sorted()

        assertEquals(expected, actual)
    }

    @Test
    fun the_send_consent_column_is_added_as_nullable_text_without_a_default() {
        val added = migration_columns[27].orEmpty()
            .filter { it.table == pending_send_table && it.name == "non_post_quantum_consent_json" }

        assertEquals(listOf("TEXT"), added.map { it.definition })
        assertTrue(AsterDatabase.all_migrations.any { it.startVersion == 26 && it.endVersion == 27 })
        assertEquals(28, aster_database_version)
    }

    @Test
    fun the_outbox_claim_column_is_added_when_the_outbox_gains_it() {
        val added = migration_columns.getValue(5)

        assertTrue(added.any { it.table == pending_send_table && it.name == "sending_started_at_ms" })
    }

    @Test
    fun every_folder_row_column_is_created_by_the_folder_cache_migration() {
        val expected = entity_columns(FolderRowEntity::class.java).sorted()
        val actual = created_columns(create_folder_row_cache, folder_row_table).sorted()

        assertEquals(expected, actual)
    }

    @Test
    fun the_folder_cache_table_is_created_by_its_migration_step() {
        val statements = migration_statements.getValue(15)

        assertTrue(statements.contains(create_folder_row_cache))
        assertTrue(create_folder_row_cache.contains("PRIMARY KEY(`folder`, `id`)"))
    }

    @Test
    fun the_message_body_cache_table_is_created_by_its_migration_step() {
        val statements = migration_statements.getValue(16)

        assertTrue(statements.contains(create_message_body_cache))
        assertTrue(create_message_body_cache.contains("PRIMARY KEY(`id`)"))
    }

    @Test
    fun every_message_body_column_is_created_by_the_message_body_migration() {
        val expected = entity_columns(MessageBodyEntity::class.java).sorted()
        val actual = created_columns(create_message_body_cache, message_body_table).sorted()

        assertEquals(expected, actual)
    }

    @Test
    fun the_thread_snapshot_table_is_created_by_its_migration_step() {
        val statements = migration_statements.getValue(17)

        assertTrue(statements.contains(create_thread_snapshot_cache))
        assertTrue(create_thread_snapshot_cache.contains("PRIMARY KEY(`thread_token`)"))
    }

    @Test
    fun every_thread_snapshot_column_is_created_by_the_thread_snapshot_migration() {
        val expected = entity_columns(ThreadSnapshotEntity::class.java).sorted()
        val actual = created_columns(create_thread_snapshot_cache, thread_snapshot_table).sorted()

        assertEquals(expected, actual)
    }

    @Test
    fun the_message_body_search_tables_are_created_by_their_migration_step() {
        val statements = migration_statements.getValue(24)

        assertTrue(statements.contains(create_message_body_index))
        assertTrue(statements.contains(create_message_body_fts))
        assertTrue(statements.containsAll(create_message_body_fts_triggers))
        assertTrue(create_message_body_fts.contains("content=`message_body_index`"))
        assertEquals(4, create_message_body_fts_triggers.size)
    }

    @Test
    fun every_message_body_index_column_is_created_by_its_migration() {
        val expected = entity_columns(MessageBodyIndexEntity::class.java).sorted()
        val actual = created_columns(create_message_body_index, "message_body_index").sorted()

        assertEquals(expected, actual)
    }

    @Test
    fun the_pending_mail_action_table_is_created_by_its_migration_step() {
        val statements = migration_statements.getValue(18)

        assertTrue(statements.contains(create_pending_mail_action))
        assertTrue(create_pending_mail_action.contains("`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL"))
    }

    @Test
    fun every_pending_mail_action_column_is_created_by_its_migration() {
        val expected = entity_columns(PendingMailActionEntity::class.java).sorted()
        val actual = created_columns(create_pending_mail_action, pending_mail_action_table).sorted()

        assertEquals(expected, actual)
    }

    @Test
    fun the_sender_authentication_columns_are_added_to_both_row_caches() {
        val added = migration_columns.getValue(19)
        val names = listOf(
            "spf_result",
            "dkim_result",
            "dmarc_result",
            "sender_aligned",
            "sender_verified",
            "sender_verified_domain",
            "sender_verification",
        )

        for (table in listOf(decrypted_mail_table, folder_row_table)) {
            assertEquals(names, added.filter { it.table == table && it.name in names }.map { it.name })
        }
        assertTrue(added.all { it.definition == "TEXT" || it.definition == "INTEGER" })
    }

    @Test
    fun the_unseen_reaction_column_is_added_to_the_folder_cache() {
        val added = migration_columns.getValue(20)

        assertEquals(1, added.size)
        assertEquals(folder_row_table, added.first().table)
        assertEquals("has_unseen_reaction", added.first().name)
        assertEquals("INTEGER NOT NULL DEFAULT 0", added.first().definition)
        assertTrue(create_folder_row_cache.contains("`has_unseen_reaction` INTEGER NOT NULL DEFAULT 0"))
    }

    @Test
    fun the_contact_cache_tables_are_created_by_their_migration_step() {
        val statements = migration_statements.getValue(22)

        assertTrue(statements.contains(create_contact_cache))
        assertTrue(statements.contains(create_contact_group_cache))
        assertTrue(create_contact_cache.contains("PRIMARY KEY(`account_id`, `id`)"))
        assertTrue(create_contact_group_cache.contains("PRIMARY KEY(`account_id`, `id`)"))
    }

    @Test
    fun every_contact_cache_column_is_created_by_its_migration() {
        val expected = entity_columns(ContactCacheEntity::class.java).sorted()
        val actual = created_columns(create_contact_cache, contact_cache_table).sorted()

        assertEquals(expected, actual)
    }

    @Test
    fun every_contact_group_cache_column_is_created_by_its_migration() {
        val expected = entity_columns(ContactGroupCacheEntity::class.java).sorted()
        val actual = created_columns(create_contact_group_cache, contact_group_cache_table).sorted()

        assertEquals(expected, actual)
    }

    @Test
    fun no_migration_step_is_declared_twice() {
        val steps = AsterDatabase.all_migrations.map { it.startVersion to it.endVersion }

        assertEquals(steps.size, steps.toSet().size)
    }

    @Test
    fun the_unsubscribe_info_table_is_created_by_its_migration_step() {
        assertEquals(listOf(create_unsubscribe_info_cache), migration_statements.getValue(28))
        assertTrue(create_unsubscribe_info_cache.contains("PRIMARY KEY(`account_id`, `sender_token`)"))
        assertTrue(AsterDatabase.all_migrations.any { it.startVersion == 27 && it.endVersion == 28 })
    }

    @Test
    fun every_unsubscribe_info_column_is_created_by_its_migration() {
        val expected = entity_columns(UnsubscribeInfoEntity::class.java).sorted()
        val actual = created_columns(create_unsubscribe_info_cache, unsubscribe_info_table).sorted()

        assertEquals(expected, actual)
    }
}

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

import org.astermail.android.api.mail.BulkLabelRequest
import org.astermail.android.api.mail.MailItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SentFolderMovesTest {

    private fun item(
        id: String = "m1",
        item_type: String = "sent",
        labels: List<String> = emptyList(),
        moved: Boolean = false,
    ) = InboxItem(
        id = id,
        thread_token = "t-$id",
        thread_message_count = 1,
        sender_name = "Sender",
        sender_email = "sender@example.com",
        subject = "Subject",
        preview = "Preview",
        timestamp = "2026-09-19T00:00:00Z",
        is_read = true,
        is_starred = false,
        is_encrypted = true,
        has_attachments = false,
        is_trashed = false,
        is_archived = false,
        is_spam = false,
        labels = labels,
        raw_item = MailItem(id = id, item_type = item_type, moved_from_sent = moved),
    )

    private fun queued(kind: PendingActionKind, payload: PendingActionPayload) =
        PendingMailAction(1L, "user_1", kind, payload, 0L, 0)

    @Test
    fun sent_hides_only_mail_that_was_moved_and_still_has_a_folder() {
        assertFalse(folder_matches_item("sent", item(labels = listOf("work"), moved = true)))
        assertTrue(folder_matches_item("sent", item(labels = listOf("work"))))
        assertTrue(folder_matches_item("sent", item(moved = true)))
        assertTrue(folder_matches_item("label:work", item(labels = listOf("work"), moved = true)))
    }

    @Test
    fun a_queued_move_out_of_sent_hides_the_row_and_keeps_the_flag() {
        val payload = PendingActionPayload(ids = listOf("m1"), token = "work", moved_from_sent = true)
        val decoded = pending_action_json.decodeFromString(
            PendingActionPayload.serializer(),
            encode_pending_payload(payload),
        )

        assertEquals(true, decoded.moved_from_sent)
        assertTrue(apply_pending_actions("sent", listOf(item()), listOf(queued(PendingActionKind.move_to_folder, decoded))).isEmpty())
    }

    @Test
    fun a_queued_move_from_another_view_leaves_sent_mail_in_sent() {
        val payload = PendingActionPayload(ids = listOf("m1"), token = "work")

        val shown = apply_pending_actions("sent", listOf(item(moved = true)), listOf(queued(PendingActionKind.add_label, payload)))

        assertEquals(listOf("m1"), shown.map { it.id })
        assertFalse(shown.first().raw_item.moved_from_sent)
    }

    @Test
    fun the_sent_cache_skips_moved_mail_and_other_caches_keep_the_flag() {
        val moved = item(labels = listOf("work"), moved = true)
        val old = item(id = "m2", labels = listOf("work"))

        assertEquals(listOf("m2"), folder_cache_rows("sent", listOf(moved, old), 1L).map { it.id })
        val restored = folder_cache_rows("label:work", listOf(moved), 1L).single().to_inbox_item()
        assertTrue(restored.is_moved_out_of_sent)
    }

    @Test
    fun undo_from_sent_returns_each_previous_folder_with_the_flag_cleared() {
        val restores = folder_move_undo_restores(
            ids = listOf("plain", "filed"),
            before = listOf(item(id = "plain"), item(id = "filed", labels = listOf("home"))),
            from_label = null,
            tracks_sent_moves = true,
            from_sent_view = true,
        )

        assertEquals(listOf(folder_restore("home", false, listOf("filed"))), restores)
    }

    @Test
    fun undo_from_a_folder_sends_the_previous_flag_of_moved_mail_only() {
        val restores = folder_move_undo_restores(
            ids = listOf("moved", "received"),
            before = listOf(
                item(id = "moved", labels = listOf("home"), moved = true),
                item(id = "received", item_type = "received", labels = listOf("home")),
            ),
            from_label = "home",
            tracks_sent_moves = true,
            from_sent_view = false,
        )

        assertEquals(
            listOf(folder_restore("home", true, listOf("moved")), folder_restore("home", null, listOf("received"))),
            restores,
        )
    }

    @Test
    fun undo_is_unchanged_when_the_server_does_not_track_sent_moves() {
        val restores = folder_move_undo_restores(
            ids = listOf("a", "b"),
            before = listOf(item(id = "a", labels = listOf("home"), moved = true)),
            from_label = "home",
            tracks_sent_moves = false,
            from_sent_view = true,
        )

        assertEquals(listOf(folder_restore("home", null, listOf("a", "b"))), restores)
    }

    @Test
    fun requests_omit_the_new_fields_when_unset() {
        val json = kotlinx.serialization.json.Json {
            encodeDefaults = true
            explicitNulls = false
        }

        val encoded = json.encodeToString(BulkLabelRequest.serializer(), BulkLabelRequest(listOf("a"), "work"))

        assertNull(Regex("moved_from_sent").find(encoded))
    }

    @Test
    fun `restores with a moved item add the thread first and flag single messages after`() {
        val steps = folder_restore_steps(
            listOf(folder_restore("home", true, listOf("a")), folder_restore("home", false, listOf("b")), folder_restore("work", null, listOf("c"))),
        )

        assertEquals(
            listOf(
                folder_restore_step("home", null, null, listOf("a", "b")),
                folder_restore_step("work", null, null, listOf("c")),
                folder_restore_step("home", true, false, listOf("a")),
                folder_restore_step("home", false, false, listOf("b")),
            ),
            steps,
        )
    }

    @Test
    fun `restores without a moved item are unchanged`() {
        val steps = folder_restore_steps(listOf(folder_restore("home", false, listOf("a")), folder_restore("work", null, listOf("b"))))

        assertEquals(
            listOf(folder_restore_step("home", false, null, listOf("a")), folder_restore_step("work", null, null, listOf("b"))),
            steps,
        )
    }

    @Test
    fun `a reader opened from search is not the sent view`() {
        val listed = listOf(item(id = "a"))

        assertTrue(is_sent_view_reader("a", "sent", listed, false))
        assertFalse(is_sent_view_reader("a", "sent", listed, true))
    }
}

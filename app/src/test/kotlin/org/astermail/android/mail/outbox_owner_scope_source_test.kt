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

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class outbox_owner_scope_source_test {

    private fun read(path: String): String = File(path).readText().replace("\r\n", "\n")

    private val dao = read("../core-storage/src/main/kotlin/org/astermail/android/storage/outbox/PendingSendDao.kt")
    private val auth = read("src/main/kotlin/org/astermail/android/auth/AuthRepository.kt")
    private val mail = read("src/main/kotlin/org/astermail/android/mail/MailRepository.kt")

    private fun query_above(source: String, function: String): String {
        val at = source.indexOf(function)
        assertTrue("missing $function", at >= 0)
        val query_at = source.lastIndexOf("@Query(", at)
        assertTrue("no query for $function", query_at >= 0)
        return source.substring(query_at, at)
    }

    @Test
    fun signing_out_one_account_never_clears_outbox_rows_without_an_owner() {
        val query = query_above(dao, "suspend fun clear_for_account(")
        assertTrue(query.contains("account_id = :account_id"))
        assertFalse(query.contains("IS NULL"))
    }

    @Test
    fun sign_out_wipes_only_the_attachments_of_rows_the_account_owns() {
        val query = query_above(dao, "suspend fun get_owned_by(")
        assertTrue(query.contains("WHERE account_id = :account_id"))
        assertFalse(query.contains("IS NULL"))
        assertTrue(auth.contains(".get_owned_by("))
        assertFalse(Regex("""\.get_for_account\([^)]*\)\s*\.map \{ it\.id \}""").containsMatchIn(auth))
    }

    @Test
    fun switching_back_to_an_account_restores_its_held_undos_and_drafts() {
        val at = auth.indexOf("private suspend fun restore_session_while_drain_paused(")
        assertTrue(at >= 0)
        val body = auth.substring(at, auth.indexOf("suspend fun ensure_csrf_ready(", at))
        assertTrue(body.contains("mail_repository.on_account_restored(account_id)"))
    }

    @Test
    fun every_session_install_marks_the_account_live_for_held_drafts() {
        val installs = Regex("""session_key_store\.put_user_id\((.+)\)\n""").findAll(auth).toList()
        assertTrue(installs.size >= 3)
        installs.forEach { install ->
            val next_line = auth.substring(install.range.last + 1).lineSequence().first().trim()
            assertTrue(next_line, next_line == "mail_repository.mark_account_live(${install.groupValues[1]})")
        }
    }

    @Test
    fun removing_a_stored_account_forgets_its_held_drafts_and_queued_actions() {
        val at = auth.indexOf("suspend fun remove_stored_account(")
        assertTrue(at >= 0)
        val body = auth.substring(at, auth.indexOf("\n    }\n", at))
        assertTrue(body.contains("mail_repository.clear_pending_actions(account_id)"))
    }

    @Test
    fun signing_out_of_every_account_wipes_held_drafts() {
        assertTrue(auth.contains("if (current_id == null) runCatching { mail_repository.forget_all_held_drafts() }"))
    }

    @Test
    fun held_draft_encoding_cannot_escape_as_an_uncaught_error() {
        val at = mail.indexOf("private fun write_held_drafts(")
        assertTrue(at >= 0)
        val body = mail.substring(at, mail.indexOf("\n    }\n", at))
        val guard = body.indexOf("runCatching {\n")
        val encode = body.indexOf("encodeToString(")
        assertTrue(encode >= 0)
        assertTrue(guard in 0 until encode)
    }
}

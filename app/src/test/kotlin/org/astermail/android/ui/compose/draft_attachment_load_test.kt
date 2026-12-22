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

package org.astermail.android.ui.compose

import android.app.Application
import android.net.Uri
import java.io.IOException
import org.astermail.android.mail.DRAFT_MAX_ATTACHMENT_BYTES
import org.astermail.android.mail.DRAFT_MAX_ATTACHMENT_COUNT
import org.astermail.android.mail.DraftAttachmentProblem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class draft_attachment_load_test {

    private fun item(name: String, size: Long = 3L) =
        AttachmentItem(Uri.parse("content://files/$name"), name, size, "text/plain")

    @Test
    fun readable_files_load_without_a_problem() {
        val loaded = load_draft_attachments(listOf(item("a.txt"), item("b.txt"))) { byteArrayOf(1, 2, 3) }

        assertEquals(listOf("a.txt", "b.txt"), loaded.payloads.map { it.filename })
        assertNull(loaded.problem)
    }

    @Test
    fun an_unreadable_file_is_named_and_the_rest_are_kept() {
        val loaded = load_draft_attachments(listOf(item("a.txt"), item("b.txt"), item("c.txt"))) {
            when (it.name) {
                "b.txt" -> throw IOException("gone")
                "c.txt" -> null
                else -> byteArrayOf(1)
            }
        }

        assertEquals(listOf("a.txt"), loaded.payloads.map { it.filename })
        assertEquals(DraftAttachmentProblem.Unreadable("b.txt"), loaded.problem)
    }

    @Test
    fun files_over_the_size_limit_are_reported() {
        val loaded = load_draft_attachments(listOf(item("big.bin", DRAFT_MAX_ATTACHMENT_BYTES + 1024L))) {
            error("must not read")
        }

        assertTrue(loaded.payloads.isEmpty())
        assertEquals(DraftAttachmentProblem.TooLarge, loaded.problem)
    }

    @Test
    fun too_many_files_are_reported() {
        val loaded = load_draft_attachments(List(DRAFT_MAX_ATTACHMENT_COUNT + 1) { item("$it.txt") }) {
            error("must not read")
        }

        assertEquals(DraftAttachmentProblem.TooMany, loaded.problem)
    }
}

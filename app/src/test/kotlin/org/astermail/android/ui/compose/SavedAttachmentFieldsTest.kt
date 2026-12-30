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

import android.net.Uri
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Test

class SavedAttachmentFieldsTest {
    @Test
    fun files_already_attached_are_not_downloaded_again() {
        val remaining = not_yet_attached(listOf("a.pdf", "image.png", "image.png"), listOf("image.png", "a.pdf")) { it }

        assertEquals(listOf("image.png"), remaining)
    }

    @Test
    fun an_unreadable_file_blocks_replacing_a_saved_draft() {
        val load = org.astermail.android.mail.DraftAttachmentLoad(
            problem = org.astermail.android.mail.DraftAttachmentProblem.Unreadable("a.pdf"),
        )

        assertEquals(true, load.would_drop_saved_file("11111111-2222-3333-4444-555555555555"))
        assertEquals(false, load.would_drop_saved_file(null))
    }

    @Test
    fun attachments_survive_a_saved_state_round_trip() {
        val uri: Uri = mockk()
        every { uri.toString() } returns "file:///cache/report.pdf"
        val items = listOf(AttachmentItem(uri, "report.pdf", 42L, "application/pdf"))

        val restored = attachments_from_saved_fields(saved_attachment_fields(items)) { uri }

        assertEquals(items, restored)
    }
}

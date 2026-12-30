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
    fun attachments_survive_a_saved_state_round_trip() {
        val uri: Uri = mockk()
        every { uri.toString() } returns "file:///cache/report.pdf"
        val items = listOf(AttachmentItem(uri, "report.pdf", 42L, "application/pdf"))

        val restored = attachments_from_saved_fields(saved_attachment_fields(items)) { uri }

        assertEquals(items, restored)
    }
}

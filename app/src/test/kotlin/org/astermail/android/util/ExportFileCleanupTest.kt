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

package org.astermail.android.util

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Resources
import androidx.test.core.app.ApplicationProvider
import io.mockk.mockk
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.astermail.android.export.ExportViewModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ExportFileCleanupTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val export_context = object : ContextWrapper(context) {
        private val text_resources = object : Resources(
            context.assets,
            context.resources.displayMetrics,
            context.resources.configuration,
        ) {
            override fun getText(id: Int): CharSequence = "text"
        }

        override fun getResources(): Resources = text_resources
    }
    private val dir = File(context.cacheDir, EXPORTS_CACHE_DIR_NAME)
    private val two_hours_ms = 2L * 60L * 60L * 1000L

    @Before
    fun set_up() {
        dir.deleteRecursively()
        dir.mkdirs()
    }

    @After
    fun tear_down() {
        dir.deleteRecursively()
    }

    private fun export_file(name: String, age_ms: Long): File =
        File(dir, name).apply {
            writeText("mail")
            assertTrue(setLastModified(System.currentTimeMillis() - age_ms))
        }

    @Test
    fun a_mailbox_export_left_behind_is_deleted() {
        val stale = export_file("aster_export_2026-12-22_0910.zip", two_hours_ms)

        assertEquals(1, purge_sensitive_export_files(context))

        assertFalse(stale.exists())
    }

    @Test
    fun a_mailbox_export_still_being_written_is_kept() {
        val recent = export_file("aster_export_2026-12-22_0910.zip", 0L)

        assertEquals(0, purge_sensitive_export_files(context))

        assertTrue(recent.exists())
    }

    @Test
    fun a_full_wipe_deletes_a_recent_mailbox_export() {
        val recent = export_file("aster_export_2026-12-22_0910.zip", 0L)

        assertEquals(1, purge_sensitive_export_files(context, 0L))

        assertFalse(recent.exists())
    }

    @Test
    fun other_files_are_left_alone() {
        val other = export_file("event.ics", two_hours_ms)

        assertEquals(0, purge_sensitive_export_files(context))

        assertTrue(other.exists())
    }

    @Test
    fun sharing_a_finished_export_keeps_it_through_the_next_cleanup() = runBlocking {
        val vm = ExportViewModel(mockk(), mockk(), mockk(), export_context)
        vm.set_include_mail(false)
        vm.set_include_contacts(false)
        vm.start_export()
        val file = withTimeout(10_000L) { vm.state.first { it.export_file != null } }.export_file!!
        assertTrue(is_sensitive_export_file_name(file.name))
        assertTrue(file.setLastModified(System.currentTimeMillis() - two_hours_ms))

        vm.share_export()

        assertEquals(0, purge_sensitive_export_files(context))
        assertTrue(file.exists())
    }
}

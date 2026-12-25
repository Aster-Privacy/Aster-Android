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
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.astermail.android.export.ExportViewModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ExportFileCleanupTest {
    @get:Rule
    val folder = TemporaryFolder()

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
        val vm = ExportViewModel(mockk(), mockk(), mockk(), mockk(), export_context)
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

    private fun file(name: String): File = folder.newFile(name).apply { writeText("mail") }

    @Test
    fun mail_exports_count_as_sensitive_in_every_format() {
        for (name in listOf(
            "aster_export_2026.mbox",
            "aster_export_2026.zip",
            "aster_export_2026.zip.part",
            "ASTER_EXPORT_2026.MBOX",
            "aster-recovery-codes.txt",
            "aster-aliases-export-1.zip",
        )) {
            assertTrue(name, is_sensitive_export_file_name(name))
        }
        assertFalse(is_sensitive_export_file_name("photo.jpg"))
        assertFalse(is_sensitive_export_file_name("notes.txt"))
    }

    @Test
    fun a_file_that_was_not_shared_is_deleted_at_once() = runTest {
        val export = file("aster_export_a.mbox")
        release_export_file(export, this)
        assertFalse(export.exists())
    }

    @Test
    fun a_shared_file_stays_readable_and_is_deleted_later() = runTest {
        val export = file("aster_export_b.zip")
        mark_export_file_shared(export)
        release_export_file(export, this)
        runCurrent()
        assertTrue(export.exists())
        advanceUntilIdle()
        assertFalse(export.exists())
    }

    @Test
    fun the_wait_after_sharing_runs_out() {
        val export = file("aster_export_c.zip")
        assertEquals(0L, shared_export_wait_ms(export, 1_000L))
        mark_export_file_shared(export, now_ms = 1_000L)
        assertEquals(SHARED_EXPORT_GRACE_MS, shared_export_wait_ms(export, 1_000L))
        assertEquals(0L, shared_export_wait_ms(export, 1_000L + SHARED_EXPORT_GRACE_MS))
    }

    @Test
    fun closing_the_screen_removes_only_mail_exports() {
        val finished = file("aster_export_d.mbox")
        val partial = file("aster_export_d.zip.part")
        val shared = file("aster_export_e.zip")
        val other = file("photo.jpg")
        mark_export_file_shared(shared)
        release_mail_export_files(folder.root)
        assertFalse(finished.exists())
        assertFalse(partial.exists())
        assertTrue(shared.exists())
        assertTrue(other.exists())
    }
}

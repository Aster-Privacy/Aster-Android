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

package org.astermail.android.ui.compose

import android.app.Application
import android.content.ContentResolver
import android.database.MatrixCursor
import android.net.Uri
import android.provider.OpenableColumns
import io.mockk.every
import io.mockk.mockk
import java.util.concurrent.CopyOnWriteArraySet
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.astermail.android.ui.settings.detail.import_file_details
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class compose_off_main_test {

    private val photo = Uri.parse("content://media/1")
    private val document = Uri.parse("content://files/2")

    private fun type_of(uri: Uri): String? = if (uri == photo) "image/png" else "application/pdf"

    @Test
    fun a_draft_is_handed_off_even_when_the_screen_closes_first() = runBlocking {
        val built = CompletableDeferred<String>()
        val handed = mutableListOf<String>()
        var captured = false
        val screen = CoroutineScope(Job() + Dispatchers.Default)
        val job = launch_draft_handoff(
            screen,
            {
                captured = true
                built.await()
            },
            { handed += it },
        )
        assertTrue("the body was not captured at the tap", captured)
        screen.cancel()
        built.complete("body")
        job.join()
        assertEquals(listOf("body"), handed)
    }

    @Test
    fun picked_images_are_looked_up_off_the_calling_thread_in_order() = runBlocking {
        val threads = CopyOnWriteArraySet<Thread>()
        val loaded = load_image_attachments(
            listOf(photo, document),
            {
                threads += Thread.currentThread()
                type_of(it)
            },
            {
                threads += Thread.currentThread()
                AttachmentItem(it, "a", 1L, "image/png")
            },
        )
        assertEquals(listOf(photo), loaded.map { it.first })
        assertTrue(threads.isNotEmpty())
        assertTrue(Thread.currentThread() !in threads)
        assertEquals(
            listOf(photo, document),
            load_image_attachments(listOf(photo, document), null) { null }.map { it.first },
        )
    }

    @Test
    fun a_clip_described_as_an_image_needs_no_type_lookup() {
        var lookups = 0
        val described = image_clip_uris(listOf(photo, document), true) {
            lookups += 1
            null
        }
        assertEquals(listOf(photo, document), described)
        assertEquals(0, lookups)
        assertEquals(listOf(photo), image_clip_uris(listOf(photo, document), false, ::type_of))
    }

    @Test
    fun import_file_details_are_read_off_the_calling_thread() = runBlocking {
        val resolver = mockk<ContentResolver>()
        var query_thread: Thread? = null
        every { resolver.query(any(), any(), any(), any(), any()) } answers {
            query_thread = Thread.currentThread()
            MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply {
                addRow(arrayOf<Any>("mail.mbox", 42L))
            }
        }
        assertEquals("mail.mbox" to 42L, import_file_details(resolver, document))
        assertNotSame(Thread.currentThread(), query_thread)
    }
}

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

package org.astermail.android.share

import android.app.Application
import android.net.Uri
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class share_stream_review_test {

    private val own = "org.astermail.android"
    private val flags = listOf(false, true)

    @Test
    fun the_verdict_matches_the_policy_for_every_caller_and_provider() {
        val schemes = listOf("content", "file", null)
        val authorities = listOf(
            null,
            own,
            "$own.fileprovider",
            "media",
            "0@media",
            "com.android.contacts",
            "com.android.providers.downloads.documents",
            "com.example.files",
        )
        for (scheme in schemes) for (authority in authorities)
            for (grant in flags) for (system in flags) for (storage in flags)
                for (access in ShareCallerAccess.entries) {
                    val caller = ShareCallerContext(own, grant, system, storage)
                    val verdict = share_stream_verdict_for(scheme, authority, caller, access)
                    for (owned in flags) {
                        val reviewed = when (verdict) {
                            share_stream_verdict.allowed -> true
                            share_stream_verdict.refused -> false
                            share_stream_verdict.needs_owner_check -> !owned
                        }
                        assertEquals(
                            "$scheme $authority $caller $access owned=$owned",
                            is_share_stream_allowed(scheme, authority, caller, access, owned),
                            reviewed,
                        )
                    }
                }
    }

    @Test
    fun owned_rows_are_dropped_and_the_lookup_leaves_the_calling_thread() = runBlocking {
        val clear = Uri.parse("content://com.example.files/1")
        val owned = Uri.parse("content://media/external/images/media/2")
        val foreign = Uri.parse("content://media/external/images/media/3")
        val looked_up = mutableListOf<Uri>()
        var lookup_thread: Thread? = null
        val kept = drop_owned_streams(SharePayload(stream_uris = listOf(clear, owned, foreign)), setOf(owned, foreign)) {
            looked_up += it
            lookup_thread = Thread.currentThread()
            it == owned
        }
        assertEquals(listOf(clear, foreign), kept?.stream_uris)
        assertEquals(listOf(owned, foreign), looked_up)
        assertNotSame(Thread.currentThread(), lookup_thread)
    }

    @Test
    fun nothing_is_published_when_only_owned_rows_were_shared() = runBlocking {
        val owned = Uri.parse("content://media/external/images/media/2")
        assertNull(drop_owned_streams(SharePayload(stream_uris = listOf(owned)), setOf(owned)) { true })
        val noted = drop_owned_streams(SharePayload(body = "note", stream_uris = listOf(owned)), setOf(owned)) { true }
        assertEquals("note", noted?.body)
        assertEquals(emptyList<Uri>(), noted?.stream_uris)
    }
}

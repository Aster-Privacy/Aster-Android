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

import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.astermail.android.api.auth.AuthApi
import org.astermail.android.api.auth.BatchProfilesResponse
import org.astermail.android.api.auth.PublicProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AsterProfileResolverLookupTest {

    private val picture = "data:image/png;base64,iVBORw0KGgo="

    @Test
    fun `one request looks up every new aster sender`() = runBlocking {
        val api = mockk<AuthApi>()
        val asked = slot<List<String>>()
        coEvery { api.batch_profiles(capture(asked)) } returns BatchProfilesResponse(
            mapOf("one@astermail.org" to PublicProfile(profile_picture = picture)),
        )
        val subject = AsterProfileResolver(dagger.Lazy { api })
        subject.resolve_pictures(listOf("One@AsterMail.org", "two@aster.cx", "one@astermail.org", "outside@example.com"))
        assertEquals(listOf("one@astermail.org", "two@aster.cx"), asked.captured)
        assertEquals(picture, subject.profiles.value["one@astermail.org"]?.profile_picture)
        assertNull(subject.profiles.value["outside@example.com"])
    }

    @Test
    fun `a resolved sender is not looked up again`() = runBlocking {
        val api = mockk<AuthApi>()
        coEvery { api.batch_profiles(any()) } returns BatchProfilesResponse(
            mapOf("one@astermail.org" to PublicProfile(profile_picture = picture)),
        )
        val subject = AsterProfileResolver(dagger.Lazy { api })
        subject.resolve_pictures(listOf("one@astermail.org", "two@astermail.org"))
        assertEquals(picture, subject.resolve_picture("one@astermail.org"))
        assertNull(subject.resolve_picture("two@astermail.org"))
        coVerify(exactly = 1) { api.batch_profiles(any()) }
    }

    @Test
    fun `outside senders never reach the network`() = runBlocking {
        val api = mockk<AuthApi>()
        val subject = AsterProfileResolver(dagger.Lazy { api })
        subject.resolve_pictures(listOf("someone@example.com"))
        assertNull(subject.resolve_picture("someone@example.com"))
        coVerify(exactly = 0) { api.batch_profiles(any()) }
    }

    private val found = BatchProfilesResponse(
        mapOf("one@astermail.org" to PublicProfile(profile_picture = picture)),
    )

    @Test
    fun `a direct lookup that ends after a clear is dropped`() = runBlocking {
        val api = mockk<AuthApi>()
        val started = CompletableDeferred<Unit>()
        val answer = CompletableDeferred<BatchProfilesResponse>()
        coEvery { api.batch_profiles(any()) } coAnswers {
            started.complete(Unit)
            answer.await()
        }
        val subject = AsterProfileResolver(dagger.Lazy { api })
        val lookup = async { subject.resolve_pictures(listOf("one@astermail.org")) }
        withTimeout(5_000) { started.await() }
        subject.clear()
        answer.complete(found)
        lookup.await()
        assertTrue(subject.profiles.value.isEmpty())
        assertEquals(picture, subject.resolve_picture("one@astermail.org"))
        coVerify(exactly = 2) { api.batch_profiles(any()) }
    }

    @Test
    fun `a queued lookup that ends after a clear is dropped`() = runBlocking {
        val api = mockk<AuthApi>()
        val started = CompletableDeferred<Unit>()
        val answer = CompletableDeferred<BatchProfilesResponse>()
        coEvery { api.batch_profiles(any()) } coAnswers {
            started.complete(Unit)
            answer.await()
        }
        val subject = AsterProfileResolver(dagger.Lazy { api })
        subject.request("one@astermail.org")
        withTimeout(5_000) { started.await() }
        subject.clear()
        answer.complete(found)
        delay(300)
        assertTrue(subject.profiles.value.isEmpty())
    }

    @Test
    fun `a queued lookup that fails after a clear is dropped`() = runBlocking {
        val api = mockk<AuthApi>()
        val started = CompletableDeferred<Unit>()
        val answer = CompletableDeferred<BatchProfilesResponse>()
        coEvery { api.batch_profiles(any()) } coAnswers {
            started.complete(Unit)
            answer.await()
        }
        val subject = AsterProfileResolver(dagger.Lazy { api })
        subject.request("one@astermail.org")
        withTimeout(5_000) { started.await() }
        subject.clear()
        answer.completeExceptionally(java.io.IOException("offline"))
        delay(300)
        assertTrue(subject.profiles.value.isEmpty())
    }

    @Test
    fun `clearing empties the cache before it returns`() {
        val subject = AsterProfileResolver(dagger.Lazy { mockk<AuthApi>() })
        subject.prime("one@astermail.org", "One", picture)
        subject.clear()
        assertTrue(subject.profiles.value.isEmpty())
    }

    private fun settings(allowed: () -> Boolean?): SenderLookupSettings =
        mockk { every { lookups_allowed() } answers { allowed() } }

    private suspend fun wait_for(subject: AsterProfileResolver, email: String) = withTimeout(10_000L) {
        while (!subject.profiles.value.containsKey(email)) delay(20L)
    }

    @Test
    fun `no lookup is made while lookups are off`() = runBlocking {
        val api = mockk<AuthApi>()
        val subject = AsterProfileResolver(dagger.Lazy { api }, settings { false })
        subject.resolve_pictures(listOf("one@astermail.org"))
        assertNull(subject.resolve_picture("one@astermail.org"))
        subject.request("two@astermail.org")
        wait_for(subject, "two@astermail.org")
        assertNull(subject.profiles.value["two@astermail.org"])
        coVerify(exactly = 0) { api.batch_profiles(any()) }
    }

    @Test
    fun `lookups start once they are turned on`() = runBlocking {
        val api = mockk<AuthApi>()
        coEvery { api.batch_profiles(any()) } returns BatchProfilesResponse(
            mapOf("one@astermail.org" to PublicProfile(profile_picture = picture)),
        )
        var allowed = false
        val subject = AsterProfileResolver(dagger.Lazy { api }, settings { allowed })
        assertNull(subject.resolve_picture("one@astermail.org"))
        allowed = true
        assertEquals(picture, subject.resolve_picture("one@astermail.org"))
        coVerify(exactly = 1) { api.batch_profiles(any()) }
    }

    @Test
    fun `a requested sender waits until the settings are known`() = runBlocking {
        val api = mockk<AuthApi>()
        coEvery { api.batch_profiles(any()) } returns BatchProfilesResponse(
            mapOf("one@astermail.org" to PublicProfile(profile_picture = picture)),
        )
        val checks = java.util.concurrent.atomic.AtomicInteger(0)
        val subject = AsterProfileResolver(
            dagger.Lazy { api },
            settings { if (checks.incrementAndGet() == 1) null else true },
        )
        subject.request("one@astermail.org")
        wait_for(subject, "one@astermail.org")
        assertEquals(picture, subject.profiles.value["one@astermail.org"]?.profile_picture)
        assertEquals(2, checks.get())
    }
}

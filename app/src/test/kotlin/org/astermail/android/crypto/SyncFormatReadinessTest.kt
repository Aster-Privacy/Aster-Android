//
// Aster Communications Inc.
//
// Copyright (c) 2026 Aster Communications Inc.
//
// This file is part of this project.
//
// This program is free software: you can redistribute it and/or modify
// it under the terms of the AGPLv3 as published by
// the Free Software Foundation, either version 3 of the License, or
// (at your option) any later version.
//
// This program is distributed in the hope that it will be useful,
// but WITHOUT ANY WARRANTY; without even the implied warranty of
// MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
// AGPLv3 for more details.
//
// You should have received a copy of the AGPLv3
// along with this program. If not, see <https://www.gnu.org/licenses/>.
//

package org.astermail.android.crypto

import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.astermail.android.api.ratchet.RatchetApi
import org.astermail.android.api.ratchet.SyncFormatReadinessResponse
import org.astermail.android.crypto.storage_rotation.ApiReply
import org.astermail.android.crypto.storage_rotation.BACKUP_BOUND_FIELD
import org.astermail.android.crypto.storage_rotation.BACKUP_COVERS_PUBLISHED_KEYS_FIELD
import org.astermail.android.crypto.storage_rotation.RegistrationBackupCheck
import org.astermail.android.crypto.storage_rotation.json_object
import org.astermail.android.crypto.storage_rotation.needs_backup_refresh
import org.astermail.android.crypto.storage_rotation.registration_backup_due
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SyncFormatReadinessTest {

    private val unbound = ApiReply(200, json_object(BACKUP_BOUND_FIELD to false))

    @Test
    fun `a registration check runs once for its own report`() {
        val checks = RegistrationBackupCheck()
        val owners = mutableListOf<String>()
        checks.reported("user-1", "user-1")
        checks.expect("user-1") { owners.add(it) }
        checks.reported("user-2", "user-2")
        assertTrue(owners.isEmpty())
        checks.reported("user-1", "user-1")
        checks.reported("user-1", "user-1")
        assertEquals(listOf("user-1"), owners)
    }

    @Test
    fun `a late registration report cannot run for another session`() {
        val checks = RegistrationBackupCheck()
        checks.expect("user-1") { error("stale check") }
        checks.reported("user-1", "user-2")
        checks.reported("user-1", "user-1")
    }

    @Test
    fun `a registration report rechecks only the new account after an early negative result`() = runBlocking {
        var ready = false
        var requests = 0
        sync_format_readiness.install {
            requests++
            SyncFormatReadiness(false, ready)
        }
        assertFalse(needs_backup_refresh(unbound, "user-1", false) { "user-1" })
        sync_format_readiness.current("user-2")
        ready = true
        assertFalse(sync_format_readiness.current("user-1").recovery_backup_v2)
        assertTrue(registration_backup_due(unbound, "user-1") { "user-1" })
        assertEquals(false, sync_format_readiness.peek("user-2").recovery_backup_v2_or_unknown)
        assertEquals(3, requests)
    }

    @Test
    fun `a capability report alone does not authorize a refresh`() = runBlocking {
        val current = ApiReply(200, json_object(BACKUP_BOUND_FIELD to true))
        sync_format_readiness.install { SyncFormatReadiness(true, true) }
        assertFalse(registration_backup_due(current, "user-1") { "user-1" })
        assertFalse(registration_backup_due(ApiReply(500), "user-1") { "user-1" })
        assertFalse(registration_backup_due(unbound, "user-1") { "user-2" })
        assertNull(sync_format_readiness.peek("user-1").recovery_backup_v2_or_unknown)
        sync_format_readiness.install { SyncFormatReadiness(true, false) }
        assertFalse(registration_backup_due(unbound, "user-1") { "user-1" })
        sync_format_readiness.install { null }
        assertFalse(registration_backup_due(unbound, "user-1") { "user-1" })
    }

    @Test
    fun `a cold refresh checks readiness before skipping a format change`() = runBlocking {
        sync_format_readiness.install { SyncFormatReadiness(false, true) }
        assertNull(sync_format_readiness.peek("user-1").recovery_backup_v2_or_unknown)
        assertTrue(needs_backup_refresh(unbound, "user-1", false) { "user-1" })
    }

    @Test
    fun `a format change waits until readiness is known for the same account`() = runBlocking {
        sync_format_readiness.install { null }
        assertFalse(needs_backup_refresh(unbound, "user-1", false) { "user-1" })
        sync_format_readiness.install { SyncFormatReadiness(true, false) }
        assertFalse(needs_backup_refresh(unbound, "user-1", false) { "user-1" })
        var owner = "user-1"
        sync_format_readiness.install {
            owner = "user-2"
            SyncFormatReadiness(true, true)
        }
        assertFalse(needs_backup_refresh(unbound, "user-1", false) { owner })
        assertNull(sync_format_readiness.peek("user-1").recovery_backup_v2_or_unknown)
    }

    @Test
    fun `prior binding and key coverage remain independent of format readiness`() = runBlocking {
        var requests = 0
        sync_format_readiness.install {
            requests++
            null
        }
        val current = ApiReply(200, json_object(BACKUP_BOUND_FIELD to true))
        val missing = ApiReply(200, json_object(BACKUP_COVERS_PUBLISHED_KEYS_FIELD to false))
        assertTrue(needs_backup_refresh(unbound, "user-1", true) { "user-1" })
        assertTrue(needs_backup_refresh(missing, "user-1", false) { "user-1" })
        assertFalse(needs_backup_refresh(current, "user-1", false) { "user-1" })
        assertFalse(needs_backup_refresh(unbound, "user-1", true) { "user-2" })
        assertFalse(needs_backup_refresh(ApiReply(500, unbound.data), "user-1", true) { "user-1" })
        assertEquals(0, requests)
    }

    private fun api(ratchet: Boolean, backup: Boolean): RatchetApi = mockk<RatchetApi>(relaxed = true).also {
        coEvery { it.fetch_sync_format_readiness() } returns SyncFormatReadinessResponse(ratchet, backup)
    }

    @Before
    fun setup() = sync_format_readiness.uninstall()

    @After
    fun teardown() = sync_format_readiness.uninstall()

    @Test
    fun `a ratchet api installs the readiness fetcher`() = runBlocking {
        sync_format_readiness.install_api(api(ratchet = true, backup = true))

        assertEquals(SyncFormatReadiness(true, true), sync_format_readiness.current("user-1"))
    }

    @Test
    fun `a fetcher is installed when no ratchet api was built yet`() = runBlocking {
        sync_format_readiness.install_api_if_absent { api(ratchet = false, backup = true) }

        assertEquals(SyncFormatReadiness(false, true), sync_format_readiness.current("user-1"))
    }

    @Test
    fun `a failed fetch is unknown rather than not ready`() = runBlocking {
        sync_format_readiness.install { null }

        val readiness = sync_format_readiness.current("user-1")

        assertFalse(readiness.known)
        assertNull(readiness.recovery_backup_v2_or_unknown)
        assertNull(sync_format_readiness.peek("user-1").recovery_backup_v2_or_unknown)
    }

    @Test
    fun `a thrown fetch is unknown`() = runBlocking {
        sync_format_readiness.install { throw IllegalStateException("offline") }

        assertNull(sync_format_readiness.current("user-1").recovery_backup_v2_or_unknown)
    }

    @Test
    fun `nothing fetched yet is unknown`() {
        assertNull(sync_format_readiness.peek("user-1").recovery_backup_v2_or_unknown)
    }

    @Test
    fun `a known answer reports its value`() = runBlocking {
        sync_format_readiness.install_api(api(ratchet = false, backup = false))

        assertEquals(false, sync_format_readiness.current("user-1").recovery_backup_v2_or_unknown)
        assertEquals(false, sync_format_readiness.peek("user-1").recovery_backup_v2_or_unknown)
    }

    @Test
    fun `an installed fetcher is kept`() = runBlocking {
        sync_format_readiness.install_api(api(ratchet = true, backup = true))
        sync_format_readiness.install_api_if_absent { api(ratchet = false, backup = false) }

        assertEquals(SyncFormatReadiness(true, true), sync_format_readiness.current("user-1"))
    }
}

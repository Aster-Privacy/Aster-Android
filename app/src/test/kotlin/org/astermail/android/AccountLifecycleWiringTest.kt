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

package org.astermail.android

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountLifecycleWiringTest {
    private fun source(path: String) = File("src/main/kotlin/org/astermail/android", path).readText()

    private fun before(text: String, guard: String, operation: String) {
        assertTrue(text.indexOf(guard) in 0 until text.indexOf(operation))
    }

    @Test
    fun contact_sync_checks_the_caller_and_authority_before_use() {
        val sync = source("contacts/sync/contact_sync_adapter.kt")
        before(sync, "Binder.getCallingUid() != android.os.Process.SYSTEM_UID", "syncAdapterBinder?.transact")
        before(sync, "authority != ContactSyncAccounts.AUTHORITY", "ContactSyncAccounts.aster_account_id")
    }

    @Test
    fun login_actions_are_private_and_require_unlock() {
        val notifier = source("notifications/LoginAlertNotifier.kt")
        assertFalse(notifier.substringAfter("val public_version = base_builder").substringBefore(".build()").contains(".addAction"))
        assertTrue(notifier.contains(".setAuthenticationRequired(true)"))
        for (receiver in listOf("LoginAlertActionReceiver", "MailNotificationActionReceiver")) {
            val body = source("notifications/" + receiver + ".kt").substringAfter("override fun onReceive")
            before(body, "if (!notification_unlocked(context)) return", "run_async {")
        }
    }

    @Test
    fun app_lock_closes_the_key_and_seals_both_secondary_stores() {
        val lock = source("security/AppLockStore.kt")
        val engage = lock.substringAfter("private fun engage_lock()").substringBefore("fun lock()")
        assertTrue(engage.contains("LockKeyHolder.close()"))
        assertTrue(engage.contains("clear_locked_keys()"))
        assertTrue(engage.contains("cancelAll()"))
        assertTrue(lock.contains("GuardDeviceStore.PREFS_NAME"))
        assertTrue(lock.contains("RatchetStateStore.sealed_store(context)"))
    }

    @Test
    fun switching_accounts_resets_visibility_before_installing_credentials() {
        val auth = source("auth/AuthRepository.kt")
        before(auth.substringAfter("private suspend fun restore_session_while_drain_paused"), "prepare_account_change()", "token_store.save(")
        val prepare = auth.substringAfter("private fun prepare_account_change()").substringBefore("private fun reset_folder_visibility()")
        assertTrue(prepare.contains("PersistentPushService.stop"))
        assertTrue(prepare.contains("reset_folder_visibility()"))
        assertTrue(prepare.contains("LockdownStore.set_enabled(context, true)"))
        assertTrue(auth.contains("start_if_enabled(context, account_changed = true)"))
    }

    @Test
    fun signature_previews_and_themes_respect_network_controls() {
        val preview = source("ui/compose/compose_screen.kt").substringAfter("fun signature_html_web_preview(")
        before(preview, "settings.blockNetworkLoads = true", "wv.loadDataWithBaseURL")
        before(preview, "Content-Security-Policy", "wv.loadDataWithBaseURL")
        for (name in listOf("theme_manifest", "remote_theme_store")) {
            assertTrue(source("ui/theme/" + name + ".kt").contains("LockdownStore.is_enabled(context)"))
        }
    }

    @Test
    fun account_cache_cleanup_covers_single_and_full_logout() {
        val auth = source("auth/AuthRepository.kt")
        assertTrue(auth.contains("clear_account_caches(account_id)"))
        assertTrue(auth.contains("clear_account_caches(current_id)"))
        assertTrue(auth.contains("clear_account_caches(null)"))
        assertTrue(auth.contains("favicon_miss_store.clear()"))
        assertTrue(auth.contains("preferences_cache.clear(id)"))
        assertTrue(source("AsterApplication.kt").contains(".diskCache(null)"))
    }
}

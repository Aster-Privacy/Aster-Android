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

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import org.astermail.android.ui.common.apply_secure_window
import org.astermail.android.ui.common.note_app_lock_launch
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withStarted
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.astermail.android.security.AppLockViewModel
import org.astermail.android.security.LockdownStore
import org.astermail.android.ui.common.aster_theme_root
import org.astermail.android.ui.compose.ComposeScreen

@AndroidEntryPoint
class ComposeActivity :
    androidx.fragment.app.FragmentActivity(),
    org.astermail.android.ui.common.SecureFlagHost {

    companion object {
        private const val extra_reply_to = "reply_to"
        private const val extra_mode = "mode"
        private const val extra_draft_id = "draft_id"
        private const val extra_prefill_to = "prefill_to"
        private const val extra_thread_ghost = "thread_ghost"
        private const val extra_selected_alias = "selected_alias"

        fun intent_for(
            context: Context,
            reply_to: String? = null,
            mode: String? = null,
            draft_id: String? = null,
            prefill_to: String? = null,
            thread_ghost_email: String? = null,
            selected_alias: String? = null,
        ): Intent {
            val document_key = when {
                !draft_id.isNullOrBlank() -> "draft/${Uri.encode(draft_id)}"
                !reply_to.isNullOrBlank() -> "${Uri.encode(mode.orEmpty().ifBlank { "reply" })}/${Uri.encode(reply_to)}"
                !prefill_to.isNullOrBlank() -> "new/${Uri.encode(prefill_to)}"
                else -> "new"
            }
            return Intent(context, ComposeActivity::class.java).apply {
                data = Uri.parse("aster-compose://$document_key")
                addFlags(
                    compose_launch_flags(
                        separate_window = org.astermail.android.settings.ComposeWindowPref.is_separate_window(context),
                        from_activity = context is android.app.Activity,
                    ),
                )
                putExtra(extra_reply_to, reply_to)
                putExtra(extra_mode, mode)
                putExtra(extra_draft_id, draft_id)
                putExtra(extra_prefill_to, prefill_to)
                putExtra(extra_thread_ghost, thread_ghost_email)
                putExtra(extra_selected_alias, selected_alias)
            }
        }
    }

    @javax.inject.Inject
    lateinit var app_lock_store: org.astermail.android.security.AppLockStore

    @javax.inject.Inject
    lateinit var auth_repository: dagger.Lazy<org.astermail.android.auth.AuthRepository>

    private val state_signing_out = "signing_out"

    private val is_signing_out = androidx.compose.runtime.mutableStateOf(false)

    private val secure_storage_ready = androidx.compose.runtime.mutableStateOf(
        org.astermail.android.storage.SecurePrefs.warm_complete.value,
    )

    private val lockdown_listener =
        android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            runOnUiThread { enforce_secure_flag() }
        }

    override fun attachBaseContext(new_base: Context) {
        super.attachBaseContext(org.astermail.android.settings.app_language.apply(new_base))
    }

    override fun onCreate(saved_instance_state: Bundle?) {
        super.onCreate(saved_instance_state)
        if (saved_instance_state?.getBoolean(state_signing_out) == true) {
            is_signing_out.value = true
            lifecycleScope.launch { open_main_after_sign_out() }
        }
        enforce_secure_flag()
        LockdownStore.register_listener(applicationContext, lockdown_listener)
        lifecycleScope.launch {
            app_lock_store.config_version.collect { enforce_secure_flag() }
        }
        if (!secure_storage_ready.value) {
            lifecycleScope.launch {
                org.astermail.android.storage.SecurePrefs.warm_complete.first { it }
                runCatching { app_lock_store.check_on_foreground() }
                enforce_secure_flag()
                secure_storage_ready.value = true
            }
        }
        val reply_to = intent?.getStringExtra(extra_reply_to)?.takeIf { it.isNotBlank() }
        val mode = intent?.getStringExtra(extra_mode)?.takeIf { it.isNotBlank() }
        val draft_id = intent?.getStringExtra(extra_draft_id)?.takeIf { it.isNotBlank() }
        val prefill_to = intent?.getStringExtra(extra_prefill_to)?.takeIf { it.isNotBlank() }
        val thread_ghost_email = intent?.getStringExtra(extra_thread_ghost)?.takeIf { it.isNotBlank() }
        val selected_alias = intent?.getStringExtra(extra_selected_alias)?.takeIf { it.isNotBlank() }
        enableEdgeToEdge()
        org.astermail.android.ui.common.install_aster_motion_scale(this)
        val boot_background_argb = org.astermail.android.ui.common.theme_boot_background_argb(this)
        setContent {
            if (!secure_storage_ready.value) {
                org.astermail.android.ui.common.aster_boot_placeholder(boot_background_argb)
                return@setContent
            }
            aster_theme_root {
                val lock_vm: AppLockViewModel = hiltViewModel()
                val is_locked by lock_vm.store.is_locked.collectAsStateWithLifecycle()
                val reveal_started by lock_vm.store.reveal_started.collectAsStateWithLifecycle()
                compose_lock_gate(
                    is_locked = is_locked,
                    is_revealing = reveal_started,
                    is_signing_out = is_signing_out.value,
                    background_argb = boot_background_argb,
                    lock_screen = {
                        org.astermail.android.ui.security.AppLockScreen(
                            store = lock_vm.store,
                            on_sign_out = { sign_out_from_lock() },
                        )
                    },
                    hosts = {
                        org.astermail.android.ui.common.sending_limit_host()
                        org.astermail.android.ui.mail.mail_link_host(warn = true)
                    },
                ) {
                    ComposeScreen(
                        on_back = { finish() },
                        on_sent = { close_to_main_task() },
                        reply_to = reply_to,
                        mode = mode,
                        draft_id = draft_id,
                        prefill_to = prefill_to,
                        thread_ghost_email = thread_ghost_email,
                        selected_alias = selected_alias,
                    )
                }
            }
        }
    }

    private fun sign_out_from_lock() {
        if (is_signing_out.value) return
        is_signing_out.value = true
        close_other_windows(this, kept_task_id = taskId)
        lifecycleScope.launch {
            auth_repository.get().logout_all()
            open_main_after_sign_out()
        }
    }

    private suspend fun open_main_after_sign_out() {
        lifecycle.withStarted {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
            )
            finish()
        }
    }

    override fun onSaveInstanceState(out_state: Bundle) {
        super.onSaveInstanceState(out_state)
        out_state.putBoolean(state_signing_out, is_signing_out.value)
    }

    private fun close_to_main_task() {
        if (!bring_main_task_forward()) {
            runCatching {
                startActivity(
                    Intent(this, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
        }
        finish()
    }

    private fun bring_main_task_forward(): Boolean {
        val manager = getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
            ?: return false
        val main_class_name = MainActivity::class.java.name
        val main_task = runCatching {
            manager.appTasks.firstOrNull { task ->
                val info = task.taskInfo ?: return@firstOrNull false
                info.baseActivity?.className == main_class_name ||
                    info.topActivity?.className == main_class_name
            }
        }.getOrNull() ?: return false
        return runCatching {
            main_task.moveToFront()
            true
        }.getOrDefault(false)
    }

    override fun onDestroy() {
        LockdownStore.unregister_listener(applicationContext, lockdown_listener)
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        app_lock_store.end_external_flow()
        enforce_secure_flag()
    }

    override fun onPause() {
        enforce_secure_flag()
        super.onPause()
    }

    override fun enforce_secure_flag() {
        val app_lock_configured = !app_lock_store.is_store_open() ||
            runCatching { app_lock_store.is_configured() }.getOrDefault(true)
        apply_secure_window(
            org.astermail.android.ui.common.SecureScreenGuard.is_active() ||
                LockdownStore.is_enabled(applicationContext) ||
                app_lock_configured,
        )
    }

    @Deprecated("Deprecated in Java")
    override fun startActivityForResult(intent: Intent, request_code: Int, options: Bundle?) {
        note_app_lock_launch(app_lock_store, intent)
        super.startActivityForResult(intent, request_code, options)
    }

    @Deprecated("Deprecated in Java")
    override fun startIntentSenderForResult(
        intent: android.content.IntentSender,
        request_code: Int,
        fill_in_intent: Intent?,
        flags_mask: Int,
        flags_values: Int,
        extra_flags: Int,
        options: Bundle?,
    ) {
        app_lock_store.begin_external_flow()
        super.startIntentSenderForResult(intent, request_code, fill_in_intent, flags_mask, flags_values, extra_flags, options)
    }
}

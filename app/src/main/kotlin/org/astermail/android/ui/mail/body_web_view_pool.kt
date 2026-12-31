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


package org.astermail.android.ui.mail

import android.content.Context
import android.content.ContextWrapper
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState

internal const val BODY_WEB_VIEW_WARM_DELAY_MS = 900L

internal const val BODY_WEB_VIEW_WARM_MIN_PROCESS_AGE_MS = 8_000L

internal fun body_web_view_warm_delay_ms(low_ram: Boolean, process_age_ms: Long): Long? {
    if (low_ram) return null
    return maxOf(BODY_WEB_VIEW_WARM_DELAY_MS, BODY_WEB_VIEW_WARM_MIN_PROCESS_AGE_MS - process_age_ms)
}

internal fun body_web_view_warm_allowed(resumed: Boolean, focused: Boolean, busy: Boolean): Boolean =
    resumed && focused && !busy

internal class body_web_view_warm_request(private var eligible: (() -> Boolean)?) {
    fun cancel() {
        eligible = null
    }

    fun can_start(): Boolean = eligible?.invoke() == true

    fun claim_on_idle(): Boolean {
        val allowed = can_start()
        cancel()
        return allowed
    }
}

internal object body_web_view_pool {
    private var spare: mail_body_web_view? = null
    private var spare_context: Context? = null
    private var pending: body_web_view_warm_request? = null
    private var delayed: Runnable? = null
    private val main = Handler(Looper.getMainLooper())

    fun warm(ctx: Context, eligible: () -> Boolean): (() -> Unit)? {
        if (Looper.myLooper() != Looper.getMainLooper()) return null
        if (spare != null || pending != null) return null
        val owner = lifecycle_owner_of(ctx) ?: return null
        val low_ram = runCatching {
            (ctx.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager)?.isLowRamDevice == true
        }.getOrDefault(false)
        val process_age_ms = android.os.SystemClock.uptimeMillis() - android.os.Process.getStartUptimeMillis()
        val delay_ms = body_web_view_warm_delay_ms(low_ram, process_age_ms) ?: return null
        val request = body_web_view_warm_request {
            owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) && eligible()
        }
        val task = Runnable {
            if (pending !== request) return@Runnable
            delayed = null
            if (!request.can_start()) {
                cancel_pending(request)
                return@Runnable
            }
            org.astermail.android.ui.common.WebViewGuard.prime(ctx) { available ->
                if (pending !== request) return@prime
                if (!available) {
                    cancel_pending(request)
                    return@prime
                }
                Looper.myQueue().addIdleHandler {
                    if (pending === request) pending = null
                    if (request.claim_on_idle() && spare == null) {
                        runCatching { mail_body_web_view(ctx) }.getOrNull()?.let { view ->
                            spare = view
                            spare_context = ctx
                            owner.lifecycle.addObserver(object : DefaultLifecycleObserver {
                                override fun onDestroy(owner: LifecycleOwner) {
                                    owner.lifecycle.removeObserver(this)
                                    release(ctx)
                                }
                            })
                        }
                    }
                    false
                }
            }
        }
        pending = request
        delayed = task
        if (!main.postDelayed(task, delay_ms)) {
            cancel_pending(request)
            return null
        }
        return { cancel_pending(request) }
    }

    private fun cancel_pending(request: body_web_view_warm_request) {
        if (pending !== request) return
        request.cancel()
        delayed?.let { main.removeCallbacks(it) }
        delayed = null
        pending = null
    }

    fun take(ctx: Context): mail_body_web_view? {
        if (Looper.myLooper() != Looper.getMainLooper()) return null
        pending?.let { cancel_pending(it) }
        val view = spare ?: return null
        if (spare_context !== ctx || view.destroyed || view.parent != null) return null
        spare = null
        spare_context = null
        return view
    }

    fun discard(view: mail_body_web_view) {
        if (spare !== view) return
        spare = null
        spare_context = null
        runCatching { view.destroy_without_renderer() }
    }

    fun release(ctx: Context? = null) {
        if (Looper.myLooper() != Looper.getMainLooper()) return
        pending?.let { cancel_pending(it) }
        if (ctx != null && spare_context !== ctx) return
        val view = spare ?: return
        spare = null
        spare_context = null
        runCatching { view.release_body() }
    }

    private fun lifecycle_owner_of(ctx: Context): LifecycleOwner? {
        var current: Context? = ctx
        while (current != null) {
            if (current is LifecycleOwner) return current
            current = (current as? ContextWrapper)?.baseContext
        }
        return null
    }
}

@Composable
internal fun warm_body_web_view(ready: Boolean, busy: () -> Boolean) {
    val ctx = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val state by lifecycle.currentStateAsState()
    val window = LocalWindowInfo.current
    val latest_busy by rememberUpdatedState(busy)
    val enabled = ready && body_web_view_warm_allowed(
        state.isAtLeast(Lifecycle.State.RESUMED),
        window.isWindowFocused,
        busy(),
    )
    LaunchedEffect(ready) {
        if (ready) org.astermail.android.crypto.pgp_warm_up.start()
    }
    DisposableEffect(ctx, lifecycle, window, enabled) {
        val cancel = if (enabled) {
            body_web_view_pool.warm(ctx) {
                body_web_view_warm_allowed(
                    lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED),
                    window.isWindowFocused,
                    latest_busy(),
                )
            }
        } else null
        onDispose { cancel?.invoke() }
    }
}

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

package org.astermail.android.notifications

import coil.request.ImageRequest
import java.net.URI
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import org.astermail.android.api.BuildConfig as ApiBuildConfig
import org.astermail.android.mail.is_aster_domain
import org.astermail.android.security.SenderTrustMessage
import org.astermail.android.security.checked_saved_name
import org.astermail.android.security.saved_contact_name

internal enum class SenderPictureSource { Inline, AsterHost, CachedOnly }

internal fun sender_picture_source(url: String, api_host: String): SenderPictureSource? {
    val trimmed = url.trim()
    if (trimmed.startsWith("data:image/", ignoreCase = true)) return SenderPictureSource.Inline
    val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
    if (!uri.scheme.equals("https", ignoreCase = true)) return null
    val host = uri.host?.lowercase(Locale.ROOT)?.trimEnd('.')?.takeIf { it.isNotBlank() } ?: return null
    val api = api_host.trim().lowercase(Locale.ROOT)
    val own_host = (api.isNotEmpty() && host == api) ||
        generateSequence(host) { it.substringAfter('.', "").takeIf { rest -> rest.contains('.') } }
            .any { is_aster_domain(it) }
    return if (own_host) SenderPictureSource.AsterHost else SenderPictureSource.CachedOnly
}

internal val aster_api_host: String by lazy {
    runCatching { URI(ApiBuildConfig.API_BASE_URL).host.orEmpty() }.getOrDefault("")
}

internal fun allowed_profile_picture(url: String?, api_host: String = aster_api_host): String? {
    val trimmed = url?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return when (sender_picture_source(trimmed, api_host)) {
        SenderPictureSource.Inline -> trimmed
        SenderPictureSource.AsterHost -> trimmed.takeIf { it.toHttpUrlOrNull()?.let { parsed -> is_aster_picture_url(parsed, api_host) } == true }
        SenderPictureSource.CachedOnly, null -> null
    }
}

internal fun is_aster_picture_url(url: HttpUrl, api_host: String = aster_api_host): Boolean =
    sender_picture_source(url.toString(), api_host) == SenderPictureSource.AsterHost

internal object SenderPictureRequest

internal fun ImageRequest.Builder.sender_picture(): ImageRequest.Builder =
    tag(SenderPictureRequest::class.java, SenderPictureRequest)

internal fun sender_picture_redirect_guard(
    is_allowed: (HttpUrl) -> Boolean = { is_aster_picture_url(it) },
): Interceptor = Interceptor { chain ->
    val request = chain.request()
    val response = chain.proceed(request)
    if (request.tag(SenderPictureRequest::class.java) == null || !response.isRedirect) return@Interceptor response
    val target = response.header("Location")?.let { request.url.resolve(it) }
    if (target != null && is_allowed(target)) return@Interceptor response
    response.newBuilder().removeHeader("Location").build()
}

internal suspend fun <T> within_avatar_budget(
    budget: NotificationAvatarBudget,
    clock: () -> Long = System::currentTimeMillis,
    block: suspend () -> T?,
): T? {
    val allowance = budget.allowance()
    if (allowance <= 0L) return null
    val started = clock()
    return try {
        withTimeoutOrNull(allowance) { block() }
    } catch (cancelled: CancellationException) {
        currentCoroutineContext().ensureActive()
        null
    } catch (_: Throwable) {
        null
    } finally {
        budget.spend(clock() - started)
    }
}

internal suspend fun <T> resolve_sender_picture(
    known_url: () -> String?,
    lookup_url: suspend () -> String?,
    load: suspend (url: String, allow_network: Boolean) -> T?,
    api_host: String,
    budget: NotificationAvatarBudget,
    clock: () -> Long = System::currentTimeMillis,
): T? {
    val known = runCatching { known_url() }.getOrNull()?.takeIf { it.isNotBlank() }
    val url = known
        ?: within_avatar_budget(budget, clock) { lookup_url() }?.takeIf { it.isNotBlank() }
        ?: return null
    val source = sender_picture_source(url, api_host) ?: return null
    return within_avatar_budget(budget, clock) { load(url, source == SenderPictureSource.AsterHost) }
}

internal suspend fun <T> sender_icon_or_initials(picture: suspend () -> T?, initials: () -> T?): T? {
    val loaded = try {
        picture()
    } catch (cancelled: CancellationException) {
        currentCoroutineContext().ensureActive()
        null
    } catch (_: Throwable) {
        null
    }
    return loaded ?: runCatching { initials() }.getOrNull()
}

internal suspend fun warm_avatar_trust(
    settings: NotificationAvatarSettings,
    content_hidden: Boolean,
    budget: NotificationAvatarBudget,
    ready: () -> Boolean,
    warm: suspend () -> Boolean,
): Boolean {
    if (content_hidden || !settings.show_pictures) return false
    if (runCatching { ready() }.getOrDefault(false)) return true
    within_avatar_budget(budget) { warm() }
    return runCatching { ready() }.getOrDefault(false)
}

internal suspend fun prepare_sender_avatars(
    settings: NotificationAvatarSettings,
    content_hidden: Boolean,
    trust_budget: NotificationAvatarBudget,
    picture_budget: NotificationAvatarBudget,
    ready: () -> Boolean,
    warm: suspend () -> Boolean,
    prefetch: suspend () -> Unit,
): Boolean {
    if (content_hidden || !settings.show_pictures) return false
    return coroutineScope {
        val lookup = if (settings.low_network) null else async { within_avatar_budget(picture_budget) { prefetch() } }
        val trusted = warm_avatar_trust(settings, content_hidden, trust_budget, ready, warm)
        lookup?.await()
        trusted
    }
}

internal fun avatar_prefetch_email(message: SenderTrustMessage?, shown_email: String): String? {
    if (message == null || message.is_external != false) return null
    val lower = shown_email.trim().lowercase(Locale.ROOT)
    if (!lower.contains('@') || !is_aster_domain(lower.substringAfter('@', ""))) return null
    return lower
}

internal suspend fun warm_saved_names(ready: () -> Boolean, warm: suspend () -> Boolean) {
    if (runCatching { ready() }.getOrDefault(false)) return
    within_avatar_budget(NotificationAvatarBudget()) { warm() }
}

internal fun push_sender_name(message: SenderTrustMessage?, fallback: String): String =
    checked_saved_name(message).ifEmpty { fallback }

internal fun push_needs_sender_check(message: SenderTrustMessage?, shown_name: String, shown_email: String): Boolean {
    if (message != null) return false
    val saved_name = saved_contact_name(shown_email)
    return saved_name.isNotEmpty() && saved_name != shown_name.trim()
}

internal fun push_trust_message(
    item_type: String?,
    is_external: Boolean?,
    sender_name: String?,
    sender_email: String?,
    display_sender_name: String?,
    display_sender_email: String?,
    sender_verification: String?,
): SenderTrustMessage? {
    if (item_type != "received" || is_external != false) return null
    val email = sender_email?.trim()?.takeIf { it.contains('@') } ?: return null
    return SenderTrustMessage(
        sender_name = sender_name,
        sender_email = email,
        display_sender_name = display_sender_name,
        display_sender_email = display_sender_email,
        is_external = false,
        sender_verification = sender_verification,
    )
}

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

package org.astermail.android.billing

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent
import kotlinx.coroutines.flow.MutableStateFlow
import org.astermail.android.MAIL_WEB_URL
import org.astermail.android.PRIMARY_WEB_LINK_HOST
import org.astermail.android.SITE_PRICING_URL
import org.astermail.android.is_web_link_host
import org.astermail.android.ui.mail.keep_web_link_closed

const val BILLING_RETURN_HOST = PRIMARY_WEB_LINK_HOST
const val BILLING_RETURN_PATH = "/settings/billing"
const val BILLING_RETURN_BASE = "https://$BILLING_RETURN_HOST$BILLING_RETURN_PATH"
const val BILLING_RETURN_SUCCESS = "$BILLING_RETURN_BASE?billing=success"
const val BILLING_RETURN_CANCELLED = "$BILLING_RETURN_BASE?billing=cancelled"
const val PRICING_URL = SITE_PRICING_URL
const val FAMILY_MANAGE_URL = "$MAIL_WEB_URL/settings/family"
const val CREDITS_URL = "$MAIL_WEB_URL/settings/credits"
const val ACADEMIC_URL = "$MAIL_WEB_URL/settings/billing?academic=1"

enum class billing_return_outcome { success, cancelled, open }

object billing_return_store {
    val outcome = MutableStateFlow<billing_return_outcome?>(null)
}

fun parse_billing_return(uri: Uri?): billing_return_outcome? {
    if (uri == null) return null
    if (uri.scheme != "https" || !is_web_link_host(uri.host)) return null
    if (uri.path?.trimEnd('/') != BILLING_RETURN_PATH) return null
    val value = uri.getQueryParameter("billing") ?: uri.getQueryParameter("addon_purchase") ?: return billing_return_outcome.open
    return when (value) {
        "success" -> billing_return_outcome.success
        "cancelled", "canceled", "cancel" -> billing_return_outcome.cancelled
        else -> billing_return_outcome.open
    }
}

private tailrec fun Context.billing_link_activity(): android.app.Activity? = when (this) {
    is android.app.Activity -> this
    is android.content.ContextWrapper -> baseContext.billing_link_activity()
    else -> null
}

fun open_billing_tab(context: Context, url: String): Boolean {
    if (keep_web_link_closed(context, url)) return false
    val uri = Uri.parse(url)
    if (uri.host == "play.google.com") {
        val activity = context.billing_link_activity()
        val opened = if (activity != null) {
            runCatching {
                activity.startActivity(Intent(Intent.ACTION_VIEW, uri).setPackage(PLAY_STORE_PACKAGE))
            }.isSuccess || runCatching {
                activity.startActivity(Intent(Intent.ACTION_VIEW, uri))
            }.isSuccess
        } else {
            runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.isSuccess
        }
        if (opened) return true
    }
    val tab = runCatching {
        CustomTabsIntent.Builder().setShowTitle(true).build().apply {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            launchUrl(context, uri)
        }
    }
    if (tab.isSuccess) return true
    return runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.isSuccess
}

fun open_billing_in_app(context: Context) {
    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(BILLING_RETURN_BASE))
        .setPackage(context.packageName)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    runCatching { context.startActivity(intent) }
}

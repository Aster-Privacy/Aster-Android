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

import org.astermail.android.R
import org.astermail.android.api.billing.SubscriptionResponse
import org.astermail.android.api.billing.YearlySwitchOffer
import org.astermail.android.api.settings.SubscriptionInfo

private val INVOICE_PAY_HOSTS = setOf("invoice.stripe.com")

fun trusted_invoice_pay_url(url: String?): String? {
    val raw = url?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val uri = runCatching { java.net.URI(raw) }.getOrNull() ?: return null
    if (uri.scheme?.lowercase() != "https") return null
    if (uri.rawUserInfo != null) return null
    if (uri.port != -1 && uri.port != 443) return null
    if (uri.host?.lowercase() !in INVOICE_PAY_HOSTS) return null
    return raw
}

fun payment_approval_url(
    payment_action_required: Boolean,
    pay_url: String?,
    cancel_at_period_end: Boolean,
    payment_failed: Boolean,
): String? {
    if (payment_failed || !payment_action_required || cancel_at_period_end) return null
    return trusted_invoice_pay_url(pay_url)
}

fun payment_approval_url(sub: SubscriptionResponse?, payment_failed: Boolean): String? =
    sub?.let { payment_approval_url(it.payment_action_required, it.pay_url, it.cancel_at_period_end, payment_failed) }

fun payment_approval_url(sub: SubscriptionInfo?, payment_failed: Boolean): String? =
    sub?.let { payment_approval_url(it.payment_action_required, it.pay_url, it.cancel_at_period_end, payment_failed) }

fun card_decline_notice_res(reason: String?): Int = when (reason) {
    "insufficient_funds" -> R.string.card_declined_insufficient_funds
    "expired_card" -> R.string.card_declined_expired_card
    "card_details" -> R.string.card_declined_card_details
    "card_not_supported" -> R.string.card_declined_card_not_supported
    "authentication_required" -> R.string.card_declined_authentication_required
    "try_again" -> R.string.card_declined_try_again
    "limit_exceeded" -> R.string.card_declined_limit_exceeded
    else -> R.string.card_declined_contact_bank
}

fun checkout_decline_res(reason: String?): Int = when (reason) {
    "insufficient_funds" -> R.string.checkout_decline_insufficient_funds
    "expired_card" -> R.string.checkout_decline_expired_card
    "card_details" -> R.string.checkout_decline_card_details
    "card_not_supported" -> R.string.checkout_decline_card_not_supported
    "authentication_required" -> R.string.checkout_sca_required
    "try_again" -> R.string.checkout_decline_try_again
    "limit_exceeded" -> R.string.checkout_decline_limit_exceeded
    else -> R.string.checkout_decline_contact_bank
}

fun billing_server_code_res(code: String?, decline_reason: String?): Int? = when (code) {
    "CARD_DECLINED" -> checkout_decline_res(decline_reason)
    "SCA_REQUIRED" -> R.string.checkout_sca_required
    "COLLECTION_FAILED" -> R.string.checkout_collection_failed
    else -> null
}

fun yearly_switch_offer_for(sub: SubscriptionResponse?, is_play_sub: Boolean): YearlySwitchOffer? {
    val offer = sub?.yearly_switch_offer ?: return null
    if (is_play_sub || sub.is_lifetime || sub.cancel_at_period_end) return null
    if (sub.has_stripe_subscription == false || is_crypto_provider(sub.payment_provider)) return null
    if (sub.status.trim().lowercase() !in setOf("active", "trialing")) return null
    if (!sub.payment_failed_at.isNullOrBlank() || sub.payment_action_required) return null
    if (normalize_billing_interval(sub.plan.billing_period) != "month") return null
    if (offer.plan_code.isBlank() || offer.plan_code != sub.plan.code) return null
    if (offer.saving_cents <= 0 || offer.yearly_price_cents <= 0 || offer.monthly_price_cents <= 0) return null
    return offer
}

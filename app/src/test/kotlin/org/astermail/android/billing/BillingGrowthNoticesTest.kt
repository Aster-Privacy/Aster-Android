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
import org.astermail.android.api.ApiError
import org.astermail.android.api.billing.PlanInfo
import org.astermail.android.api.billing.SubscriptionResponse
import org.astermail.android.api.billing.YearlySwitchOffer
import org.astermail.android.api.settings.SubscriptionInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class BillingGrowthNoticesTest {
    private val pay_url = "https://invoice.stripe.com/i/acct_1/test_abc"

    private val offer = YearlySwitchOffer(
        plan_code = "nova",
        monthly_price_cents = 300,
        yearly_price_cents = 3000,
        saving_cents = 600,
    )

    private fun monthly_sub(
        offer: YearlySwitchOffer? = this.offer,
        billing_period: String? = "month",
        status: String = "active",
    ) = SubscriptionResponse(
        plan = PlanInfo(code = "nova", name = "Nova", billing_period = billing_period),
        status = status,
        has_stripe_subscription = true,
        payment_provider = "stripe",
        yearly_switch_offer = offer,
    )

    @Test
    fun invoice_link_must_be_https_on_the_stripe_invoice_host() {
        assertEquals(pay_url, trusted_invoice_pay_url(pay_url))
        assertNull(trusted_invoice_pay_url("http://invoice.stripe.com/i/acct_1"))
        assertNull(trusted_invoice_pay_url("https://invoice.stripe.com.evil.example/i/acct_1"))
        assertNull(trusted_invoice_pay_url("https://evil.example/invoice.stripe.com"))
        assertNull(trusted_invoice_pay_url("https://user:pass@invoice.stripe.com/i/acct_1"))
        assertNull(trusted_invoice_pay_url("https://invoice.stripe.com:8443/i/acct_1"))
        assertNull(trusted_invoice_pay_url("javascript:alert(1)"))
        assertNull(trusted_invoice_pay_url(""))
        assertNull(trusted_invoice_pay_url(null))
    }

    @Test
    fun approval_banner_needs_action_flag_and_trusted_link() {
        val sub = SubscriptionResponse(status = "active", payment_action_required = true, pay_url = pay_url)
        assertEquals(pay_url, payment_approval_url(sub, payment_failed = false))
        assertNull(payment_approval_url(sub.copy(payment_action_required = false), payment_failed = false))
        assertNull(payment_approval_url(sub.copy(pay_url = "https://evil.example/pay"), payment_failed = false))
        assertNull(payment_approval_url(sub.copy(cancel_at_period_end = true), payment_failed = false))
        assertNull(payment_approval_url(sub, payment_failed = true))
        assertNull(payment_approval_url(null as SubscriptionResponse?, payment_failed = false))
    }

    @Test
    fun inbox_banner_reads_the_same_fields_from_the_settings_subscription() {
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        val info = json.decodeFromString(
            SubscriptionInfo.serializer(),
            """{"status":"active","payment_action_required":true,"pay_url":"$pay_url","cancel_at_period_end":false}""",
        )
        assertEquals(pay_url, payment_approval_url(info, payment_failed = false))
        assertNull(payment_approval_url(info.copy(pay_url = "http://invoice.stripe.com/i/x"), payment_failed = false))
        assertNull(payment_approval_url(info, payment_failed = true))
        assertNull(payment_approval_url(null as SubscriptionInfo?, payment_failed = false))
    }

    @Test
    fun decline_reasons_map_to_their_own_copy() {
        assertEquals(R.string.checkout_decline_insufficient_funds, checkout_decline_res("insufficient_funds"))
        assertEquals(R.string.checkout_decline_expired_card, checkout_decline_res("expired_card"))
        assertEquals(R.string.checkout_decline_card_details, checkout_decline_res("card_details"))
        assertEquals(R.string.checkout_decline_card_not_supported, checkout_decline_res("card_not_supported"))
        assertEquals(R.string.checkout_sca_required, checkout_decline_res("authentication_required"))
        assertEquals(R.string.checkout_decline_try_again, checkout_decline_res("try_again"))
        assertEquals(R.string.checkout_decline_limit_exceeded, checkout_decline_res("limit_exceeded"))
        assertEquals(R.string.checkout_decline_contact_bank, checkout_decline_res("contact_bank"))
        assertEquals(R.string.checkout_decline_contact_bank, checkout_decline_res("something_new"))
        assertEquals(R.string.checkout_decline_contact_bank, checkout_decline_res(null))
    }

    @Test
    fun renewal_decline_reasons_map_to_billing_tab_copy() {
        assertEquals(R.string.card_declined_insufficient_funds, card_decline_notice_res("insufficient_funds"))
        assertEquals(R.string.card_declined_expired_card, card_decline_notice_res("expired_card"))
        assertEquals(R.string.card_declined_card_details, card_decline_notice_res("card_details"))
        assertEquals(R.string.card_declined_card_not_supported, card_decline_notice_res("card_not_supported"))
        assertEquals(R.string.card_declined_authentication_required, card_decline_notice_res("authentication_required"))
        assertEquals(R.string.card_declined_try_again, card_decline_notice_res("try_again"))
        assertEquals(R.string.card_declined_limit_exceeded, card_decline_notice_res("limit_exceeded"))
        assertEquals(R.string.card_declined_contact_bank, card_decline_notice_res("unknown"))
        assertEquals(R.string.card_declined_contact_bank, card_decline_notice_res(null))
    }

    @Test
    fun server_codes_map_to_checkout_copy() {
        assertEquals(R.string.checkout_decline_expired_card, billing_server_code_res("CARD_DECLINED", "expired_card"))
        assertEquals(R.string.checkout_decline_limit_exceeded, billing_server_code_res("CARD_DECLINED", "limit_exceeded"))
        assertEquals(R.string.checkout_sca_required, billing_server_code_res("CARD_DECLINED", "authentication_required"))
        assertEquals(R.string.checkout_decline_contact_bank, billing_server_code_res("CARD_DECLINED", null))
        assertEquals(R.string.checkout_decline_contact_bank, billing_server_code_res("CARD_DECLINED", "unknown"))
        assertEquals(R.string.checkout_sca_required, billing_server_code_res("SCA_REQUIRED", null))
        assertEquals(R.string.checkout_collection_failed, billing_server_code_res("COLLECTION_FAILED", null))
        assertNull(billing_server_code_res("RATE_LIMIT_EXCEEDED", null))
        assertNull(billing_server_code_res(null, null))
    }

    @Test
    fun yearly_offer_shows_for_monthly_card_subscribers_only() {
        assertNotNull(yearly_switch_offer_for(monthly_sub(), is_play_sub = false))
        assertNull(yearly_switch_offer_for(monthly_sub(), is_play_sub = true))
        assertNull(yearly_switch_offer_for(monthly_sub(offer = null), is_play_sub = false))
        assertNull(yearly_switch_offer_for(monthly_sub(billing_period = "year"), is_play_sub = false))
        assertNull(yearly_switch_offer_for(monthly_sub(status = "past_due"), is_play_sub = false))
        assertNull(yearly_switch_offer_for(monthly_sub().copy(cancel_at_period_end = true), is_play_sub = false))
        assertNull(yearly_switch_offer_for(monthly_sub().copy(payment_provider = "crypto_native"), is_play_sub = false))
        assertNull(yearly_switch_offer_for(monthly_sub().copy(has_stripe_subscription = false), is_play_sub = false))
        assertNull(yearly_switch_offer_for(monthly_sub().copy(payment_action_required = true), is_play_sub = false))
        assertNull(yearly_switch_offer_for(monthly_sub(offer = offer.copy(plan_code = "star")), is_play_sub = false))
        assertNull(yearly_switch_offer_for(monthly_sub(offer = offer.copy(saving_cents = 0)), is_play_sub = false))
    }

    @Test
    fun conflict_errors_carry_the_decline_reason() {
        val declined = ApiError.Conflict(
            detail = "Card declined",
            code = "CARD_DECLINED",
            details = mapOf("reason" to "insufficient_funds"),
        )
        assertEquals(R.string.checkout_decline_insufficient_funds, billing_decline_res(declined))
        assertEquals(R.string.checkout_sca_required, billing_decline_res(ApiError.Conflict("x", code = "SCA_REQUIRED")))
        assertNull(billing_decline_res(ApiError.Conflict("x", code = "CONFLICT")))
        assertNull(billing_decline_res(ApiError.NetworkError))
        assertNull(billing_decline_res(null))
    }
}

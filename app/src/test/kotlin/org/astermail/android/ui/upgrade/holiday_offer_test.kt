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

package org.astermail.android.ui.upgrade

import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import org.astermail.android.api.billing.GooglePlayConfigResponse
import org.astermail.android.api.billing.GooglePlayProduct
import org.astermail.android.api.billing.GooglePlaySpecialOffer
import org.astermail.android.billing.BillingUiState
import org.astermail.android.billing.PlayOffer
import org.astermail.android.billing.play_special_offer_from_ids
import org.astermail.android.billing.play_special_offer_key
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HolidayOfferTest {

    private val holiday_terms = listOf(
        "star:year",
        "nova:month", "nova:year",
        "supernova:month", "supernova:year",
        "duo:month", "duo:year",
        "family:month", "family:year",
    )

    private val holiday_ids = mapOf(
        "nova_product:monthly" to "holiday-40-12m",
        "nova_product:yearly" to "holiday-40-1y",
        "star_product:yearly" to "holiday-40-1y",
    )

    private val products = listOf(
        GooglePlayProduct("nova_product", "nova", listOf("monthly", "yearly")),
        GooglePlayProduct("star_product", "star", listOf("monthly", "yearly")),
    )

    private fun play_offer(product: String, base: String, offer_id: String?, interval: String, micros: Long) = PlayOffer(
        product_id = product,
        base_plan_id = base,
        offer_token = "token_${base}_$offer_id",
        formatted_price = "$" + (micros / 1_000_000.0),
        price_micros = micros,
        currency_code = "USD",
        billing_interval = interval,
        offer_id = offer_id,
    )

    private val billing = BillingUiState(
        play_products = products,
        play_special_offers = listOf(
            GooglePlaySpecialOffer("nova_product", "yearly", "half-price-1y", 50, 12),
            GooglePlaySpecialOffer("nova_product", "monthly", "half-price-12m", 50, 12),
        ),
        play_offers = listOf(
            play_offer("nova_product", "yearly", null, "year", 86_990_000),
            play_offer("nova_product", "yearly", "half-price-1y", "year", 86_990_000),
            play_offer("nova_product", "yearly", "holiday-40-1y", "year", 86_990_000),
            play_offer("nova_product", "monthly", null, "month", 8_990_000),
            play_offer("nova_product", "monthly", "half-price-12m", "month", 8_990_000),
            play_offer("nova_product", "monthly", "holiday-40-12m", "month", 8_990_000),
            play_offer("star_product", "yearly", null, "year", 28_990_000),
            play_offer("star_product", "yearly", "holiday-40-1y", "year", 28_990_000),
        ),
    )

    private fun holiday_offer(ids: Map<String, String>? = holiday_ids) = SpecialOfferState(
        available = true,
        percent_off = 40,
        duration_months = 12,
        eligible_terms = holiday_terms,
        theme = "holiday",
        play_offer_ids = ids,
    )

    @Test
    fun `theme maps holiday, black friday and legacy`() {
        assertEquals(special_offer_theme.holiday, special_offer_theme_for("holiday"))
        assertEquals(special_offer_theme.holiday, special_offer_theme_for(" Holiday "))
        assertEquals(special_offer_theme.black_friday, special_offer_theme_for("black_friday"))
        assertEquals(special_offer_theme.legacy, special_offer_theme_for(null))
        assertEquals(special_offer_theme.legacy, special_offer_theme_for(""))
        assertEquals(special_offer_theme.legacy, special_offer_theme_for("summer"))
        assertEquals(special_offer_theme.holiday, holiday_offer().visual_theme)
    }

    @Test
    fun `offer id map survives the cache round trip`() {
        assertEquals(holiday_ids, decode_play_offer_ids(encode_play_offer_ids(holiday_ids)))
        assertEquals(emptyMap<String, String>(), decode_play_offer_ids(encode_play_offer_ids(emptyMap())))
        assertNull(decode_play_offer_ids(encode_play_offer_ids(null)))
    }

    @Test
    fun `offer id map picks the exact play offer`() {
        val config = GooglePlayConfigResponse(special_offers = billing.play_special_offers)
        assertEquals("nova_product:yearly", play_special_offer_key("nova_product", "yearly"))
        assertEquals(
            "holiday-40-1y",
            play_special_offer_from_ids(holiday_ids, config, "nova_product", "yearly")?.offer_id,
        )
        assertEquals(
            "holiday-40-12m",
            play_special_offer_from_ids(holiday_ids, config, "nova_product", "monthly")?.offer_id,
        )
        assertNull(play_special_offer_from_ids(holiday_ids, config, "star_product", "monthly"))
        assertNull(play_special_offer_from_ids(emptyMap(), config, "nova_product", "yearly"))
    }

    @Test
    fun `missing offer id map falls back to the half price offers`() {
        val config = GooglePlayConfigResponse(special_offers = billing.play_special_offers)
        assertEquals("half-price-1y", play_special_offer_from_ids(null, config, "nova_product", "yearly")?.offer_id)
        assertEquals("half-price-12m", play_special_offer_from_ids(null, config, "nova_product", "monthly")?.offer_id)
    }

    @Test
    fun `holiday route buys the mapped offer id`() {
        assertEquals(
            OfferRoute.Play("nova_product", "yearly", "holiday-40-1y"),
            offer_checkout_route(holiday_offer(), billing, "nova", "year", true),
        )
        assertEquals(
            OfferRoute.Play("nova_product", "monthly", "holiday-40-12m"),
            offer_checkout_route(holiday_offer(), billing, "nova", "month", true),
        )
        assertEquals(
            OfferRoute.Play("star_product", "yearly", "holiday-40-1y"),
            offer_checkout_route(holiday_offer(), billing, "star", "year", true),
        )
    }

    @Test
    fun `star monthly is not offered`() {
        assertEquals(OfferRoute.None, offer_checkout_route(holiday_offer(), billing, "star", "month", true))
        assertEquals(OfferRoute.None, offer_checkout_route(holiday_offer(), billing, "star", "month", false))
    }

    @Test
    fun `older backend without the map keeps the half price route`() {
        val legacy = holiday_offer(ids = null).copy(percent_off = 50, theme = "black_friday")
        assertEquals(
            OfferRoute.Play("nova_product", "yearly", null),
            offer_checkout_route(legacy, billing, "nova", "year", true),
        )
    }

    @Test
    fun `play target uses the mapped offer prices`() {
        val target = play_special_target_for(
            offer_play_config(billing),
            billing.play_offers,
            billing.play_products,
            "nova",
            "year",
            holiday_ids,
        )
        assertEquals("holiday-40-1y", target.special?.offer_id)
        assertEquals("holiday-40-1y", target.offer?.offer_id)
    }

    @Test
    fun `mapped play offers make the sheet ready`() {
        assertEquals(true, play_offer_ids_have_offer(holiday_ids, billing.play_offers))
        assertEquals(false, play_offer_ids_have_offer(mapOf("nova_product:yearly" to "missing"), billing.play_offers))
        assertEquals(false, play_offer_ids_have_offer(null, billing.play_offers))
    }

    @Test
    fun `holiday default plan prefers a covered plan`() {
        val codes = listOf("star", "nova", "supernova", "duo", "family")
        val offer = holiday_offer()
        assertEquals("nova", holiday_default_plan(codes, "star") { offer.covers(it, "month") })
        assertEquals("star", holiday_default_plan(codes, "star") { offer.covers(it, "year") })
        assertEquals("nova", holiday_default_plan(codes, null) { offer.covers(it, "year") })
        assertEquals("duo", holiday_default_plan(codes, "duo") { offer.covers(it, "month") })
        assertEquals("star", holiday_default_plan(listOf("star"), "star") { offer.covers(it, "month") })
    }

    @Test
    fun `price line bolds only the offer price`() {
        val bold = SpanStyle(fontWeight = FontWeight.SemiBold)
        val text = bold_part("$6.29/mo for 12 months, then $8.99/mo", "$6.29/mo", bold)
        assertEquals("$6.29/mo for 12 months, then $8.99/mo", text.text)
        assertEquals(1, text.spanStyles.size)
        assertEquals(0, text.spanStyles[0].start)
        assertEquals(8, text.spanStyles[0].end)
        assertEquals(0, bold_part("abc", "zz", bold).spanStyles.size)
    }

    @Test
    fun default_percent_matches_the_holiday_sale() {
        assertEquals(40, SPECIAL_OFFER_DEFAULT_PERCENT_OFF)
    }
}

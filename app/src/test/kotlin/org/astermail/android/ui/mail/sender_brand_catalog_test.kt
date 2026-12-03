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
//
package org.astermail.android.ui.mail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class sender_brand_catalog_test {
    @Test
    fun `registrable root handles multi part suffixes`() {
        assertEquals("shopee.co.id", sender_registrable_root("mail.shopee.co.id"))
        assertEquals("shopee.com.br", sender_registrable_root("email.shopee.com.br"))
        assertEquals("shop.co.uk", sender_registrable_root("a.b.shop.co.uk"))
        assertEquals("shopee.sg", sender_registrable_root("noreply.shopee.sg"))
        assertEquals("example.com", sender_registrable_root("example.com"))
        assertEquals("example.com", sender_registrable_root("a.b.example.com"))
        assertEquals("tokopedia.com", sender_registrable_root("info.tokopedia.com"))
    }

    @Test
    fun `get_root_domain delegates to the shared rule`() {
        assertEquals("shopee.vn", get_root_domain("mail.shopee.vn"))
        assertEquals("mercadolibre.com.ar", get_root_domain("news.mercadolibre.com.ar"))
    }

    @Test
    fun `shopee maps across regions and sender subdomains`() {
        val domains = listOf(
            "shopee.com", "mail.shopee.com", "shopee.sg", "info.shopee.sg", "shopee.co.id",
            "email.shopee.co.id", "shopee.com.my", "shopee.ph", "shopee.vn", "shopee.co.th",
            "shopee.com.br", "shopee.tw", "shopee.pl", "bounce.mail.shopee.com.mx",
            "shopeemobile.com", "shopeepay.co.id",
        )
        for (domain in domains) {
            val brand = sender_brand_for(domain)
            assertNotNull(domain, brand)
            assertEquals(domain, "Shopee", brand!!.name)
        }
    }

    @Test
    fun `regional brands from the region resolve`() {
        assertEquals("Lazada", sender_brand_for("mail.lazada.co.id")?.name)
        assertEquals("Tokopedia", sender_brand_for("tokopedia.com")?.name)
        assertEquals("Grab", sender_brand_for("grab.com")?.name)
        assertEquals("Gojek", sender_brand_for("gojek.co.id")?.name)
        assertEquals("Mercado Libre", sender_brand_for("mercadolibre.com.ar")?.name)
        assertEquals("Mercado Libre", sender_brand_for("mercadolivre.com.br")?.name)
        assertEquals("Amazon", sender_brand_for("amazon.co.uk")?.name)
        assertEquals("GOV.UK", sender_brand_for("service.gov.uk")?.name)
    }

    @Test
    fun `lookalike top level domains do not map`() {
        assertNull(sender_brand_for("shopee.xyz"))
        assertNull(sender_brand_for("shopee.tk"))
        assertNull(sender_brand_for("shopee.cc"))
        assertNull(sender_brand_for("shopee.evil.com"))
        assertNull(sender_brand_for("shopee-login.com"))
        assertNull(sender_brand_for("shopee.co.xyz"))
    }

    @Test
    fun `unmapped and malformed domains fall through`() {
        assertNull(sender_brand_for("unknown-small-business.example"))
        assertNull(sender_brand_for(""))
        assertNull(sender_brand_for("localhost"))
        assertNull(sender_brand_for("mail.gmail.com"))
    }

    @Test
    fun `catalog is large and has no duplicate keys`() {
        val index = parse_sender_brand_catalog(sender_brand_catalog_source)
        assertTrue("brands: ${index.brand_count}", index.brand_count >= 300)
        assertEquals(emptyList<String>(), index.duplicate_keys)
    }

    @Test
    fun `every brand has a valid color and monogram`() {
        val index = parse_sender_brand_catalog(sender_brand_catalog_source)
        val brands = (index.exact.values + index.regional.values).toSet()
        for (brand in brands) {
            assertTrue(brand.name, parse_profile_color(brand.color_hex) != null)
            assertTrue(brand.name, brand.monogram.isNotEmpty() && brand.monogram.length <= 2)
        }
    }

    @Test
    fun `monograms use word initials`() {
        assertEquals("S", sender_brand_monogram("Shopee"))
        assertEquals("ML", sender_brand_monogram("Mercado Libre"))
        assertEquals("BA", sender_brand_monogram("Bank of America"))
        assertEquals("B", sender_brand_monogram("Booking.com"))
    }

    @Test
    fun `catalog keys are normalized registrable domains`() {
        val index = parse_sender_brand_catalog(sender_brand_catalog_source)
        for (key in index.exact.keys) {
            assertEquals(key, key.lowercase())
            assertTrue(key, key.contains('.'))
        }
        for (key in index.regional.keys) {
            assertTrue(key, !key.contains('.') && !key.contains('*'))
        }
    }
}

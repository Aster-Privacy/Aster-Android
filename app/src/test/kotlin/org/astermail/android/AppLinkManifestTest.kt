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
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Test
import org.w3c.dom.Element

class AppLinkManifestTest {

    private fun elements(path: String, tag: String): List<Element> {
        var file = File("src/main/$path")
        if (!file.isFile) file = File("app/src/main/$path")
        val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).getElementsByTagName(tag)
        return (0 until nodes.length).map { nodes.item(it) as Element }
    }

    private fun extra_host(folder: String): String =
        elements("res/$folder/app_link_hosts.xml", "string")
            .single { it.getAttribute("name") == "app_link_extra_host" }
            .textContent

    private fun declared_hosts(): List<String> =
        elements("AndroidManifest.xml", "data")
            .filter { (it.parentNode as Element).getAttribute("android:autoVerify") == "true" }
            .map { it.getAttribute("android:host") }
            .filter { it.isNotEmpty() }

    private fun hosts_for(folder: String): Set<String> =
        declared_hosts().map { if (it == "@string/app_link_extra_host") extra_host(folder) else it }.toSet()

    @Test
    fun provider_sign_in_returns_to_the_app() {
        val links = elements("AndroidManifest.xml", "data").filter { it.getAttribute("android:scheme") == "aster" }
        assertEquals(
            listOf("aster://oauth/callback"),
            links.map { "aster://" + it.getAttribute("android:host") + it.getAttribute("android:path") },
        )
    }

    @Test
    fun older_systems_declare_only_the_primary_host() {
        assertEquals(setOf(PRIMARY_WEB_LINK_HOST), hosts_for("values"))
    }

    @Test
    fun systems_with_per_host_verification_declare_both_hosts() {
        assertEquals(setOf(PRIMARY_WEB_LINK_HOST, ASTER_ME_WEB_LINK_HOST), hosts_for("values-v31"))
    }

    @Test
    fun each_host_has_its_own_filter() {
        assertEquals(listOf(PRIMARY_WEB_LINK_HOST, "@string/app_link_extra_host"), declared_hosts())
    }
}

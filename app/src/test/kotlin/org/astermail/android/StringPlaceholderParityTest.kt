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
import org.astermail.android.settings.matches_delete_confirm_word
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

class StringPlaceholderParityTest {

    private val res_dir = File("src/main/res")
    private val placeholder = Regex("%(?:(\\d+)\\$)?[-#+ 0,(]*\\d*(?:\\.\\d+)?([sdfxXc])")

    private data class parsed_strings(val strings: Map<String, String>, val plurals: Map<String, Map<String, String>>)

    private fun parse(file: File): parsed_strings {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val strings = mutableMapOf<String, String>()
        val plurals = mutableMapOf<String, Map<String, String>>()
        val root = doc.documentElement
        val children = root.childNodes
        for (i in 0 until children.length) {
            val node = children.item(i) as? Element ?: continue
            val name = node.getAttribute("name")
            when (node.tagName) {
                "string" -> strings[name] = node.textContent
                "plurals" -> {
                    val items = mutableMapOf<String, String>()
                    val list = node.getElementsByTagName("item")
                    for (j in 0 until list.length) {
                        val item = list.item(j) as Element
                        items[item.getAttribute("quantity")] = item.textContent
                    }
                    plurals[name] = items
                }
            }
        }
        return parsed_strings(strings, plurals)
    }

    private fun placeholders(value: String): Set<String> {
        var index = 0
        return placeholder.findAll(value.replace("%%", "")).map { match ->
            index++
            val position = match.groupValues[1].ifEmpty { index.toString() }
            "%$position\$${match.groupValues[2]}"
        }.toSet()
    }

    private fun locale_files(): List<File> {
        val dirs = res_dir.listFiles { f -> f.isDirectory && f.name.startsWith("values-") }.orEmpty()
        return dirs.map { File(it, "strings.xml") }.filter { it.exists() }.sortedBy { it.parentFile.name }
    }

    @Test
    fun `translations keep the placeholders of the default strings`() {
        val base = parse(File(res_dir, "values/strings.xml"))
        val files = locale_files()
        assertTrue(files.size >= 15)
        val problems = mutableListOf<String>()
        for (file in files) {
            val locale = file.parentFile.name
            val parsed = parse(file)
            for ((name, value) in parsed.strings) {
                val expected = base.strings[name] ?: continue
                val want = placeholders(expected)
                val got = placeholders(value)
                if (want != got) problems += "$locale/$name has $got, default has $want"
            }
            for ((name, items) in parsed.plurals) {
                val base_items = base.plurals[name] ?: continue
                val allowed = base_items.values.flatMap { placeholders(it) }.toSet()
                for ((quantity, value) in items) {
                    val got = placeholders(value)
                    if (!allowed.containsAll(got)) problems += "$locale/$name[$quantity] has $got, default allows $allowed"
                }
                val other = items["other"] ?: continue
                val base_other = base_items["other"] ?: continue
                if (placeholders(other) != placeholders(base_other)) {
                    problems += "$locale/$name[other] has ${placeholders(other)}, default has ${placeholders(base_other)}"
                }
            }
        }
        assertEquals(problems.joinToString("\n"), 0, problems.size)
    }

    @Test
    fun `delete confirm label names the word the button checks`() {
        val files = listOf(File(res_dir, "values/strings.xml")) + locale_files()
        for (file in files) {
            val locale = file.parentFile.name
            val strings = parse(file).strings
            val word = strings["delete_account_confirm_word"] ?: continue
            for (key in listOf("delete_account_confirm_phrase", "delete_account_confirm_mismatch")) {
                val value = requireNotNull(strings[key]) { "$locale/$key missing" }
                assertTrue("$locale/$key must use %1\$s", value.contains("%1\$s"))
                if (word != "DELETE") assertTrue("$locale/$key hardcodes DELETE", !value.contains("DELETE"))
            }
            assertTrue("$locale word", matches_delete_confirm_word(word, word))
            assertTrue("$locale lower", matches_delete_confirm_word(word.lowercase(), word))
            assertTrue("$locale DELETE", matches_delete_confirm_word("delete", word))
        }
    }

    @Test
    fun every_language_has_every_setup_text() {
        val setup_keys = parse(File(res_dir, "values/strings.xml")).strings.keys.filter {
            it.startsWith("setup_") || it.startsWith("password_hint_")
        }
        val missing = locale_files().flatMap { file ->
            val translated = parse(file).strings.keys
            setup_keys.filterNot { it in translated }.map { "${file.parentFile.name}: $it" }
        }
        assertTrue("setup_mail_title" in setup_keys)
        assertEquals(emptyList<String>(), missing)
    }

    @Test
    fun deleting_a_folder_says_its_mail_goes_back_to_the_inbox() {
        val keys = listOf("delete_protected_folder_keep_note", "delete_folder_confirm_message")
        val default = parse(File(res_dir, "values/strings.xml")).strings
        for (key in keys) assertTrue(key, default.getValue(key).contains("inbox"))
        for (file in locale_files() + File(res_dir, "values/strings.xml")) {
            val texts = parse(file).strings
            val all_mail = texts["folder_all_mail"] ?: continue
            for (key in keys) {
                assertTrue("${file.parentFile.name}/$key", !texts.getValue(key).contains(all_mail, ignoreCase = true))
            }
        }
    }

    @Test
    fun every_language_has_the_lock_and_password_texts() {
        val keys = listOf("lock_folder_no_recovery", "app_lock_forgot_pin", "app_lock_sign_out_message", "password_changed")
        for (file in locale_files() + File(res_dir, "values/strings.xml")) {
            val texts = parse(file).strings
            for (key in keys) assertTrue("${file.parentFile.name}/$key", !texts[key].isNullOrBlank())
        }
    }
}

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

package org.astermail.android.mail_rules.sieve

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.astermail.android.api.mail_rules.Action
import org.astermail.android.api.mail_rules.CreateRuleRequest
import org.astermail.android.api.mail_rules.MailRule
import org.astermail.android.api.mail_rules.MatchMode
import org.astermail.android.mail_rules.HeaderEntry
import org.astermail.android.mail_rules.LocalRuleInput
import org.astermail.android.mail_rules.collect_header_values
import org.astermail.android.mail_rules.evaluate_rule_locally
import org.astermail.android.mail_rules.rule_supports_local_evaluation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SieveSharedCasesTest {
    private val json = Json { encodeDefaults = true; explicitNulls = false }

    private fun cases(name: String): List<JsonObject> =
        checkNotNull(javaClass.getResourceAsStream("/sieve/$name")).bufferedReader(Charsets.UTF_8)
            .readText().split("\n").filter { it.isNotBlank() }
            .map { Json.parseToJsonElement(it).jsonObject }

    private fun normalized(element: JsonElement): JsonElement = when (element) {
        is JsonObject -> JsonObject(
            element.filterNot { (name, value) ->
                value == JsonNull || (name == "case_sensitive" && value == JsonPrimitive(false))
            }.mapValues { normalized(it.value) }.toSortedMap(),
        )
        is JsonArray -> JsonArray(element.map(::normalized))
        else -> element
    }

    private fun lookup(name: String): SieveFolderLookup = when (name) {
        "Work", "Shop", "Lists/News" -> SieveFolderLookup.Folder("token:$name")
        "Tagged" -> SieveFolderLookup.Label
        "Sent" -> SieveFolderLookup.NotAllowed
        "Twice" -> SieveFolderLookup.Ambiguous
        else -> SieveFolderLookup.Missing
    }

    private fun effect_text(effect: SieveEffect): String = when (effect) {
        is SieveEffect.Move -> effect.token.removePrefix("token:")
        is SieveEffect.MoveToNew -> effect.name
        SieveEffect.Trash -> "trash"
        SieveEffect.Read -> "read"
        SieveEffect.Star -> "star"
    }

    private fun lines(list: JsonArray): List<List<String?>> = list.map { entry ->
        val item = entry.jsonObject
        listOf(
            item.getValue("code").jsonPrimitive.content,
            item.getValue("line").jsonPrimitive.content,
            item["detail"]?.jsonPrimitive?.contentOrNull,
        )
    }

    @Test
    fun `scripts compile to the shared rules and problems`() {
        val all = cases("sieve_compile_cases.jsonl")
        val differences = all.mapNotNull { case ->
            val source = case.getValue("source").jsonPrimitive.content
            val result = compile_sieve(source, { "Script $it" }, ::lookup)
            val expected = listOf(
                normalized(case.getValue("rules")).toString(),
                lines(case.getValue("problems").jsonArray),
                lines(case.getValue("warnings").jsonArray),
                case.getValue("effects").jsonArray.map { list -> list.jsonArray.map { it.jsonPrimitive.content } },
                case.getValue("folders_to_create").jsonArray.map { it.jsonPrimitive.content },
            )
            val actual = listOf(
                normalized(json.encodeToJsonElement(ListSerializer(CreateRuleRequest.serializer()), result.rules)).toString(),
                result.problems.map { listOf(it.code.name.lowercase(), it.line.toString(), it.detail) },
                result.warnings.map { listOf(it.code.name.lowercase(), it.line.toString(), null) },
                result.effects.map { list -> list.map(::effect_text) },
                result.folders_to_create,
            )
            if (expected == actual) null else "$source\nexpected $expected\nactual   $actual"
        }
        assertTrue(all.size >= 100)
        assertEquals("${differences.size} of ${all.size} differ\n${differences.take(4).joinToString("\n\n")}", 0, differences.size)
    }

    private fun strings(list: JsonElement?): List<String> =
        list?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()

    private fun outcome(rules: List<CreateRuleRequest>, input: LocalRuleInput): List<Any> {
        var folder = "inbox"
        var trashed = false
        var seen = false
        var flagged = false
        rules.forEach { request ->
            val rule = MailRule(
                id = request.name,
                name = request.name,
                match_mode = request.match_mode ?: MatchMode.ALL,
                conditions = request.conditions,
                actions = request.actions,
            )
            assertTrue(rule_supports_local_evaluation(rule))
            if (!evaluate_rule_locally(rule, input, 0)) return@forEach
            rule.actions.forEach { action ->
                when (action) {
                    is Action.MoveTo -> folder = action.folder_token.removePrefix("token:")
                    is Action.MarkAs -> seen = true
                    is Action.Star -> flagged = true
                    is Action.Delete -> trashed = true
                    else -> error(action)
                }
            }
        }
        return listOf(folder, trashed, seen, flagged)
    }

    @Test
    fun `compiled scripts do to a message what the script says`() {
        val all = cases("sieve_message_cases.jsonl")
        val seen = mutableSetOf<Any>()
        all.forEach { case ->
            val source = case.getValue("source").jsonPrimitive.content
            val rules = compile_sieve(source, { "Script $it" }, ::lookup).rules
            case.getValue("messages").jsonArray.map { it.jsonObject }.forEach { message ->
                val headers = message.getValue("headers").jsonArray.map {
                    HeaderEntry(it.jsonArray[0].jsonPrimitive.content, it.jsonArray[1].jsonPrimitive.content)
                }
                val expected = message.getValue("expected").jsonObject
                val input = LocalRuleInput(
                    from = message.getValue("from").jsonPrimitive.content,
                    reply_to = strings(message["reply_to"]),
                    to = strings(message["to"]),
                    cc = strings(message["cc"]),
                    subject = headers.firstOrNull { it.name.equals("subject", ignoreCase = true) }?.value.orEmpty(),
                    body_text = message.getValue("body").jsonPrimitive.content,
                    headers = collect_header_values(headers),
                    total_size = message.getValue("size").jsonPrimitive.long,
                )
                val wanted = listOf(
                    expected.getValue("folder").jsonPrimitive.content,
                    expected.getValue("trashed").jsonPrimitive.boolean,
                    expected.getValue("seen").jsonPrimitive.boolean,
                    expected.getValue("flagged").jsonPrimitive.boolean,
                )
                assertEquals("$source\n$message", wanted, outcome(rules, input))
                seen.add(wanted)
            }
        }
        assertTrue(all.size >= 50)
        assertTrue(seen.size >= 8)
    }

    @Test
    fun `rules export to the shared scripts`() {
        val all = cases("sieve_export_cases.jsonl")
        val folders = setOf("Work", "Shop", "Lists/News", "INBOX", "Trash")
        val differences = all.mapNotNull { case ->
            val rules = case.getValue("rules").jsonArray.mapIndexed { i, rule ->
                val fields = rule.jsonObject + mapOf("id" to JsonPrimitive("r$i"))
                Json { ignoreUnknownKeys = true }.decodeFromJsonElement(MailRule.serializer(), JsonObject(fields))
            }
            val result = export_rules_as_sieve(rules) { token -> token.takeIf { it in folders } }
            val expected = listOf(
                case.getValue("source").jsonPrimitive.content,
                case.getValue("exported_count").jsonPrimitive.content,
                case.getValue("skipped").jsonArray.map {
                    it.jsonObject.getValue("name").jsonPrimitive.content to
                        it.jsonObject.getValue("reason").jsonPrimitive.content
                },
            )
            val actual = listOf(
                result.source,
                result.exported_count.toString(),
                result.skipped.map { it.name to it.reason.name.lowercase() },
            )
            if (expected == actual) null else "expected $expected\nactual   $actual"
        }
        assertTrue(all.size >= 50)
        assertEquals("${differences.size} of ${all.size} differ\n${differences.take(4).joinToString("\n\n")}", 0, differences.size)
    }
}

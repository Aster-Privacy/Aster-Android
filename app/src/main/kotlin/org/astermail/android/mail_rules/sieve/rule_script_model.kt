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

import androidx.annotation.StringRes
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.astermail.android.R
import org.astermail.android.api.labels.LabelItem
import org.astermail.android.api.mail_rules.Action
import org.astermail.android.api.mail_rules.Condition
import org.astermail.android.api.mail_rules.MailRule
import org.astermail.android.api.mail_rules.MatchMode

typealias ScriptStrings = (id: Int, args: List<String>) -> String

private const val DETAIL_LENGTH = 60
const val EXAMPLE_SCRIPT =
    "require [\"fileinto\", \"mailbox\"];\n\n" +
        "if header :contains \"subject\" \"invoice\" {\n  fileinto :create \"Invoices\";\n}"

@StringRes
private fun problem_string(code: SieveProblemCode): Int = when (code) {
    SieveProblemCode.SCRIPT_TOO_LARGE -> R.string.rule_script_problem_too_large
    SieveProblemCode.INVALID_CHARACTER -> R.string.rule_script_problem_character
    SieveProblemCode.UNEXPECTED_TEXT -> R.string.rule_script_problem_unexpected
    SieveProblemCode.UNCLOSED_STRING -> R.string.rule_script_problem_unclosed_text
    SieveProblemCode.UNCLOSED_COMMENT -> R.string.rule_script_problem_unclosed_comment
    SieveProblemCode.MISSING_SEMICOLON -> R.string.rule_script_problem_semicolon
    SieveProblemCode.UNCLOSED_BLOCK -> R.string.rule_script_problem_unclosed_block
    SieveProblemCode.NESTING_TOO_DEEP -> R.string.rule_script_problem_nesting
    SieveProblemCode.STRING_TOO_LONG -> R.string.rule_script_problem_text_length
    SieveProblemCode.LIST_TOO_LONG -> R.string.rule_script_problem_list_length
    SieveProblemCode.INVALID_NUMBER -> R.string.rule_script_problem_number
    SieveProblemCode.REQUIRE_NOT_FIRST -> R.string.rule_script_problem_require_first
    SieveProblemCode.EXTENSION_UNSUPPORTED -> R.string.rule_script_problem_extension
    SieveProblemCode.EXTENSION_NOT_REQUIRED -> R.string.rule_script_problem_not_required
    SieveProblemCode.COMMAND_UNSUPPORTED -> R.string.rule_script_problem_command
    SieveProblemCode.TEST_UNSUPPORTED -> R.string.rule_script_problem_test
    SieveProblemCode.ARGUMENT_UNSUPPORTED -> R.string.rule_script_problem_option
    SieveProblemCode.ARGUMENTS_INVALID -> R.string.rule_script_problem_arguments
    SieveProblemCode.COMPARATOR_UNSUPPORTED -> R.string.rule_script_problem_comparison
    SieveProblemCode.HEADER_NAME_INVALID -> R.string.rule_script_problem_header_name
    SieveProblemCode.ADDRESS_HEADER_UNSUPPORTED -> R.string.rule_script_problem_address_header
    SieveProblemCode.FLAG_UNSUPPORTED -> R.string.rule_script_problem_flag
    SieveProblemCode.PATTERN_TOO_COMPLEX -> R.string.rule_script_problem_wildcards
    SieveProblemCode.VALUE_TOO_LONG -> R.string.rule_script_problem_text_length
    SieveProblemCode.FOLDER_MISSING -> R.string.rule_script_problem_folder_missing
    SieveProblemCode.FOLDER_AMBIGUOUS -> R.string.rule_script_problem_folder_ambiguous
    SieveProblemCode.FOLDER_IS_LABEL -> R.string.rule_script_problem_folder_label
    SieveProblemCode.FOLDER_NOT_ALLOWED -> R.string.rule_script_problem_folder_closed
    SieveProblemCode.TWO_DESTINATIONS -> R.string.rule_script_problem_two_folders
    SieveProblemCode.DISCARDS_EVERYTHING -> R.string.rule_script_problem_discards_all
    SieveProblemCode.SCRIPT_TOO_COMPLEX -> R.string.rule_script_problem_complex
    SieveProblemCode.TOO_MANY_RULES -> R.string.rule_script_problem_rule_count
}

private val whole_script_problems = setOf(
    SieveProblemCode.SCRIPT_TOO_LARGE,
    SieveProblemCode.SCRIPT_TOO_COMPLEX,
    SieveProblemCode.TOO_MANY_RULES,
    SieveProblemCode.DISCARDS_EVERYTHING,
)

data class CompiledScript(val result: SieveCompileResult, val folders: Map<String, String>)

data class ScriptMessage(val line: Int?, val text: String)

sealed interface RuleListItem {
    val id: String
    val rules: List<MailRule>

    data class Single(val rule: MailRule) : RuleListItem {
        override val id get() = rule.id
        override val rules get() = listOf(rule)
    }

    data class Script(override val rules: List<MailRule>) : RuleListItem {
        override val id get() = SCRIPT_ITEM_ID
    }
}

const val SCRIPT_ITEM_ID = "rule_script"

data class RulesOverLimit(val needed: Int, val available: Int)

data class ScriptFolders(val directory: SieveFolderDirectory, val failed: String?)

fun compile_script(
    source: String,
    directory: SieveFolderDirectory,
    strings: ScriptStrings,
): CompiledScript {
    val folders = LinkedHashMap<String, String>()
    val result = compile_sieve(
        source,
        rule_name = { position -> strings(R.string.rule_script_rule_name, listOf(position.toString())) },
        resolve_folder = { name ->
            directory.lookup(name).also { if (it is SieveFolderLookup.Folder) folders[name] = it.token }
        },
    )
    return CompiledScript(result, folders)
}

private fun short_detail(detail: String): String {
    val shown = hidden_characters.replace(detail, "\uFFFD")
    return if (shown.codePointCount(0, shown.length) > DETAIL_LENGTH) {
        "${shown.substring(0, shown.offsetByCodePoints(0, DETAIL_LENGTH))}\u2026"
    } else {
        shown
    }
}

fun describe_problem(
    problem: SieveProblem,
    directory: SieveFolderDirectory,
    saved_folders: Map<String, String>,
    strings: ScriptStrings,
): ScriptMessage {
    val name = problem.detail.orEmpty()
    val message = strings(problem_string(problem.code), listOf(short_detail(name)))
    val suggestion = if (problem.code == SieveProblemCode.FOLDER_MISSING) {
        directory.suggest(name, saved_folders[name])
    } else {
        null
    }
    return ScriptMessage(
        line = problem.line.takeIf { problem.code !in whole_script_problems },
        text = suggestion
            ?.let { "$message ${strings(R.string.rule_script_folder_suggestion, listOf(it))}" }
            ?: message,
    )
}

fun describe_warning(warning: SieveWarning, strings: ScriptStrings): ScriptMessage {
    val text = when (warning.code) {
        SieveWarningCode.FLAG_AFTER_DELIVERY -> R.string.rule_script_warning_late_flag
        SieveWarningCode.UNREACHABLE -> R.string.rule_script_warning_unreachable
        SieveWarningCode.NO_EFFECT -> R.string.rule_script_warning_no_effect
    }
    return ScriptMessage(warning.line, strings(text, emptyList()))
}

fun describe_effects(
    compiled: CompiledScript,
    directory: SieveFolderDirectory,
    strings: ScriptStrings,
): List<String> {
    val effects = compiled.result.effects.flatten()
    val folders = effects.mapNotNull { effect ->
        when (effect) {
            is SieveEffect.Move -> directory.path_of(effect.token) ?: effect.token
            is SieveEffect.MoveToNew -> effect.name
            else -> null
        }
    }.distinct()
    val created = compiled.result.folders_to_create
    return buildList {
        if (folders.isNotEmpty()) add(strings(R.string.rule_script_effect_folders, listOf(folders.joinToString(", "))))
        if (created.isNotEmpty()) add(strings(R.string.rule_script_effect_create, listOf(created.joinToString(", "))))
        if (SieveEffect.Trash in effects) add(strings(R.string.rule_script_effect_trash, emptyList()))
        if (SieveEffect.Read in effects) add(strings(R.string.rule_script_effect_read, emptyList()))
        if (SieveEffect.Star in effects) add(strings(R.string.rule_script_effect_star, emptyList()))
    }
}

private fun without_default_case(element: JsonElement): JsonElement = when (element) {
    is JsonObject -> JsonObject(
        element.filterNot { (name, value) -> name == "case_sensitive" && value != JsonPrimitive(true) }
            .mapValues { without_default_case(it.value) },
    )
    is JsonArray -> JsonArray(element.map(::without_default_case))
    else -> element
}

private fun effect_key(match_mode: MatchMode?, conditions: List<Condition>, actions: List<Action>): List<Any> =
    listOf(
        match_mode ?: MatchMode.ALL,
        without_default_case(Json.encodeToJsonElement(ListSerializer(Condition.serializer()), conditions)),
        actions,
    )

fun script_matches_rules(compiled: CompiledScript, live_rules: List<MailRule>): Boolean {
    val result = compiled.result
    return result.problems.isEmpty() &&
        result.folders_to_create.isEmpty() &&
        result.rules.map { effect_key(it.match_mode, it.conditions, it.actions) } ==
        live_rules.map { effect_key(it.match_mode, it.conditions, it.actions) }
}

fun group_rules(rules: List<MailRule>): List<RuleListItem> {
    val script_rules = rules.filter { it.from_script }
    val last = script_rules.lastOrNull()
    return rules.mapNotNull { rule ->
        when {
            !rule.from_script -> RuleListItem.Single(rule)
            rule === last -> RuleListItem.Script(script_rules)
            else -> null
        }
    }
}

fun rules_over_limit(
    needed: Int,
    current_script_rules: Int,
    total_rules: Int,
    limit: Int,
): RulesOverLimit? {
    if (limit == -1 || needed <= current_script_rules) return null
    val available = maxOf(0, limit - (total_rules - current_script_rules))
    return if (needed > available) RulesOverLimit(needed, available) else null
}

suspend fun create_script_folders(
    names: List<String>,
    folders: List<LabelItem>,
    build_directory: (List<LabelItem>) -> SieveFolderDirectory,
    create: suspend (name: String, parent_token: String?) -> LabelItem?,
): ScriptFolders {
    val known = folders.toMutableList()
    var directory = build_directory(known)
    for (name in names) {
        val segments = name.split("/")
        var parent_token: String? = null
        for (depth in 1..segments.size) {
            val path = segments.take(depth).joinToString("/")
            val found = directory.lookup(path)
            if (found is SieveFolderLookup.Folder) {
                parent_token = found.token
                continue
            }
            val folder = create(segments[depth - 1], parent_token) ?: return ScriptFolders(directory, path)
            known.add(folder)
            directory = build_directory(known.toList())
            parent_token = folder.label_token
        }
    }
    return ScriptFolders(directory, null)
}

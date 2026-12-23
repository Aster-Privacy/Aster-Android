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

import org.astermail.android.api.labels.LabelItem
import org.astermail.android.folders.flatten_folder_tree
import org.astermail.android.mail_rules.RuleSystemFolder
import org.astermail.android.mail_rules.nfc
import org.astermail.android.mail_rules.rule_system_folders

private const val MAX_PATH_SEGMENTS = 4
private const val MAX_FOLDER_NAME_LENGTH = 100

internal val hidden_characters = Regex("[\\p{Cc}\\u202A-\\u202E\\u2066-\\u2069]")

private val closed_folder_names = listOf("Sent", "Drafts")

private fun system_folder_names(type: RuleSystemFolder): List<String> = when (type) {
    RuleSystemFolder.INBOX -> listOf("INBOX")
    RuleSystemFolder.ARCHIVE -> listOf("Archive")
    RuleSystemFolder.SPAM -> listOf("Junk", "Spam")
    RuleSystemFolder.TRASH -> listOf("Trash")
}

private fun fold(name: String): String = nfc(name).lowercase()

private fun is_possible_path(name: String): Boolean {
    if (hidden_characters.containsMatchIn(name)) return false
    val segments = name.split("/")
    return segments.size <= MAX_PATH_SEGMENTS && segments.all {
        it.isNotEmpty() && it.length <= MAX_FOLDER_NAME_LENGTH && it.trim() == it
    }
}

class SieveFolderDirectory(
    folders: List<LabelItem>,
    label_names: List<String>,
    system_name: (RuleSystemFolder) -> String,
    closed_names: List<String>,
) {
    private class CustomFolder(val path: String, val name: String, val token: String)

    private class SystemFolder(val token: String, val names: List<String>)

    private val custom = custom_folders(folders)
    private val system = rule_system_folders(folders).map { entry ->
        SystemFolder(
            entry.folder.label_token,
            system_folder_names(entry.system_type) + system_name(entry.system_type),
        )
    }
    private val closed = (closed_folder_names + closed_names).map(::fold).toSet()
    private val labels = label_names.map(::fold).toSet()

    private fun custom_folders(folders: List<LabelItem>): List<CustomFolder> {
        val parents = mutableListOf<String?>()
        return flatten_folder_tree(folders).mapNotNull { node ->
            while (parents.size > node.depth) parents.removeAt(parents.lastIndex)
            val name = node.label.encrypted_name
                ?.takeIf { it.isNotBlank() && !node.label.decryption_failed }
            val parent = parents.lastOrNull()
            val path = when {
                name == null -> null
                node.depth == 0 -> name
                parent == null -> null
                else -> "$parent/$name"
            }
            parents.add(path)
            if (path == null || name == null) null else CustomFolder(path, name, node.label.label_token)
        }
    }

    private fun has_reserved_parent(name: String): Boolean {
        if ('/' !in name) return false
        val parent = fold(name.substringBefore('/'))
        return custom.none { fold(it.path) == parent } &&
            (parent in closed || system.any { folder -> folder.names.any { fold(it) == parent } })
    }

    fun lookup(name: String): SieveFolderLookup {
        if (name.isBlank()) return SieveFolderLookup.Missing
        val exact_name = nfc(name)
        val folded = fold(name)
        val matches = custom.filter { nfc(it.path) == exact_name }
            .ifEmpty { custom.filter { fold(it.path) == folded } }
        if (matches.size > 1) return SieveFolderLookup.Ambiguous
        matches.firstOrNull()?.let { return SieveFolderLookup.Folder(it.token) }
        system.firstOrNull { folder -> folder.names.any { fold(it) == folded } }
            ?.let { return SieveFolderLookup.Folder(it.token) }
        return when {
            folded in closed -> SieveFolderLookup.NotAllowed
            folded in labels -> SieveFolderLookup.Label
            !is_possible_path(name) || has_reserved_parent(name) -> SieveFolderLookup.NotAllowed
            else -> SieveFolderLookup.Missing
        }
    }

    fun path_of(token: String): String? =
        custom.firstOrNull { it.token == token }?.path
            ?: system.firstOrNull { it.token == token }?.names?.first()

    fun export_name(token: String): String? = path_of(token)?.takeIf { path ->
        lookup(path) == SieveFolderLookup.Folder(token)
    }

    fun suggest(name: String, saved_token: String?): String? {
        saved_token?.let(::path_of)?.let { return it }
        val folded = fold(name)
        return custom.filter { fold(it.name) == folded }.singleOrNull()?.path
    }
}

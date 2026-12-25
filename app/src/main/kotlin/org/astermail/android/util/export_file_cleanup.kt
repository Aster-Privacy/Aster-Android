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

package org.astermail.android.util

import android.content.Context
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

const val EXPORTS_CACHE_DIR_NAME = "exports"

const val MAILBOX_EXPORT_FILE_PREFIX = "aster_export_"

internal const val SHARED_EXPORT_GRACE_MS = 15L * 60L * 1000L

private const val SENSITIVE_EXPORT_MAX_AGE_MS = 60L * 60L * 1000L

private val shared_export_times = ConcurrentHashMap<String, Long>()

private val export_cleanup_scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

fun is_sensitive_export_file_name(name: String): Boolean {
    val lower = name.lowercase(java.util.Locale.ROOT)
    return lower.endsWith(".txt") && lower.contains("recovery") ||
        lower.startsWith("aster-aliases-export-") && lower.endsWith(".zip") ||
        lower.startsWith(MAILBOX_EXPORT_FILE_PREFIX)
}

fun keep_export_file_while_shared(file: File) {
    runCatching { file.setLastModified(System.currentTimeMillis()) }
}

fun purge_sensitive_export_files(context: Context, max_age_ms: Long = SENSITIVE_EXPORT_MAX_AGE_MS): Int {
    val dir = File(context.cacheDir, EXPORTS_CACHE_DIR_NAME)
    val files = dir.listFiles() ?: return 0
    val now = System.currentTimeMillis()
    var removed = 0
    for (file in files) {
        if (!file.isFile || !is_sensitive_export_file_name(file.name)) continue
        if (max_age_ms > 0 && now - file.lastModified() < max_age_ms) continue
        if (runCatching { file.delete() }.getOrDefault(false)) {
            shared_export_times.remove(file.path)
            removed += 1
        }
    }
    return removed
}

fun delete_export_file_quietly(file: File) {
    runCatching { if (file.exists()) file.delete() }
}

fun mark_export_file_shared(file: File, now_ms: Long = System.currentTimeMillis()) {
    shared_export_times[file.path] = now_ms
    runCatching { file.setLastModified(now_ms) }
}

internal fun shared_export_wait_ms(file: File, now_ms: Long = System.currentTimeMillis()): Long {
    val shared_at = shared_export_times[file.path] ?: return 0L
    return (shared_at + SHARED_EXPORT_GRACE_MS - now_ms).coerceIn(0L, SHARED_EXPORT_GRACE_MS)
}

fun release_export_file(file: File, scope: CoroutineScope = export_cleanup_scope) {
    val wait_ms = shared_export_wait_ms(file)
    if (wait_ms <= 0L) {
        shared_export_times.remove(file.path)
        delete_export_file_quietly(file)
        return
    }
    scope.launch {
        delay(wait_ms)
        shared_export_times.remove(file.path)
        delete_export_file_quietly(file)
    }
}

fun release_mail_export_files(dir: File) {
    dir.listFiles()
        ?.filter { it.isFile && it.name.startsWith(MAILBOX_EXPORT_FILE_PREFIX) }
        ?.forEach { release_export_file(it) }
}

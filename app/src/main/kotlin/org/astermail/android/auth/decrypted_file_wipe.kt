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

package org.astermail.android.auth

import java.io.File
import org.astermail.android.api.send.SEND_BODY_FILE_PREFIX
import org.astermail.android.api.send.SEND_BODY_FILE_SUFFIX
import org.astermail.android.share.OPENED_ATTACHMENTS_DIR_NAME
import org.astermail.android.util.EXPORTS_CACHE_DIR_NAME

const val OUTBOX_ATTACHMENTS_DIR_NAME = "outbox_attachments"

const val EMAIL_IMAGE_CACHE_DIR_NAME = "email_img_cache"

val DECRYPTED_CACHE_DIR_NAMES: List<String> = listOf(
    "shared_attachments",
    OPENED_ATTACHMENTS_DIR_NAME,
    "draft_attachments",
    EMAIL_IMAGE_CACHE_DIR_NAME,
    EXPORTS_CACHE_DIR_NAME,
)

private fun delete_children(dir: File): Int {
    val children = dir.listFiles() ?: return 0
    var removed = 0
    for (child in children) {
        if (runCatching { child.deleteRecursively() }.getOrDefault(false)) removed += 1
    }
    return removed
}

fun remove_email_image_disk_cache(cache_dir: File): Boolean =
    File(cache_dir, EMAIL_IMAGE_CACHE_DIR_NAME).deleteRecursively()

const val SEND_BODY_MAX_AGE_MS = 60L * 60L * 1000L

fun wipe_send_bodies(
    cache_dir: File,
    max_age_ms: Long = SEND_BODY_MAX_AGE_MS,
    now_ms: Long = System.currentTimeMillis(),
): Int {
    val files = cache_dir.listFiles() ?: return 0
    return files.count { file ->
        file.name.startsWith(SEND_BODY_FILE_PREFIX) &&
            file.name.endsWith(SEND_BODY_FILE_SUFFIX) &&
            now_ms - file.lastModified() >= max_age_ms &&
            runCatching { file.isFile && file.delete() }.getOrDefault(false)
    }
}

const val DRAFT_ATTACHMENT_MAX_AGE_MS = 60L * 60L * 1000L

fun wipe_stale_draft_attachments(cache_dir: File, now_ms: Long = System.currentTimeMillis()): Int {
    val entries = File(cache_dir, "draft_attachments").listFiles() ?: return 0
    return entries.count { entry ->
        now_ms - entry.lastModified() >= DRAFT_ATTACHMENT_MAX_AGE_MS &&
            runCatching { entry.deleteRecursively() }.getOrDefault(false)
    }
}

fun wipe_decrypted_caches(cache_dir: File): Int =
    DECRYPTED_CACHE_DIR_NAMES.sumOf { delete_children(File(cache_dir, it)) } +
        wipe_send_bodies(cache_dir, max_age_ms = 0L, now_ms = Long.MAX_VALUE)

fun wipe_held_drafts(files_dir: File): Int =
    delete_children(File(files_dir, org.astermail.android.mail.HELD_DRAFTS_DIR_NAME))

fun wipe_outbox_attachments(files_dir: File, pending_ids: Collection<String>?): Int {
    val dir = File(files_dir, OUTBOX_ATTACHMENTS_DIR_NAME)
    if (pending_ids == null) return delete_children(dir)
    var removed = 0
    for (pending_id in pending_ids) {
        if (pending_id.isEmpty() || pending_id.contains('/') || pending_id.contains('\\') || pending_id.contains("..")) {
            continue
        }
        val file = File(dir, "$pending_id.json")
        if (runCatching { file.isFile && file.delete() }.getOrDefault(false)) removed += 1
    }
    return removed
}

const val OUTBOX_ORPHAN_GRACE_MS = 60_000L

fun wipe_orphaned_outbox_attachments(
    files_dir: File,
    live_pending_ids: Collection<String>,
    now_ms: Long = System.currentTimeMillis(),
): Int {
    val entries = File(files_dir, OUTBOX_ATTACHMENTS_DIR_NAME).listFiles() ?: return 0
    val live_names = live_pending_ids.mapTo(HashSet()) { "$it.json" }
    var removed = 0
    for (entry in entries) {
        if (entry.name in live_names) continue
        if (now_ms - entry.lastModified() < OUTBOX_ORPHAN_GRACE_MS) continue
        if (runCatching { entry.deleteRecursively() }.getOrDefault(false)) removed += 1
    }
    return removed
}

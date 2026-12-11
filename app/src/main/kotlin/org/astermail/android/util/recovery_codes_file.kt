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

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.core.content.FileProvider
import org.astermail.android.R
import java.io.File

fun save_recovery_codes_file(
    context: Context,
    file_name: String,
    codes: List<String>,
    on_done: (Boolean) -> Unit = {},
) {
    val bytes = codes.joinToString("\n").toByteArray()
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        run_off_main({ write_to_downloads(context, file_name, bytes) }, on_done)
    } else {
        share_export_file(
            context = context,
            file_name = file_name,
            bytes = bytes,
            mime_type = "text/plain",
            title = context.getString(R.string.fix_enc_codes_share_title),
            on_done = on_done,
        )
    }
}

@RequiresApi(Build.VERSION_CODES.Q)
private fun write_to_downloads(context: Context, file_name: String, bytes: ByteArray): Boolean = try {
    val values = ContentValues().apply {
        put(MediaStore.Downloads.DISPLAY_NAME, file_name)
        put(MediaStore.Downloads.MIME_TYPE, "text/plain")
        put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
        put(MediaStore.Downloads.IS_PENDING, 1)
    }
    val resolver = context.contentResolver
    val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
    val written = uri != null && resolver.openOutputStream(uri)?.use { out ->
        out.write(bytes)
        out.flush()
        true
    } == true
    if (uri != null && written) {
        resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
    }
    written
} catch (_: Throwable) {
    false
}

internal fun share_export_file(
    context: Context,
    file_name: String,
    bytes: ByteArray,
    mime_type: String,
    title: String,
    on_done: (Boolean) -> Unit,
) = run_off_main({ runCatching { write_export_file(context, file_name, bytes) }.getOrNull() }) { written ->
    on_done(written != null && runCatching { start_export_share(context, written, mime_type, title) }.getOrDefault(false))
}

private fun write_export_file(context: Context, file_name: String, bytes: ByteArray): Pair<File, Uri> {
    val export_dir = File(context.cacheDir, "exports").apply { mkdirs() }
    val file = File(export_dir, file_name)
    file.writeBytes(bytes)
    return file to FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
}

private fun start_export_share(context: Context, written: Pair<File, Uri>, mime_type: String, title: String): Boolean {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = mime_type
        putExtra(Intent.EXTRA_STREAM, written.second)
        putExtra(Intent.EXTRA_SUBJECT, title)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    val started = org.astermail.android.ui.common.start_external_intent(
        context,
        Intent.createChooser(intent, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    )
    if (!started) run_off_main({ delete_export_file_quietly(written.first) }) {}
    return started
}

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

package org.astermail.android.ui.settings.detail

import android.content.Context
import android.util.Base64
import dagger.hilt.android.qualifiers.ApplicationContext
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.astermail.android.R
import org.astermail.android.api.imports.CreateJobRequest
import org.astermail.android.api.imports.ImportApi
import org.astermail.android.api.imports.UploadChunkRequest
import org.astermail.android.api.imports.UploadInitRequest
import org.astermail.android.mail.ImportFolderResolver
import org.astermail.android.mail.scan_mbox_labels

internal const val IMPORT_CHUNK_SIZE = 4 * 1024 * 1024
internal const val IMPORT_MAX_TOTAL_BYTES = 10L * 1024 * 1024 * 1024
internal const val IMPORT_FILE_TOO_LARGE = "file_too_large"

data class ImportUploadState(
    val is_uploading: Boolean = false,
    val current_chunk: Int = 0,
    val total_chunks: Int = 0,
    val file_name: String? = null,
    val error: String? = null,
    val job_created: Boolean = false,
    val completed_uploads: Int = 0,
)

@Singleton
class ImportUploadManager @Inject constructor(
    private val api: ImportApi,
    private val folder_resolver: ImportFolderResolver,
    @ApplicationContext private val context: Context,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _state = MutableStateFlow(ImportUploadState())
    val state: StateFlow<ImportUploadState> = _state.asStateFlow()
    private var upload_job: Job? = null

    fun cancel() {
        upload_job?.cancel()
        upload_job = null
        _state.update { it.copy(is_uploading = false, current_chunk = 0, total_chunks = 0, error = null) }
    }

    fun clear_message() {
        _state.update { it.copy(error = null, job_created = false) }
    }

    fun start(
        file_name: String,
        total_size: Long,
        read_bytes: suspend (offset: Long, len: Int) -> ByteArray,
        open_stream: (() -> java.io.InputStream?)? = null,
    ) {
        if (_state.value.is_uploading) return
        val kind = when {
            file_name.endsWith(".eml", ignoreCase = true) -> "eml"
            else -> "mbox"
        }
        if (total_size > IMPORT_MAX_TOTAL_BYTES) {
            _state.update { it.copy(error = IMPORT_FILE_TOO_LARGE, job_created = false) }
            return
        }
        _state.update {
            it.copy(
                is_uploading = true,
                current_chunk = 0,
                total_chunks = chunk_count(total_size),
                file_name = file_name,
                error = null,
                job_created = false,
            )
        }
        upload_job = scope.launch {
            try {
                val size = if (total_size <= 0 && open_stream != null) {
                    withContext(Dispatchers.IO) { measure_stream(open_stream) }
                } else {
                    total_size
                }
                if (size > IMPORT_MAX_TOTAL_BYTES) {
                    _state.update { it.copy(is_uploading = false, error = IMPORT_FILE_TOO_LARGE) }
                    return@launch
                }
                val total_chunks = chunk_count(size)
                _state.update { it.copy(total_chunks = total_chunks) }
                val folder_label_map = if (kind == "mbox" && open_stream != null) {
                    withContext(Dispatchers.IO) { resolve_import_folders(open_stream) }
                } else {
                    null
                }
                val init = withContext(Dispatchers.IO) {
                    api.upload_init(UploadInitRequest(
                        kind = kind,
                        total_chunks = total_chunks,
                        chunk_size = IMPORT_CHUNK_SIZE,
                        total_size = size,
                    ))
                }
                val token = init.upload_token
                var offset = 0L
                var index = 0
                while (offset < size) {
                    val len = minOf(IMPORT_CHUNK_SIZE.toLong(), size - offset).toInt()
                    val chunk = withContext(Dispatchers.IO) { read_bytes(offset, len) }
                    val sha = MessageDigest.getInstance("SHA-256").digest(chunk)
                    val sha_b64 = Base64.encodeToString(sha, Base64.NO_WRAP)
                    val data_b64 = Base64.encodeToString(chunk, Base64.NO_WRAP)
                    withContext(Dispatchers.IO) {
                        api.upload_chunk(token, UploadChunkRequest(
                            chunk_index = index,
                            chunk_sha256_b64 = sha_b64,
                            data_b64 = data_b64,
                        ))
                    }
                    index += 1
                    offset += len
                    _state.update { it.copy(current_chunk = index) }
                }
                withContext(Dispatchers.IO) { api.upload_finalize(token) }
                withContext(Dispatchers.IO) {
                    api.create_job(
                        CreateJobRequest(
                            kind = kind,
                            upload_token = token,
                            folder_label_map = folder_label_map?.takeIf { it.isNotEmpty() },
                        ),
                    )
                }
                _state.update {
                    it.copy(is_uploading = false, job_created = true, completed_uploads = it.completed_uploads + 1)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (t: Throwable) {
                _state.update {
                    it.copy(
                        is_uploading = false,
                        error = org.astermail.android.localized_api_error(
                            context,
                            t,
                            context.getString(R.string.import_upload_failed),
                        ),
                    )
                }
            }
        }
    }

    private fun chunk_count(total_size: Long): Int =
        ((total_size + IMPORT_CHUNK_SIZE - 1) / IMPORT_CHUNK_SIZE).toInt().coerceAtLeast(1)

    private fun measure_stream(open_stream: () -> java.io.InputStream?): Long {
        var size = 0L
        open_stream()?.use { stream ->
            val buf = ByteArray(8192)
            var n = stream.read(buf)
            while (n >= 0 && size <= IMPORT_MAX_TOTAL_BYTES) {
                size += n
                n = stream.read(buf)
            }
        }
        return size
    }

    private suspend fun resolve_import_folders(open_stream: () -> java.io.InputStream?): Map<String, String>? {
        val names = open_stream()?.use { scan_mbox_labels(it) } ?: return null
        if (names.isEmpty()) return null
        return folder_resolver.resolve(names)
    }
}

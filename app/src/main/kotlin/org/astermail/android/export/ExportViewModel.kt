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

package org.astermail.android.export

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.BufferedOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.yield
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.astermail.android.R
import org.astermail.android.api.labels.LabelsApi
import org.astermail.android.api.mail.MailApi
import org.astermail.android.contacts.ContactsRepository
import org.astermail.android.folders.folder_list_unavailable_exception
import org.astermail.android.folders.folder_lock_store
import org.astermail.android.folders.is_mail_item_in_folders
import org.astermail.android.folders.refresh_folder_locks
import org.astermail.android.mail.MailRepository
import org.astermail.android.util.EXPORTS_CACHE_DIR_NAME
import org.astermail.android.util.MAILBOX_EXPORT_FILE_PREFIX
import org.astermail.android.util.delete_export_file_quietly
import org.astermail.android.util.keep_export_file_while_shared
import org.astermail.android.util.mark_export_file_shared
import org.astermail.android.util.release_export_file
import org.astermail.android.util.release_mail_export_files

@HiltViewModel
class ExportViewModel @Inject constructor(
    private val mail_api: MailApi,
    private val contacts_repository: ContactsRepository,
    private val mail_repository: MailRepository,
    private val labels_api: LabelsApi,
    @ApplicationContext private val context: Context,
) : ViewModel() {

    sealed class ExportStep {
        object Warning : ExportStep()
        object Scope : ExportStep()
        object Format : ExportStep()
        object Progress : ExportStep()
        object Complete : ExportStep()
    }

    data class ExportUiState(
        val step: ExportStep = ExportStep.Warning,
        val acknowledged: Boolean = false,
        val include_mail: Boolean = true,
        val include_contacts: Boolean = true,
        val format: String = "mbox",
        val processed: Int = 0,
        val total: Int = 0,
        val bytes_written: Long = 0,
        val skipped_undecryptable: Int = 0,
        val skipped_locked: Int = 0,
        val error: String? = null,
        val export_file: File? = null,
        val is_running: Boolean = false,
    )

    private val _state = MutableStateFlow(ExportUiState())
    val state: StateFlow<ExportUiState> = _state.asStateFlow()

    private var export_job: Job? = null

    fun set_acknowledged(v: Boolean) = _state.update { it.copy(acknowledged = v) }
    fun proceed_to_scope() = _state.update { it.copy(step = ExportStep.Scope) }
    fun set_include_mail(v: Boolean) = _state.update { it.copy(include_mail = v) }
    fun set_include_contacts(v: Boolean) = _state.update { it.copy(include_contacts = v) }
    fun set_format(f: String) = _state.update { it.copy(format = f) }

    fun proceed_from_scope() {
        if (_state.value.include_mail) {
            _state.update { it.copy(step = ExportStep.Format) }
        } else {
            start_export()
        }
    }

    fun start_export() {
        if (export_job?.isActive == true) return
        _state.update {
            it.copy(
                step = ExportStep.Progress,
                is_running = true,
                processed = 0,
                total = 0,
                bytes_written = 0,
                skipped_undecryptable = 0,
                skipped_locked = 0,
                error = null,
            )
        }
        export_job = viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) { run_export() }
    }

    @Volatile
    private var in_progress_file: File? = null

    private fun discard_export_files() {
        _state.value.export_file?.let { release_export_file(it) }
        in_progress_file?.let { delete_export_file_quietly(it) }
        in_progress_file = null
    }

    override fun onCleared() {
        export_job?.cancel()
        discard_export_files()
        super.onCleared()
    }

    fun cancel_export() {
        export_job?.cancel()
        discard_export_files()
        _state.update { it.copy(is_running = false, export_file = null, step = ExportStep.Scope) }
    }

    fun reset() {
        export_job?.cancel()
        discard_export_files()
        _state.value = ExportUiState()
    }

    fun share_export() {
        val file = _state.value.export_file ?: return
        keep_export_file_while_shared(file)
        try {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file,
            )
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "application/zip"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val opened = org.astermail.android.ui.common.start_external_intent(
                context,
                Intent.createChooser(
                    intent,
                    context.getString(org.astermail.android.R.string.export_share_save),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            if (opened) mark_export_file_shared(file)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Throwable) {
            _state.update {
                it.copy(
                    error = context.getString(
                        org.astermail.android.R.string.something_went_wrong,
                    ),
                )
            }
        }
    }

    private suspend fun run_export() {
        var zip_file: File? = null
        try {
            if (_state.value.include_mail) refresh_folder_locks(labels_api)
            val ts = java.text.SimpleDateFormat("yyyy-MM-dd_HHmmss", java.util.Locale.US)
                .format(java.util.Date())
            val export_dir = File(context.cacheDir, EXPORTS_CACHE_DIR_NAME).apply { mkdirs() }
            release_mail_export_files(export_dir)
            val target = File(export_dir, "$MAILBOX_EXPORT_FILE_PREFIX$ts.zip")
            zip_file = target
            in_progress_file = target
            var total_bytes = 0L

            val zos = ZipOutputStream(BufferedOutputStream(target.outputStream()))
            try {
                if (_state.value.include_mail) total_bytes += export_mail(zos)
                if (_state.value.include_contacts) total_bytes += export_contacts(zos)
                total_bytes += write_readme(zos)
            } finally {
                runCatching { zos.close() }
            }

            currentCoroutineContext().ensureActive()
            in_progress_file = null
            _state.update {
                it.copy(
                    step = ExportStep.Complete,
                    is_running = false,
                    export_file = target,
                    bytes_written = total_bytes,
                )
            }
            if (!currentCoroutineContext().isActive) discard_export_files()
        } catch (c: CancellationException) {
            zip_file?.let { delete_export_file_quietly(it) }
            throw c
        } catch (t: Throwable) {
            zip_file?.let { delete_export_file_quietly(it) }
            in_progress_file = null
            _state.update {
                it.copy(
                    is_running = false,
                    error = if (t is folder_list_unavailable_exception) {
                        context.getString(R.string.export_folders_unavailable)
                    } else {
                        org.astermail.android.localized_api_error(context, t, context.getString(R.string.something_went_wrong))
                    },
                )
            }
        }
    }

    private suspend fun export_mail(zos: ZipOutputStream): Long {
        var bytes = 0L
        val is_mbox = _state.value.format == "mbox"
        if (is_mbox) {
            zos.putNextEntry(ZipEntry("mailbox.mbox"))
        }
        var eml_idx = 0
        var cursor: String? = null
        var has_more = true
        val locked_at_start = folder_lock_store.locked_folder_tokens()

        while (has_more) {
            yield()
            val response = mail_api.list_messages(
                limit = 50,
                cursor = cursor,
                item_type = "all",
                include_spam = true,
                include_trash = false,
            )
            if (cursor == null) _state.update { it.copy(total = it.total + response.total) }

            for (item in response.items) {
                if (is_mail_item_in_folders(item, locked_at_start + folder_lock_store.locked_folder_tokens())) {
                    _state.update {
                        it.copy(
                            total = (it.total - 1).coerceAtLeast(0),
                            skipped_locked = it.skipped_locked + 1,
                        )
                    }
                    continue
                }
                val env = mail_repository.decrypt_item_for_export(item)
                if (env == null) {
                    _state.update {
                        it.copy(
                            processed = it.processed + 1,
                            skipped_undecryptable = it.skipped_undecryptable + 1,
                        )
                    }
                    continue
                }
                val item_bytes: Long
                if (is_mbox) {
                    val entry = format_mbox(item.id, item.created_at, env)
                    val b = entry.toByteArray(Charsets.UTF_8)
                    zos.write(b)
                    item_bytes = b.size.toLong()
                } else {
                    val entry = format_eml(item.id, item.created_at, env)
                    val name = "eml/${eml_idx.toString().padStart(6, '0')}_${item.id.take(8)}.eml"
                    zos.putNextEntry(ZipEntry(name))
                    val b = entry.toByteArray(Charsets.UTF_8)
                    zos.write(b)
                    item_bytes = b.size.toLong()
                    zos.closeEntry()
                    eml_idx++
                }
                bytes += item_bytes
                _state.update { it.copy(processed = it.processed + 1, bytes_written = it.bytes_written + item_bytes) }
            }
            cursor = response.next_cursor
            has_more = response.has_more
        }

        if (is_mbox) zos.closeEntry()
        return bytes
    }

    private suspend fun export_contacts(zos: ZipOutputStream): Long {
        val sb = StringBuilder("[")
        var cursor: String? = null
        var has_more = true
        var first = true
        while (has_more) {
            yield()
            val r = contacts_repository.export_page(cursor)
            for (entry in r.entries) {
                if (!first) sb.append(",")
                sb.append(entry)
                first = false
            }
            cursor = r.next_cursor
            has_more = r.has_more
        }
        sb.append("]")
        val b = sb.toString().toByteArray(Charsets.UTF_8)
        zos.putNextEntry(ZipEntry("contacts.json"))
        zos.write(b)
        zos.closeEntry()
        return b.size.toLong()
    }

    private fun write_readme(zos: ZipOutputStream): Long {
        val s = _state.value
        val txt = buildString {
            val title = context.getString(R.string.export_readme_title)
            appendLine(title)
            appendLine("=".repeat(title.length))
            appendLine()
            if (s.include_mail) {
                if (s.format == "mbox") appendLine("- mailbox.mbox  " + context.getString(R.string.export_readme_mbox))
                else appendLine("- eml/          " + context.getString(R.string.export_readme_eml))
            }
            if (s.include_contacts) appendLine("- contacts.json " + context.getString(R.string.export_readme_contacts))
            if (s.skipped_locked > 0) {
                appendLine()
                appendLine(context.getString(R.string.export_locked_folders_left_out))
            }
            appendLine()
            appendLine(context.getString(R.string.export_readme_warning))
        }
        val b = txt.toByteArray(Charsets.UTF_8)
        zos.putNextEntry(ZipEntry("README.txt"))
        zos.write(b)
        zos.closeEntry()
        return b.size.toLong()
    }
}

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

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.ui.res.painterResource
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import org.astermail.android.R
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import org.astermail.android.MAIL_WEB_URL
import org.astermail.android.api.imports.ImportApi
import org.astermail.android.api.imports.JobDetails
import org.astermail.android.api.imports.JobSummary
import org.astermail.android.design.AsterShapes
import org.astermail.android.design.SquircleShape
import org.astermail.android.design.field_surface_color
import org.astermail.android.design.AsterMaterial
import org.astermail.android.design.AsterSpacing
import org.astermail.android.design.components.AsterActionRow
import org.astermail.android.design.components.AsterCard
import org.astermail.android.ui.settings.join_launched

private const val max_visible_sync_jobs = 5
private const val JOB_LIST_POLL_MS = 3000L

data class ImportUiState(
    val jobs: List<JobSummary> = emptyList(),
    val expanded_job_id: String? = null,
    val expanded_details: JobDetails? = null,
    val expanded_details_failed: Boolean = false,
    val acting_job_id: String? = null,
    @androidx.annotation.StringRes val job_error: Int? = null,
)

@HiltViewModel
class ImportViewModel @Inject constructor(
    private val api: ImportApi,
    private val uploads: ImportUploadManager,
) : ViewModel() {

    private val _state = MutableStateFlow(ImportUiState())
    val state: StateFlow<ImportUiState> = _state.asStateFlow()
    val upload: StateFlow<ImportUploadState> = uploads.state

    private var poll_job: Job? = null

    init {
        viewModelScope.launch {
            var seen = uploads.state.value.completed_uploads
            uploads.state.collect { s ->
                if (s.completed_uploads != seen) {
                    seen = s.completed_uploads
                    load_jobs()
                }
            }
        }
    }

    fun toggle_job(job_id: String) {
        if (_state.value.expanded_job_id == job_id) {
            stop_polling()
            _state.value = _state.value.copy(
                expanded_job_id = null,
                expanded_details = null,
                expanded_details_failed = false,
            )
        } else {
            _state.value = _state.value.copy(
                expanded_job_id = job_id,
                expanded_details = null,
                expanded_details_failed = false,
            )
            start_polling(job_id)
        }
    }

    private fun start_polling(job_id: String) {
        poll_job?.cancel()
        poll_job = viewModelScope.launch {
            while (isActive && _state.value.expanded_job_id == job_id) {
                refresh_details(job_id)
                delay(JOB_LIST_POLL_MS)
            }
        }
    }

    private suspend fun refresh_details(job_id: String) {
        runCatching { withContext(Dispatchers.IO) { api.get_job(job_id) } }
            .onSuccess { d ->
                if (_state.value.expanded_job_id == job_id) {
                    _state.value = _state.value.copy(expanded_details = d, expanded_details_failed = false)
                }
            }
            .onFailure { t ->
                if (t is CancellationException) throw t
                if (_state.value.expanded_details == null) {
                    _state.value = _state.value.copy(expanded_details_failed = true)
                }
            }
    }

    private fun stop_polling() {
        poll_job?.cancel()
        poll_job = null
    }

    fun pause(job_id: String) = run_command(job_id, ImportJobCommand.PAUSE) { api.pause_job(job_id) }

    fun resume(job_id: String) = run_command(job_id, ImportJobCommand.RESUME) { api.resume_job(job_id) }

    fun cancel(job_id: String) = run_command(job_id, ImportJobCommand.CANCEL) { api.cancel_job(job_id) }

    fun retry_failed(job_id: String) = run_command(job_id, ImportJobCommand.RETRY) { api.retry_failed(job_id) }

    fun cancel_upload() = uploads.cancel()

    fun clear_upload_message() = uploads.clear_message()

    private fun run_command(job_id: String, command: ImportJobCommand, call: suspend () -> Unit) {
        if (_state.value.acting_job_id != null) return
        viewModelScope.launch {
            _state.value = _state.value.copy(acting_job_id = job_id, job_error = null)
            val result = runCatching { withContext(Dispatchers.IO) { call() } }
            val failure = result.exceptionOrNull()
            if (failure is CancellationException) throw failure
            _state.value = _state.value.copy(
                acting_job_id = null,
                job_error = failure?.let { import_command_error(command, it) },
            )
            fetch_jobs()
            if (_state.value.expanded_job_id == job_id) refresh_details(job_id)
        }
    }

    override fun onCleared() {
        stop_polling()
        super.onCleared()
    }

    fun load_jobs() {
        viewModelScope.launch { fetch_jobs() }
    }

    suspend fun watch_jobs() {
        while (true) {
            delay(JOB_LIST_POLL_MS)
            if (import_jobs_need_polling(_state.value.jobs)) fetch_jobs()
        }
    }

    private suspend fun fetch_jobs() {
        runCatching { withContext(Dispatchers.IO) { api.list_jobs() } }
            .onSuccess { jobs ->
                val cleared = if (_state.value.job_error == R.string.import_jobs_load_failed) null else _state.value.job_error
                _state.value = _state.value.copy(jobs = jobs, job_error = cleared)
            }
            .onFailure { t ->
                if (t is CancellationException) throw t
                _state.value = _state.value.copy(job_error = R.string.import_jobs_load_failed)
            }
    }

    fun start_import(
        file_name: String,
        total_size: Long,
        read_bytes: suspend (offset: Long, len: Int) -> ByteArray,
        open_stream: (() -> java.io.InputStream?)? = null,
    ) = uploads.start(file_name, total_size, read_bytes, open_stream)
}

private fun friendly_kind_label(kind: String, context: android.content.Context): String {
    return when (kind.lowercase()) {
        "external_sync" -> context.getString(R.string.import_kind_external_sync)
        "oauth_initial" -> context.getString(R.string.import_kind_oauth_initial)
        "mbox" -> context.getString(R.string.import_kind_mbox)
        "eml" -> context.getString(R.string.import_kind_eml)
        else -> kind.split('_').joinToString(" ") { part ->
            if (part.isEmpty()) part else part.replaceFirstChar { ch -> ch.uppercaseChar() }
        }
    }
}

private fun friendly_state_label(state_value: String, context: android.content.Context): String {
    return when (state_value.lowercase()) {
        "queued" -> context.getString(R.string.import_state_queued)
        "running" -> context.getString(R.string.import_state_running)
        "paused" -> context.getString(R.string.import_state_paused)
        "paused_quota" -> context.getString(R.string.import_state_paused_quota)
        "needs_reauth" -> context.getString(R.string.import_state_needs_reauth)
        "done" -> context.getString(R.string.import_state_done)
        "failed" -> context.getString(R.string.import_state_failed)
        "cancelled" -> context.getString(R.string.import_state_cancelled)
        else -> state_value.split('_').joinToString(" ") { part ->
            if (part.isEmpty()) part else part.replaceFirstChar { ch -> ch.uppercaseChar() }
        }
    }
}

@Composable
private fun state_pill(state_value: String, on_click: (() -> Unit)? = null) {
    val colors = AsterMaterial.colors
    val context = LocalContext.current
    val (bg, fg) = when (state_value.lowercase()) {
        "needs_reauth" -> colors.warning
        "failed" -> colors.danger
        "done" -> colors.success
        "paused", "paused_quota" -> colors.warning
        "running", "queued" -> colors.accent_blue
        else -> colors.text_tertiary
    }.let { tone ->
        val tint = org.astermail.android.ui.mail.chip_subtle_background(tone, colors.bg_card, colors.is_dark)
        tint to org.astermail.android.ui.mail.chip_subtle_content(tone, tint, colors.is_dark)
    }
    Box(
        modifier = Modifier
            .clip(SquircleShape(999.dp))
            .background(bg)
            .then(if (on_click != null) Modifier.clickable(onClick = on_click) else Modifier)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(
            text = friendly_state_label(state_value, context),
            color = fg,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun provider_row(
    icon_res: Int,
    label: String,
    trailing_label: String?,
    on_click: () -> Unit,
) {
    val colors = AsterMaterial.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(AsterShapes.control)
            .background(field_surface_color(colors))
            .clickable(onClick = on_click)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(36.dp),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                painter = painterResource(id = icon_res),
                contentDescription = null,
                modifier = Modifier.size(28.dp),
            )
        }
        Spacer(Modifier.size(AsterSpacing.md))
        Text(
            text = label,
            color = colors.text_primary,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.weight(1f),
        )
        if (trailing_label != null) {
            Box(
                modifier = Modifier
                    .clip(SquircleShape(999.dp))
                    .background(colors.bg_tertiary)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Text(
                    text = trailing_label,
                    color = colors.text_secondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}

internal suspend fun import_file_details(
    resolver: android.content.ContentResolver,
    uri: Uri,
): Pair<String, Long> = withContext(Dispatchers.IO) {
    var file_name = "import.mbox"
    var size = 0L
    resolver.query(uri, null, null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) {
            val name_idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            val size_idx = cursor.getColumnIndex(OpenableColumns.SIZE)
            if (name_idx >= 0) file_name = cursor.getString(name_idx) ?: file_name
            if (size_idx >= 0) size = cursor.getLong(size_idx)
        }
    }
    file_name to size
}

@Composable
fun ImportScreen(
    on_back: () -> Unit,
    on_open: (id: String) -> Unit = {},
    embedded: Boolean = false,
    vm: ImportViewModel = hiltViewModel(),
) {
    val colors = AsterMaterial.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by vm.state.collectAsStateWithLifecycle()
    val upload by vm.upload.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) { vm.load_jobs() }
    LaunchedEffect(Unit) { vm.watch_jobs() }

    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val resolver = context.contentResolver
        scope.launch {
            val (final_name, final_size) = import_file_details(resolver, uri)
            vm.start_import(final_name, final_size, { offset, len ->
                val bytes = ByteArray(len)
                val stream = resolver.openInputStream(uri)
                    ?: throw java.io.IOException("cannot open import stream")
                var read = 0
                stream.use { s ->
                    var remaining = offset
                    while (remaining > 0) {
                        val skipped = s.skip(remaining)
                        if (skipped > 0) {
                            remaining -= skipped
                        } else if (s.read() >= 0) {
                            remaining -= 1
                        } else {
                            break
                        }
                    }
                    while (read < len) {
                        val n = s.read(bytes, read, len - read)
                        if (n <= 0) break
                        read += n
                    }
                }
                if (read < len) throw java.io.IOException("short read: expected $len, got $read")
                bytes
            }, { resolver.openInputStream(uri) })
        }
    }

    embeddable_detail_scaffold(
        embedded = embedded,
        title = stringResource(R.string.import_title),
        on_back = on_back,
        on_refresh = { vm.join_launched { vm.load_jobs() } },
        refresh_enabled = !upload.is_uploading,
    ) {
        section_label(stringResource(R.string.import_section_connect))
        AsterCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(AsterSpacing.lg)) {
                Text(
                    text = stringResource(R.string.import_connect_title),
                    color = colors.text_primary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.size(AsterSpacing.xs))
                Text(
                    text = stringResource(R.string.import_connect_description),
                    color = colors.text_tertiary,
                    fontSize = 13.sp,
                )
                Spacer(Modifier.size(AsterSpacing.md))
                val open_url: (String) -> Unit = { url ->
                    val intent = android.content.Intent(
                        android.content.Intent.ACTION_VIEW,
                        android.net.Uri.parse(url),
                    )
                    intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                    org.astermail.android.ui.common.start_external_intent(context, intent)
                }
                provider_row(
                    icon_res = R.drawable.ic_brand_gmail,
                    label = stringResource(R.string.import_provider_gmail),
                    trailing_label = null,
                    on_click = { on_open("external_accounts_gmail") },
                )
                Spacer(Modifier.size(AsterSpacing.sm))
                provider_row(
                    icon_res = R.drawable.ic_brand_outlook,
                    label = stringResource(R.string.import_provider_outlook),
                    trailing_label = null,
                    on_click = { open_url("$MAIL_WEB_URL/settings?section=import&provider=microsoft") },
                )
                Spacer(Modifier.size(AsterSpacing.sm))
                provider_row(
                    icon_res = R.drawable.ic_external_link,
                    label = stringResource(R.string.import_provider_other_imap),
                    trailing_label = null,
                    on_click = { on_open("external_accounts") },
                )
            }
        }

        v_gap(AsterSpacing.lg)
        section_label(stringResource(R.string.import_section_file))
        AsterCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(AsterSpacing.lg)) {
                Text(
                    text = stringResource(R.string.mail_import),
                    color = colors.text_primary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.size(AsterSpacing.xs))
                Text(
                    text = stringResource(R.string.import_description),
                    color = colors.text_tertiary,
                    fontSize = 13.sp,
                )
                Spacer(Modifier.size(AsterSpacing.lg))

                if (upload.is_uploading) {
                    val progress = if (upload.total_chunks > 0) upload.current_chunk.toFloat() / upload.total_chunks else 0f
                    Text(
                        text = stringResource(R.string.import_chunk_progress, upload.current_chunk, upload.total_chunks),
                        color = colors.text_secondary,
                        fontSize = 13.sp,
                    )
                    Spacer(Modifier.size(AsterSpacing.sm))
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxWidth(),
                        color = colors.accent_blue,
                        trackColor = colors.text_primary.copy(alpha = 0.14f),
                    )
                    Spacer(Modifier.size(AsterSpacing.xs))
                    Text(
                        text = stringResource(R.string.import_upload_continues),
                        color = colors.text_tertiary,
                        fontSize = 12.sp,
                    )
                    Spacer(Modifier.size(AsterSpacing.sm))
                    org.astermail.android.design.components.AsterButton(
                        label = stringResource(R.string.import_cancel_upload),
                        onClick = { vm.cancel_upload() },
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(AsterShapes.control)
                            .background(colors.accent_blue)
                            .clickable {
                                vm.clear_upload_message()
                                launcher.launch("*/*")
                            }
                            .padding(vertical = 12.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(R.string.import_pick_file),
                            color = colors.on_accent,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }

                if (upload.job_created) {
                    Spacer(Modifier.size(AsterSpacing.sm))
                    Text(
                        text = stringResource(R.string.import_job_created),
                        color = colors.text_secondary,
                        fontSize = 13.sp,
                    )
                }
                upload.error?.let { err ->
                    Spacer(Modifier.size(AsterSpacing.sm))
                    val upload_failed_text = stringResource(R.string.import_upload_failed)
                    val text = when (err) {
                        IMPORT_FILE_TOO_LARGE -> stringResource(R.string.import_file_too_large)
                        else -> err.ifBlank { upload_failed_text }
                    }
                    Text(text = text, color = colors.danger, fontSize = 13.sp)
                }
            }
        }

        v_gap(AsterSpacing.lg)
        section_label(stringResource(R.string.import_section_sync))
        AsterCard(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(AsterSpacing.lg)) {
                Text(
                    text = stringResource(R.string.import_sync_title),
                    color = colors.text_primary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.size(AsterSpacing.sm))
                state.job_error?.let { err ->
                    Text(text = stringResource(err), color = colors.danger, fontSize = 13.sp)
                    Spacer(Modifier.size(AsterSpacing.sm))
                }
                if (state.jobs.isEmpty()) {
                    Text(
                        text = stringResource(R.string.import_no_jobs),
                        color = colors.text_tertiary,
                        fontSize = 13.sp,
                    )
                } else {
                    for (job in state.jobs.take(max_visible_sync_jobs)) {
                        val is_expanded = state.expanded_job_id == job.id
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { vm.toggle_job(job.id) }
                                    .padding(vertical = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = friendly_kind_label(job.kind, context),
                                        color = colors.text_primary,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium,
                                    )
                                    Text(
                                        text = relative_time_label(job.created_at),
                                        color = colors.text_tertiary,
                                        fontSize = 11.sp,
                                    )
                                }
                                val reauth_action: (() -> Unit)? =
                                    if (job.state.equals("needs_reauth", ignoreCase = true)) {
                                        { on_open("external_accounts") }
                                    } else null
                                state_pill(state_value = job.state, on_click = reauth_action)
                            }
                            androidx.compose.animation.AnimatedVisibility(
                                visible = is_expanded,
                                enter = settings_expand_in(org.astermail.android.design.aster_reduce_motion()),
                                exit = org.astermail.android.design.aster_collapse_out(org.astermail.android.design.aster_reduce_motion()),
                            ) {
                                androidx.compose.foundation.layout.Column {
                                val details = state.expanded_details
                                Spacer(Modifier.size(AsterSpacing.xs))
                                if (details == null) {
                                    Text(
                                        text = if (state.expanded_details_failed) {
                                            stringResource(R.string.failed_to_load)
                                        } else {
                                            stringResource(R.string.loading)
                                        },
                                        color = if (state.expanded_details_failed) colors.danger else colors.text_tertiary,
                                        fontSize = 12.sp,
                                    )
                                } else {
                                    val tc = details.task_counts
                                    val total = tc.pending + tc.claimed + tc.done + tc.failed + tc.dead_letter
                                    val progress = if (total > 0) (tc.done + tc.failed + tc.dead_letter).toFloat() / total else 0f
                                    LinearProgressIndicator(
                                        progress = { progress },
                                        modifier = Modifier.fillMaxWidth(),
                                        color = colors.accent_blue,
                                        trackColor = colors.text_primary.copy(alpha = 0.14f),
                                    )
                                    Spacer(Modifier.size(AsterSpacing.xs))
                                    Text(text = stringResource(R.string.import_job_state, friendly_state_label(details.job.state, context)), color = colors.text_secondary, fontSize = 12.sp)
                                    Text(text = stringResource(R.string.import_task_pending, tc.pending), color = colors.text_tertiary, fontSize = 12.sp)
                                    Text(text = stringResource(R.string.import_task_claimed, tc.claimed), color = colors.text_tertiary, fontSize = 12.sp)
                                    Text(text = stringResource(R.string.import_task_done, tc.done), color = colors.text_tertiary, fontSize = 12.sp)
                                    Text(text = stringResource(R.string.import_task_failed, tc.failed), color = colors.danger, fontSize = 12.sp)
                                    if (tc.dead_letter > 0) {
                                        Text(text = stringResource(R.string.import_task_dead, tc.dead_letter), color = colors.danger, fontSize = 12.sp)
                                    }
                                    if (details.failures_by_reason.isNotEmpty()) {
                                        Spacer(Modifier.size(AsterSpacing.xs))
                                        Text(
                                            text = stringResource(R.string.import_recent_failures),
                                            color = colors.text_secondary,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                        )
                                        for (reason in details.failures_by_reason) {
                                            Text(
                                                text = stringResource(R.string.import_failure_reason, reason.reason_code, reason.count),
                                                color = colors.text_tertiary,
                                                fontSize = 11.sp,
                                            )
                                        }
                                    }
                                    Spacer(Modifier.size(AsterSpacing.sm))
                                    val actions = import_job_actions(details.job.state.ifBlank { job.state }, tc.dead_letter.toLong())
                                    val idle = state.acting_job_id != job.id
                                    if (actions.can_pause || actions.can_resume || actions.can_cancel || actions.can_retry) {
                                        AsterActionRow(modifier = Modifier.fillMaxWidth(), spacing = AsterSpacing.sm) {
                                            if (actions.can_pause) {
                                                org.astermail.android.design.components.AsterButton(
                                                    label = stringResource(R.string.import_pause),
                                                    onClick = { vm.pause(job.id) },
                                                    enabled = idle,
                                                )
                                            }
                                            if (actions.can_resume) {
                                                org.astermail.android.design.components.AsterButton(
                                                    label = stringResource(R.string.import_resume),
                                                    onClick = { vm.resume(job.id) },
                                                    enabled = idle,
                                                )
                                            }
                                            if (actions.can_cancel) {
                                                org.astermail.android.design.components.AsterButton(
                                                    label = stringResource(R.string.import_cancel),
                                                    onClick = { vm.cancel(job.id) },
                                                    enabled = idle,
                                                )
                                            }
                                            if (actions.can_retry) {
                                                org.astermail.android.design.components.AsterButton(
                                                    label = stringResource(R.string.import_retry_failed),
                                                    onClick = { vm.retry_failed(job.id) },
                                                    enabled = idle,
                                                )
                                            }
                                        }
                                    }
                                }
                                Spacer(Modifier.size(AsterSpacing.sm))
                                }
                            }
                        }
                    }
                }
            }
        }

        v_gap(AsterSpacing.xxl)
    }
}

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

package org.astermail.android.ui.compose

import android.net.Uri
import androidx.activity.compose.ManagedActivityResultLauncher
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.CoroutineScope
import org.astermail.android.share.SharePayload
import org.astermail.android.ui.common.image_picker_launcher
import org.astermail.android.ui.common.remember_multiple_image_picker

internal class ComposeAttachmentSources(
    val file_picker: ManagedActivityResultLauncher<Array<String>, List<Uri>>,
    val image_picker: image_picker_launcher,
)

@Composable
internal fun remember_compose_attachment_sources(
    scope: CoroutineScope,
    pending: PendingImageInserts,
    share_payload: SharePayload?,
    attach: suspend (List<Uri>) -> Boolean,
): ComposeAttachmentSources {
    fun start_attaching(uris: List<Uri>) {
        if (uris.isNotEmpty()) pending.start(scope) { attach(uris) }
    }

    LaunchedEffect(share_payload) {
        start_attaching(share_payload?.stream_uris.orEmpty())
    }

    val file_picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        start_attaching(uris)
    }

    val image_picker = remember_multiple_image_picker(include_videos = true) { uris ->
        start_attaching(uris)
    }

    return ComposeAttachmentSources(file_picker, image_picker)
}

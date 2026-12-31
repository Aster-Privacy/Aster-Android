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

package org.astermail.android.ui.mail

import org.astermail.android.ui.common.zoom_layer
import org.astermail.android.ui.common.zoomable
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImagePainter
import coil.compose.rememberAsyncImagePainter
import coil.request.ImageRequest
import compose.icons.TablerIcons
import compose.icons.tablericons.X
import org.astermail.android.R
import org.astermail.android.design.AsterDuration
import org.astermail.android.design.AsterEasing
import org.astermail.android.design.AsterScale
import org.astermail.android.design.aster_reduce_motion

private const val LIGHTBOX_MAX_SCALE = 6f
private const val LIGHTBOX_DATA_URI_HEADER_CHARS = 256
internal const val LIGHTBOX_MAX_DATA_URI_CHARS =
    ((org.astermail.android.mail.INLINE_IMAGE_MAX_BYTES + 2) / 3 * 4 + LIGHTBOX_DATA_URI_HEADER_CHARS).toInt()

private const val LIGHTBOX_MAX_PIXELS = 4096
private const val LIGHTBOX_SCRIM_ALPHA = 0.94f

private fun lightbox_scrim_spec(visible: Boolean, reduce_motion: Boolean): TweenSpec<Float> = tween(
    durationMillis = when {
        reduce_motion -> if (visible) org.astermail.android.design.AsterMotionSpec.reduced_fade_ms else org.astermail.android.design.AsterMotionSpec.reduced_fade_out_ms
        visible -> AsterDuration.scrim_enter
        else -> AsterDuration.scrim_exit
    },
    easing = AsterEasing.scrim,
)

private fun lightbox_content_spec(visible: Boolean, reduce_motion: Boolean): TweenSpec<Float> = tween(
    durationMillis = when {
        reduce_motion -> if (visible) org.astermail.android.design.AsterMotionSpec.reduced_fade_ms else org.astermail.android.design.AsterMotionSpec.reduced_fade_out_ms
        visible -> AsterDuration.dialog_enter
        else -> AsterDuration.dialog_exit
    },
    easing = if (visible) AsterEasing.dialog_enter else AsterEasing.dialog_exit,
)

private fun lightbox_scale(progress: Float): Float =
    AsterScale.dialog_enter_from + (1f - AsterScale.dialog_enter_from) * progress

@Composable
private fun prepare_lightbox_window() {
    val view = androidx.compose.ui.platform.LocalView.current
    val context = LocalContext.current
    androidx.compose.runtime.SideEffect {
        val window = (view.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window ?: return@SideEffect
        window.setWindowAnimations(0)
        org.astermail.android.design.components.prepare_popup_window(
            window = window,
            host = org.astermail.android.design.components.aster_host_window(context),
            light_status_bars = false,
            light_navigation_bars = false,
            full_window = true,
        )
    }
}

private fun decode_sampled_bitmap(bytes: ByteArray): androidx.compose.ui.graphics.ImageBitmap? = try {
    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    var sample = 1
    val largest = maxOf(bounds.outWidth, bounds.outHeight)
    while (largest / sample > LIGHTBOX_MAX_PIXELS) sample *= 2
    val options = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.asImageBitmap()
} catch (_: Throwable) {
    null
}

private fun decode_data_uri_bitmap(src: String): androidx.compose.ui.graphics.ImageBitmap? {
    InlineImageStore.entry_for_source(src)?.let { return decode_sampled_bitmap(it.bytes) }
    if (!src.startsWith("data:image/", ignoreCase = true)) return null
    if (src.length > LIGHTBOX_MAX_DATA_URI_CHARS) return null
    val comma = src.indexOf(',')
    if (comma <= 0) return null
    val header = src.substring(0, comma)
    if (!header.contains(";base64", ignoreCase = true)) return null
    return try {
        val bytes = android.util.Base64.decode(src.substring(comma + 1), android.util.Base64.DEFAULT)
        decode_sampled_bitmap(bytes)
    } catch (_: Throwable) {
        null
    }
}

private data class lightbox_decode(
    val finished: Boolean,
    val bitmap: androidx.compose.ui.graphics.ImageBitmap?,
)

@Composable
private fun lightbox_failed_text() {
    Text(
        text = stringResource(R.string.image_lightbox_failed),
        color = Color.White,
        fontSize = 14.sp,
        textAlign = TextAlign.Center,
        modifier = Modifier.padding(32.dp),
    )
}

@Composable
fun email_image_lightbox(
    src: String,
    auth_header: String?,
    on_dismiss: () -> Unit,
) {
    val context = LocalContext.current
    val inline_decode by androidx.compose.runtime.produceState(
        initialValue = lightbox_decode(finished = false, bitmap = null),
        src,
    ) {
        value = lightbox_decode(finished = false, bitmap = null)
        val bitmap = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            decode_data_uri_bitmap(src)
        }
        value = lightbox_decode(finished = true, bitmap = bitmap)
    }
    val local_source = remember(src) {
        src.startsWith("data:image/", ignoreCase = true) || src.startsWith(INLINE_IMAGE_URL_PREFIX)
    }
    val request = remember(src, auth_header) {
        ImageRequest.Builder(context)
            .data(src)
            .apply { if (!auth_header.isNullOrBlank()) addHeader("Authorization", auth_header) }
            .crossfade(true)
            .build()
    }
    val painter = rememberAsyncImagePainter(model = request)
    val state = painter.state

    val zoom = org.astermail.android.ui.common.remember_zoom_state(src, max_scale = LIGHTBOX_MAX_SCALE)

    val reduce_motion = aster_reduce_motion()
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { visible = true }
    val scrim_progress by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = lightbox_scrim_spec(visible, reduce_motion),
        label = "lightbox_scrim_progress",
    )
    val content_progress by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = lightbox_content_spec(visible, reduce_motion),
        finishedListener = { if (!visible) on_dismiss() },
        label = "lightbox_progress",
    )
    val start_dismiss: () -> Unit = { visible = false }

    Dialog(
        onDismissRequest = start_dismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        prepare_lightbox_window()
        Box(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = LIGHTBOX_SCRIM_ALPHA * scrim_progress))
                .zoomable(zoom, on_tap = start_dismiss),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .safeDrawingPadding()
                    .graphicsLayer(
                        scaleX = if (reduce_motion) 1f else lightbox_scale(content_progress),
                        scaleY = if (reduce_motion) 1f else lightbox_scale(content_progress),
                        alpha = content_progress,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                val image_modifier = Modifier
                    .fillMaxSize()
                    .padding(12.dp)
                    .zoom_layer(zoom)

                val decoded = inline_decode.bitmap
                if (local_source) {
                    if (decoded != null) {
                        androidx.compose.foundation.Image(
                            bitmap = decoded,
                            contentDescription = stringResource(R.string.image_lightbox_title),
                            contentScale = ContentScale.Fit,
                            modifier = image_modifier,
                        )
                    } else if (inline_decode.finished) {
                        lightbox_failed_text()
                    } else {
                        org.astermail.android.design.components.aster_spinner(color = Color.White)
                    }
                } else {
                    androidx.compose.foundation.Image(
                        painter = painter,
                        contentDescription = stringResource(R.string.image_lightbox_title),
                        contentScale = ContentScale.Fit,
                        modifier = image_modifier,
                    )
                    when (state) {
                        is AsyncImagePainter.State.Loading -> org.astermail.android.design.components.aster_spinner(color = Color.White)
                        is AsyncImagePainter.State.Error -> lightbox_failed_text()
                        else -> Unit
                    }
                }

                IconButton(
                    onClick = start_dismiss,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(12.dp)
                        .size(40.dp),
                ) {
                    Icon(
                        imageVector = TablerIcons.X,
                        contentDescription = stringResource(R.string.close),
                        tint = Color.White,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
        }
        org.astermail.android.ui.common.app_toast_host(nested = true)
        }
    }
}

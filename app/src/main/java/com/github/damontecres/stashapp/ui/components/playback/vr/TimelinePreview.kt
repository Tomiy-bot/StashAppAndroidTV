package com.github.damontecres.stashapp.ui.components.playback.vr

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import coil3.BitmapImage
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.size.Scale
import coil3.size.Size
import com.github.damontecres.stashapp.ui.components.playback.SpriteData
import kotlin.time.Duration.Companion.milliseconds

// Stash generates the sprite from the packed original even during single-eye streaming.
internal fun previewTile(
    sprites: List<SpriteData>,
    view: VrView,
    target: Long,
    duration: Long,
): SpriteData? {
    if (duration <= 0) return null
    val time = target.coerceIn(0, duration - 1).milliseconds
    val tile = sprites.firstOrNull { time >= it.start && time < it.end } ?: return null
    if (tile.w < 2 || tile.h < 2 || tile.x < 0 || tile.y < 0) return null
    val second = view.right xor view.swap
    return when {
        view.wide -> tile.copy(x = tile.x + if (second) tile.w - tile.w / 2 else 0, w = tile.w / 2)
        view.tall -> tile.copy(y = tile.y + if (second) tile.h - tile.h / 2 else 0, h = tile.h / 2)
        else -> tile
    }
}

@Composable
internal fun TimelinePreview(
    sprites: List<SpriteData>,
    view: VrView,
    target: Long,
    duration: Long,
) {
    val tile = previewTile(sprites, view, target, duration) ?: return
    val aspect =
        when (view.packing) {
            Packing.HalfSBS -> 2f
            Packing.HalfTB -> .5f
            else -> 1f
        } * tile.w / tile.h
    val height = minOf(144.dp, 280.dp / aspect)
    val width = height * aspect
    val context = LocalContext.current
    // Reuse the default player's cached sheet. Keep original pixel coordinates and
    // change only the drawn rectangle during scrubbing, without per-cue bitmaps.
    val sheet by key(tile.url) {
        produceState<ImageBitmap?>(null, context) {
            val request =
                ImageRequest
                    .Builder(context)
                    .data(tile.url)
                    .size(Size.ORIGINAL)
                    .scale(Scale.FILL)
                    .build()
            val result = SingletonImageLoader.get(context).execute(request) as? SuccessResult
            value = (result?.image as? BitmapImage)?.bitmap?.asImageBitmap()
        }
    }
    val image = sheet ?: return
    if (tile.x > image.width - tile.w || tile.y > image.height - tile.h) return
    val fraction = (target.toFloat() / duration).coerceIn(0f, 1f)
    Canvas(
        Modifier
            .layout { measurable, constraints ->
                val card = measurable.measure(constraints.copy(minWidth = 0))
                val track = constraints.maxWidth
                layout(track, card.height) {
                    val x = (track * fraction - card.width / 2f).toInt().coerceIn(0, track - card.width)
                    card.place(x, 0)
                }
            }.size(width, height)
            .border(2.dp, MaterialTheme.colorScheme.primary),
    ) {
        drawImage(
            image = image,
            srcOffset = IntOffset(tile.x, tile.y),
            srcSize = IntSize(tile.w, tile.h),
            dstSize = IntSize(size.width.toInt(), size.height.toInt()),
        )
    }
}

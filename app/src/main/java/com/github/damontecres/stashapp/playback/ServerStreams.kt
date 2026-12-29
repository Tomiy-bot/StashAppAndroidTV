package com.github.damontecres.stashapp.playback

import android.content.Context
import androidx.media3.common.Player
import com.github.damontecres.stashapp.data.Scene

/** Only request endpoints actually advertised for this scene. Stash scales the short edge. */
internal fun serverStreams(
    scene: Scene,
    supports: (Int, Int) -> Boolean,
): List<TranscodeDecision> {
    val width = scene.videoWidth ?: return emptyList()
    val height = scene.videoHeight ?: return emptyList()
    val short = minOf(width, height)
    if (short < 1080) return emptyList()
    val labels = scene.streams.filterValues { it.isNotBlank() }.keys
    return buildList {
        // Stash v0.32 maps FOUR_K to 1920 on the short edge despite the 2160p label.
        // Original-size HLS preserves full UHD when the source already fits.
        val nativeSize = short <= 2160 && maxOf(width, height) <= 3840 && "HLS" in labels && supports(width, height)
        if (nativeSize) add(TranscodeDecision.ForcedTranscode("HLS"))
        for (size in listOf(2160, 1440, 1080)) {
            val edge = if (size == 2160) 1920 else size
            if (edge > short || (nativeSize && (size == 2160 || size >= short))) continue
            val label = labels.firstOrNull { it.startsWith("HLS ") && it.endsWith("(${size}p)") } ?: continue
            val scale = edge.toDouble() / short

            fun scaled(n: Int) = kotlin.math.ceil(n * scale / 2).toInt() * 2
            if (supports(scaled(width), scaled(height))) add(TranscodeDecision.ForcedTranscode(label))
        }
        if (!scene.streamUrl.isNullOrBlank()) add(TranscodeDecision.ForcedDirectPlay)
    }.distinct()
}

internal fun Player.advanceServerStream(context: Context): Boolean {
    if (leaveEyeStream(true)) return true
    val current = currentMediaItem ?: return false
    val tag = current.localConfiguration?.tag as? PlaylistFragment.MediaItemTag ?: return false
    val next = tag.streamDecision.nextStream() ?: return false
    val index = currentMediaItemIndex
    val position = currentPosition.coerceAtLeast(0)
    val replacement =
        buildMediaItem(context, next, tag.item) {
            setTag(tag.copy(streamDecision = next))
            setClippingConfiguration(current.clippingConfiguration)
            setMediaId(current.mediaId)
            setMediaMetadata(current.mediaMetadata)
        }
    replaceMediaItem(index, replacement)
    seekTo(index, position)
    prepare()
    return true
}

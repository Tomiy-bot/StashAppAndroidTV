package com.github.damontecres.stashapp.playback

import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import com.github.damontecres.stashapp.data.Scene
import com.github.damontecres.stashapp.proto.StreamChoice
import java.util.concurrent.ConcurrentHashMap

/** Probe above Full HD. A missing capability report is not a decoder failure. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal object HardwareVideo {
    private val cache = ConcurrentHashMap<String, Boolean>()

    private fun supports(
        mime: String,
        width: Int,
        height: Int,
        rate: Double,
    ): Boolean =
        cache.computeIfAbsent("$mime:$width:$height:$rate") {
            runCatching {
                MediaCodecSelector.DEFAULT.getDecoderInfos(mime, false, false).any { decoder ->
                    decoder.hardwareAccelerated && decoder.isVideoSizeAndRateSupported(width, height, rate)
                }
            }.getOrDefault(true)
        }

    fun fallback(
        scene: Scene,
        choice: StreamChoice,
    ): String? {
        val width = scene.videoWidth ?: return null
        val height = scene.videoHeight ?: return null
        if ((width <= 1920 && height <= 1080) || minOf(width, height) <= 0) return null
        val rate = scene.frameRate?.takeIf { it > 0 } ?: -1.0
        val mime =
            when (scene.videoCodec) {
                "hevc", "h265" -> "video/hevc"
                "h264" -> "video/avc"
                "vp9" -> "video/x-vnd.on2.vp9"
                "av1" -> "video/av01"
                else -> return null
            }
        if (supports(mime, width, height, rate)) return null
        val outputMime = if (choice == StreamChoice.WEBM) "video/x-vnd.on2.vp9" else "video/avc"
        return compatibleStream(scene.streams.keys, choice.label, width, height) { w, h ->
            supports(outputMime, w, h, rate)
        }
    }
}

// Stash labels refer to the short side. A 1080p full-SBS stream can still be 4320 pixels wide.
internal fun compatibleStream(
    labels: Set<String>,
    format: String,
    width: Int,
    height: Int,
    supports: (Int, Int) -> Boolean,
): String? {
    val size = Regex("""\((\d+)p\)""")
    return labels
        .filter { it.startsWith(format, true) }
        .mapNotNull { label ->
            size
                .find(label)
                ?.groupValues
                ?.get(1)
                ?.toIntOrNull()
                ?.let { it to label }
        }.sortedByDescending { it.first }
        .firstOrNull { (short, _) ->
            val scale = short.toDouble() / minOf(width, height)
            short <= 1080 && scale < 1 && supports((width * scale).toInt(), (height * scale).toInt())
        }?.second
}

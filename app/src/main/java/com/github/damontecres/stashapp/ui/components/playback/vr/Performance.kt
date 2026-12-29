package com.github.damontecres.stashapp.ui.components.playback.vr

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.Player
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.github.damontecres.stashapp.StashExoPlayer
import com.github.damontecres.stashapp.playback.StreamDecision
import com.github.damontecres.stashapp.playback.TranscodeDecision
import com.github.damontecres.stashapp.ui.components.playback.PlaybackState
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.roundToInt

internal fun streamDescription(decision: StreamDecision): String =
    when (val choice = decision.transcodeDecision) {
        TranscodeDecision.DirectPlay -> "Direct play"
        TranscodeDecision.ForcedDirectPlay -> "Forced direct"
        TranscodeDecision.Transcode -> "Transcode request • ${decision.streamChoice}"
        is TranscodeDecision.ForcedTranscode -> "Transcode request • ${choice.streamLabel}"
    }

private fun decimal(value: Double) = String.format(Locale.ROOT, "%.1f", value)

internal fun frameRate(
    count: Int,
    elapsed: Long,
) = (1000.0 * count.coerceAtLeast(0) / elapsed.coerceAtLeast(1)).roundToInt()

internal fun projectionBehind(
    sentFps: Int,
    latchedFps: Int,
    merged: Int,
): Boolean = sentFps > 0 && (merged >= 6 || latchedFps < sentFps * .92)

// Keep transfer bursts separate from the media bitrate. HLS intentionally idles between requests.
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
private class Transfers : AnalyticsListener {
    var stalls = 0
    var started = false

    override fun onPlaybackStateChanged(
        eventTime: AnalyticsListener.EventTime,
        state: Int,
    ) {
        if (state == Player.STATE_BUFFERING && started) stalls++
        if (state == Player.STATE_READY) started = true
        if (state == Player.STATE_IDLE) started = false
    }
}

@Composable
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal fun Monitor(
    session: VrSession,
    state: PlaybackState,
) {
    val tag = state.mediaItemTag ?: return
    val enabled = session.enabled
    val visible = session.prefs.performance
    if (!enabled && !visible) return
    val player = session.player
    val network = androidx.compose.runtime.remember(session) { Transfers() }
    DisposableEffect(session) {
        network.started = player.playbackState == Player.STATE_READY
        player.addAnalyticsListener(network)
        onDispose { if (!player.isReleased) player.removeAnalyticsListener(network) }
    }
    LaunchedEffect(session, enabled, tag, session.height, visible) {
        var last = SystemClock.elapsedRealtime()
        var bytes = StashExoPlayer.networkBytes(player)
        var prior = player.videoDecoderCounters
        var drops = prior?.droppedBufferCount ?: 0
        var rendered = prior?.renderedOutputBufferCount ?: 0
        session.surface?.images?.set(0)
        session.surface?.skipped?.set(0)
        var stable = false
        var activeMs = 0L
        var slow = 0
        while (true) {
            delay(2000)
            if (player.isReleased) break
            val now = SystemClock.elapsedRealtime()
            val elapsed = now - last
            last = now
            val counters = player.videoDecoderCounters
            counters?.ensureUpdated()
            val total = counters?.droppedBufferCount ?: 0
            val output = counters?.renderedOutputBufferCount ?: 0
            val same = counters === prior
            val lost = if (same) (total - drops).coerceAtLeast(0) else 0
            val sent = if (same) (output - rendered).coerceAtLeast(0) else 0
            drops = total
            rendered = output
            prior = counters
            val surface = session.surface
            val images = surface?.images?.getAndSet(0) ?: 0
            val merged = surface?.skipped?.getAndSet(0) ?: 0
            val decoded = frameRate(sent, elapsed)
            session.fps = if (enabled) frameRate(images, elapsed) else decoded
            // Some SurfaceTexture drivers silently replace a queued image before the callback.
            // Avoid counting the same missed frame twice, or counting one-frame sampling jitter.
            val gap = if (enabled && same) (sent - images).coerceAtLeast(0) else 0
            val missed = maxOf(merged, if (gap > 2) gap else 0)
            session.dropped += lost + missed
            val format = player.videoFormat
            val sourceRate = format?.frameRate?.takeIf { it > 0 } ?: tag.item.frameRate?.toFloat()
            val playing = player.isPlaying && same && elapsed < 3000
            val target = (sourceRate ?: 0f) * player.playbackParameters.speed
            val shortfall = target > 0 && session.fps < target * .88f
            val buffered = player.totalBufferedDuration
            if (playing) activeMs += elapsed
            val warmedUp = tag.eye == null || activeMs >= 20000L
            if (enabled && session.prefs.quality == Quality.Adaptive && stable && playing && buffered > 500 && warmedUp) {
                slow = if (projectionBehind(decoded, session.fps, merged)) slow + 1 else 0
                if (slow >= 2 && session.adaptive > 540) {
                    session.adaptive = if (session.adaptive > 720) 720 else 540
                }
            } else {
                slow = 0
            }
            stable = playing
            if (!visible) continue
            val input = tag.item
            val source = "${input.videoCodec ?: "?"} ${input.videoWidth ?: "?"}×${input.videoHeight ?: "?"}"
            val codec = format?.sampleMimeType?.substringAfter('/') ?: "?"
            val size = player.videoSize
            val fps = sourceRate?.let { decimal(it.toDouble()) } ?: "?"
            val bitrate =
                format
                    ?.averageBitrate
                    ?.takeIf { it > 0 }
                    ?.let { " • ${decimal(it / 1e6)} Mb/s" }
                    .orEmpty()
            val current = StashExoPlayer.networkBytes(player)
            val transfer = decimal((current - bytes).coerceAtLeast(0) * .008 / elapsed.coerceAtLeast(1))
            bytes = current
            val status =
                when {
                    player.playbackState == Player.STATE_BUFFERING -> "Buffering"
                    !player.isPlaying -> "Stopped / paused"
                    enabled && decoded > 0 && session.fps == 0 -> "No VR frames"
                    same && decoded == 0 -> "No player frames"
                    missed >= 6 -> "VR output behind"
                    buffered < 500 -> "Low buffer"
                    lost > 0 -> "Player drops"
                    shortfall -> "Below target"
                    else -> "Playing"
                }
            val gl = if (enabled) "${session.actualHeight}p • ${session.fps} fps • ~$missed missed" else "Standard surface"
            session.statistics =
                listOfNotNull(
                    "${tag.eye?.let { "Single eye • ${it.codec} • ${if (it.right) "R" else "L"}" } ?: streamDescription(
                        tag.streamDecision,
                    )}   |   $status",
                    "File   $source",
                    "Input   $codec ${size.width}×${size.height} • $fps fps$bitrate",
                    "Network   $transfer Mb/s • last 2 s",
                    "Player buffer   ${decimal(buffered / 1000.0)} s • ${network.stalls} buffering events",
                    session.cache?.let {
                        "Server RAM   ${timeLabel(
                            it.ahead(player.currentPosition),
                        )} ahead • ${timeLabel(it.startMs)} – ${timeLabel(it.endMs)}"
                    },
                    "Player   $decoded fps • $lost dropped / 2 s",
                    "Output   $gl",
                ).joinToString("\n")
        }
    }
}

@Composable
internal fun PerformanceOverlay(
    session: VrSession,
    decoder: String?,
) {
    if (!session.prefs.performance) return
    Box(Modifier.fillMaxSize().padding(20.dp), contentAlignment = Alignment.TopStart) {
        Text(
            text = session.statistics + "\n" + (decoder ?: "Waiting for decoder"),
            modifier = Modifier.background(Color.Black.copy(alpha = .82f), MaterialTheme.shapes.medium).padding(12.dp),
            color = Color.White,
            fontSize = 14.sp,
            lineHeight = 19.sp,
        )
    }
}

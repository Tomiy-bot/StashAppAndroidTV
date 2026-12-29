package com.github.damontecres.stashapp.ui.components.playback.vr

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.github.damontecres.stashapp.R
import com.github.damontecres.stashapp.ui.components.playback.SpriteData
import kotlinx.coroutines.delay

internal enum class Transport { Rewind, Play, Forward, ZoomOut, ZoomIn, Reset, Settings, Exit }

internal fun timeLabel(ms: Long): String {
    if (ms < 0) return "--:--"
    val seconds = ms / 1000
    val hours = seconds / 3600
    val minutes = (seconds / 60 % 60).toString().padStart(2, '0')
    val remainder = (seconds % 60).toString().padStart(2, '0')
    return if (hours > 0) "$hours:$minutes:$remainder" else "$minutes:$remainder"
}

internal fun VrSession.navigateTransport(
    horizontal: Boolean,
    delta: Int,
    repeats: Int,
) {
    val target = preview
    if (!horizontal) {
        if (delta > 0) {
            preview = null
        } else if (target == null && player.isCurrentMediaItemSeekable && player.duration > 0) {
            preview = player.currentPosition.coerceIn(0, player.duration)
        }
    } else if (target != null) {
        val step =
            when {
                repeats >= 24 -> 60000L
                repeats >= 8 -> 30000L
                else -> 10000L
            }
        preview = (target + delta * step).coerceIn(0, player.duration.coerceAtLeast(0))
    } else {
        action = Transport.entries[(action.ordinal + delta).coerceIn(Transport.entries.indices)]
    }
}

internal fun VrSession.activateTransport() {
    preview?.let {
        if (player.isCurrentMediaItemSeekable && player.duration > 0) player.seekTo(it.coerceIn(0, player.duration))
        preview = null
        return
    }
    when (action) {
        Transport.Rewind -> {
            player.seekBack()
        }

        Transport.Play -> {
            if (player.playbackState == Player.STATE_ENDED) {
                player.seekTo(0)
                player.play()
            } else {
                toggle()
            }
        }

        Transport.Forward -> {
            player.seekForward()
        }

        Transport.ZoomOut, Transport.ZoomIn -> {
            val delta = if (action == Transport.ZoomIn) 10 else -10
            view = view.copy(zoom = (view.zoom + delta).coerceIn(100, 400)).bounded(aspect)
        }

        Transport.Reset -> {
            view = view.copy(yaw = 0.0, pitch = 0.0, zoom = 100)
        }

        Transport.Settings -> {
            choose(Mode.Menu)
        }

        Transport.Exit -> {
            choose(Mode.Normal)
        }
    }
}

@Composable
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal fun TransportBar(
    session: VrSession,
    sprites: List<SpriteData>,
) {
    val player = session.player
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    var position by remember(player) { mutableLongStateOf(player.currentPosition) }
    var buffered by remember(player) { mutableLongStateOf(player.bufferedPosition) }
    var duration by remember(player) { mutableLongStateOf(player.duration) }
    var playing by remember(player) { mutableStateOf(player.playWhenReady) }
    var seekable by remember(player) { mutableStateOf(player.isCurrentMediaItemSeekable) }
    LaunchedEffect(session, session.activity) {
        delay(10000)
        session.choose(Mode.Camera)
    }
    LaunchedEffect(player, session.activity) {
        while (!player.isReleased) {
            position = player.currentPosition.coerceAtLeast(0)
            duration = player.duration
            buffered = player.bufferedPosition
            playing = player.playWhenReady && player.playbackState != Player.STATE_ENDED
            seekable = player.isCurrentMediaItemSeekable && duration > 0
            delay(300)
        }
    }
    val cache = session.cache
    val cacheColor = Color(0xFF55E6CD)
    val target = session.preview
    val hint =
        when {
            target != null -> "← →  Seek    •    OK  Jump    •    Back  Cancel"
            seekable -> "↑  Timeline    •    ← →  Choose    •    OK  Select    •    Back  Look around"
            else -> "← →  Choose    •    OK  Select    •    Back  Look around"
        }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        Column(
            Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = .88f), Color.Black.copy(alpha = .97f))),
                ).padding(start = 44.dp, end = 44.dp, top = 46.dp, bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (session.extracted) {
                val server = cache?.let { "Server RAM   ${timeLabel(it.ahead(position))} ahead" } ?: "Server RAM   —"
                Row(
                    Modifier.background(Color.Black.copy(alpha = .8f), CircleShape).padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                ) {
                    Text(server, color = cacheColor, style = type.bodyMedium)
                    Text(
                        "Fire TV   ${timeLabel((buffered - position).coerceAtLeast(0))} ahead",
                        color = Color.White,
                        style = type.bodyMedium,
                    )
                }
            }
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Box(Modifier.height(32.dp), contentAlignment = Alignment.Center) {
                    Text(
                        timeLabel(target ?: position),
                        color =
                            if (target !=
                                null
                            ) {
                                colors.primary
                            } else {
                                Color.White
                            },
                        style = type.titleMedium,
                    )
                }
                Column(Modifier.weight(1f)) {
                    if (target != null && duration > 0) {
                        TimelinePreview(sprites, session.view, target, duration)
                    }
                    Canvas(Modifier.fillMaxWidth().height(32.dp)) {
                        val y = size.height / 2

                        fun x(ms: Long) = if (duration > 0) size.width * (ms.toFloat() / duration).coerceIn(0f, 1f) else 0f
                        val thickness = if (target != null) 7.dp.toPx() else 4.dp.toPx()

                        fun track(
                            length: Float,
                            color: Color,
                        ) = drawLine(color, Offset(0f, y), Offset(length, y), thickness, StrokeCap.Round)
                        cache?.let {
                            val lane = y + 13.dp.toPx()
                            drawLine(cacheColor, Offset(x(it.startMs), lane), Offset(x(it.endMs), lane), 4.dp.toPx(), StrokeCap.Round)
                        }
                        track(size.width, Color.White.copy(alpha = .24f))
                        track(x(buffered), Color.White.copy(alpha = .46f))
                        track(x(position), colors.primary)
                        drawCircle(colors.primary, 5.dp.toPx(), Offset(x(position), y))
                        if (target != null) {
                            val point = Offset(x(target), y)
                            drawCircle(Color.White, 11.dp.toPx(), point)
                            drawCircle(colors.primary, 7.dp.toPx(), point)
                        }
                    }
                }
                Box(Modifier.height(32.dp), contentAlignment = Alignment.Center) {
                    Text(timeLabel(duration), color = Color.White, style = type.titleMedium)
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Transport.entries.forEach { button ->
                    val focused = target == null && button == session.action
                    val tint = if (focused) colors.onPrimary else Color.White
                    val icon =
                        when (button) {
                            Transport.Rewind -> R.drawable.baseline_fast_rewind_24
                            Transport.Play -> if (playing) R.drawable.baseline_pause_24 else R.drawable.baseline_play_arrow_24
                            Transport.Forward -> R.drawable.baseline_fast_forward_24
                            Transport.Settings -> R.drawable.vector_settings
                            else -> null
                        }
                    val label =
                        when (button) {
                            Transport.Rewind -> "Rewind"
                            Transport.Play -> if (playing) "Pause" else "Play"
                            Transport.Forward -> "Forward"
                            Transport.ZoomOut -> "Zoom −"
                            Transport.ZoomIn -> "Zoom +"
                            Transport.Reset -> "Reset"
                            Transport.Settings -> "VR settings"
                            Transport.Exit -> "Exit VR"
                        }
                    Row(
                        Modifier
                            .semantics { selected = focused }
                            .background(
                                if (focused) colors.primary else Color.White.copy(alpha = .12f),
                                CircleShape,
                            ).height(46.dp)
                            .padding(horizontal = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (icon != null) {
                            Icon(
                                painterResource(icon),
                                contentDescription = label,
                                modifier = Modifier.size(25.dp),
                                tint = tint,
                            )
                        }
                        if (icon == null || button == Transport.Settings) Text(label, color = tint, style = type.bodyMedium, maxLines = 1)
                    }
                }
            }
            Text("$hint    •    ${session.view.zoom}%", color = Color.White, style = type.bodyMedium)
        }
    }
}

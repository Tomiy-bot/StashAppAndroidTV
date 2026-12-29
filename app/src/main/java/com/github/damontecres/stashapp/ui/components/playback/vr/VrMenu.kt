package com.github.damontecres.stashapp.ui.components.playback.vr

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import com.github.damontecres.stashapp.ui.components.playback.SpriteData
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

internal class Option(
    val label: String,
    val adjustable: Boolean = false,
    val apply: (Int) -> Unit,
)

private inline fun <reified T : Enum<T>> T.cycle(delta: Int): T {
    val values = enumValues<T>()
    return values[(ordinal + delta + values.size) % values.size]
}

internal fun VrSession.rows(): List<Option> =
    buildList {
        val v = view
        val p = prefs

        fun adjust(
            label: String,
            change: (Int) -> VrView,
        ) {
            add(Option(label, true) { view = change(it).bounded(aspect) })
        }
        if (mode == Mode.Prompt) {
            add(Option("Enable VR Flat Mode") { choose(Mode.Menu) })
            add(Option("Keep normal playback") { choose(Mode.Normal) })
            return@buildList
        }
        add(Option("Look around") { choose(Mode.Camera) })
        add(Option("Disable VR • Normal playback") { choose(Mode.Normal) })
        adjust("Zoom   ${v.zoom}%") { v.copy(zoom = (v.zoom + it * 10).coerceIn(100, 400)) }
        add(Option("Reset view") { view = v.copy(yaw = 0.0, pitch = 0.0, zoom = 100) })
        add(Option("Performance overlay   ${if (p.performance) "On" else "Off"}", true) { configure(p.copy(performance = !p.performance)) })
        adjust("Projection   ${v.projection}  ${v.horizontal}°") {
            val next = v.projection.cycle(it)
            v.copy(
                projection = next,
                horizontal = if (next == Projection.Dual) 360 else 180,
                packing = if (next == Projection.Dual) Packing.Mono else v.packing,
            )
        }
        adjust("Switch to sphere   ${if (v.horizontal == 360) 180 else 360}°") {
            v.copy(projection = Projection.Sphere, horizontal = if (v.horizontal == 360) 180 else 360, vertical = 180)
        }
        if (paired) {
            val selected = if (eyeBlocked) com.github.damontecres.stashapp.playback.EyeCodec.Off else p.eyeCodec
            add(
                Option("Server eye • VR180 SBS   $selected", true) {
                    eyeBlocked = false
                    configure(p.copy(eyeCodec = selected.cycle(it)))
                },
            )
        }
        adjust("Stereo   ${v.packing}") { v.copy(packing = v.packing.cycle(it)) }
        adjust("Eye   ${if (v.right) "Right" else "Left"}") { v.copy(right = !v.right) }
        adjust("Swap eyes   ${v.swap}") { v.copy(swap = !v.swap) }
        adjust("Horizontal coverage   ${v.horizontal}°") {
            v.copy(horizontal = if (v.projection == Projection.Dual) 360 else (v.horizontal + it * 10).coerceIn(60, 360))
        }
        adjust("Vertical coverage   ${v.vertical}°") { v.copy(vertical = (v.vertical + it * 5).coerceIn(60, 180)) }
        adjust("Field of view   ${v.fov}°") { v.copy(fov = (v.fov + it * 5).coerceIn(35, 125)) }
        adjust("Lens correction   ${v.correction}") { v.copy(correction = (v.correction + it * 5).coerceIn(-50, 50)) }
        adjust("Rotation   ${v.rotation}°") { v.copy(rotation = (v.rotation + 360 + it * 90) % 360) }
        add(
            Option("Save current view") {
                bookmark = view
                persist()
            },
        )
        add(Option(if (bookmark != null) "Restore saved view" else "No saved view") { bookmark?.let { view = it } })
        add(Option(if (player.playWhenReady) "Pause" else "Play") { toggle() })
        add(Option("Seek backward") { player.seekBack() })
        add(Option("Seek forward") { player.seekForward() })
        add(Option("All videos • Detection   ${p.detection}", true) { configure(p.copy(detection = p.detection.cycle(it))) })
        add(Option("Quality   ${p.quality} • ${height}p", true) { configure(p.copy(quality = p.quality.cycle(it))) })
        add(Option("Sensitivity   ${p.sensitivity}", true) { configure(p.copy(sensitivity = (p.sensitivity + it).coerceIn(1, 8))) })
        add(Option("Invert vertical   ${p.inverted}", true) { configure(p.copy(inverted = !p.inverted)) })
        add(Option("Default eye   ${if (p.right) "Right" else "Left"}", true) { configure(p.copy(right = !p.right)) })
        add(Option("Default field of view   ${p.fov}°", true) { configure(p.copy(fov = (p.fov + it * 5).coerceIn(35, 125))) })
    }

@Composable
internal fun VrPanel(
    session: VrSession,
    decoder: String?,
    sprites: List<SpriteData>,
) {
    PerformanceOverlay(session, decoder)
    if (session.mode == Mode.Controls) {
        TransportBar(session, sprites)
        return
    }
    if (session.mode == Mode.Camera || session.mode == Mode.Viewing) {
        var hint by remember(session, session.mode) { mutableStateOf(true) }
        LaunchedEffect(session, session.mode) {
            delay(3500)
            hint = false
        }
        if (hint) {
            Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.TopCenter) {
                Text(
                    if (session.mode == Mode.Camera) {
                        "D-pad  Look around     OK  Playback     Menu  VR settings     Back  Leave camera"
                    } else {
                        "Camera off     More → VR Flat Mode to adjust or disable"
                    },
                    Modifier.background(Color.Black.copy(alpha = .8f), MaterialTheme.shapes.medium).padding(10.dp),
                    color = Color.White,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        return
    }
    val prompt = session.mode == Mode.Prompt
    if (!prompt && session.mode != Mode.Menu) return
    LaunchedEffect(session, session.activity) {
        delay(12000)
        if (prompt) session.change(Mode.Normal) else session.choose(Mode.Camera)
    }
    val rows = session.rows()
    val start = (session.selection - 3).coerceIn(0, (rows.size - 7).coerceAtLeast(0))
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.CenterEnd) {
        Column(Modifier.width(385.dp).background(colors.surface.copy(alpha = .94f), MaterialTheme.shapes.large).padding(16.dp)) {
            Text(if (prompt) "Possible VR video" else "VR Flat Mode", style = type.titleLarge, color = colors.onSurface)
            val v = session.view
            Text("${v.projection} • ${v.packing} • ${v.yaw.roundToInt()}° / ${v.pitch.roundToInt()}°", color = colors.primary)
            Spacer(Modifier.height(8.dp))
            rows.drop(start).take(7).forEachIndexed { index, item ->
                val selected = session.selection == start + index
                Text(
                    if (item.adjustable && selected) "‹  ${item.label}  ›" else item.label,
                    Modifier
                        .fillMaxWidth()
                        .background(if (selected) colors.primary else Color.Transparent, MaterialTheme.shapes.small)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    color = if (selected) colors.onPrimary else colors.onSurface,
                    style = type.bodyLarge,
                )
            }
            if (!prompt) {
                Spacer(Modifier.height(8.dp))
                Text(
                    "↑↓ Choose   ←→ Adjust   OK Select     ${session.selection + 1}/${rows.size}",
                    color = colors.onSurface,
                    style = type.bodySmall,
                )
                if (decoder != null) Text(decoder, color = colors.onSurface, style = type.bodySmall, maxLines = 1)
                Text(
                    "${session.actualHeight}p • ${session.fps} fps • ${session.dropped} missed (est.)",
                    color = colors.onSurface,
                    style = type.bodySmall,
                )
            }
        }
    }
}

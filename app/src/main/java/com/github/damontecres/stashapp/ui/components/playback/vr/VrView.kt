package com.github.damontecres.stashapp.ui.components.playback.vr

import com.github.damontecres.stashapp.playback.EyeCodec
import kotlinx.serialization.Serializable
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tan

enum class Projection { Sphere, Flat, Fisheye, Dual }

enum class Packing { SBS, HalfSBS, Mono, TB, HalfTB }

enum class Detection { Ask, Auto, Off }

enum class Quality(
    val height: Int,
) {
    Adaptive(1080),
    Low(540),
    HD(720),
    FullHD(1080),
    UHD(2160),
}

enum class Mode { Normal, Prompt, Camera, Controls, Menu, Viewing }

@Serializable
data class Defaults(
    val performance: Boolean = true,
    val eyeCodec: EyeCodec = EyeCodec.Auto,
    val detection: Detection = Detection.Ask,
    val sensitivity: Int = 3,
    val inverted: Boolean = false,
    val quality: Quality = Quality.UHD,
    val fov: Int = 90,
    val right: Boolean = false,
)

private const val DEG = PI / 180

@Serializable
data class VrView(
    val projection: Projection = Projection.Sphere,
    val packing: Packing = Packing.SBS,
    val horizontal: Int = 180,
    val vertical: Int = 180,
    val right: Boolean = false,
    val swap: Boolean = false,
    val rotation: Int = 0,
    val yaw: Double = 0.0,
    val pitch: Double = 0.0,
    val fov: Int = 90,
    val zoom: Int = 100,
    val correction: Int = 0,
) {
    val wide get() = packing == Packing.SBS || packing == Packing.HalfSBS
    val tall get() = packing == Packing.TB || packing == Packing.HalfTB

    // Normalized origin and extent of one eye in the decoded frame.
    fun region(): FloatArray {
        val offset = if (right xor swap) .5f else 0f
        return floatArrayOf(
            if (wide) offset else 0f,
            if (tall) offset else 0f,
            if (wide) .5f else 1f,
            if (tall) .5f else 1f,
        )
    }

    fun eyeAspect(source: Double): Double {
        val ratio =
            when (packing) {
                Packing.SBS -> source / 2
                Packing.TB -> source * 2
                else -> source
            }
        return if (rotation % 180 == 0) ratio else 1 / ratio
    }

    fun tangent(aspect: Double): Double {
        val x = tan(fov * DEG / 2) * 100 / zoom
        if (projection == Projection.Flat || projection == Projection.Dual) return x
        val limit = min(x, min(tan(horizontal.coerceAtMost(179) * DEG / 2), aspect * tan(vertical.coerceAtMost(179) * DEG / 2)))
        return if (projection == Projection.Fisheye) {
            min(limit, tan(min(horizontal, vertical).coerceAtMost(179) * DEG / 2) / hypot(1.0, 1 / aspect))
        } else {
            limit
        }
    }

    fun bounded(aspect: Double = 16.0 / 9): VrView {
        val x = tangent(aspect)
        val y = x / aspect
        if (projection == Projection.Flat) return copy(yaw = 0.0, pitch = 0.0)
        if (projection == Projection.Fisheye) {
            val radius = max(0.0, min(horizontal, vertical) / 2.0 - atan(hypot(x, y)) / DEG)
            val scale = min(1.0, radius / max(1e-8, hypot(yaw, pitch)))
            return copy(yaw = yaw * scale, pitch = pitch * scale)
        }
        val maxPitch = max(0.0, vertical / 2.0 - atan(y) / DEG)
        val p = pitch.coerceIn(-maxPitch, maxPitch)
        // The upper corners subtend more longitude when the camera tilts up.
        val near = cos(p * DEG) - y * sin(abs(p) * DEG)
        val limit = max(0.0, horizontal / 2.0 - atan2(x, near) / DEG)
        val a =
            if (horizontal == 360 || projection == Projection.Dual) {
                ((yaw + 180) % 360 + 360) % 360 - 180
            } else {
                yaw.coerceIn(-limit, limit)
            }
        return copy(yaw = a, pitch = p)
    }
}

data class Guess(
    val view: VrView,
    val confident: Boolean,
)

fun detect(
    text: String,
    ratio: Double,
    stereo: Packing? = null,
    spherical: Boolean = false,
): Guess? {
    val tokens = text.uppercase().split(Regex("[^A-Z0-9]+"))

    fun has(pattern: String) = tokens.any(Regex(pattern)::matches)
    val full = has("(VR)?360(D|DEG|LR|TB|SBS)?")
    val half = has("(VR)?180(D|DEG|LR|TB|SBS)?")
    val fish = has("(DUAL)?FISHEYE|MKX200")
    val dual = fish && has("DUAL(FISHEYE)?")
    val virtualReality = tokens.zipWithNext().any { (a, b) -> a == "VIRTUAL" && b == "REALITY" }
    val vr = virtualReality || has("VR|VR180|VR360|VRVIDEO") || spherical || fish
    val packing =
        stereo ?: when {
            has("MONO|2D") || dual -> Packing.Mono
            has("HTB|HOU") -> Packing.HalfTB
            has("TB|OU|BT|TOPBOTTOM|(VR)?(180|360)TB") -> Packing.TB
            has("HSBS") || (has("HALF") && has("SBS")) -> Packing.HalfSBS
            has("SBS|LR|RL|FSBS|(VR)?(180|360)(LR|SBS)") -> Packing.SBS
            full || spherical -> if (ratio > 3.4) Packing.SBS else Packing.Mono
            ratio in .85..1.15 -> Packing.Mono
            else -> Packing.SBS
        }
    val layout = stereo != null || has("H?OU|H?TB|BT|TOPBOTTOM|[HF]?SBS|LR|RL")
    if (!vr && !layout && !full && !half && ratio !in 3.5..4.1) return null
    val sphere360 = full || dual || (!half && (spherical || ratio >= 3.8) && !fish)
    val projection =
        when {
            dual -> Projection.Dual
            fish -> Projection.Fisheye
            layout && !vr && !full && !half -> Projection.Flat
            else -> Projection.Sphere
        }
    return Guess(
        VrView(projection, packing, if (sphere360) 360 else 180, swap = has("RL|BT")),
        !fish && (spherical || has("VR180|VR360") || ((half || full) && (layout || vr))),
    )
}

fun initialMode(
    policy: Detection,
    guess: Guess?,
    saved: Boolean?,
): Mode =
    when {
        policy == Detection.Off || saved == false -> Mode.Normal
        saved == true -> Mode.Camera
        guess == null -> Mode.Normal
        policy == Detection.Auto && guess.confident -> Mode.Camera
        else -> Mode.Prompt
    }

class Motion {
    var dx = 0
    var dy = 0
    private var vx = 0.0
    private var vy = 0.0
    val moving get() = dx != 0 || dy != 0 || abs(vx) + abs(vy) > .005

    fun step(
        view: VrView,
        prefs: Defaults,
        seconds: Double,
        aspect: Double,
    ): VrView {
        val dt = seconds.coerceIn(0.0, .05)
        val blend = 1 - exp(-dt * 14)
        vx += (dx - vx) * blend
        vy += (dy - vy) * blend
        val scale = dt * prefs.sensitivity * 22 * 100 / view.zoom
        return view
            .copy(
                yaw = view.yaw + vx * scale,
                pitch = view.pitch + vy * scale * if (prefs.inverted) -1 else 1,
            ).bounded(aspect)
    }
}

internal fun VrView.singleEyeEligible() = wide && projection == Projection.Sphere && horizontal == 180

internal fun VrView.forDecodedFrame(extracted: Boolean) = if (extracted) copy(packing = Packing.Mono, right = false, swap = false) else this

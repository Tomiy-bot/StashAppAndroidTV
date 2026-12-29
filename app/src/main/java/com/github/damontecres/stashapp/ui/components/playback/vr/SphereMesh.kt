package com.github.damontecres.stashapp.ui.components.playback.vr

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

// Interpolate only inside a continuous, bounded hemisphere. Use exact per-pixel
// projection for lens corrections, other projections and across seams.
internal fun VrView.canInterpolate(aspect: Double): Boolean {
    if (projection != Projection.Sphere || horizontal != 180 || vertical != 180 || correction != 0) return false
    val t = tangent(aspect)
    val tilt = Math.toRadians(abs(pitch))
    val near = cos(tilt) - t / aspect * sin(tilt)
    return near >= -1e-7 && abs(yaw) + Math.toDegrees(kotlin.math.atan2(t, near)) <= 90.00001
}

internal class SphereMesh {
    private val columns = 128
    private val rows = 72
    private val stride = columns + 1

    private fun buffer(bytes: Int) = ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder())

    val vertices =
        buffer(stride * (rows + 1) * 8).asFloatBuffer().apply {
            for (y in 0..rows) {
                for (x in 0..columns) {
                    // Longitude changes fastest around the top/bottom centre at high pitch.
                    // Concentrate vertices there while keeping the same grid for every angle.
                    val u = 2f * x / columns - 1f
                    val v = 2f * y / rows - 1f
                    put(u * abs(u))
                    put(v * (2f - abs(v)))
                }
            }
            rewind()
        }

    // Degenerate triangles connect adjacent strips in one draw.
    val indices =
        buffer((rows * stride * 2 + 2 * (rows - 1)) * 2).asShortBuffer().apply {
            for (y in 0 until rows) {
                val start = y * stride
                if (y > 0) put(start.toShort())
                for (x in 0..columns) {
                    put((start + x).toShort())
                    put((start + stride + x).toShort())
                }
                if (y + 1 < rows) put((start + stride + columns).toShort())
            }
            rewind()
        }
}

internal const val SPHERE_VERTEX = """
attribute vec2 position;
uniform mat4 transform;
uniform vec4 eye, camera;
uniform vec2 size, turn, margin;
varying highp vec2 sampleUV;
void main() {
    vec2 p = position * size;
    // atan(0,0) is undefined at the pole. Keep the centre meridian there.
    float z = max(camera.z - p.y * camera.w, 0.000001);
    float y = camera.w + p.y * camera.z;
    vec2 angles = vec2(atan(p.x, z) + camera.x, atan(y, length(vec2(p.x,z))));
    vec2 offset = vec2(dot(angles, vec2(turn.x,-turn.y)), dot(angles,turn.yx)) / 3.14159265359;
    vec2 uv = clamp(.5 + offset * vec2(1.,-1.), margin, 1. - margin);
    uv = eye.xy + uv * eye.zw;
    sampleUV = (transform * vec4(uv.x, 1. - uv.y, 0., 1.)).xy;
    gl_Position = vec4(position, 0., 1.);
}
"""

internal const val SPHERE_FRAGMENT = """
#extension GL_OES_EGL_image_external : require
precision highp float;
varying highp vec2 sampleUV;
uniform samplerExternalOES video;
void main() {
    gl_FragColor = texture2D(video, sampleUV);
}
"""

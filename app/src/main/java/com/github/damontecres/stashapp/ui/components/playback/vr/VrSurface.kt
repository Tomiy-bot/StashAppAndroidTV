package com.github.damontecres.stashapp.ui.components.playback.vr

import android.content.Context
import android.graphics.SurfaceTexture
import android.opengl.GLES11Ext.GL_TEXTURE_EXTERNAL_OES
import android.opengl.GLES20.GL_CLAMP_TO_EDGE
import android.opengl.GLES20.GL_COMPILE_STATUS
import android.opengl.GLES20.GL_FLOAT
import android.opengl.GLES20.GL_FRAGMENT_SHADER
import android.opengl.GLES20.GL_LINEAR
import android.opengl.GLES20.GL_LINK_STATUS
import android.opengl.GLES20.GL_TEXTURE_MAG_FILTER
import android.opengl.GLES20.GL_TEXTURE_MIN_FILTER
import android.opengl.GLES20.GL_TEXTURE_WRAP_S
import android.opengl.GLES20.GL_TEXTURE_WRAP_T
import android.opengl.GLES20.GL_TRIANGLE_STRIP
import android.opengl.GLES20.GL_UNSIGNED_SHORT
import android.opengl.GLES20.GL_VERTEX_SHADER
import android.opengl.GLES20.glAttachShader
import android.opengl.GLES20.glBindAttribLocation
import android.opengl.GLES20.glBindTexture
import android.opengl.GLES20.glCompileShader
import android.opengl.GLES20.glCreateProgram
import android.opengl.GLES20.glCreateShader
import android.opengl.GLES20.glDeleteProgram
import android.opengl.GLES20.glDeleteShader
import android.opengl.GLES20.glDrawArrays
import android.opengl.GLES20.glDrawElements
import android.opengl.GLES20.glEnableVertexAttribArray
import android.opengl.GLES20.glGenTextures
import android.opengl.GLES20.glGetProgramInfoLog
import android.opengl.GLES20.glGetProgramiv
import android.opengl.GLES20.glGetShaderInfoLog
import android.opengl.GLES20.glGetShaderiv
import android.opengl.GLES20.glGetUniformLocation
import android.opengl.GLES20.glLinkProgram
import android.opengl.GLES20.glShaderSource
import android.opengl.GLES20.glTexParameteri
import android.opengl.GLES20.glUniform1i
import android.opengl.GLES20.glUniform2f
import android.opengl.GLES20.glUniform4f
import android.opengl.GLES20.glUniform4fv
import android.opengl.GLES20.glUniformMatrix4fv
import android.opengl.GLES20.glUseProgram
import android.opengl.GLES20.glVertexAttribPointer
import android.opengl.GLES20.glViewport
import android.opengl.GLSurfaceView
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.view.Surface
import androidx.media3.exoplayer.ExoPlayer
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

private const val VERTEX = """
attribute vec2 position;
varying mediump vec2 screen;
void main() {
    screen = position;
    gl_Position = vec4(position, 0., 1.);
}
"""

private const val FRAGMENT = """
#extension GL_OES_EGL_image_external : require
#ifdef GL_FRAGMENT_PRECISION_HIGH
precision highp float;
#else
precision mediump float;
#endif
varying mediump vec2 screen;
uniform samplerExternalOES video;
uniform mat4 transform;
uniform vec4 eye, camera;
uniform vec2 size, coverage, lens, turn, margin;
uniform int projection;

vec2 rotate(vec2 p, vec2 cs) {
    return vec2(dot(p, vec2(cs.x, -cs.y)), dot(p, cs.yx));
}

void main() {
    vec2 p = screen * size;
    if (projection != 1) {
        vec3 ray = vec3(p, 1.);
        ray.zy = rotate(ray.zy, camera.zw);
        ray.zx = rotate(ray.zx, camera.xy);
        if (projection == 0) {
            p = vec2(atan(ray.x, ray.z), atan(ray.y, length(ray.xz))) / coverage;
        } else {
            // Equidistant lens. Dual assumes adjacent front and rear hemispheres.
            bool rear = projection == 3 && ray.z < 0.;
            if (rear) ray.xz = -ray.xz;
            float r = length(ray.xy);
            p = ray.xy * (atan(r, ray.z) / max(r, .00001)) / coverage;
            p *= 1. + lens.x * dot(p, p);
            if (projection == 3) p.x = .5 * p.x + (rear ? .25 : -.25);
        }
    }
    p = rotate(p, turn);
    if (projection < 2) p *= 1. + lens.x * dot(p, p);
    if (max(abs(p.x), abs(p.y)) > .50001) {
        gl_FragColor = vec4(0., 0., 0., 1.);
        return;
    }
    vec2 uv = clamp(.5 + p * vec2(1., -1.), margin, 1. - margin);
    uv = eye.xy + uv * eye.zw;
    // Packing uses a top-left origin. SurfaceTexture expects GL coordinates before its crop/flip.
    uv.y = 1. - uv.y;
    gl_FragColor = texture2D(video, (transform * vec4(uv, 0., 1.)).xy);
}
"""

private fun linkProgram(
    vertex: String,
    fragment: String,
): Int {
    val program = glCreateProgram()
    val status = IntArray(1)
    for ((type, source) in listOf(GL_VERTEX_SHADER to vertex, GL_FRAGMENT_SHADER to fragment)) {
        val shader = glCreateShader(type)
        glShaderSource(shader, source)
        glCompileShader(shader)
        glGetShaderiv(shader, GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            val message = glGetShaderInfoLog(shader)
            glDeleteShader(shader)
            glDeleteProgram(program)
            error(message)
        }
        glAttachShader(program, shader)
        glDeleteShader(shader)
    }
    glBindAttribLocation(program, 0, "position")
    glLinkProgram(program)
    glGetProgramiv(program, GL_LINK_STATUS, status, 0)
    if (status[0] == 0) {
        val message = glGetProgramInfoLog(program)
        glDeleteProgram(program)
        error(message)
    }
    return program
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@android.annotation.SuppressLint("ViewConstructor") // Created by AndroidView with a live player, never inflated from XML.
internal class VrSurface(
    context: Context,
    private val player: ExoPlayer,
    private val fail: () -> Unit,
) : GLSurfaceView(context),
    GLSurfaceView.Renderer {
    private val vertices =
        ByteBuffer
            .allocateDirect(32)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply { put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)).rewind() }

    // The default SurfaceTexture callback uses the main Looper, where TV focus
    // and Compose work can hold the notification past the next 16 ms frame.
    private val callbacks = HandlerThread("VrFrames", Process.THREAD_PRIORITY_DISPLAY).apply { start() }
    private val handler = Handler(callbacks.looper)
    private val pending = AtomicBoolean()

    // Count new images actually latched, excluding redraws of the paused frame.
    val images = AtomicInteger()
    val skipped = AtomicInteger()
    private val matrix = FloatArray(16)

    private class Pass(
        val program: Int,
    ) {
        val locations =
            listOf("transform", "eye", "camera", "size", "coverage", "lens", "turn", "margin", "projection")
                .associateWith { glGetUniformLocation(program, it) }
    }

    private lateinit var exact: Pass
    private var fast: Pass? = null
    private val mesh by lazy { SphereMesh() }
    private var active: Pass? = null
    private var hasFrame = false
    private var aspect = 16.0 / 9
    private var input: SurfaceTexture? = null
    private var output: Surface? = null

    @Volatile private var closed = false

    @Volatile private var camera = VrView()

    @Volatile private var sourceWidth = 1

    @Volatile private var sourceHeight = 1
    private var target = 0

    init {
        setEGLContextClientVersion(2)
        setRenderer(this)
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    fun update(
        view: VrView,
        height: Int,
        w: Int,
        h: Int,
    ) {
        camera = view
        sourceWidth = w.coerceAtLeast(2)
        sourceHeight = h.coerceAtLeast(2)
        if (target != height) {
            target = height
            holder.setFixedSize(height * 16 / 9, height)
        }
        // During playback the next decoder frame uses the latest camera position.
        // Avoid drawing the previous UHD image again between consecutive video frames.
        if (!player.isPlaying || android.os.SystemClock.uptimeMillis() - lastFrameMs > 40) requestRender()
    }

    @Volatile private var lastFrameMs = 0L

    // Main thread. Never clear a newer surface installed by PlayerSurface.
    fun close() {
        if (closed) return
        closed = true
        callbacks.quitSafely()
        output?.let {
            if (!player.isReleased) player.clearVideoSurface(it)
            it.release()
        }
        output = null
        queueEvent {
            input?.release()
            input = null
        }
    }

    override fun onDetachedFromWindow() {
        if (!closed) close()
        super.onDetachedFromWindow()
        // The GL thread has exited (also releases its program and texture names).
        input?.release()
        input = null
    }

    override fun onSurfaceCreated(
        gl: GL10?,
        config: EGLConfig?,
    ) {
        if (closed) return
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY)
            exact = Pass(linkProgram(VERTEX, FRAGMENT))
            fast =
                try {
                    Pass(linkProgram(SPHERE_VERTEX, SPHERE_FRAGMENT))
                } catch (e: IllegalStateException) {
                    timber.log.Timber.w(e, "Using per-pixel VR projection")
                    null
                }
            active = null
            glEnableVertexAttribArray(0)
            val texture = IntArray(1)
            glGenTextures(1, texture, 0)
            glBindTexture(GL_TEXTURE_EXTERNAL_OES, texture[0])
            glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_MIN_FILTER, GL_LINEAR)
            glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
            glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
            glTexParameteri(GL_TEXTURE_EXTERNAL_OES, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
            val previous = input
            val next = SurfaceTexture(texture[0])
            input = next
            hasFrame = false
            pending.set(false)
            previous?.setOnFrameAvailableListener(null)
            next.setOnFrameAvailableListener({
                if (!closed) {
                    lastFrameMs = android.os.SystemClock.uptimeMillis()
                    if (pending.getAndSet(true)) skipped.incrementAndGet() else requestRender()
                }
            }, handler)
            post {
                if (!closed && !player.isReleased) {
                    val old = output
                    output = Surface(next)
                    player.setVideoSurface(output)
                    old?.release()
                    // A paused codec may have no queued frame for the replacement surface.
                    if (!player.playWhenReady && player.isCurrentMediaItemSeekable) {
                        player.seekTo(player.currentPosition)
                    }
                }
                previous?.release()
            }
        } catch (e: RuntimeException) {
            timber.log.Timber.e(e, "VR projection initialization failed")
            post { if (!closed) fail() }
        }
    }

    override fun onSurfaceChanged(
        gl: GL10?,
        width: Int,
        height: Int,
    ) {
        glViewport(0, 0, width, height)
        aspect = width.toDouble() / height.coerceAtLeast(1)
    }

    override fun onDrawFrame(gl: GL10?) {
        val frame = input ?: return
        if (closed) return
        if (pending.getAndSet(false)) {
            try {
                frame.updateTexImage()
                frame.getTransformMatrix(matrix)
                hasFrame = true
                images.incrementAndGet()
            } catch (e: RuntimeException) {
                post { if (!closed) fail() }
                return
            }
        }
        if (!hasFrame) return
        val v = camera
        val pass = fast?.takeIf { v.canInterpolate(aspect) } ?: exact
        val interpolate = pass === fast
        if (active !== pass) {
            glUseProgram(pass.program)
            glVertexAttribPointer(0, 2, GL_FLOAT, false, 0, if (interpolate) mesh.vertices else vertices)
            active = pass
        }
        val s = pass.locations

        fun pair(
            name: String,
            x: Double,
            y: Double,
        ) = glUniform2f(s.getValue(name), x.toFloat(), y.toFloat())
        val a = Math.toRadians(v.yaw)
        val b = Math.toRadians(v.pitch)
        val r = Math.toRadians(v.rotation.toDouble())
        val region = v.region()
        val w = sourceWidth
        val h = sourceHeight
        glUniformMatrix4fv(s.getValue("transform"), 1, false, matrix, 0)
        glUniform4fv(s.getValue("eye"), 1, region, 0)
        pair("margin", .5 / (w * region[2]), .5 / (h * region[3]))
        pair("turn", cos(r), sin(r))
        val t = v.tangent(aspect)
        if (interpolate) {
            glUniform4f(s.getValue("camera"), a.toFloat(), 0f, cos(b).toFloat(), sin(b).toFloat())
            pair("size", t, t / aspect)
            glDrawElements(GL_TRIANGLE_STRIP, mesh.indices.limit(), GL_UNSIGNED_SHORT, mesh.indices)
            return
        }
        glUniform4f(s.getValue("camera"), cos(a).toFloat(), sin(a).toFloat(), cos(b).toFloat(), sin(b).toFloat())
        glUniform1i(s.getValue("projection"), v.projection.ordinal)
        pair(
            "coverage",
            Math.toRadians(
                if (v.projection ==
                    Projection.Dual
                ) {
                    180.0
                } else {
                    v.horizontal.toDouble()
                },
            ),
            Math.toRadians(v.vertical.toDouble()),
        )
        pair("lens", v.correction / 100.0, 0.0)
        if (v.projection == Projection.Flat) {
            val fit = aspect / v.eyeAspect(w.toDouble() / h)
            pair("size", .5 * t * max(1.0, fit), .5 * t * max(1.0, 1 / fit))
        } else {
            pair("size", t, t / aspect)
        }
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4)
    }
}

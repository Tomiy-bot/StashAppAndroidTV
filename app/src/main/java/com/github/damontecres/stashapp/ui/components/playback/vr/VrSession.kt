package com.github.damontecres.stashapp.ui.components.playback.vr

import android.content.Context
import android.view.KeyEvent
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.edit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import com.github.damontecres.stashapp.playback.EyeCache
import com.github.damontecres.stashapp.playback.EyeCodec
import com.github.damontecres.stashapp.playback.EyeServer
import com.github.damontecres.stashapp.playback.selectEye
import com.github.damontecres.stashapp.ui.components.playback.PlaybackState
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
internal data class Saved(
    val enabled: Boolean,
    val view: VrView,
    val bookmark: VrView?,
)

internal class VrStore(
    private val read: (String) -> String?,
    private val write: (String, String) -> Unit,
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun load(key: String) = read(key)?.let { runCatching { json.decodeFromString<Saved>(it) }.getOrNull() }

    fun save(
        key: String,
        data: Saved,
    ) = write(key, json.encodeToString(data))

    fun defaults() = read("defaults")?.let { runCatching { json.decodeFromString<Defaults>(it) }.getOrNull() } ?: Defaults()

    fun defaults(data: Defaults) = write("defaults", json.encodeToString(data))
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class VrSession(
    val player: ExoPlayer,
    private val store: VrStore,
    private val key: String,
) {
    private val saved = store.load(key)
    var prefs by mutableStateOf(store.defaults())
    var view by mutableStateOf(saved?.view ?: VrView(fov = prefs.fov, right = prefs.right))
    var bookmark by mutableStateOf(saved?.bookmark)
    var mode by mutableStateOf(initialMode(prefs.detection, null, saved?.enabled))
    var paired = false
    var cache by mutableStateOf<EyeCache?>(null)
    var extracted by mutableStateOf(false)
    var eyeBlocked by mutableStateOf(false)
    var action by mutableStateOf(Transport.Play)
    var preview by mutableStateOf<Long?>(null)
    var selection by mutableIntStateOf(0)
    var activity by mutableIntStateOf(0)
    var format by mutableStateOf(player.videoFormat)
    var size by mutableStateOf(player.videoSize)
    var actualHeight by mutableIntStateOf(1080)
    var adaptive by mutableIntStateOf(1080)
    var dropped by mutableIntStateOf(0)
    var statistics by mutableStateOf("Sampling playback…")
    var fps by mutableIntStateOf(0)
    var surface: VrSurface? = null
    var motion = Motion()
    var running by mutableStateOf(false)
    var surfaceAttempt by mutableIntStateOf(0)
        private set
    private var modified = false
    private var suggested: Guess? = null
    val enabled get() = mode == Mode.Camera || mode == Mode.Controls || mode == Mode.Menu || mode == Mode.Viewing
    val controlling get() = mode == Mode.Camera || mode == Mode.Controls || mode == Mode.Menu || mode == Mode.Prompt
    val height get() = if (prefs.quality == Quality.Adaptive) adaptive else prefs.quality.height
    val aspect get() = (height * 16 / 9).toDouble() / height

    fun suggest(guess: Guess) {
        if (enabled || modified || saved != null || prefs.detection == Detection.Off) return
        if (suggested != null && (mode == Mode.Normal || suggested == guess)) return
        suggested = guess
        view = guess.view.copy(fov = prefs.fov, right = prefs.right)
        change(initialMode(prefs.detection, guess, null))
    }

    fun change(next: Mode) {
        selection = 0
        action = Transport.Play
        preview = null
        motion = Motion()
        running = false
        mode = next
        activity++
    }

    fun choose(next: Mode) {
        if (!enabled) surfaceAttempt = 0
        modified = true
        change(next)
        persist()
    }

    fun surfaceFailed(): Boolean {
        if (!enabled) return false
        if (surfaceAttempt == 0) {
            surfaceAttempt++
            return true
        }
        // Keep the camera and VR preference for the next playback attempt.
        persist()
        modified = false
        change(Mode.Normal)
        return false
    }

    fun persist() {
        if (enabled || modified) store.save(key, Saved(enabled, view, bookmark))
    }

    fun configure(next: Defaults) {
        prefs = next
        store.defaults(next)
    }

    fun back() {
        when (mode) {
            Mode.Prompt -> {
                change(Mode.Normal)
            }

            Mode.Controls -> {
                if (preview != null) {
                    activity++
                    preview = null
                } else {
                    choose(Mode.Camera)
                }
            }

            Mode.Menu -> {
                choose(Mode.Camera)
            }

            Mode.Camera -> {
                choose(Mode.Viewing)
            }

            else -> {
                Unit
            }
        }
    }

    fun handle(key: KeyEvent): Boolean = handle(key.keyCode, key.action == KeyEvent.ACTION_DOWN, key.repeatCount)

    fun handle(
        code: Int,
        down: Boolean,
        repeats: Int = 0,
    ): Boolean {
        if (!controlling) return false
        if (code == KeyEvent.KEYCODE_BACK) return false // BackHandler handles predictive Back too.
        activity++
        when (code) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                if (!down) toggle()
            }

            KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                if (!down) player.pause()
            }

            KeyEvent.KEYCODE_MEDIA_PLAY -> {
                if (!down) player.play()
            }

            KeyEvent.KEYCODE_MEDIA_REWIND -> {
                if (!down) {
                    preview = null
                    player.seekBack()
                }
            }

            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                if (!down) {
                    preview = null
                    player.seekForward()
                }
            }

            KeyEvent.KEYCODE_MENU -> {
                if (!down) choose(Mode.Menu)
            }

            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                if (!down) {
                    when (mode) {
                        Mode.Camera -> choose(Mode.Controls)
                        Mode.Controls -> activateTransport()
                        else -> rows()[selection].apply(1)
                    }
                }
            }

            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
            -> {
                val horizontal = code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT
                val delta = if (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_UP) -1 else 1
                if (mode == Mode.Controls) {
                    if (down) navigateTransport(horizontal, delta, repeats)
                } else if (mode == Mode.Camera) {
                    if (down && repeats == 0) {
                        val nudge = prefs.sensitivity * .35 * 100 / view.zoom
                        view =
                            if (horizontal) {
                                view.copy(yaw = view.yaw + delta * nudge).bounded(aspect)
                            } else {
                                view.copy(pitch = view.pitch - delta * nudge * if (prefs.inverted) -1 else 1).bounded(aspect)
                            }
                    }
                    if (horizontal) {
                        motion.dx = if (down) delta else 0
                    } else {
                        motion.dy = if (down) -delta else 0
                    }
                    running = true
                } else if (down) {
                    val items = rows()
                    if (!horizontal) {
                        selection = (selection + delta).coerceIn(items.indices)
                    } else if (items[selection].adjustable) {
                        items[selection].apply(delta)
                    }
                }
            }

            else -> {
                return false
            }
        }
        return true
    }

    fun toggle() = if (player.playWhenReady) player.pause() else player.play()
}

@Composable
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal fun rememberVr(
    player: Player,
    server: String,
    state: PlaybackState,
    tv: Boolean,
): VrSession? {
    val scene = state.mediaItemTag?.item ?: return null
    if (!tv || player !is ExoPlayer) return null
    val context = androidx.compose.ui.platform.LocalContext.current
    val owner = LocalLifecycleOwner.current
    val session =
        remember(player, server, scene.id) {
            val prefs = context.getSharedPreferences("vr-flat", Context.MODE_PRIVATE)
            val store = VrStore({ prefs.getString(it, null) }, { k, v -> prefs.edit { putString(k, v) } })
            VrSession(player, store, "$server|${scene.id}")
        }
    DisposableEffect(session, owner) {
        val listener =
            object : Player.Listener {
                override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
                    session.format = player.videoFormat
                }

                override fun onVideoSizeChanged(videoSize: VideoSize) {
                    session.size = videoSize
                }
            }
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_PAUSE) {
                    session.running = false
                    session.motion = Motion()
                    session.persist()
                    session.surface?.onPause()
                } else if (event == Lifecycle.Event.ON_RESUME) {
                    session.surface?.onResume()
                }
            }
        owner.lifecycle.addObserver(observer)
        player.addListener(listener)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            if (!player.isReleased) player.removeListener(listener)
            session.persist()
        }
    }
    LaunchedEffect(session, state.scene, session.size, session.format) {
        delay(400)
        val file =
            state.scene
                ?.files
                ?.firstOrNull()
                ?.videoFile
        val labels =
            listOfNotNull(scene.title, file?.path?.substringAfterLast('/'), state.scene?.tags?.joinToString(" ") { it.tagData.name })
        val format = player.videoFormat ?: session.format
        val layout =
            when (format?.stereoMode) {
                C.STEREO_MODE_LEFT_RIGHT -> Packing.SBS
                C.STEREO_MODE_TOP_BOTTOM -> Packing.TB
                else -> null
            }
        val ratio = (scene.videoWidth ?: session.size.width).toDouble() / (scene.videoHeight ?: session.size.height).coerceAtLeast(1)
        detect(labels.joinToString(" "), ratio, layout, format?.projectionData != null)?.let(session::suggest)
    }
    val companion = remember(server) { EyeServer.paired(context, server) }
    session.paired = companion != null
    val tag = state.mediaItemTag
    val eligible = session.enabled && session.view.singleEyeEligible() && tag.streamDecision.remaining.isNotEmpty()
    val codec = if (eligible && !session.eyeBlocked) session.prefs.eyeCodec else EyeCodec.Off
    val right = session.view.right xor session.view.swap
    androidx.compose.runtime.SideEffect { session.extracted = tag.eye != null }
    LaunchedEffect(session, tag.eye) {
        if (tag.eye != null) session.adaptive = 720
    }
    LaunchedEffect(session, tag.eyeFailed) {
        if (tag.eyeFailed) {
            session.eyeBlocked = true
            android.widget.Toast
                .makeText(context, "Single eye unavailable • using Stash stream", android.widget.Toast.LENGTH_LONG)
                .show()
        }
    }
    LaunchedEffect(session, codec, right, tag.eye, tag.eyeFailed) {
        if (companion == null) return@LaunchedEffect
        if (codec != EyeCodec.Off) delay(450)
        if (!player.isReleased && !session.eyeBlocked) player.selectEye(companion, scene.id, codec, right)
    }
    val showCache = session.mode == Mode.Controls || session.prefs.performance
    LaunchedEffect(session, owner, companion, tag.eye, showCache) {
        session.cache = null
        val eye = tag.eye ?: return@LaunchedEffect
        if (companion == null || !showCache) return@LaunchedEffect
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (!player.isReleased) {
                session.cache = companion.cache(eye)
                delay(2000)
            }
        }
    }
    Monitor(session, state)
    BackHandler(session.controlling) { session.back() }
    LaunchedEffect(session, session.running) {
        if (!session.running) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (session.motion.moving) {
            val now = withFrameNanos { it }
            session.view = session.motion.step(session.view, session.prefs, (now - last) / 1e9, session.aspect)
            last = now
        }
        session.running = false
        session.persist()
    }
    return session
}

@Composable
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal fun VrVideo(
    session: VrSession,
    modifier: Modifier,
) {
    val player = session.player
    val context = androidx.compose.ui.platform.LocalContext.current
    val maxHeight =
        remember(context) {
            val display =
                context
                    .getSystemService(android.hardware.display.DisplayManager::class.java)
                    .getDisplay(android.view.Display.DEFAULT_DISPLAY)
            display?.supportedModes?.maxOfOrNull { it.physicalHeight } ?: 1080
        }
    val height = minOf(session.height, maxHeight)
    LaunchedEffect(session, height) {
        session.actualHeight = height
    }
    LaunchedEffect(session, session.surfaceAttempt) {
        if (session.surfaceAttempt > 0) {
            // Recreate EGL in place. Fire OS may never initialize a second UHD surface in the same frame.
            session.surface?.apply {
                onPause()
                onResume()
            }
        }
    }
    key(session) {
        AndroidView(
            factory = { context ->
                VrSurface(context, player) {
                    if (session.surfaceFailed()) return@VrSurface
                    android.widget.Toast
                        .makeText(context, "VR rendering unavailable", android.widget.Toast.LENGTH_LONG)
                        .show()
                }.also { session.surface = it }
            },
            modifier = modifier,
            onRelease = {
                it.close()
                if (session.surface === it) session.surface = null
            },
            update = { it.update(session.view.forDecodedFrame(session.extracted), height, session.size.width, session.size.height) },
        )
    }
}

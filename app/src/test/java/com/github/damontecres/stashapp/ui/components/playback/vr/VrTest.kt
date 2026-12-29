package com.github.damontecres.stashapp.ui.components.playback.vr

import android.view.KeyEvent
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import com.github.damontecres.stashapp.playback.compatibleStream
import com.github.damontecres.stashapp.ui.components.playback.SpriteData
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import kotlin.math.cos
import kotlin.math.sin
import kotlin.time.Duration.Companion.seconds

class VrTest {
    @Test fun timelineUsesOriginalEyeAndExactCueBoundaries() {
        val first = SpriteData(0.seconds, 6.seconds, "sheet", 0, 0, 160, 80)
        val second = first.copy(start = 6.seconds, end = 12.seconds, x = 160)
        val tiles = listOf(first, second)
        val v = VrView()
        assertEquals(first.copy(w = 80), previewTile(tiles, v, 5999, 12000))
        assertEquals(second.copy(w = 80, x = 240), previewTile(tiles, v.copy(right = true), 6000, 12000))
        assertEquals(second.copy(w = 80), previewTile(tiles, v.copy(right = true, swap = true), 12000, 12000))
        assertEquals(first.copy(y = 40, h = 40), previewTile(tiles, v.copy(packing = Packing.TB, swap = true), 0, 12000))
        assertEquals(first, previewTile(tiles, v.copy(packing = Packing.Mono), 0, 12000))
        assertNull(previewTile(emptyList(), v, 0, 12000))
        assertNull(previewTile(listOf(first), v, 7000, 12000))
        assertNull(previewTile(tiles, v, 0, -1))
    }

    @Test fun uhdDefaultsAndTimelineLabels() {
        assertEquals(Quality.UHD, Defaults().quality)
        assertEquals(com.github.damontecres.stashapp.playback.EyeCodec.Auto, Defaults().eyeCodec)
        assertEquals("--:--", timeLabel(-1))
        assertEquals("00:09", timeLabel(9999))
        assertEquals("1:01:01", timeLabel(3661000))
    }

    @Test fun timelinePreviewsThenCommitsOrCancels() {
        val player =
            mock<ExoPlayer> {
                on { videoSize }.thenReturn(VideoSize(1920, 1920))
                on { currentPosition }.thenReturn(20000L)
                on { duration }.thenReturn(90000L)
                on { isCurrentMediaItemSeekable }.thenReturn(true)
            }
        val s = VrSession(player, VrStore({ null }, { _, _ -> }), "test")
        s.choose(Mode.Camera)
        s.handle(KeyEvent.KEYCODE_DPAD_CENTER, false)
        assertEquals(Transport.Play, s.action)
        s.handle(KeyEvent.KEYCODE_DPAD_CENTER, false)
        verify(player).play()
        s.handle(KeyEvent.KEYCODE_DPAD_UP, true)
        s.handle(KeyEvent.KEYCODE_DPAD_RIGHT, true)
        assertEquals(30000L, s.preview)
        verify(player, never()).seekTo(30000L)
        s.back()
        assertNull(s.preview)
        assertEquals(Mode.Controls, s.mode)
        s.handle(KeyEvent.KEYCODE_DPAD_UP, true)
        repeat(2) { s.handle(KeyEvent.KEYCODE_DPAD_RIGHT, true, 26) }
        assertEquals(90000L, s.preview)
        s.handle(KeyEvent.KEYCODE_DPAD_LEFT, true, 10)
        s.handle(KeyEvent.KEYCODE_DPAD_CENTER, false)
        verify(player).seekTo(60000L)
        assertNull(s.preview)
        assertEquals(0.0, s.view.yaw, 0.0)
        s.handle(KeyEvent.KEYCODE_DPAD_RIGHT, true)
        s.handle(KeyEvent.KEYCODE_DPAD_CENTER, false)
        verify(player).seekForward()
        s.back()
        assertEquals(Mode.Camera, s.mode)
    }

    @Test fun serverExtractionOnlyAppliesToSphericalSbs() {
        val right = VrView(right = true, yaw = 21.0)
        assertTrue(right.singleEyeEligible())
        assertFalse(right.copy(projection = Projection.Flat).singleEyeEligible())
        assertFalse(right.copy(horizontal = 360).singleEyeEligible())
        assertFalse(right.copy(packing = Packing.TB).singleEyeEligible())
        assertFalse(right.copy(packing = Packing.Mono).singleEyeEligible())
        assertEquals(right, right.forDecodedFrame(false))
        val extracted = right.forDecodedFrame(true)
        assertEquals(right.yaw, extracted.yaw, 0.0)
        assertArrayEquals(floatArrayOf(0f, 0f, 1f, 1f), extracted.region(), 0f)
    }

    @Test fun meshOnlyForContinuousViews() {
        val aspect = 16.0 / 9
        val view = VrView()
        assertTrue(view.canInterpolate(aspect))
        assertTrue(view.copy(pitch = 25.0, yaw = 15.0, right = true, rotation = 90).canInterpolate(aspect))
        assertFalse(view.copy(horizontal = 360).canInterpolate(aspect))
        assertFalse(view.copy(pitch = 70.0).canInterpolate(aspect))
        for (fov in listOf(35, 90, 125)) {
            for (pitch in -90..90) {
                val tilted = view.copy(fov = fov, pitch = pitch.toDouble()).bounded(aspect)
                assertTrue(tilted.canInterpolate(aspect))
            }
        }
        assertFalse(view.copy(yaw = 48.0).canInterpolate(aspect))
        assertFalse(view.copy(correction = 5).canInterpolate(aspect))
        assertFalse(view.copy(projection = Projection.Fisheye).canInterpolate(aspect))
    }

    @Test fun meshCoversViewportWithoutGaps() {
        val mesh = SphereMesh()
        val vertices = mesh.vertices
        val indices = mesh.indices
        var area = 0.0

        fun coord(
            i: Int,
            axis: Int,
        ) = vertices[indices[i].toInt() * 2 + axis].toDouble()
        for (i in 2 until indices.limit()) {
            val x = coord(i, 0)
            val y = coord(i, 1)
            val dx = coord(i - 1, 0) - x
            val dy = coord(i - 1, 1) - y
            area += kotlin.math.abs(dx * (coord(i - 2, 1) - y) - dy * (coord(i - 2, 0) - x)) / 2
        }
        assertEquals(4.0, area, 1e-6)
    }

    @Test fun highPitchLongitudeAccuracy() {
        val mesh = SphereMesh()
        val tilt = Math.toRadians(58.0)
        val aspect = 16.0 / 9

        fun longitude(
            x: Double,
            y: Double,
        ) = kotlin.math.atan2(x, cos(tilt) - y * sin(tilt) / aspect)

        // Compare interpolated triangle centres with exact ray longitude near both poles.
        for (i in 2 until mesh.indices.limit()) {
            // Repeated indices join rows without drawing a triangle.
            if (mesh.indices[i] == mesh.indices[i - 1] || mesh.indices[i - 1] == mesh.indices[i - 2]) continue
            var x = 0.0
            var y = 0.0
            var angle = 0.0
            for (j in i - 2..i) {
                val k = mesh.indices[j].toInt() * 2
                val u = mesh.vertices[k].toDouble()
                val v = kotlin.math.abs(mesh.vertices[k + 1].toDouble())
                x += u
                y += v
                angle += longitude(u, v)
            }
            val error = kotlin.math.abs(angle / 3 - longitude(x / 3, y / 3))
            assertTrue("Longitude error in radians $error", error < .002)
        }
    }

    @Test fun detectSilentFrameLoss() {
        assertTrue(projectionBehind(60, 33, 0))
        assertTrue(projectionBehind(60, 52, 0))
        assertFalse(projectionBehind(60, 59, 0))
        assertFalse(projectionBehind(0, 0, 0))
        assertFalse(projectionBehind(24, 23, 0))
        assertEquals(60, frameRate(120, 2001))
        assertEquals(0, frameRate(-1, 2000))
    }

    @Test fun distinguishStreamRequests() {
        val direct =
            com.github.damontecres.stashapp.playback.StreamDecision(
                "test",
                com.github.damontecres.stashapp.playback.TranscodeDecision.DirectPlay,
                com.github.damontecres.stashapp.proto.StreamChoice.HLS,
                true,
                true,
                true,
            )
        assertEquals("Direct play", streamDescription(direct))
        val forced =
            direct.copy(
                transcodeDecision =
                    com.github.damontecres.stashapp.playback.TranscodeDecision
                        .ForcedTranscode("HLS (1080p)"),
            )
        assertEquals("Transcode request • HLS (1080p)", streamDescription(forced))
    }

    @Test fun perspective() {
        val v = VrView()
        assertEquals(1.0, v.tangent(1.6), 1e-8)
        assertEquals(.5, v.copy(zoom = 200).tangent(1.6), 1e-8)
        assertEquals(45.0, v.copy(yaw = 80.0).bounded().yaw, 1e-6)
        assertEquals(-179.0, v.copy(horizontal = 360, yaw = 181.0).bounded().yaw, 1e-6)
    }

    @Test fun all180CornersStayInFront() {
        for (fov in 35..125 step 5) {
            for (pitch in -90..90 step 5) {
                val v = VrView(fov = fov, yaw = 130.0, pitch = pitch.toDouble()).bounded()
                val x = v.tangent(16.0 / 9)
                val a = Math.toRadians(v.yaw)
                val b = Math.toRadians(v.pitch)
                for (sx in listOf(x, -x)) {
                    for (sy in listOf(x * 9 / 16, -x * 9 / 16)) {
                        assertTrue((cos(b) - sy * sin(b)) * cos(a) - sx * sin(a) >= -1e-7)
                    }
                }
            }
        }
    }

    @Test fun stereo() {
        val right = VrView(right = true)
        assertArrayEquals(floatArrayOf(.5f, 0f, .5f, 1f), right.region(), 0f)
        assertArrayEquals(VrView().region(), right.copy(swap = true).region(), 0f)
        assertArrayEquals(floatArrayOf(0f, .5f, 1f, .5f), right.copy(packing = Packing.TB).region(), 0f)
        assertEquals(1.0, right.eyeAspect(2.0), 0.0)
        assertEquals(2.0, right.copy(packing = Packing.HalfSBS).eyeAspect(2.0), 0.0)
        assertEquals(.5, right.copy(packing = Packing.Mono, rotation = 90).eyeAspect(2.0), 0.0)
    }

    @Test fun detection() {
        assertNull(detect("Ordinary 1080p", 16.0 / 9))
        assertEquals(Packing.SBS, detect("180_LR", 2.0)!!.view.packing)
        assertEquals(Packing.TB, detect("360_TB", 1.0)!!.view.packing)
        assertTrue(detect("VR180 RL", 2.0)!!.view.swap)
        assertEquals(Projection.Flat, detect("HSBS", 1.78)!!.view.projection)
        assertEquals(Projection.Fisheye, detect("MKX200", 2.0)!!.view.projection)
        assertEquals(Projection.Dual, detect("dual-fisheye", 2.0)!!.view.projection)
        assertEquals(Packing.Mono, detect("VR180", 1.0)!!.view.packing)
        assertEquals(360, detect("", 2.0, Packing.TB, true)!!.view.horizontal)
        assertEquals(Mode.Prompt, initialMode(Detection.Auto, detect("VR", 2.0), null))
        assertEquals(Mode.Camera, initialMode(Detection.Auto, detect("VR180", 2.0), null))
        assertEquals(Mode.Normal, initialMode(Detection.Off, detect("VR180", 2.0), true))
    }

    @Test fun keepVrThroughMetadataAndSurfaceChanges() {
        val data = mutableMapOf<String, String>()
        val store = VrStore(data::get) { k, v -> data[k] = v }
        store.defaults(Defaults(detection = Detection.Auto))
        val player = mock<ExoPlayer> { on { videoSize }.thenReturn(VideoSize(3840, 1920)) }
        val s = VrSession(player, store, "host|42")
        s.suggest(detect("Virtual Reality 180°", 2.0)!!)
        assertEquals(Mode.Camera, s.mode)
        assertEquals(Packing.SBS, s.view.packing)
        s.view = s.view.copy(yaw = 17.0)
        s.suggest(detect("VR", 2.0)!!)
        assertEquals(Mode.Camera, s.mode)
        assertTrue(s.surfaceFailed())
        assertTrue(s.enabled)
        assertFalse(s.surfaceFailed())
        assertFalse(s.enabled)
        s.persist()
        val restored = VrSession(player, store, "host|42")
        assertEquals(Mode.Camera, restored.mode)
        assertEquals(17.0, restored.view.yaw, 0.0)
        val other = VrSession(player, store, "host|43")
        other.suggest(detect("VR", 2.0)!!)
        other.back()
        other.persist()
        assertNull(store.load("host|43"))
    }

    @Test fun remoteAndSceneRestore() {
        val data = mutableMapOf<String, String>()
        val store = VrStore(data::get) { k, v -> data[k] = v }
        val player = mock<ExoPlayer> { on { videoSize }.thenReturn(VideoSize(1920, 960)) }
        val s = VrSession(player, store, "host|42")
        assertFalse(s.handle(KeyEvent.KEYCODE_DPAD_RIGHT, true))
        s.choose(Mode.Camera)
        assertTrue(s.handle(KeyEvent.KEYCODE_DPAD_RIGHT, true))
        s.handle(KeyEvent.KEYCODE_DPAD_RIGHT, false)
        assertTrue(s.view.yaw > 0)
        verify(player, never()).seekForward()
        s.handle(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, false)
        verify(player).seekForward()
        s.handle(KeyEvent.KEYCODE_DPAD_CENTER, false)
        assertEquals(Mode.Controls, s.mode)
        s.back()
        s.back()
        assertEquals(Mode.Viewing, s.mode)
        s.configure(Defaults(inverted = true))
        assertEquals(s.view, VrSession(player, store, "host|42").view)
        assertTrue(store.defaults().inverted)
        assertNull(store.load("other|42"))
        s.choose(Mode.Normal)
        assertEquals(Mode.Normal, VrSession(player, store, "host|42").mode)
    }

    @Test fun bookmarkIsIndependentOfResumeAndOtherScenes() {
        val data = mutableMapOf<String, String>()
        val store = VrStore(data::get) { k, v -> data[k] = v }
        val player = mock<ExoPlayer> { on { videoSize }.thenReturn(VideoSize(1920, 960)) }
        val session = VrSession(player, store, "one|1")
        session.suggest(detect("VR360_TB", 1.0)!!)
        assertEquals(Mode.Prompt, session.mode)
        session.handle(KeyEvent.KEYCODE_DPAD_CENTER, false)
        val marked = session.view.copy(yaw = 123.0, zoom = 180, pitch = -20.0)
        session.view = marked
        session.rows().single { it.label == "Save current view" }.apply(1)
        session.rows().single { it.label == "Reset view" }.apply(1)
        session.persist()
        val resumed = VrSession(player, store, "one|1")
        assertEquals(Mode.Camera, resumed.mode)
        assertEquals(0.0, resumed.view.yaw, 0.0)
        resumed.choose(Mode.Menu)
        resumed.rows().single { it.label == "Restore saved view" }.apply(1)
        assertEquals(marked, resumed.view)
        resumed.rows().single { it.label.startsWith("Disable VR") }.apply(1)
        assertFalse(resumed.enabled)
        assertNull(store.load("one|2"))
    }

    @Test fun cameraTransportAndMenu() {
        val store = VrStore({ null }, { _, _ -> })
        val player = mock<ExoPlayer> { on { videoSize }.thenReturn(VideoSize(2160, 1080)) }
        val session = VrSession(player, store, "one|2")
        session.choose(Mode.Camera)
        session.handle(KeyEvent.KEYCODE_MEDIA_PAUSE, false)
        verify(player).pause()
        session.handle(KeyEvent.KEYCODE_DPAD_UP, true)
        session.handle(KeyEvent.KEYCODE_DPAD_UP, false)
        assertTrue(session.view.pitch > 0)
        session.handle(KeyEvent.KEYCODE_MEDIA_REWIND, false)
        verify(player).seekBack()
        session.handle(KeyEvent.KEYCODE_MENU, false)
        repeat(2) { session.handle(KeyEvent.KEYCODE_DPAD_DOWN, true) }
        session.handle(KeyEvent.KEYCODE_DPAD_RIGHT, true)
        assertEquals(110, session.view.zoom)
        session.handle(KeyEvent.KEYCODE_DPAD_LEFT, true)
        assertEquals(100, session.view.zoom)
        session.handle(KeyEvent.KEYCODE_MEDIA_PLAY, false)
        verify(player).play()
    }

    @Test fun smoothHoldAndRelease() {
        val m = Motion()
        m.dy = 1
        val p = Defaults(inverted = true)
        var v = VrView()
        repeat(10) { v = m.step(v, p, .016, 1.78) }
        assertTrue(v.pitch < -3)
        m.dy = 0
        val last = v.pitch
        repeat(30) { v = m.step(v, p, .016, 1.78) }
        assertFalse(m.moving)
        assertTrue(v.pitch < last)
    }

    @Test fun chooseScaledStereoStream() {
        val labels = setOf("HLS Full HD (1080p)", "HLS HD (720p)", "MP4 Standard (480p)")
        assertEquals("HLS HD (720p)", compatibleStream(labels, "HLS", 7680, 1920) { w, _ -> w <= 3840 })
        assertNull(compatibleStream(labels, "HLS", 7680, 1920) { _, _ -> false })
    }
}

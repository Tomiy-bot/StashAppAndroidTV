package com.github.damontecres.stashapp.playback

import com.github.damontecres.stashapp.data.Scene
import com.github.damontecres.stashapp.playback.TranscodeDecision.ForcedDirectPlay
import com.github.damontecres.stashapp.playback.TranscodeDecision.ForcedTranscode
import com.github.damontecres.stashapp.proto.StreamChoice
import org.junit.Assert.assertEquals
import org.junit.Test
import org.mockito.kotlin.mock

class ServerStreamsTest {
    private val full = "HLS Full HD (1080p)"
    private val quad = "HLS QHD (1440p)"
    private val ultra = "HLS 4K (2160p)"

    private fun scene(
        width: Int,
        height: Int,
        vararg offered: String,
    ) = mock<Scene> {
        on { videoWidth }.thenReturn(width)
        on { videoHeight }.thenReturn(height)
        on { streamUrl }.thenReturn("direct")
        on { streams }.thenReturn(offered.associateWith { "url" })
    }

    @Test fun orderedAndFinite() {
        val plan = serverStreams(scene(7680, 4320, full, ultra, quad, "HLS")) { _, _ -> true }
        val start = StreamDecision("id", plan.first(), StreamChoice.HLS, true, true, true, plan.drop(1))
        assertEquals(
            listOf(ForcedTranscode(ultra), ForcedTranscode(quad), ForcedTranscode(full), ForcedDirectPlay),
            generateSequence(start) { it.nextStream() }.map { it.transcodeDecision }.toList(),
        )
    }

    @Test fun skipsUnavailableTiers() {
        assertEquals(
            listOf(ForcedTranscode(ultra), ForcedTranscode(full), ForcedDirectPlay),
            serverStreams(scene(3840, 2160, full, ultra, "DASH (1440p)")) { _, _ -> true },
        )
    }

    @Test fun checksBothPackedDimensions() {
        assertEquals(
            listOf(ForcedTranscode(full), ForcedDirectPlay),
            serverStreams(scene(5760, 2560, full, ultra)) { w, h -> w <= 3840 && h <= 2160 },
        )
    }

    @Test fun panoramaUsesOriginalSizeHls() {
        assertEquals(
            listOf(ForcedTranscode("HLS"), ForcedTranscode(full), ForcedDirectPlay),
            serverStreams(scene(3840, 1920, "HLS", full)) { _, _ -> true },
        )
    }

    @Test fun preservesUhdAndScalesLargerSbs() {
        assertEquals(
            listOf(ForcedTranscode("HLS"), ForcedTranscode(full), ForcedDirectPlay),
            serverStreams(scene(3840, 2160, "HLS", ultra, full)) { _, _ -> true },
        )
        assertEquals(
            listOf(ForcedTranscode(ultra), ForcedTranscode(full), ForcedDirectPlay),
            serverStreams(scene(5760, 2880, "HLS", ultra, full)) { w, h -> w <= 3840 && h <= 2160 },
        )
    }

    @Test fun leavesSmallSourcesAlone() {
        assertEquals(emptyList<TranscodeDecision>(), serverStreams(scene(1280, 720, "HLS")) { _, _ -> true })
    }
}

package com.github.damontecres.stashapp.playback

import androidx.media3.common.MediaItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.mockito.kotlin.mock

class EyeStreamTest {
    @Test fun cacheOnlyCountsContiguousTimeAhead() {
        val window = requireNotNull(EyeCache.parse("""{"startMs":30000,"endMs":300000}"""))
        assertEquals(240000L, window.ahead(60000))
        assertEquals(0L, window.ahead(29000))
        assertEquals(0L, window.ahead(300000))
        assertNull(EyeCache.parse("null"))
        assertNull(EyeCache.parse("error"))
        assertNull(EyeCache.parse("""{"startMs":50,"endMs":20}"""))
    }

    @Test fun autoOrderIsFinite() {
        val preferred = EyeCodec.Auto
        val first = EyeStream(mock<MediaItem>(), preferred, preferred.candidates(), false, "http://example.test/eye/7")
        val second = requireNotNull(first.next()).copy(right = true)
        val third = requireNotNull(second.next())
        assertEquals("http://example.test/eye/7/left/av1/index.m3u8", first.url())
        assertEquals("http://example.test/eye/7/right/hevc/index.m3u8", second.url())
        assertEquals("http://example.test/eye/7/right/h264/index.m3u8", third.url())
        assertEquals(EyeCodec.Auto, third.preference)
        assertNull(third.next())
    }

    @Test fun manualCodecsRemainExplicit() {
        assertEquals(emptyList<EyeCodec>(), EyeCodec.Off.candidates())
        for (codec in listOf(EyeCodec.AV1, EyeCodec.HEVC, EyeCodec.H264)) {
            assertEquals(listOf(codec), codec.candidates())
        }
    }
}

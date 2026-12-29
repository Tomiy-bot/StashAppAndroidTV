package com.github.damontecres.stashapp.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EyeBufferTest {
    private val mib = 1024L * 1024

    @Test fun timeAndAllocationLimits() {
        val limit = EyeBuffer.limit(384 * mib, 80 * mib, 0, 512 * mib, 128 * mib, false)
        assertEquals(192 * mib, limit.toLong())
        assertTrue(EyeBuffer.load(119_999_999, limit - 1, limit))
        assertFalse(EyeBuffer.load(120_000_000, limit - 1, limit))
        assertFalse(EyeBuffer.load(60_000_000, limit, limit))
    }

    @Test fun memoryPressureAndRecovery() {
        val cap = EyeBuffer.limit(384 * mib, 200 * mib, 80 * mib, 180 * mib, 128 * mib, false)
        assertEquals(116 * mib, cap.toLong())
        assertEquals(0, EyeBuffer.limit(384 * mib, 200 * mib, 80 * mib, 180 * mib, 128 * mib, true))
        assertFalse(EyeBuffer.load(5_000_000, 32, 0))
        assertTrue(EyeBuffer.load(1_000_000, 32, 0))
        assertTrue(EyeBuffer.load(5_000_000, 32, cap))
        assertEquals(40 * mib, EyeBuffer.limit(128 * mib, 72 * mib, 16 * mib, 512 * mib, 128 * mib, false).toLong())
    }
}

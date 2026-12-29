package com.github.damontecres.stashapp.playback

import android.app.ActivityManager
import android.content.Context
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.upstream.DefaultAllocator

private const val MIB = 1024L * 1024

internal object EyeBuffer {
    const val TARGET_US = 120_000_000L

    // Counts compressed samples, not decoded video surfaces. Leave headroom for
    // HLS segment overshoot, artwork, the UI and other processes on the TV.
    fun limit(
        heapMax: Long,
        heapUsed: Long,
        pooled: Long,
        available: Long,
        threshold: Long,
        lowMemory: Boolean,
    ): Int {
        val ceiling = minOf(192 * MIB, heapMax / 2)
        val heapBudget = heapMax - heapUsed + pooled - maxOf(heapMax / 4, 32 * MIB)
        val systemBudget = if (lowMemory) 0L else pooled + available - threshold - 16 * MIB
        return minOf(ceiling, heapBudget, systemBudget).coerceAtLeast(0L).toInt()
    }

    fun load(
        bufferedUs: Long,
        allocated: Int,
        limit: Int,
    ): Boolean =
        // Keep enough data flowing to satisfy Media3's normal rebuffer threshold.
        bufferedUs < 3_000_000L || (bufferedUs < TARGET_US && allocated < limit)
}

@androidx.annotation.OptIn(UnstableApi::class)
internal class EyeLoadControl(
    context: Context,
    private val pool: DefaultAllocator = DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE),
) : DefaultLoadControl(
        pool,
        DEFAULT_MIN_BUFFER_MS,
        DEFAULT_MIN_BUFFER_FOR_LOCAL_PLAYBACK_MS,
        DEFAULT_MAX_BUFFER_MS,
        DEFAULT_MAX_BUFFER_FOR_LOCAL_PLAYBACK_MS,
        DEFAULT_BUFFER_FOR_PLAYBACK_MS,
        DEFAULT_BUFFER_FOR_PLAYBACK_FOR_LOCAL_PLAYBACK_MS,
        DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS,
        DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_FOR_LOCAL_PLAYBACK_MS,
        DEFAULT_TARGET_BUFFER_BYTES,
        DEFAULT_PRIORITIZE_TIME_OVER_SIZE_THRESHOLDS,
        DEFAULT_PRIORITIZE_TIME_OVER_SIZE_THRESHOLDS_FOR_LOCAL_PLAYBACK,
        DEFAULT_BACK_BUFFER_DURATION_MS,
        DEFAULT_RETAIN_BACK_BUFFER_FROM_KEYFRAME,
        emptyMap(),
    ) {
    private val manager = context.applicationContext.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    private val memory = ActivityManager.MemoryInfo()
    private val window = Timeline.Window()
    private val period = Timeline.Period()
    private var nextSample = 0L
    private var systemHeadroom = 0L

    override fun shouldContinueLoading(parameters: LoadControl.Parameters): Boolean {
        val timeline = parameters.timeline
        val index = timeline.getIndexOfPeriod(parameters.mediaPeriodId.periodUid)
        if (index == C.INDEX_UNSET) return super.shouldContinueLoading(parameters)
        val item = timeline.getWindow(timeline.getPeriod(index, period).windowIndex, window).mediaItem
        val tag = item.localConfiguration?.tag as? PlaylistFragment.MediaItemTag
        if (tag?.eye == null) return super.shouldContinueLoading(parameters)

        val runtime = Runtime.getRuntime()
        val now = SystemClock.elapsedRealtime()
        val allocated = pool.totalBytesAllocated
        val pooled = allocated.toLong() + pool.unusedBytesAllocated
        // Bound spending between system samples, even on a fast LAN.
        if (now >= nextSample) {
            manager.getMemoryInfo(memory)
            systemHeadroom = pooled + memory.availMem
            nextSample = now + 1000
        }
        val limit =
            EyeBuffer.limit(
                runtime.maxMemory(),
                runtime.totalMemory() - runtime.freeMemory(),
                pooled,
                systemHeadroom - pooled,
                memory.threshold,
                memory.lowMemory,
            )
        if (pooled > limit && pooled - allocated >= 4 * MIB) {
            pool.setTargetBufferSize(limit)
            pool.trim()
        }
        return EyeBuffer.load(parameters.bufferedDurationUs, allocated, limit)
    }
}

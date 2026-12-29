package com.github.damontecres.stashapp.playback

import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.ResolvingDataSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

enum class EyeCodec { Off, Auto, AV1, HEVC, H264 }

internal fun EyeCodec.candidates(): List<EyeCodec> =
    when (this) {
        EyeCodec.Off -> emptyList()
        EyeCodec.Auto -> listOf(EyeCodec.AV1, EyeCodec.HEVC, EyeCodec.H264)
        else -> listOf(this)
    }

data class EyeStream(
    val original: MediaItem,
    val preference: EyeCodec,
    val codecs: List<EyeCodec>,
    val right: Boolean,
    val endpoint: String,
) {
    val codec get() = codecs.first()

    // Keep the remaining order on the media item so recomposition cannot
    // restart a failed encoder when Media3 announces a transition.
    fun next(): EyeStream? = if (codecs.size > 1) copy(codecs = codecs.drop(1)) else null

    fun url(): String {
        val side = if (right) "right" else "left"
        return "$endpoint/$side/${codec.name.lowercase()}/index.m3u8"
    }
}

@Serializable
internal data class EyeCache(
    val startMs: Long,
    val endMs: Long,
) {
    fun ahead(position: Long): Long = if (position in startMs until endMs) endMs - position else 0

    companion object {
        fun parse(body: String): EyeCache? =
            runCatching { Json.decodeFromString<EyeCache?>(body) }
                .getOrNull()
                ?.takeIf { it.startMs >= 0 && it.endMs > it.startMs && it.endMs <= 86400000 }
    }
}

internal class EyeServer private constructor(
    private val host: String,
    private val secret: String,
) {
    companion object {
        fun paired(
            context: Context,
            server: String,
        ): EyeServer? =
            runCatching {
                val file = File(context.noBackupFilesDir, "vr-pair")
                if (!file.isFile) return null
                val (base, secret) = file.readLines()
                if (server.trimEnd('/') != base || secret.length != 64) return null
                val uri = Uri.parse(base)
                if (uri.scheme != "http" || uri.port != 9998) return null
                EyeServer(requireNotNull(uri.host), secret)
            }.getOrNull()
    }

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    fun authorize(factory: DataSource.Factory): DataSource.Factory =
        ResolvingDataSource.Factory(factory) { spec ->
            val uri = spec.uri
            if (uri.scheme == "http" && uri.host == host && uri.port == 19998 && uri.path?.startsWith("/eye/") == true) {
                spec.withAdditionalHeaders(mapOf("X-VR-Key" to secret))
            } else {
                spec
            }
        }

    suspend fun cache(stream: EyeStream): EyeCache? =
        withContext(Dispatchers.IO) {
            val url = stream.url().substringBeforeLast('/') + "/cache.json"
            if (!url.startsWith("http://$host:19998/eye/")) return@withContext null
            try {
                val connection = URL(url).openConnection() as HttpURLConnection
                try {
                    connection.instanceFollowRedirects = false
                    connection.useCaches = false
                    connection.connectTimeout = 1200
                    connection.readTimeout = 1200
                    connection.setRequestProperty("X-VR-Key", secret)
                    if (connection.responseCode != 200 || connection.contentLength !in 1..256) return@withContext null
                    connection.inputStream.bufferedReader().use { EyeCache.parse(it.readText()) }
                } finally {
                    connection.disconnect()
                }
            } catch (_: IOException) {
                null
            }
        }

    fun endpoint(scene: String) = "http://$host:19998/eye/$scene"
}

private fun Player.replaceSource(item: MediaItem) {
    val index = currentMediaItemIndex
    val position = currentPosition.coerceAtLeast(0)
    replaceMediaItem(index, item)
    seekTo(index, position)
    prepare()
}

private fun Player.switchEye(
    tag: PlaylistFragment.MediaItemTag,
    eye: EyeStream,
) {
    replaceSource(
        eye.original
            .buildUpon()
            .setUri(eye.url())
            .setMimeType(MimeTypes.APPLICATION_M3U8)
            .setTag(tag.copy(eye = eye, eyeFailed = false))
            .build(),
    )
}

internal fun Player.leaveEyeStream(failed: Boolean): Boolean {
    val tag = currentMediaItem?.localConfiguration?.tag as? PlaylistFragment.MediaItemTag ?: return false
    val eye = tag.eye ?: return false
    val next = if (failed) eye.next() else null
    if (next != null) {
        switchEye(tag, next)
    } else {
        replaceSource(
            eye.original
                .buildUpon()
                .setTag(tag.copy(eye = null, eyeFailed = failed))
                .build(),
        )
    }
    return true
}

internal fun Player.selectEye(
    server: EyeServer,
    sceneId: String,
    codec: EyeCodec,
    right: Boolean,
) {
    val current = currentMediaItem ?: return
    val tag = current.localConfiguration?.tag as? PlaylistFragment.MediaItemTag ?: return
    if (tag.item.id != sceneId || !sceneId.matches(Regex("[0-9]{1,12}"))) return
    if (codec == EyeCodec.Off) {
        leaveEyeStream(false)
        return
    }
    val active = tag.eye
    val eye =
        if (active?.preference == codec) {
            active.copy(right = right)
        } else {
            EyeStream(active?.original ?: current, codec, codec.candidates(), right, server.endpoint(sceneId))
        }
    if (active != eye) switchEye(tag, eye)
}

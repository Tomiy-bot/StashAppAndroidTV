package com.github.damontecres.stashapp.playback

import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.ResolvingDataSource
import java.io.File

enum class EyeCodec { Off, H264, HEVC, AV1 }

data class EyeStream(
    val original: MediaItem,
    val codec: EyeCodec,
    val right: Boolean,
)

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

    fun url(
        scene: String,
        codec: EyeCodec,
        right: Boolean,
    ): String {
        val side = if (right) "right" else "left"
        return "http://$host:19998/eye/$scene/$side/${codec.name.lowercase()}/index.m3u8"
    }
}

private fun Player.replaceSource(item: MediaItem) {
    val index = currentMediaItemIndex
    val position = currentPosition.coerceAtLeast(0)
    replaceMediaItem(index, item)
    seekTo(index, position)
    prepare()
}

internal fun Player.restorePacked(failed: Boolean): Boolean {
    val tag = currentMediaItem?.localConfiguration?.tag as? PlaylistFragment.MediaItemTag ?: return false
    val original = tag.eye?.original ?: return false
    replaceSource(original.buildUpon().setTag(tag.copy(eye = null, eyeFailed = failed)).build())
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
        restorePacked(false)
        return
    }
    val eye = EyeStream(tag.eye?.original ?: current, codec, right)
    if (tag.eye == eye) return
    replaceSource(
        eye.original
            .buildUpon()
            .setUri(server.url(sceneId, codec, right))
            .setMimeType(MimeTypes.APPLICATION_M3U8)
            .setTag(tag.copy(eye = eye, eyeFailed = false))
            .build(),
    )
}

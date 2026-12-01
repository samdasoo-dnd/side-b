package com.donsik.sideb.player

import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import com.donsik.sideb.data.TrackEntity

/**
 * Side B 재생 큐의 곡 표현.
 * mediaId = "track:<videoId>", uri = "sideb://yt/<videoId>" → 재생 직전에 실제 유튜브 오디오 주소로 바뀝니다.
 */
const val TRACK_PREFIX = "track:"
const val SIDEB_SCHEME = "sideb"

/** v1.0.4 — '왜 이 곡이 나왔는지' 한 줄 이유를 큐 항목에 실어 나르는 키. */
const val EXTRA_WHY = "sideb.why"

fun TrackEntity.toMediaItem(why: String = ""): MediaItem = MediaItem.Builder()
    .setMediaId("$TRACK_PREFIX$videoId")
    .setUri("$SIDEB_SCHEME://yt/$videoId")
    .setMediaMetadata(
        MediaMetadata.Builder()
            .setTitle(title)
            .setArtist(artist)
            .apply {
                if (thumbnailUrl.isNotBlank()) setArtworkUri(Uri.parse(thumbnailUrl))
                if (why.isNotBlank()) setExtras(Bundle().apply { putString(EXTRA_WHY, why) })
            }
            .setIsBrowsable(false)
            .setIsPlayable(true)
            .build()
    )
    .build()

fun browsableItem(mediaId: String, title: String, subtitle: String = "", artwork: String? = null): MediaItem =
    MediaItem.Builder()
        .setMediaId(mediaId)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .apply {
                    if (subtitle.isNotBlank()) setArtist(subtitle)
                    if (!artwork.isNullOrBlank()) setArtworkUri(Uri.parse(artwork))
                }
                .setIsBrowsable(true)
                .setIsPlayable(false)
                .build()
        )
        .build()

fun MediaItem.videoIdOrNull(): String? {
    if (mediaId.startsWith(TRACK_PREFIX)) return mediaId.removePrefix(TRACK_PREFIX)
    val uri = localConfiguration?.uri ?: return null
    if (uri.scheme == SIDEB_SCHEME) return uri.lastPathSegment
    return null
}

fun MediaItem.toTrackEntity(): Trio {
    val md = mediaMetadata
    return Trio(
        videoId = videoIdOrNull().orEmpty(),
        title = md.title?.toString().orEmpty(),
        artist = md.artist?.toString().orEmpty(),
        artwork = md.artworkUri?.toString().orEmpty(),
        why = md.extras?.getString(EXTRA_WHY).orEmpty()
    )
}

data class Trio(
    val videoId: String,
    val title: String,
    val artist: String,
    val artwork: String,
    val why: String = ""
)

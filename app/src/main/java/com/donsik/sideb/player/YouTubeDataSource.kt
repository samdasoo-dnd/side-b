package com.donsik.sideb.player

import android.net.Uri
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import com.donsik.sideb.net.YouTubeClient
import kotlinx.coroutines.runBlocking
import java.io.IOException

/**
 * "sideb://yt/<videoId>" 를 실제 유튜브 오디오 스트림 주소로 바꿔 주는 데이터소스.
 * ExoPlayer 가 곡을 열 때마다 (캐시에 없으면) 주소를 새로 받습니다 — 주소 만료 걱정 없음.
 */
class YouTubeDataSource(
    private val youtube: YouTubeClient,
    private val upstream: DataSource
) : DataSource {

    private var resolvedUri: Uri? = null

    override fun addTransferListener(transferListener: TransferListener) {
        upstream.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        val videoId = dataSpec.uri.lastPathSegment?.takeIf { it.isNotBlank() }
            ?: throw IOException("재생할 곡 ID 가 없습니다")

        val firstUrl = resolveUrl(videoId, force = false)
        try {
            return openWith(dataSpec, firstUrl)
        } catch (first: IOException) {
            // 주소 만료·403 이면 주소를 새로 받아 한 번 더 시도합니다.
            runCatching { upstream.close() }
            val secondUrl = runCatching { resolveUrl(videoId, force = true) }.getOrElse { throw first }
            return openWith(dataSpec, secondUrl)
        }
    }

    private fun openWith(dataSpec: DataSpec, url: String): Long {
        val newSpec = dataSpec.buildUpon().setUri(Uri.parse(url)).build()
        resolvedUri = newSpec.uri
        return upstream.open(newSpec)
    }

    private fun resolveUrl(videoId: String, force: Boolean): String =
        try {
            runBlocking { youtube.resolveAudio(videoId, forceRefresh = force) }.url
        } catch (e: Exception) {
            throw IOException("유튜브 오디오 주소를 얻지 못했습니다: ${e.message}", e)
        }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        upstream.read(buffer, offset, length)

    override fun getUri(): Uri? = resolvedUri

    override fun close() {
        upstream.close()
    }

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    class Factory(
        private val youtube: YouTubeClient,
        private val upstreamFactory: DataSource.Factory
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource =
            YouTubeDataSource(youtube, upstreamFactory.createDataSource())
    }
}

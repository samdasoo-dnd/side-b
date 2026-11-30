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
 *
 * 주소를 뽑아낸 클라이언트의 User-Agent 를 그 요청에 함께 실어 보냅니다.
 * (주소를 받을 때와 재생 요청의 클라이언트가 어긋나면 유튜브가 403/제한으로 막는 경우가 있습니다)
 */
class YouTubeDataSource(
    private val youtube: YouTubeClient,
    private val upstream: DataSource
) : DataSource {

    private var resolvedUri: Uri? = null

    private data class Resolved(val url: String, val userAgent: String)

    override fun addTransferListener(transferListener: TransferListener) {
        upstream.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        val videoId = dataSpec.uri.lastPathSegment?.takeIf { it.isNotBlank() }
            ?: throw IOException("재생할 곡 ID 가 없습니다")

        val first = resolve(videoId, force = false)
        try {
            return openWith(dataSpec, first)
        } catch (firstError: IOException) {
            // 주소 만료·403 이면 주소를 새로 받아 한 번 더 시도합니다.
            runCatching { upstream.close() }
            val second = runCatching { resolve(videoId, force = true) }.getOrElse { throw firstError }
            return openWith(dataSpec, second)
        }
    }

    private fun openWith(dataSpec: DataSpec, resolved: Resolved): Long {
        val newSpec = dataSpec.buildUpon()
            .setUri(Uri.parse(resolved.url))
            .setHttpRequestHeaders(mapOf("User-Agent" to resolved.userAgent))
            .build()
        resolvedUri = newSpec.uri
        return upstream.open(newSpec)
    }

    private fun resolve(videoId: String, force: Boolean): Resolved =
        try {
            val stream = runBlocking { youtube.resolveAudio(videoId, forceRefresh = force) }
            Resolved(stream.url, YouTubeClient.userAgentFor(stream.client))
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

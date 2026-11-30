package com.donsik.sideb.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 재생 실패 한 건.
 *
 * 서비스(ExoPlayer)에서 난 오류를 화면까지 그대로 실어 나르는 값입니다.
 * 예전에는 NowPlaying.error 를 썼는데, 이어지는 sync() 가 NowPlaying 을 새로 만들면서
 * error 를 null 로 덮어써 화면에 아무 안내도 뜨지 않았습니다. 그 자리를 이 통로가 대신합니다.
 */
data class PlaybackFailure(
    val title: String,
    val videoId: String,
    val reason: String,
    val details: List<String> = emptyList(),
    val at: Long = System.currentTimeMillis()
) {
    val detailText: String get() = details.filter { it.isNotBlank() }.joinToString(" · ")
}

/**
 * 재생 서비스 ↔ 화면 사이의 오류 통로.
 * 서비스가 실패를 알리면 재생 화면이 그 자리에서 사유를 보여 주고 [clear] 로 닫습니다.
 */
object PlaybackErrorBus {

    private val _failure = MutableStateFlow<PlaybackFailure?>(null)
    val failure: StateFlow<PlaybackFailure?> = _failure.asStateFlow()

    fun report(failure: PlaybackFailure) {
        _failure.value = failure
    }

    fun clear() {
        _failure.value = null
    }
}

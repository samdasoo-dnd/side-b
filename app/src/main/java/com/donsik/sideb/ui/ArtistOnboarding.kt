package com.donsik.sideb.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.donsik.sideb.net.YouTubeClient
import kotlinx.coroutines.delay

/**
 * 취향 온보딩 — 좋아하는 가수를 고르는 화면.
 *
 * 다크 네온 도트 카세트 톤을 유지합니다: 라벨 스티커에 고른 가수가 적히는 카세트 한 장.
 *  · 첫 실행(!artistOnboardingDone && favoriteArtists.isEmpty())에 한 번
 *  · 처음 Gemini 키를 저장했거나, 설정에서 '내 취향 가수 편집'을 눌렀을 때 다시
 */
@Composable
fun ArtistOnboardingOverlay(
    initial: List<String> = emptyList(),
    afterKey: Boolean = false,
    /** 유튜브 뮤직 아티스트 검색 결과(프로필 카드) */
    searchResults: List<YouTubeClient.YtArtist> = emptyList(),
    searching: Boolean = false,
    searchError: String? = null,
    onSearch: (String) -> Unit = {},
    onSave: (List<String>) -> Unit = {},
    onDismiss: () -> Unit = {}
) {
    var selected by remember(initial) { mutableStateOf(initial.toList()) }
    var input by remember { mutableStateOf("") }

    // 입력을 잠깐 멈추면 자동으로 유튜브 뮤직 아티스트 검색(디바운스 400ms).
    LaunchedEffect(input) {
        val q = input.trim()
        if (q.length < 1) {
            onSearch("")
            return@LaunchedEffect
        }
        delay(400)
        onSearch(q)
    }

    ArtistPickerContent(
        selected = selected,
        input = input,
        afterKey = afterKey,
        searchResults = searchResults,
        searching = searching,
        searchError = searchError,
        onToggle = { name ->
            selected = if (selected.any { it.equals(name, true) }) {
                selected.filterNot { it.equals(name, true) }
            } else {
                selected + name
            }
        },
        onInputChange = { input = it.take(MAX_INPUT) },
        onAdd = {
            val name = input.trim()
            if (name.isNotEmpty() && selected.none { it.equals(name, true) }) {
                selected = selected + name
            }
            if (name.isNotEmpty()) {
                input = ""
                onSearch("")
            }
        },
        onStart = { onSave(selected) },
        onLater = onDismiss
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ArtistPickerContent(
    selected: List<String>,
    input: String = "",
    afterKey: Boolean = false,
    searchResults: List<YouTubeClient.YtArtist> = emptyList(),
    searching: Boolean = false,
    searchError: String? = null,
    onToggle: (String) -> Unit = {},
    onInputChange: (String) -> Unit = {},
    onAdd: () -> Unit = {},
    onStart: () -> Unit = {},
    onLater: () -> Unit = {}
) {
    val custom = selected.filterNot { name -> PopularArtists.any { it.equals(name, true) } }

    Column(
        Modifier
            .fillMaxSize()
            .background(Palette.BgDeep)
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp)
        ) {
            Spacer(Modifier.height(12.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                PixelIcon(PixIcon.CASSETTE, Palette.Cyan, size = 18.dp)
                Spacer(Modifier.width(8.dp))
                Text("SIDE B · TASTE LABEL", style = terminalStyle(7, Palette.Cyan))
                Spacer(Modifier.weight(1f))
                Text("01", style = terminalStyle(9, Palette.Purple))
            }

            Spacer(Modifier.height(16.dp))
            Text(
                if (afterKey) "이제 취향을\n알려주세요" else "좋아하는 가수를\n골라주세요",
                style = pixelStyle(27, Palette.Text)
            )
            Spacer(Modifier.height(8.dp))
            Text(
                if (afterKey) {
                    "키를 저장했어요. 좋아하는 가수를 알려주면 첫 추천부터 취향이 반영돼요."
                } else {
                    "고른 가수는 추천 시드로 쓰여요. 재생 기록이 없어도 첫 테이프부터 취향에 맞춰요."
                },
                style = pixelStyle(12, Palette.TextDim)
            )

            Spacer(Modifier.height(16.dp))
            TasteTapeLabel(selected)

            Spacer(Modifier.height(18.dp))
            Text("인기 아티스트", style = pixelStyle(14, Palette.Cyan))
            Spacer(Modifier.height(2.dp))
            Text("여러 명 고를 수 있어요 · 한 번 더 누르면 빠져요", style = pixelStyle(10, Palette.TextFaint))
            Spacer(Modifier.height(10.dp))

            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                for (artist in PopularArtists) {
                    val on = selected.any { it.equals(artist, true) }
                    PixelChip(
                        text = if (on) "✓ $artist" else artist,
                        selected = on,
                        accent = if (on) Palette.Cyan else Palette.TextDim,
                        onClick = { onToggle(artist) }
                    )
                }
                for (artist in custom) {
                    PixelChip(
                        text = "✓ $artist",
                        selected = true,
                        accent = Palette.Purple,
                        onClick = { onToggle(artist) }
                    )
                }
            }

            Spacer(Modifier.height(14.dp))
            Text("가수 검색", style = pixelStyle(13, Palette.Purple))
            Spacer(Modifier.height(2.dp))
            Text(
                "유튜브 뮤직에서 실제 가수 프로필(사진·공식 이름)을 찾아 고를 수 있어요",
                style = pixelStyle(10, Palette.TextFaint)
            )
            Spacer(Modifier.height(7.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                PixelPanel(Modifier.weight(1f), fill = Palette.Bg, border = Palette.Border) {
                    Box(Modifier.padding(horizontal = 10.dp, vertical = 9.dp)) {
                        if (input.isEmpty()) {
                            Text("가수 이름 (예: 김광석)", style = pixelStyle(12, Palette.TextFaint))
                        }
                        BasicTextField(
                            value = input,
                            onValueChange = onInputChange,
                            singleLine = true,
                            textStyle = pixelStyle(12, Palette.Text),
                            cursorBrush = SolidColor(Palette.Cyan),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                BevelButton(
                    onClick = onAdd,
                    modifier = Modifier.height(38.dp),
                    accent = Palette.Purple,
                    corner = 5.dp
                ) {
                    Row(
                        Modifier.padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        PixelIcon(PixIcon.PLUS, Palette.Purple, size = 11.dp)
                        Spacer(Modifier.width(5.dp))
                        Text("추가", style = pixelStyle(12, Palette.Purple))
                    }
                }
            }

            // ── 유튜브 뮤직 아티스트 프로필 결과 ──
            if (input.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                when {
                    searching -> Text("가수를 찾는 중…", style = pixelStyle(11, Palette.TextFaint))
                    searchResults.isNotEmpty() -> {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            for (artist in searchResults) {
                                val on = selected.any { it.equals(artist.name, true) }
                                ArtistProfileRow(
                                    artist = artist,
                                    selected = on,
                                    onClick = { onToggle(artist.name) }
                                )
                            }
                        }
                    }
                    searchError != null -> {
                        Text(
                            "가수 검색이 막혔어요 · $searchError",
                            style = pixelStyle(10, Palette.Pink)
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "위 '추가'로 이름을 그대로 넣을 수 있어요.",
                            style = pixelStyle(10, Palette.TextFaint)
                        )
                    }
                    else -> Text(
                        "검색 결과가 없어요. '추가'로 이름을 그대로 넣을 수 있어요.",
                        style = pixelStyle(10, Palette.TextFaint)
                    )
                }
            }

            Spacer(Modifier.height(16.dp))
            Text(
                if (selected.isEmpty()) "아직 고른 가수가 없어요" else "고른 가수 ${selected.size}명",
                style = pixelStyle(11, Palette.TextFaint)
            )

            Spacer(Modifier.height(14.dp))
            BevelButton(
                onClick = onStart,
                modifier = Modifier.fillMaxWidth().height(44.dp),
                accent = Palette.Cyan,
                active = selected.isNotEmpty(),
                corner = 6.dp
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PixelIcon(PixIcon.CHECK, Palette.Cyan, size = 13.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        if (selected.isEmpty()) "이 취향으로 시작하기" else "이 취향으로 시작하기 · ${selected.size}",
                        style = pixelStyle(13, Palette.Cyan)
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            BevelButton(
                onClick = onLater,
                modifier = Modifier.fillMaxWidth().height(38.dp),
                accent = Palette.TextDim,
                corner = 6.dp,
                fill = Palette.Panel
            ) {
                Text("나중에 하기", style = pixelStyle(12, Palette.TextDim))
            }

            Spacer(Modifier.height(10.dp))
            Text(
                "나중에 설정 화면의 '내 취향 가수 편집'에서 언제든 바꿀 수 있어요.",
                style = pixelStyle(10, Palette.TextFaint)
            )
            Spacer(Modifier.height(28.dp))
        }
    }
}

/**
 * 유튜브 뮤직 아티스트 프로필 한 줄 — 원형 사진 + 공식 가수 이름(+월간 시청자 같은 짧은 라벨).
 * 탭하면 취향 가수로 바로 담깁니다.
 */
@Composable
private fun ArtistProfileRow(
    artist: YouTubeClient.YtArtist,
    selected: Boolean,
    onClick: () -> Unit
) {
    val accent = if (selected) Palette.Cyan else Palette.Border
    PixelPanel(
        modifier = Modifier.fillMaxWidth().clickable { onClick() },
        fill = if (selected) Palette.Cyan.copy(alpha = 0.08f) else Palette.Panel,
        border = accent,
        corner = 8.dp
    ) {
        Row(
            Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(Palette.BgDeep)
                    .border(1.5.dp, if (selected) Palette.Cyan else Palette.BorderDim, RoundedCornerShape(20.dp))
            ) {
                if (artist.thumbnailUrl.isNotBlank()) {
                    AsyncImage(
                        model = artist.thumbnailUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    artist.name,
                    style = pixelStyle(14, if (selected) Palette.Cyan else Palette.Text),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (artist.subtitle.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        artist.subtitle,
                        style = pixelStyle(10, Palette.TextFaint),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Text(
                if (selected) "✓" else "+",
                style = pixelStyle(16, if (selected) Palette.Cyan else Palette.Purple)
            )
        }
    }
}

/** 카세트 라벨 스티커 — 고른 가수가 라벨에 적히는 미리보기. */
@Composable
private fun TasteTapeLabel(selected: List<String>) {
    val shape = RoundedCornerShape(10.dp)
    Box(
        Modifier
            .fillMaxWidth()
            .height(122.dp)
            .clip(shape)
            .background(Palette.Panel)
            .border(1.5.dp, Palette.Cyan.copy(alpha = 0.75f), shape)
    ) {
        Canvas(Modifier.fillMaxSize()) {
            // 도트 그리드(카세트 케이스 질감)
            val step = size.width / 26f
            var x = step
            while (x < size.width) {
                var y = step
                while (y < size.height) {
                    drawCircle(
                        Palette.Cyan.copy(alpha = 0.06f),
                        radius = 1.1f,
                        center = Offset(x, y)
                    )
                    y += step
                }
                x += step
            }
            // 양쪽 릴
            val r = size.height * 0.17f
            val cy = size.height * 0.70f
            for (cx in listOf(size.width * 0.17f, size.width * 0.83f)) {
                drawCircle(Palette.BgDeep, radius = r, center = Offset(cx, cy))
                drawCircle(Palette.CyanDim, radius = r, center = Offset(cx, cy), style = Stroke(2f))
                drawCircle(Palette.BgDeep, radius = r * 0.34f, center = Offset(cx, cy))
            }
            // 테이프 창
            drawRect(
                Palette.BgDeep,
                Offset(size.width * 0.28f, cy - r * 0.55f),
                Size(size.width * 0.44f, r * 1.1f)
            )
            drawRect(
                Palette.Cyan.copy(alpha = 0.35f),
                Offset(size.width * 0.28f, cy - r * 0.55f),
                Size(size.width * 0.44f, 1.5f)
            )
        }

        Column(
            Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("MY TAPE · 90", style = terminalStyle(7, Palette.Amber))
                Spacer(Modifier.weight(1f))
                Text(
                    if (selected.isEmpty()) "EMPTY" else "SIDE A",
                    style = terminalStyle(7, Palette.Purple)
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                if (selected.isEmpty()) {
                    "고른 가수가 여기에 적혀요"
                } else {
                    selected.joinToString(" · ")
                },
                style = pixelStyle(13, if (selected.isEmpty()) Palette.TextFaint else Palette.Text),
                maxLines = 3
            )
        }
    }
}

private const val MAX_INPUT = 40

/** 온보딩·설정에서 보여 주는 인기 아티스트 칩. */
val PopularArtists: List<String> = listOf(
    "아이유", "데이식스", "뉴진스", "잔나비", "검정치마", "백예린",
    "혁오", "에스파", "지드래곤", "빈지노", "성시경", "윤하",
    "콜드플레이", "브루노 마스", "위켄드", "테일러 스위프트", "오아시스", "찰리 푸스"
)

package com.donsik.sideb.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.donsik.sideb.net.YouTubeClient

@Composable
fun SearchScreen(vm: MainViewModel, modifier: Modifier = Modifier) {
    val searching = vm.searching
    val results = vm.results
    val query = vm.query
    val current by vm.now.collectAsStateWithLifecycle()

    Column(modifier.fillMaxSize().padding(horizontal = 14.dp)) {
        Spacer(Modifier.height(4.dp))
        Text("검색", style = pixelStyle(22, Palette.Text))
        Text("유튜브 오디오에서 바로 찾아 재생", style = pixelStyle(12, Palette.TextFaint))
        Spacer(Modifier.height(12.dp))

        // 검색창
        PixelPanel(Modifier.fillMaxWidth(), fill = Palette.Panel) {
            Row(
                Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PixelIcon(PixIcon.SEARCH, Palette.Cyan, size = 16.dp)
                Spacer(Modifier.width(8.dp))
                Box(Modifier.weight(1f)) {
                    if (query.isEmpty()) {
                        Text("곡명·아티스트로 검색", style = pixelStyle(14, Palette.TextFaint))
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = { vm.query = it },
                        singleLine = true,
                        textStyle = pixelStyle(14, Palette.Text),
                        cursorBrush = SolidColor(Palette.Cyan),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { vm.runSearch() }),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (query.isNotEmpty()) {
                    Spacer(Modifier.width(6.dp))
                    BevelButton(
                        onClick = { vm.clearSearch() },
                        modifier = Modifier.size(26.dp),
                        corner = 4.dp,
                        fill = Palette.Panel2,
                        accent = Palette.TextDim
                    ) {
                        PixelIcon(PixIcon.CLOSE, Palette.TextDim, size = 11.dp)
                    }
                }
                Spacer(Modifier.width(8.dp))
                BevelButton(
                    onClick = { vm.runSearch() },
                    modifier = Modifier.height(30.dp).width(56.dp),
                    corner = 5.dp,
                    accent = Palette.Cyan,
                    fill = Palette.Panel2
                ) {
                    Text("검색", style = pixelStyle(11, Palette.Cyan))
                }
            }
        }

        if (vm.recentQueries.isNotEmpty() && results.isEmpty() && !searching) {
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                for (term in vm.recentQueries) {
                    PixelChip(text = term, onClick = { vm.runSearch(term) })
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        when {
            searching -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    LoadingDots()
                    Spacer(Modifier.width(8.dp))
                    Text("유튜브에서 찾는 중…", style = pixelStyle(12, Palette.TextDim))
                }
            }

            results.isEmpty() -> {
                Column(
                    Modifier.fillMaxWidth().padding(top = 40.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    PixelIcon(PixIcon.NOTE, Palette.TextFaint, size = 46.dp)
                    Spacer(Modifier.height(12.dp))
                    Text(
                        if (query.isEmpty()) "찾고 싶은 곡을 입력해 보세요" else "'$query' 결과가 없어요",
                        style = pixelStyle(13, Palette.TextDim)
                    )
                    Spacer(Modifier.height(4.dp))
                    Text("유튜브에서 오디오만 뽑아 재생합니다", style = pixelStyle(11, Palette.TextFaint))
                }
            }

            else -> {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(results) { track ->
                        SearchRow(
                            track = track,
                            active = track.videoId == current.videoId,
                            onPlay = { vm.playSearchResult(track) },
                            onQueue = { vm.addSearchResultToQueue(track) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchRow(
    track: YouTubeClient.YtTrack,
    active: Boolean,
    onPlay: () -> Unit,
    onQueue: () -> Unit
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(if (active) Palette.Panel2 else Palette.Panel.copy(alpha = 0.55f))
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(44.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(Palette.Panel3)
        ) {
            if (track.thumbnailUrl.isNotBlank()) {
                AsyncImage(model = track.thumbnailUrl, contentDescription = null, modifier = Modifier.fillMaxSize())
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                track.title,
                style = pixelStyle(13, if (active) Palette.Cyan else Palette.Text),
                maxLines = 2
            )
            Text(
                buildString {
                    append(track.artist)
                    if (track.durationMs > 0) append(" · ${formatTime(track.durationMs)}")
                },
                style = pixelStyle(10, Palette.TextFaint),
                maxLines = 1
            )
        }
        Spacer(Modifier.width(6.dp))
        BevelButton(
            onClick = onQueue,
            modifier = Modifier.size(32.dp),
            corner = 5.dp,
            fill = Palette.Panel,
            accent = Palette.Purple
        ) {
            PixelIcon(PixIcon.PLUS, Palette.Purple, size = 13.dp)
        }
        Spacer(Modifier.width(6.dp))
        BevelButton(
            onClick = onPlay,
            modifier = Modifier.size(32.dp),
            corner = 5.dp,
            fill = Palette.Panel,
            accent = Palette.Cyan
        ) {
            TransportGlyph(TransportIcon.PLAY, Palette.Cyan, size = 13.dp)
        }
    }
}

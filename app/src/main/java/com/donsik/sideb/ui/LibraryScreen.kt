package com.donsik.sideb.ui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.donsik.sideb.data.PlaylistWithCount
import com.donsik.sideb.data.TrackEntity

private enum class LibraryTab(val label: String) {
    LIKES("좋아요"), PLAYLISTS("플레이리스트"), RECENT("최근 재생")
}

@Composable
fun LibraryScreen(vm: MainViewModel, modifier: Modifier = Modifier) {
    var tab by remember { mutableStateOf(LibraryTab.LIKES) }
    val liked by vm.liked.collectAsStateWithLifecycle()
    val playlists by vm.playlists.collectAsStateWithLifecycle()
    val recent by vm.recent.collectAsStateWithLifecycle()
    val current by vm.now.collectAsStateWithLifecycle()

    Column(modifier.fillMaxSize().padding(horizontal = 14.dp)) {
        Spacer(Modifier.height(4.dp))
        Text("보관함", style = pixelStyle(22, Palette.Text))
        Text("하트·테이프·최근 재생은 기기에 저장됩니다", style = pixelStyle(12, Palette.TextFaint))
        Spacer(Modifier.height(10.dp))

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LibraryTab.entries.forEach { entry ->
                PixelChip(
                    text = entry.label,
                    selected = tab == entry,
                    accent = Palette.Cyan,
                    onClick = { tab = entry }
                )
            }
        }
        Spacer(Modifier.height(12.dp))

        when (tab) {
            LibraryTab.LIKES -> {
                if (liked.isEmpty()) {
                    EmptyState("아직 하트를 누른 곡이 없어요", "재생 화면에서 ♥ 를 눌러 모아 보세요")
                } else {
                    HeaderRow("${liked.size}곡", onPlayAll = { vm.playTracks(liked, 0) })
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        itemsIndexed(liked) { index, track ->
                            TrackRow(
                                track = track,
                                active = track.videoId == current.videoId,
                                onPlay = { vm.playTracks(liked, index) },
                                onLike = { vm.toggleLike(track) }
                            )
                        }
                    }
                }
            }

            LibraryTab.PLAYLISTS -> {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("내 테이프", style = pixelStyle(15, Palette.Text))
                    Spacer(Modifier.weight(1f))
                    BevelButton(
                        onClick = { vm.creatingPlaylist = true },
                        modifier = Modifier.height(32.dp).width(120.dp),
                        accent = Palette.Cyan,
                        corner = 5.dp
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            PixelIcon(PixIcon.PLUS, Palette.Cyan, size = 12.dp)
                            Spacer(Modifier.width(6.dp))
                            Text("새 플레이리스트", style = pixelStyle(11, Palette.Cyan))
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                if (playlists.isEmpty()) {
                    EmptyState("아직 만든 플레이리스트가 없어요", "'새 플레이리스트'로 첫 테이프를 만들어 보세요")
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(playlists) { playlist ->
                            PlaylistRow(
                                playlist = playlist,
                                onOpen = { vm.openPlaylistDetail(playlist) },
                                onPlay = { vm.playPlaylistNow(playlist) },
                                onDelete = { vm.confirmDelete = playlist }
                            )
                        }
                    }
                }
            }

            LibraryTab.RECENT -> {
                if (recent.isEmpty()) {
                    EmptyState("아직 재생 기록이 없어요", "검색해서 곡을 재생하면 여기에 쌓입니다")
                } else {
                    HeaderRow("${recent.size}곡", onPlayAll = { vm.playTracks(recent, 0) })
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        itemsIndexed(recent) { index, track ->
                            TrackRow(
                                track = track,
                                active = track.videoId == current.videoId,
                                onPlay = { vm.playTracks(recent, index) },
                                onLike = { vm.toggleLike(track) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HeaderRow(label: String, onPlayAll: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = pixelStyle(13, Palette.TextDim))
        Spacer(Modifier.weight(1f))
        BevelButton(
            onClick = onPlayAll,
            modifier = Modifier.height(30.dp).width(110.dp),
            accent = Palette.Cyan,
            corner = 5.dp
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TransportGlyph(TransportIcon.PLAY, Palette.Cyan, size = 11.dp)
                Spacer(Modifier.width(6.dp))
                Text("전체 재생", style = pixelStyle(11, Palette.Cyan))
            }
        }
    }
}

@Composable
private fun PlaylistRow(
    playlist: PlaylistWithCount,
    onOpen: () -> Unit,
    onPlay: () -> Unit,
    onDelete: () -> Unit
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(Palette.Panel)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(38.dp).background(Palette.Panel3),
            contentAlignment = Alignment.Center
        ) {
            PixelIcon(PixIcon.CASSETTE, Palette.Cyan, size = 20.dp)
        }
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(playlist.name, style = pixelStyle(14, Palette.Text), maxLines = 1)
            Text("${playlist.itemCount}곡", style = pixelStyle(10, Palette.TextFaint))
        }
        BevelButton(
            onClick = onOpen,
            modifier = Modifier.size(32.dp),
            corner = 5.dp,
            fill = Palette.Panel2,
            accent = Palette.Cyan
        ) {
            PixelIcon(PixIcon.LIST, Palette.Cyan, size = 13.dp)
        }
        Spacer(Modifier.width(6.dp))
        BevelButton(
            onClick = onPlay,
            modifier = Modifier.size(32.dp),
            corner = 5.dp,
            fill = Palette.Panel2,
            accent = Palette.Cyan
        ) {
            TransportGlyph(TransportIcon.PLAY, Palette.Cyan, size = 13.dp)
        }
        Spacer(Modifier.width(6.dp))
        BevelButton(
            onClick = onDelete,
            modifier = Modifier.size(32.dp),
            corner = 5.dp,
            fill = Palette.Panel2,
            accent = Palette.Pink
        ) {
            PixelIcon(PixIcon.TRASH, Palette.Pink.copy(alpha = 0.85f), size = 13.dp)
        }
    }
}

@Composable
fun EmptyState(title: String, subtitle: String) {
    Column(
        Modifier.fillMaxWidth().padding(top = 46.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        PixelIcon(PixIcon.CASSETTE, Palette.TextFaint, size = 44.dp)
        Spacer(Modifier.height(12.dp))
        Text(title, style = pixelStyle(14, Palette.TextDim))
        Spacer(Modifier.height(4.dp))
        Text(subtitle, style = pixelStyle(11, Palette.TextFaint))
    }
}

/** 플레이리스트 안 곡 목록(전체 화면 오버레이에서 사용) */
@Composable
fun PlaylistDetailContent(
    vm: MainViewModel,
    tracks: List<TrackEntity>,
    onBack: () -> Unit
) {
    val playlist = vm.openPlaylist ?: return
    val current by vm.now.collectAsStateWithLifecycle()

    Column(Modifier.fillMaxSize().padding(horizontal = 14.dp)) {
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            BevelButton(
                onClick = onBack,
                modifier = Modifier.size(34.dp),
                corner = 6.dp,
                accent = Palette.TextDim
            ) {
                PixelIcon(PixIcon.BACK, Palette.TextDim, size = 14.dp)
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(playlist.name, style = pixelStyle(20, Palette.Text), maxLines = 1)
                Text("${tracks.size}곡 · 기기에 저장됨", style = pixelStyle(11, Palette.TextFaint))
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BevelButton(
                onClick = { vm.playTracks(tracks, 0) },
                modifier = Modifier.height(34.dp).width(110.dp),
                accent = Palette.Cyan,
                corner = 5.dp
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TransportGlyph(TransportIcon.PLAY, Palette.Cyan, size = 11.dp)
                    Spacer(Modifier.width(6.dp))
                    Text("전체 재생", style = pixelStyle(11, Palette.Cyan))
                }
            }
            BevelButton(
                onClick = { vm.renameTarget = playlist },
                modifier = Modifier.height(34.dp).width(80.dp),
                accent = Palette.Purple,
                corner = 5.dp
            ) {
                Text("이름 변경", style = pixelStyle(11, Palette.Purple))
            }
        }
        Spacer(Modifier.height(10.dp))
        if (tracks.isEmpty()) {
            EmptyState("비어 있는 테이프예요", "곡 옆 + 버튼으로 곡을 담아 보세요")
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                itemsIndexed(tracks) { index, track ->
                    TrackRow(
                        track = track,
                        active = track.videoId == current.videoId,
                        onPlay = { vm.playTracks(tracks, index) },
                        onLike = { vm.toggleLike(track) },
                        trailing = {
                            BevelButton(
                                onClick = { vm.removeFromOpenPlaylist(track) },
                                modifier = Modifier.size(30.dp),
                                corner = 5.dp,
                                fill = Palette.Panel,
                                accent = Palette.Pink
                            ) {
                                PixelIcon(PixIcon.CLOSE, Palette.Pink.copy(alpha = 0.8f), size = 11.dp)
                            }
                        }
                    )
                }
            }
        }
    }
}

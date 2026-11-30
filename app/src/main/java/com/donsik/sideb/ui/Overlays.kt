package com.donsik.sideb.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.donsik.sideb.data.PlaylistWithCount
import kotlinx.coroutines.delay

@Composable
fun OverlayScrim(onDismiss: () -> Unit, content: @Composable BoxScope.() -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xCC06060C))
            .clickable(interactionSource = interaction, indication = null) { onDismiss() },
        content = content
    )
}

@Composable
fun BottomPanel(
    title: String,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    OverlayScrim(onDismiss) {
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .heightIn(max = 560.dp)
                .clip(RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp))
                .background(Palette.Panel)
                .clickable(enabled = false) {}
                .padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            Box(
                Modifier
                    .align(Alignment.CenterHorizontally)
                    .width(44.dp)
                    .height(4.dp)
                    .background(Palette.Border)
            )
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = pixelStyle(16, Palette.Text))
                Spacer(Modifier.weight(1f))
                BevelButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(30.dp),
                    corner = 5.dp,
                    accent = Palette.TextDim
                ) {
                    PixelIcon(PixIcon.CLOSE, Palette.TextDim, size = 12.dp)
                }
            }
            Spacer(Modifier.height(10.dp))
            content()
        }
    }
}

@Composable
fun QueueOverlay(vm: MainViewModel) {
    val queue by vm.queue.collectAsStateWithLifecycle()
    val now by vm.now.collectAsStateWithLifecycle()

    BottomPanel(title = "재생 큐 · ${queue.size}곡", onDismiss = { vm.showQueue = false }) {
        if (queue.isEmpty()) {
            Text("큐가 비어 있어요", style = pixelStyle(12, Palette.TextDim))
            return@BottomPanel
        }
        LazyColumn(Modifier.heightIn(max = 460.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            itemsIndexed(queue) { index, item ->
                val active = index == now.index
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(5.dp))
                        .background(if (active) Palette.Panel2 else Color.Transparent)
                        .clickable { vm.hub.seekToIndex(index) }
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "%02d".format(index + 1),
                        style = terminalStyle(8, if (active) Palette.Cyan else Palette.TextFaint)
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            item.title,
                            style = pixelStyle(12, if (active) Palette.Cyan else Palette.Text),
                            maxLines = 1
                        )
                        Text(item.artist, style = pixelStyle(10, Palette.TextFaint), maxLines = 1)
                    }
                    if (active) {
                        TransportGlyph(TransportIcon.PLAY, Palette.Cyan, size = 11.dp)
                    }
                }
            }
        }
    }
}

@Composable
fun PlaylistPickerOverlay(vm: MainViewModel) {
    val playlists by vm.playlists.collectAsStateWithLifecycle()
    val track = vm.pendingTrack

    BottomPanel(title = "어느 테이프에 담을까요?", onDismiss = { vm.showPlaylistPicker = false }) {
        if (playlists.isEmpty()) {
            Text("아직 테이프가 없어요", style = pixelStyle(12, Palette.TextDim))
            Spacer(Modifier.height(8.dp))
        }
        LazyColumn(Modifier.heightIn(max = 320.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            itemsIndexed(playlists) { _, playlist ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(5.dp))
                        .background(Palette.Panel2)
                        .clickable {
                            if (track != null) vm.addToPlaylist(playlist.id, track)
                        }
                        .padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    PixelIcon(PixIcon.CASSETTE, Palette.Cyan, size = 16.dp)
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(playlist.name, style = pixelStyle(13, Palette.Text))
                        Text("${playlist.itemCount}곡", style = pixelStyle(10, Palette.TextFaint))
                    }
                    PixelIcon(PixIcon.PLUS, Palette.Purple, size = 14.dp)
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        BevelButton(
            onClick = { vm.creatingPlaylist = true },
            modifier = Modifier.fillMaxWidth().height(38.dp),
            accent = Palette.Cyan,
            corner = 6.dp
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PixelIcon(PixIcon.PLUS, Palette.Cyan, size = 12.dp)
                Spacer(Modifier.width(6.dp))
                Text("새 플레이리스트 만들고 담기", style = pixelStyle(12, Palette.Cyan))
            }
        }
    }
}

@Composable
fun TextInputDialog(
    title: String,
    initial: String = "",
    confirmLabel: String = "확인",
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var text by remember { mutableStateOf(initial) }
    OverlayScrim(onDismiss) {
        Box(Modifier.align(Alignment.Center).padding(24.dp)) {
            PixelPanel(Modifier.fillMaxWidth(), fill = Palette.Panel, border = Palette.Cyan) {
                Column(Modifier.padding(16.dp)) {
                    Text(title, style = pixelStyle(16, Palette.Text))
                    Spacer(Modifier.height(10.dp))
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .background(Palette.BgDeep)
                            .padding(10.dp)
                    ) {
                        if (text.isEmpty()) {
                            Text("이름을 입력", style = pixelStyle(13, Palette.TextFaint))
                        }
                        BasicTextField(
                            value = text,
                            onValueChange = { text = it.take(40) },
                            singleLine = true,
                            textStyle = pixelStyle(13, Palette.Text),
                            cursorBrush = SolidColor(Palette.Cyan),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        BevelButton(
                            onClick = onDismiss,
                            modifier = Modifier.weight(1f).height(36.dp),
                            accent = Palette.TextDim,
                            corner = 5.dp
                        ) {
                            Text("취소", style = pixelStyle(12, Palette.TextDim))
                        }
                        BevelButton(
                            onClick = { if (text.isNotBlank()) onConfirm(text) },
                            modifier = Modifier.weight(1f).height(36.dp),
                            accent = Palette.Cyan,
                            corner = 5.dp
                        ) {
                            Text(confirmLabel, style = pixelStyle(12, Palette.Cyan))
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String = "삭제",
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    OverlayScrim(onDismiss) {
        Box(Modifier.align(Alignment.Center).padding(24.dp)) {
            PixelPanel(Modifier.fillMaxWidth(), fill = Palette.Panel, border = Palette.Pink) {
                Column(Modifier.padding(16.dp)) {
                    Text(title, style = pixelStyle(16, Palette.Text))
                    Spacer(Modifier.height(6.dp))
                    Text(message, style = pixelStyle(12, Palette.TextDim))
                    Spacer(Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        BevelButton(
                            onClick = onDismiss,
                            modifier = Modifier.weight(1f).height(36.dp),
                            accent = Palette.TextDim,
                            corner = 5.dp
                        ) {
                            Text("취소", style = pixelStyle(12, Palette.TextDim))
                        }
                        BevelButton(
                            onClick = onConfirm,
                            modifier = Modifier.weight(1f).height(36.dp),
                            accent = Palette.Pink,
                            corner = 5.dp
                        ) {
                            Text(confirmLabel, style = pixelStyle(12, Palette.Pink))
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ToastBar(message: String, onDone: () -> Unit) {
    LaunchedEffect(message) {
        delay(2000)
        onDone()
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        NeonBox(Modifier.padding(bottom = 96.dp), color = Palette.Cyan) {
            Text(
                message,
                style = pixelStyle(12, Palette.Text),
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
            )
        }
    }
}

@Composable
fun PlaylistDetailOverlay(vm: MainViewModel) {
    val playlist: PlaylistWithCount = vm.openPlaylist ?: return
    Column(
        Modifier
            .fillMaxSize()
            .background(Palette.BgDeep)
    ) {
        PlaylistDetailContent(vm, vm.openPlaylistTracks, onBack = { vm.closePlaylistDetail() })
    }
}

package com.donsik.sideb

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.donsik.sideb.ui.ArtistOnboardingOverlay
import com.donsik.sideb.ui.HomeScreen
import com.donsik.sideb.ui.LibraryScreen
import com.donsik.sideb.ui.MainViewModel
import com.donsik.sideb.ui.OverlayScrim
import com.donsik.sideb.ui.Palette
import com.donsik.sideb.ui.PixelIcon
import com.donsik.sideb.ui.PlaylistDetailOverlay
import com.donsik.sideb.ui.PlaylistPickerOverlay
import com.donsik.sideb.ui.PlayerScreen
import com.donsik.sideb.ui.QueueOverlay
import com.donsik.sideb.ui.SettingsScreen
import com.donsik.sideb.ui.SideBTab
import com.donsik.sideb.ui.SideBTheme
import com.donsik.sideb.ui.SearchScreen
import com.donsik.sideb.ui.TextInputDialog
import com.donsik.sideb.ui.ConfirmDialog
import com.donsik.sideb.ui.ToastBar
import com.donsik.sideb.ui.BevelButton
import com.donsik.sideb.ui.PixIcon
import com.donsik.sideb.ui.pixelStyle
import com.donsik.sideb.ui.terminalStyle

class MainActivity : ComponentActivity() {

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        askNotificationPermission()
        setContent {
            SideBTheme {
                Surface(color = Palette.BgDeep, modifier = Modifier.fillMaxSize()) {
                    val vm: MainViewModel = viewModel()
                    SideBAppRoot(vm)
                }
            }
        }
    }

    private fun askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this, Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}

@Composable
private fun SideBAppRoot(vm: MainViewModel) {
    val tab = vm.tab
    val favorites by vm.favoriteArtists.collectAsStateWithLifecycle()

    BackHandler(
        enabled = vm.showArtistOnboarding || vm.showSettings || vm.showQueue ||
            vm.showPlaylistPicker || vm.openPlaylist != null
    ) {
        when {
            vm.showArtistOnboarding -> vm.dismissArtistOnboarding()
            vm.showSettings -> vm.showSettings = false
            vm.showQueue -> vm.showQueue = false
            vm.showPlaylistPicker -> vm.showPlaylistPicker = false
            vm.openPlaylist != null -> vm.closePlaylistDetail()
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Palette.BgDeep)
            .windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f)) {
                when (tab) {
                    SideBTab.DECK -> PlayerScreen(vm)
                    SideBTab.HOME -> HomeScreen(vm)
                    SideBTab.SEARCH -> SearchScreen(vm)
                    SideBTab.LIBRARY -> LibraryScreen(vm)
                }
            }
            BottomNav(current = tab, onSelect = { vm.tab = it })
        }

        if (vm.openPlaylist != null) {
            PlaylistDetailOverlay(vm)
        }
        if (vm.showSettings) {
            SettingsScreen(vm)
        }
        if (vm.showQueue) {
            QueueOverlay(vm)
        }
        if (vm.showPlaylistPicker) {
            PlaylistPickerOverlay(vm)
        }
        if (vm.creatingPlaylist) {
            TextInputDialog(
                title = "새 플레이리스트",
                confirmLabel = "만들기",
                onDismiss = { vm.creatingPlaylist = false },
                onConfirm = { name ->
                    vm.createPlaylist(name, vm.pendingTrack)
                    vm.showPlaylistPicker = false
                }
            )
        }
        vm.renameTarget?.let { playlist ->
            TextInputDialog(
                title = "이름 변경",
                initial = playlist.name,
                onDismiss = { vm.renameTarget = null },
                onConfirm = { name ->
                    vm.renamePlaylist(playlist, name)
                    vm.renameTarget = null
                }
            )
        }
        vm.confirmDelete?.let { playlist ->
            ConfirmDialog(
                title = "'${playlist.name}' 삭제",
                message = "이 테이프를 지웁니다. 곡 자체는 좋아요·최근 재생에 남아 있어요.",
                onDismiss = { vm.confirmDelete = null },
                onConfirm = {
                    vm.deletePlaylist(playlist)
                    vm.confirmDelete = null
                }
            )
        }

        vm.toast?.let { message ->
            ToastBar(message) { vm.clearToast() }
        }

        // 취향 온보딩은 어떤 화면 위에서도 가장 먼저 보입니다.
        if (vm.showArtistOnboarding) {
            ArtistOnboardingOverlay(
                initial = favorites,
                afterKey = vm.artistOnboardingAfterKey,
                searchResults = vm.artistResults,
                searching = vm.artistSearching,
                searchError = vm.artistSearchError,
                onSearch = { vm.searchArtistProfiles(it) },
                onSave = { vm.saveFavoriteArtists(it) },
                onDismiss = { vm.dismissArtistOnboarding() }
            )
        }
    }
}

@Composable
private fun BottomNav(current: SideBTab, onSelect: (SideBTab) -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    Column {
        Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.BorderDim))
        Row(
            Modifier
                .fillMaxWidth()
                .background(Palette.Panel.copy(alpha = 0.92f))
                .padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            NavItem(SideBTab.DECK, PixIcon.CASSETTE, current, onSelect)
            NavItem(SideBTab.HOME, PixIcon.HOME, current, onSelect)
            NavItem(SideBTab.SEARCH, PixIcon.SEARCH, current, onSelect)
            NavItem(SideBTab.LIBRARY, PixIcon.LIBRARY, current, onSelect)
        }
    }
}

@Composable
private fun NavItem(
    tab: SideBTab,
    icon: PixIcon,
    current: SideBTab,
    onSelect: (SideBTab) -> Unit
) {
    val selected = tab == current
    val color = if (selected) Palette.Cyan else Palette.TextFaint
    val interaction = remember { MutableInteractionSource() }
    Column(
        Modifier
            .width(84.dp)
            .clickable(interactionSource = interaction, indication = null) { onSelect(tab) }
            .padding(vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            Modifier
                .width(44.dp)
                .height(2.dp)
                .background(if (selected) Palette.Cyan else Color.Transparent)
        )
        Spacer(Modifier.height(6.dp))
        PixelIcon(icon, color, size = if (selected) 21.dp else 19.dp)
        Spacer(Modifier.height(4.dp))
        Text(tab.label, style = terminalStyle(6, color))
    }
}

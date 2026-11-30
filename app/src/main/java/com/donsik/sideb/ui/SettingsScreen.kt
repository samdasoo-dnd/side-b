package com.donsik.sideb.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.donsik.sideb.data.SettingsStore

@Composable
fun SettingsScreen(vm: MainViewModel, modifier: Modifier = Modifier) {
    val savedKey by vm.geminiKey.collectAsStateWithLifecycle()
    val usage by vm.usage.collectAsStateWithLifecycle()
    val aiDj by vm.aiDjEnabled.collectAsStateWithLifecycle()
    val cache by vm.cacheEnabled.collectAsStateWithLifecycle()
    val mode by vm.recMode.collectAsStateWithLifecycle()

    var keyInput by remember { mutableStateOf(savedKey) }
    var reveal by remember { mutableStateOf(false) }

    Column(
        modifier
            .fillMaxSize()
            .background(Palette.BgDeep)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
    ) {
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            BevelButton(
                onClick = { vm.showSettings = false },
                modifier = Modifier.size(34.dp),
                corner = 6.dp,
                accent = Palette.TextDim
            ) {
                PixelIcon(PixIcon.BACK, Palette.TextDim, size = 14.dp)
            }
            Spacer(Modifier.width(10.dp))
            Column {
                Text("설정", style = pixelStyle(20, Palette.Text))
                Text("Side B 1.0.0 · 무료 구성", style = pixelStyle(11, Palette.TextFaint))
            }
        }

        Spacer(Modifier.height(18.dp))

        // Gemini 키
        Text("Gemini API 키", style = pixelStyle(15, Palette.Cyan))
        Spacer(Modifier.height(4.dp))
        Text(
            "AI DJ 추천에만 사용합니다. 비워 두면 기기 안 통계 추천으로 동작해요.",
            style = pixelStyle(11, Palette.TextFaint)
        )
        Spacer(Modifier.height(8.dp))

        PixelPanel(Modifier.fillMaxWidth()) {
            Row(
                Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                BasicTextField(
                    value = keyInput,
                    onValueChange = { keyInput = it },
                    singleLine = true,
                    textStyle = pixelStyle(12, Palette.Text),
                    cursorBrush = SolidColor(Palette.Cyan),
                    visualTransformation = if (reveal) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions.Default,
                    modifier = Modifier.weight(1f)
                )
                if (keyInput.isEmpty()) {
                    Text("AQ.… 또는 AIza…", style = pixelStyle(12, Palette.TextFaint))
                }
                Spacer(Modifier.width(6.dp))
                BevelButton(
                    onClick = { reveal = !reveal },
                    modifier = Modifier.size(26.dp),
                    corner = 4.dp,
                    fill = Palette.Panel2,
                    accent = Palette.TextDim
                ) {
                    Text(if (reveal) "숨" else "보", style = pixelStyle(9, Palette.TextDim))
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BevelButton(
                onClick = { vm.saveGeminiKey(keyInput) },
                modifier = Modifier.height(34.dp).weight(1f),
                accent = Palette.Cyan,
                corner = 5.dp
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PixelIcon(PixIcon.CHECK, Palette.Cyan, size = 12.dp)
                    Spacer(Modifier.width(6.dp))
                    Text("저장", style = pixelStyle(12, Palette.Cyan))
                }
            }
            BevelButton(
                onClick = { vm.testGeminiKey() },
                modifier = Modifier.height(34.dp).weight(1f),
                accent = Palette.Purple,
                corner = 5.dp
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PixelIcon(PixIcon.SPARKLE, Palette.Purple, size = 12.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(if (vm.keyTesting) "확인 중…" else "키 테스트", style = pixelStyle(12, Palette.Purple))
                }
            }
        }

        val message = vm.keyTestMessage
        if (message != null) {
            Spacer(Modifier.height(6.dp))
            Text(
                message,
                style = pixelStyle(11, if (message.startsWith("실패")) Palette.Pink else Palette.Cyan)
            )
        }

        Spacer(Modifier.height(16.dp))
        Text("모델 폴백 사슬", style = pixelStyle(13, Palette.TextDim))
        Spacer(Modifier.height(6.dp))
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            vm.geminiModels().forEachIndexed { index, model ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${index + 1}", style = terminalStyle(8, Palette.Purple))
                    Spacer(Modifier.width(8.dp))
                    Text(model, style = pixelStyle(12, Palette.Text))
                    Spacer(Modifier.width(8.dp))
                    Box(
                        Modifier
                            .width(6.dp)
                            .height(6.dp)
                            .background(Palette.CyanDim)
                    )
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        Text("Gemini 사용량", style = pixelStyle(13, Palette.TextDim))
        Spacer(Modifier.height(6.dp))
        GeminiMeters(usage, hasKey = savedKey.isNotBlank())
        Spacer(Modifier.height(6.dp))
        Text(
            "무료 등급 한도(분당 ${SettingsStore.FREE_RPM}회 / 일일 ${SettingsStore.FREE_RPD}회)를 기준으로 표시합니다. " +
                "429가 오면 자동으로 통계 추천으로 전환됩니다.",
            style = pixelStyle(10, Palette.TextFaint)
        )

        Spacer(Modifier.height(18.dp))

        ToggleRow(
            title = "AI DJ 추천",
            subtitle = "Gemini로 큐레이션 (끄면 통계 추천)",
            checked = aiDj,
            onToggle = { vm.setAiDj(it) }
        )
        Spacer(Modifier.height(10.dp))
        ToggleRow(
            title = "오프라인 캐시",
            subtitle = "들은 곡 오디오를 기기에 최대 256MB 저장",
            checked = cache,
            onToggle = { vm.setCacheEnabled(it) }
        )

        Spacer(Modifier.height(18.dp))
        PixelPanel(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp)) {
                Text("안드로이드 오토", style = pixelStyle(13, Palette.Cyan))
                Spacer(Modifier.height(4.dp))
                Text(
                    "차량에 USB로 연결하면 Side B 가 미디어 앱으로 나타납니다. " +
                        "홈(추천)·좋아요·내 플레이리스트·최근 재생을 차량 화면에서 고를 수 있고, " +
                        "핸들 버튼으로 재생/일시정지/다음/이전이 동작합니다.",
                    style = pixelStyle(11, Palette.TextDim)
                )
            }
        }

        Spacer(Modifier.height(10.dp))
        PixelPanel(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp)) {
                Text("재생 방식", style = pixelStyle(13, Palette.Purple))
                Spacer(Modifier.height(4.dp))
                Text(
                    "유튜브에서 오디오 스트림만 뽑아 재생합니다. 영상·광고 화면은 띄우지 않으며, " +
                        "주소는 곡을 열 때마다 새로 받습니다. 재생에 실패하면 다음 곡으로 자동으로 넘어갑니다.",
                    style = pixelStyle(11, Palette.TextDim)
                )
                Spacer(Modifier.height(8.dp))
                Text("현재 추천 모드 · ${if (mode == com.donsik.sideb.rec.RecMode.AI) "✨ AI DJ" else "📊 통계 추천"}",
                    style = pixelStyle(11, Palette.TextFaint))
            }
        }

        Spacer(Modifier.height(10.dp))
        Text(
            "폰트 Neo둥근모 · Press Start 2P (OFL) / Media3 · OkHttp · Room · Coil",
            style = pixelStyle(10, Palette.TextFaint)
        )
        Spacer(Modifier.height(30.dp))
    }
}

@Composable
fun ToggleRow(title: String, subtitle: String, checked: Boolean, onToggle: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(Palette.Panel)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = pixelStyle(14, Palette.Text))
            Text(subtitle, style = pixelStyle(10, Palette.TextFaint))
        }
        PixelSwitch(checked) { onToggle(it) }
    }
}

@Composable
fun PixelSwitch(checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .clickable { onChange(!checked) }
            .width(52.dp)
            .height(26.dp)
            .background(if (checked) Palette.CyanDark else Palette.Panel3)
            .border(1.5.dp, if (checked) Palette.Cyan else Palette.Border, RoundedCornerShape(2.dp)),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (checked) Spacer(Modifier.width(28.dp))
        Box(
            Modifier
                .size(20.dp)
                .padding(2.dp)
                .background(if (checked) Palette.Cyan else Palette.TextFaint)
        )
        if (!checked) Spacer(Modifier.weight(1f))
    }
}

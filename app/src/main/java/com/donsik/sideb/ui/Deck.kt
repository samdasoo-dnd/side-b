package com.donsik.sideb.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.delay
import kotlin.math.cos
import kotlin.math.sin

/**
 * 카세트 데크.
 *
 * · 데크 슬롯에 카세트가 꽂혀 있고, 카세트 앞면 라벨에 지금 곡의 앨범 아트가 들어갑니다.
 * · 재생 중에는 두 릴이 회전하고, 곡이 바뀌면 기존 테이프가 빠졌다가 새 테이프가 찰칵 꽂힙니다
 *   (slide: 1 = 빠져나감, -1 = 아래에서 올라옴, 0 = 장착).
 */
@Composable
fun CassetteDeck(
    artwork: String,
    isPlaying: Boolean,
    progress: Float,
    slide: Float,
    glow: Float,
    previewArtwork: ImageBitmap? = null,
    modifier: Modifier = Modifier
) {
    var angle by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(isPlaying) {
        while (isPlaying) {
            delay(40)
            angle = (angle + 2.6f) % 360f
        }
    }

    BoxWithConstraints(modifier.fillMaxWidth().aspectRatio(1f)) {
        val w = maxWidth
        val h = maxHeight

        // 데크 본체
        Canvas(Modifier.fillMaxSize()) {
            val sw = size.width
            val sh = size.height
            // 그림자
            drawRoundRect(
                color = Color.Black.copy(alpha = 0.55f),
                topLeft = Offset(0f, sh * 0.02f),
                size = Size(sw, sh * 0.98f),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(sw * 0.06f),
            )
            // 본체 그라데이션
            drawRoundRect(
                brush = Brush.verticalGradient(
                    listOf(Color(0xFF31313F), Color(0xFF20202C), Color(0xFF17171F))
                ),
                size = Size(sw, sh),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(sw * 0.06f)
            )
            // 테두리
            drawRoundRect(
                color = Color(0xFF4A4A64),
                size = Size(sw, sh),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(sw * 0.06f),
                style = Stroke(width = 2f)
            )
            drawRoundRect(
                color = Color(0xFF0C0C14),
                topLeft = Offset(3f, 3f),
                size = Size(sw - 6f, sh - 6f),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(sw * 0.055f),
                style = Stroke(width = 1f)
            )

            // 상단 라벨 라인
            val lineY = sh * 0.105f
            drawRect(Color(0xFF4E4E68), Offset(sw * 0.10f, lineY), Size(sw * 0.22f, 1f))
            drawRect(Color(0xFF4E4E68), Offset(sw * 0.68f, lineY), Size(sw * 0.22f, 1f))

            // 슬롯(창) — 안쪽 그림자
            val slotLeft = sw * 0.052f
            val slotTop = sh * 0.165f
            val slotW = sw * 0.896f
            val slotH = sh * 0.700f
            drawRoundRect(
                color = Color(0xFF0A0A11),
                topLeft = Offset(slotLeft, slotTop),
                size = Size(slotW, slotH),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(sw * 0.03f)
            )
            drawRoundRect(
                color = Color(0xFF3C3C54),
                topLeft = Offset(slotLeft, slotTop),
                size = Size(slotW, slotH),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(sw * 0.03f),
                style = Stroke(width = 1.5f)
            )
            drawRect(
                brush = Brush.verticalGradient(
                    listOf(Color.Black.copy(alpha = 0.45f), Color.Transparent),
                ),
                topLeft = Offset(slotLeft + 2f, slotTop + 2f),
                size = Size(slotW - 4f, slotH * 0.16f)
            )

            // 하단 도어(사다리꼴)
            val doorTop = sh * 0.884f
            val doorPath = androidx.compose.ui.graphics.Path().apply {
                moveTo(sw * 0.16f, doorTop)
                lineTo(sw * 0.84f, doorTop)
                lineTo(sw * 0.76f, sh * 0.965f)
                lineTo(sw * 0.24f, sh * 0.965f)
                close()
            }
            drawPath(doorPath, Color(0xFF272735))
            drawPath(doorPath, Color(0xFF44445C), style = Stroke(width = 1.5f))
            // 도어 구멍 4개
            for (i in 0 until 4) {
                val cx = sw * (0.30f + i * 0.135f)
                drawCircle(Color(0xFF0A0A11), radius = sw * 0.018f, center = Offset(cx, sh * 0.925f))
            }
            // 도어 이젝트 표시
            val triX = sw * 0.5f
            val triY = sh * 0.985f
            val triPath = androidx.compose.ui.graphics.Path().apply {
                moveTo(triX - sw * 0.02f, triY)
                lineTo(triX + sw * 0.02f, triY)
                lineTo(triX, triY - sh * 0.012f)
                close()
            }
            drawPath(triPath, Color(0xFF5A5A78))

            // 나사 4개
            drawScrew(Offset(sw * 0.075f, sh * 0.062f), sw * 0.020f)
            drawScrew(Offset(sw * 0.925f, sh * 0.062f), sw * 0.020f)
            drawScrew(Offset(sw * 0.075f, sh * 0.945f), sw * 0.020f)
            drawScrew(Offset(sw * 0.925f, sh * 0.945f), sw * 0.020f)
        }

        // 데크 라벨 텍스트 + 재생 LED
        Row(
            Modifier.align(Alignment.TopCenter).padding(top = h * 0.088f),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .size(5.dp)
                    .background(if (isPlaying) Palette.Cyan else Palette.Amber.copy(alpha = 0.5f))
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = "STEREO CASSETTE DECK",
                style = terminalStyle(7, Color(0xFFA6A6C4))
            )
        }

        // 카세트(슬롯 안) — 슬롯 밖으로 나가는 부분은 잘려 보입니다
        Box(
            Modifier
                .align(Alignment.TopStart)
                .offset(x = w * 0.052f, y = h * 0.165f)
                .size(width = w * 0.896f, height = h * 0.700f)
                .clip(RoundedCornerShape(12.dp))
        ) {
            Box(
                Modifier
                    .align(Alignment.Center)
                    .size(width = w * 0.85f, height = h * 0.60f)
                    .graphicsLayer {
                        translationY = -slide * h.toPx() * 0.62f
                        rotationZ = slide * 3f
                        alpha = (1f - kotlin.math.abs(slide) * 0.8f).coerceIn(0f, 1f)
                    }
            ) {
                Cassette(
                    artwork = artwork,
                    angle = angle,
                    progress = progress,
                    isPlaying = isPlaying,
                    previewArtwork = previewArtwork,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }

        // 삽입 시 데크 창이 잠깐 빛나는 효과
        if (glow > 0.01f) {
            Box(
                Modifier
                    .align(Alignment.TopStart)
                    .padding(start = w * 0.052f, top = h * 0.165f)
                    .size(width = w * 0.896f, height = h * 0.70f)
                    .background(Color(0xFF22E0E0).copy(alpha = glow * 0.10f))
            )
        }
    }
}

@Composable
private fun Cassette(
    artwork: String,
    angle: Float,
    progress: Float,
    isPlaying: Boolean,
    previewArtwork: ImageBitmap? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    BoxWithConstraints(modifier) {
        val w = maxWidth
        val h = maxHeight

        // 테이프 몸체
        Box(
            Modifier
                .fillMaxSize()
                .clip(RoundedCornerShape(4.dp))
                .background(Color(0xFF0B0B12))
                .border(1.5.dp, Color(0xFF4E4E6C), RoundedCornerShape(4.dp))
        )

        // 라벨(앨범 아트)
        if (previewArtwork != null) {
            Image(
                bitmap = previewArtwork,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(3.dp)
                    .clip(RoundedCornerShape(2.dp))
            )
        } else if (artwork.isNotBlank()) {
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(artwork)
                    .crossfade(false)
                    .build(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(3.dp)
                    .clip(RoundedCornerShape(2.dp))
            )
        } else {
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(3.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(
                        Brush.linearGradient(
                            listOf(Color(0xFF3A1D5C), Color(0xFF10344A), Color(0xFF1A1030))
                        )
                    ),
                contentAlignment = Alignment.Center
            ) {
                PixelIcon(PixIcon.NOTE, Palette.Cyan.copy(alpha = 0.5f), size = 34.dp)
            }
        }

        // 라벨 위 어두운 스크림 + 픽셀 질감
        Canvas(Modifier.fillMaxSize()) {
            drawRect(
                brush = Brush.verticalGradient(
                    listOf(Color.Black.copy(alpha = 0.08f), Color.Black.copy(alpha = 0.35f))
                )
            )
            var y = 0f
            while (y < size.height) {
                drawRect(Color.Black.copy(alpha = 0.10f), Offset(0f, y), Size(size.width, 1f))
                y += 3f
            }
        }

        // 릴 + 테이프 창
        Canvas(Modifier.fillMaxSize()) {
            val cw = size.width
            val ch = size.height
            val reelY = ch * 0.50f
            val r = cw * 0.105f
            drawReel(Offset(cw * 0.235f, reelY), r, angle, progress, left = true)
            drawReel(Offset(cw * 0.765f, reelY), r, angle, progress, left = false)

            // 중앙 테이프 창
            val winLeft = cw * 0.345f
            val winTop = ch * 0.34f
            val winW = cw * 0.31f
            val winH = ch * 0.33f
            drawRoundRect(
                color = Color(0xFF07070C),
                topLeft = Offset(winLeft, winTop),
                size = Size(winW, winH),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(cw * 0.012f)
            )
            drawRoundRect(
                color = Color(0xFF3C3C54),
                topLeft = Offset(winLeft, winTop),
                size = Size(winW, winH),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(cw * 0.012f),
                style = Stroke(width = 1.2f)
            )
            // 테이프 롤
            val rollBase = winH * 0.30f
            val leftRoll = rollBase * (0.55f + 0.45f * (1f - progress))
            val rightRoll = rollBase * (0.55f + 0.45f * progress)
            drawCircle(Color(0xFF5C3A22), leftRoll, Offset(winLeft + winW * 0.22f, winTop + winH * 0.5f))
            drawCircle(Color(0xFF2A1A10), leftRoll * 0.42f, Offset(winLeft + winW * 0.22f, winTop + winH * 0.5f))
            drawCircle(Color(0xFF5C3A22), rightRoll, Offset(winLeft + winW * 0.78f, winTop + winH * 0.5f))
            drawCircle(Color(0xFF2A1A10), rightRoll * 0.42f, Offset(winLeft + winW * 0.78f, winTop + winH * 0.5f))
            // 테이프 줄
            drawRect(
                Color(0xFF3A2516),
                Offset(winLeft + winW * 0.22f, winTop + winH * 0.5f - 1.2f),
                Size(winW * 0.56f, 2.4f)
            )

            // 유리 반사
            drawRect(
                brush = Brush.linearGradient(
                    listOf(Color.White.copy(alpha = 0.10f), Color.Transparent),
                    start = Offset(0f, 0f),
                    end = Offset(cw * 0.55f, ch * 0.5f)
                ),
                size = Size(cw, ch)
            )
        }

        // SIDE A / NR ON 칩
        CassetteChip(
            "SIDE A",
            Modifier.align(Alignment.BottomStart).padding(start = w * 0.03f, bottom = h * 0.09f)
        )
        CassetteChip(
            "NR ON",
            Modifier.align(Alignment.BottomEnd).padding(end = w * 0.03f, bottom = h * 0.09f)
        )

        // 하단 캡스턴 구멍
        Canvas(Modifier.fillMaxSize()) {
            val cw = size.width
            val ch = size.height
            for (i in 0 until 4) {
                drawCircle(
                    Color(0xFF06060A),
                    radius = cw * 0.016f,
                    center = Offset(cw * (0.30f + i * 0.133f), ch * 0.955f)
                )
            }
        }

        if (!isPlaying) {
            // 일시정지 시 은은한 표시
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .size(6.dp)
                    .background(Palette.Amber.copy(alpha = 0.55f))
            )
        }
    }
}

@Composable
private fun CassetteChip(text: String, modifier: Modifier = Modifier) {
    Box(
        modifier
            .background(Color(0xFF0B0B12).copy(alpha = 0.72f))
            .border(1.dp, Color(0xFF6E6E90))
            .padding(horizontal = 5.dp, vertical = 2.dp)
    ) {
        Text(text, style = terminalStyle(6, Color(0xFFC8C8E4)))
    }
}

private fun DrawScope.drawReel(
    center: Offset,
    radius: Float,
    angleDeg: Float,
    progress: Float,
    left: Boolean
) {
    // 테이프가 감긴 양에 따라 릴 옆 테이프 두께가 조금씩 달라집니다.
    val tapeR = radius * (if (left) (0.90f + 0.10f * (1f - progress)) else (0.90f + 0.10f * progress))
    drawCircle(Color(0xFF0C0C14), radius = tapeR + 3f, center = center)
    drawCircle(Color(0xFF2B2320), radius = tapeR, center = center)
    drawCircle(Color(0xFF46321F), radius = tapeR * 0.92f, center = center)

    // 허브(스풀) — 회전
    drawCircle(Color(0xFF10101A), radius = radius * 0.76f, center = center)
    drawCircle(Color(0xFFCFCFE2), radius = radius * 0.66f, center = center)
    for (k in 0 until 6) {
        rotate(angleDeg + k * 60f, pivot = center) {
            drawRect(
                color = Color(0xFF23233A),
                topLeft = Offset(center.x - radius * 0.075f, center.y - radius * 0.63f),
                size = Size(radius * 0.15f, radius * 0.40f)
            )
        }
    }
    drawCircle(Color(0xFF07070C), radius = radius * 0.24f, center = center)
    drawCircle(Color(0xFF4A4A62), radius = radius * 0.24f, center = center, style = Stroke(width = 1.2f))
}

private fun DrawScope.drawScrew(center: Offset, radius: Float) {
    drawCircle(Color(0xFF55556E), radius = radius, center = center)
    drawCircle(Color(0xFF1A1A26), radius = radius * 0.74f, center = center)
    drawRect(
        Color(0xFF0B0B12),
        topLeft = Offset(center.x - radius * 0.62f, center.y - radius * 0.12f),
        size = Size(radius * 1.24f, radius * 0.24f)
    )
    drawRect(
        Color(0xFF0B0B12),
        topLeft = Offset(center.x - radius * 0.12f, center.y - radius * 0.62f),
        size = Size(radius * 0.24f, radius * 1.24f)
    )
}

/** 미니 카세트 카드(홈·검색 목록용) */
@Composable
fun MiniTape(
    artwork: String,
    title: String,
    subtitle: String,
    active: Boolean = false,
    width: Dp = 148.dp,
    previewArtwork: ImageBitmap? = null,
    onClick: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    Box(
        modifier
            .size(width = width, height = width * 0.66f)
            .clip(RoundedCornerShape(6.dp))
            .background(Color(0xFF0E0E17))
            .border(1.5.dp, if (active) Palette.Cyan else Palette.Border, RoundedCornerShape(6.dp))
            .clickable { onClick() }
    ) {
        if (previewArtwork != null) {
            Image(
                bitmap = previewArtwork,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else if (artwork.isNotBlank()) {
            AsyncImage(
                model = ImageRequest.Builder(context).data(artwork).crossfade(false).build(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Brush.linearGradient(listOf(Color(0xFF2A1640), Color(0xFF0F2A38))))
            )
        }
        Canvas(Modifier.fillMaxSize()) {
            drawRect(
                brush = Brush.verticalGradient(
                    listOf(Color.Transparent, Color.Black.copy(alpha = 0.82f)),
                    startY = size.height * 0.35f
                )
            )
            var y = 0f
            while (y < size.height) {
                drawRect(Color.Black.copy(alpha = 0.08f), Offset(0f, y), Size(size.width, 1f))
                y += 3f
            }
        }
        Box(Modifier.fillMaxSize().padding(8.dp)) {
            androidx.compose.foundation.layout.Column(
                Modifier.align(Alignment.BottomStart)
            ) {
                Text(
                    title,
                    style = pixelStyle(12, Palette.Text),
                    maxLines = 2
                )
                if (subtitle.isNotBlank()) {
                    Text(
                        subtitle,
                        style = pixelStyle(9, Palette.Cyan.copy(alpha = 0.85f)),
                        maxLines = 1
                    )
                }
            }
        }
        Box(
            Modifier
                .align(Alignment.TopStart)
                .padding(6.dp)
                .background(Color(0xFF0B0B12).copy(alpha = 0.6f))
                .border(1.dp, Color(0xFF6E6E90))
                .padding(horizontal = 4.dp, vertical = 1.dp)
        ) {
            Text("SIDE B", style = terminalStyle(5, Palette.Cyan))
        }
    }
}

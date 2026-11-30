package com.donsik.sideb.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.min

// ─────────────────────────── 픽셀 아이콘 ───────────────────────────

enum class PixIcon(val pattern: List<String>) {
    HEART(
        listOf(
            "............",
            "..XX....XX..",
            ".XXXX..XXXX.",
            ".XXXXXXXXXX.",
            ".XXXXXXXXXX.",
            ".XXXXXXXXXX.",
            "..XXXXXXXX..",
            "...XXXXXX...",
            "....XXXX....",
            ".....XX.....",
            "............",
            "............"
        )
    ),
    HEART_FILLED(
        listOf(
            "............",
            "..XX....XX..",
            ".XXXX..XXXX.",
            ".XXXXXXXXXX.",
            ".XXXXXXXXXX.",
            ".XXXXXXXXXX.",
            ".XXXXXXXXXX.",
            "..XXXXXXXX..",
            "...XXXXXX...",
            "....XXXX....",
            ".....XX.....",
            "............"
        )
    ),
    HOME(
        listOf(
            "............",
            ".....XX.....",
            "....XXXX....",
            "...XXXXXX...",
            "..XXXXXXXX..",
            ".XXXXXXXXXX.",
            "...XX..XX...",
            "...XX..XX...",
            "...XX..XX...",
            "...XXXXXX...",
            "............",
            "............"
        )
    ),
    SEARCH(
        listOf(
            "............",
            "...XXXX.....",
            "..X....X....",
            "..X....X....",
            "..X....X....",
            "...XXXX.....",
            "......XX....",
            ".......XX...",
            "........XX..",
            ".........XX.",
            "............",
            "............"
        )
    ),
    LIBRARY(
        listOf(
            "............",
            ".XX..XX...X.",
            ".XX..XX...X.",
            ".XX..XX...X.",
            ".XX..XX...X.",
            ".XX..XX...X.",
            ".XX..XX...X.",
            ".XX..XX...X.",
            ".XX..XX...X.",
            "............",
            "............",
            "............"
        )
    ),
    CASSETTE(
        listOf(
            "............",
            ".XXXXXXXXXX.",
            ".X........X.",
            ".X.X.XX.X.X.",
            ".X.X.XX.X.X.",
            ".XXXXXXXXXX.",
            ".X.X.XX.X.X.",
            ".X.X.XX.X.X.",
            ".X........X.",
            ".XXXXXXXXXX.",
            "............",
            "............"
        )
    ),
    GEAR(
        listOf(
            "............",
            "...X.XX.X...",
            "..XXXXXXXX..",
            "..XX.XX.XX..",
            ".XXXXXXXXXX.",
            ".XX.XXXX.XX.",
            ".XX.XXXX.XX.",
            ".XXXXXXXXXX.",
            "..XX.XX.XX..",
            "..XXXXXXXX..",
            "...X.XX.X...",
            "............"
        )
    ),
    SPARKLE(
        listOf(
            "............",
            ".....XX.....",
            ".....XX.....",
            "....XXXX....",
            "..XXXXXXXX..",
            ".XXXXXXXXXX.",
            "...XXXXXX...",
            "....XXXX....",
            ".....XX.....",
            ".....XX.....",
            "............",
            "............"
        )
    ),
    CHART(
        listOf(
            "............",
            "............",
            ".......XX...",
            ".......XX...",
            "....XX.XX...",
            "....XX.XX...",
            ".XX.XX.XX...",
            ".XX.XX.XX...",
            ".XX.XX.XX...",
            "............",
            "............",
            "............"
        )
    ),
    PLUS(
        listOf(
            "............",
            ".....XX.....",
            ".....XX.....",
            ".....XX.....",
            "..XXXXXXXX..",
            "..XXXXXXXX..",
            ".....XX.....",
            ".....XX.....",
            ".....XX.....",
            "............",
            "............",
            "............"
        )
    ),
    CHECK(
        listOf(
            "............",
            "............",
            ".........XX.",
            "........XX..",
            ".......XX...",
            ".XX...XX....",
            "..XX.XX.....",
            "...XXX......",
            "....X.......",
            "............",
            "............",
            "............"
        )
    ),
    CLOSE(
        listOf(
            "............",
            "..XX....XX..",
            "...XX..XX...",
            "....XXXX....",
            ".....XX.....",
            ".....XX.....",
            "....XXXX....",
            "...XX..XX...",
            "..XX....XX..",
            "............",
            "............",
            "............"
        )
    ),
    TRASH(
        listOf(
            "............",
            "...XXXXXX...",
            "..X......X..",
            ".XXXXXXXXXX.",
            "..X.X..X.X..",
            "..X.X..X.X..",
            "..X.X..X.X..",
            "..X.X..X.X..",
            "..XXXXXXXX..",
            "............",
            "............",
            "............"
        )
    ),
    LIST(
        listOf(
            "............",
            ".XXXXXXXXXX.",
            "............",
            ".XXXXXXXXXX.",
            "............",
            ".XXXXXXXXXX.",
            "............",
            ".XXXXXXXXXX.",
            "............",
            "............",
            "............",
            "............"
        )
    ),
    NOTE(
        listOf(
            "............",
            "......XXXX..",
            "......X..X..",
            "......X..X..",
            "......X..X..",
            "...XXXX..X..",
            "..XXXXX..X..",
            "..XXXX.XXX..",
            "...XXX..XX..",
            "............",
            "............",
            "............"
        )
    ),
    DOWNLOAD(
        listOf(
            "............",
            ".....XX.....",
            ".....XX.....",
            ".....XX.....",
            "..XXXXXXXX..",
            ".....XX.....",
            ".....XX.....",
            "....XXXX....",
            "..XXXXXXXX..",
            "............",
            "............",
            "............"
        )
    ),
    SHUFFLE(
        listOf(
            "............",
            ".......XXXX.",
            "......XX.XX.",
            ".XX..XX..XX.",
            "..XX.XX.XXX.",
            "........XX..",
            "..XX.XX.XXX.",
            ".XX..XX..XX.",
            "......XX.XX.",
            ".......XXXX.",
            "............",
            "............"
        )
    ),
    BACK(
        listOf(
            "............",
            "....XX......",
            "...XX.......",
            "..XX........",
            ".XXXXXXXXXX.",
            ".XXXXXXXXXX.",
            "..XX........",
            "...XX.......",
            "....XX......",
            "............",
            "............",
            "............"
        )
    )
}

@Composable
fun PixelIcon(
    icon: PixIcon,
    color: Color,
    size: Dp = 20.dp,
    modifier: Modifier = Modifier
) {
    Canvas(modifier.size(size)) {
        val rows = icon.pattern
        val cols = rows.first().length
        val cell = min(this.size.width / cols, this.size.height / rows.size)
        val offX = (this.size.width - cell * cols) / 2f
        val offY = (this.size.height - cell * rows.size) / 2f
        for (r in rows.indices) {
            val row = rows[r]
            for (c in row.indices) {
                if (row[c] == 'X') {
                    drawRect(
                        color = color,
                        topLeft = Offset(offX + c * cell, offY + r * cell),
                        size = Size(cell + 0.4f, cell + 0.4f)
                    )
                }
            }
        }
    }
}

/** 재생 컨트롤(재생/일시정지/다음/이전) — 픽셀 사각형을 쌓아 그립니다. */
enum class TransportIcon { PLAY, PAUSE, NEXT, PREV }

@Composable
fun TransportGlyph(
    icon: TransportIcon,
    color: Color,
    size: Dp = 22.dp,
    modifier: Modifier = Modifier
) {
    Canvas(modifier.size(size)) {
        drawTransport(icon, color)
    }
}

private fun DrawScope.drawTransport(icon: TransportIcon, color: Color) {
    val w = size.width
    val h = size.height
    val steps = 8
    val cell = h / steps
    when (icon) {
        TransportIcon.PLAY -> {
            val left = w * 0.26f
            val maxW = w * 0.50f
            for (i in 0 until steps) {
                val t = (i + 0.5f) / steps
                val ww = (maxW * (1f - abs(1f - 2f * t))).coerceAtLeast(cell * 0.6f)
                drawRect(color, Offset(left, i * cell), Size(ww, cell + 0.4f))
            }
        }

        TransportIcon.PAUSE -> {
            val bw = w * 0.17f
            val gap = w * 0.12f
            val top = h * 0.12f
            drawRect(color, Offset(w / 2f - gap / 2f - bw, top), Size(bw, h * 0.76f))
            drawRect(color, Offset(w / 2f + gap / 2f, top), Size(bw, h * 0.76f))
        }

        TransportIcon.NEXT, TransportIcon.PREV -> {
            val mirror = icon == TransportIcon.PREV
            val maxW = w * 0.44f
            val triLeft = if (mirror) w * 0.36f else w * 0.18f
            for (i in 0 until steps) {
                val t = (i + 0.5f) / steps
                val ww = (maxW * (1f - abs(1f - 2f * t))).coerceAtLeast(cell * 0.6f)
                val x = if (mirror) triLeft + (maxW - ww) else triLeft
                drawRect(color, Offset(x, i * cell), Size(ww, cell + 0.4f))
            }
            val barX = if (mirror) w * 0.14f else w * 0.70f
            drawRect(color, Offset(barX, h * 0.12f), Size(w * 0.12f, h * 0.76f))
        }
    }
}

// ─────────────────────────── 패널 / 버튼 ───────────────────────────

@Composable
fun PixelPanel(
    modifier: Modifier = Modifier,
    fill: Color = Palette.Panel,
    border: Color = Palette.Border,
    corner: Dp = 10.dp,
    content: @Composable BoxScope.() -> Unit
) {
    val shape = RoundedCornerShape(corner)
    Box(
        modifier
            .clip(shape)
            .background(fill)
            .border(1.dp, border, shape)
            .drawBehind {
                drawRect(
                    color = Color.White.copy(alpha = 0.05f),
                    topLeft = Offset(1f, 1.5f),
                    size = Size(size.width - 2f, 1f)
                )
                drawRect(
                    color = Color.Black.copy(alpha = 0.35f),
                    topLeft = Offset(1f, size.height - 2f),
                    size = Size(size.width - 2f, 1f)
                )
            },
        content = content
    )
}

/** 네온 테두리 박스(배지·강조 카드) */
@Composable
fun NeonBox(
    modifier: Modifier = Modifier,
    color: Color = Palette.Cyan,
    fill: Color = Palette.Bg,
    corner: Dp = 6.dp,
    content: @Composable BoxScope.() -> Unit
) {
    val shape = RoundedCornerShape(corner)
    Box(
        modifier
            .clip(shape)
            .background(fill)
            .border(1.5.dp, color, shape)
            .drawBehind { drawRect(color.copy(alpha = 0.10f)) },
        content = content
    )
}

/** 네모난 베벨 버튼 — 누르면 살짝 내려앉습니다. */
@Composable
fun BevelButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accent: Color = Palette.Purple,
    active: Boolean = false,
    corner: Dp = 8.dp,
    fill: Color = Palette.Panel2,
    content: @Composable BoxScope.() -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val haptic = LocalHapticFeedback.current
    val scale by animateFloatAsState(if (pressed) 0.94f else 1f, label = "btn-scale")
    val shape = RoundedCornerShape(corner)

    Box(
        modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(shape)
            .background(fill)
            .border(1.5.dp, if (active) accent else Palette.Border, shape)
            .drawBehind {
                drawRect(Color.White.copy(alpha = 0.06f), Offset(1f, 1f), Size(size.width - 2f, 2f))
                drawRect(Color.Black.copy(alpha = 0.45f), Offset(1f, size.height - 3f), Size(size.width - 2f, 2f))
                if (active) drawRect(accent.copy(alpha = 0.12f))
            }
            .clickable(interactionSource = interaction, indication = null) {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onClick()
            },
        contentAlignment = Alignment.Center,
        content = content
    )
}

/** 작은 태그(칩) */
@Composable
fun PixelChip(
    text: String,
    selected: Boolean = false,
    accent: Color = Palette.Cyan,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null
) {
    val shape = RoundedCornerShape(4.dp)
    val base = modifier
        .clip(shape)
        .background(if (selected) accent.copy(alpha = 0.16f) else Palette.Panel2)
        .border(1.dp, if (selected) accent else Palette.BorderDim, shape)
    val inner = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
    if (onClick != null) {
        Box(base.clickable { onClick() }.then(inner), contentAlignment = Alignment.Center) {
            Text(text, style = pixelStyle(13, if (selected) accent else Palette.TextDim))
        }
    } else {
        Box(base.then(inner), contentAlignment = Alignment.Center) {
            Text(text, style = pixelStyle(13, if (selected) accent else Palette.TextDim))
        }
    }
}

/** 픽셀 게이지 — 칸으로 나뉜 막대 */
@Composable
fun SegmentGauge(
    fraction: Float,
    modifier: Modifier = Modifier,
    segments: Int = 24,
    height: Dp = 6.dp,
    onColor: Color = Palette.Cyan,
    offColor: Color = Palette.Panel3
) {
    val filled = (fraction.coerceIn(0f, 1f) * segments).toInt()
    Row(
        modifier
            .fillMaxWidth()
            .height(height),
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        repeat(segments) { i ->
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .background(if (i < filled) onColor else offColor)
            )
        }
    }
}

@Composable
fun PixelDivider(color: Color = Palette.BorderDim, modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(color)
    )
}

@Composable
fun Screw(size: Dp = 10.dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        val r = this.size.minDimension / 2f
        drawCircle(Color(0xFF50506A), radius = r, center = center)
        drawCircle(Color(0xFF1A1A26), radius = r * 0.72f, center = center)
        drawRect(
            Color(0xFF0D0D15),
            topLeft = Offset(center.x - r * 0.55f, center.y - r * 0.11f),
            size = Size(r * 1.1f, r * 0.22f)
        )
        drawRect(
            Color(0xFF0D0D15),
            topLeft = Offset(center.x - r * 0.11f, center.y - r * 0.55f),
            size = Size(r * 0.22f, r * 1.1f)
        )
    }
}

/** 스캔라인(브라운관 질감) 오버레이 */
@Composable
fun Scanlines(modifier: Modifier = Modifier, alpha: Float = 0.07f, step: Float = 3f) {
    Canvas(modifier.fillMaxSize()) {
        var y = 0f
        while (y < size.height) {
            drawRect(Color.Black.copy(alpha = alpha), Offset(0f, y), Size(size.width, 1f))
            y += step
        }
    }
}

/** 깜빡이는 로딩 점 — 픽셀 로더 */
@Composable
fun LoadingDots(color: Color = Palette.Cyan, modifier: Modifier = Modifier) {
    val tick = remember { System.currentTimeMillis() / 260 }
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for (i in 0 until 3) {
            val on = ((tick + i) % 3L) == 0L
            Box(
                Modifier
                    .size(5.dp)
                    .background(color.copy(alpha = if (on) 1f else 0.28f))
            )
        }
    }
}

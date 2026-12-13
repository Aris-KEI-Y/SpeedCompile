package com.watch.speedcompile

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.ui.layout.ParentDataModifier
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import kotlin.math.abs
import kotlin.math.sqrt

/* ==========================================================================
   M3 Expressive（Google 官方规范）落地：
   - 色彩：M3 深色 tonal 方案，surface-container 五级 + tertiary 强调色
   - 形状：corner radius tokens（4 / 8 / 12 / 20 / 32 / full）
   - 运动：官方 motion-physics spring token（spatial 0.6,800 / effects 1,1600）
   - 组件：filter chip（选中带勾）、tonal 按钮（press 形状 morph + 状态层）
   ========================================================================== */

object Wc {
    // surface 五级（M3: surfaceContainerLowest → Highest）
    val bg = Color(0xFF0A0C11)
    val surfaceContainerLowest = Color(0xFF08090D)
    val surfaceContainerLow = Color(0xFF12141C)
    val surfaceContainer = Color(0xFF171A23)
    val surfaceContainerHigh = Color(0xFF20242F)
    val surfaceContainerHighest = Color(0xFF2A2F3B)

    // 兼容旧调用名
    val surfaceLow get() = surfaceContainerLow
    val surfaceHigh get() = surfaceContainerHigh

    val onSurface = Color(0xFFE6E8F0)
    val onSurfaceVariant = Color(0xFFA9AFBD)
    val outline = Color(0xFF474D5B)
    val outlineVariant = Color(0xFF2C313C)

    // primary（蓝）
    val primary = Color(0xFFAFC8FF)
    val onPrimary = Color(0xFF0A2140)
    val primaryContainer = Color(0xFF2C3B57)
    val onPrimaryContainer = Color(0xFFD7E2FF)

    // secondary（中性偏蓝灰，用于列表选中）
    val secondaryContainer = Color(0xFF313A4E)
    val onSecondaryContainer = Color(0xFFD9E1F5)

    // tertiary（暖橙，M3E 强调第三色）
    val tertiary = Color(0xFFF3C58C)
    val onTertiary = Color(0xFF2B1B00)
    val tertiaryContainer = Color(0xFF4A3524)
    val onTertiaryContainer = Color(0xFFFFE2C2)

    // 语义色
    val ok = Color(0xFF8FDCA8)
    val warn = Color(0xFFF3C58C)
    val err = Color(0xFFFFB4AB)
    val info = Color(0xFFA9D8F2)
}

object Ws {
    val xs = RoundedCornerShape(4.dp)
    val small = RoundedCornerShape(8.dp)
    val medium = RoundedCornerShape(12.dp)
    val large = RoundedCornerShape(20.dp)
    val xl = RoundedCornerShape(32.dp)
    val full = RoundedCornerShape(percent = 50)
}

/* ---------- 官方 motion token：expressive spatial / effects ---------- */
private fun <T> spatialFast() = spring<T>(dampingRatio = 0.6f, stiffness = 800f)
private fun <T> spatialDefault() = spring<T>(dampingRatio = 0.8f, stiffness = 380f)
private fun <T> effectsDefault() = spring<T>(dampingRatio = 1f, stiffness = 1600f)
private fun <T> effectsFast() = spring<T>(dampingRatio = 1f, stiffness = 3800f)

/* ---------------- 基础文本（带字距，M3 类型标度） ---------------- */
@Composable
fun WText(
    text: String,
    size: Float = 11f,
    color: Color = Wc.onSurface,
    weight: FontWeight = FontWeight.Normal,
    maxLines: Int = 1,
    mono: Boolean = false,
    align: TextAlign = TextAlign.Unspecified,
    tracking: Float = 0f,
    modifier: Modifier = Modifier
) {
    BasicText(
        text = text,
        modifier = modifier,
        style = TextStyle(
            color = color,
            fontSize = size.sp,
            fontWeight = weight,
            fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default,
            textAlign = align,
            letterSpacing = tracking.sp,
            lineHeight = (size * 1.24f).sp
        ),
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
        softWrap = maxLines > 1
    )
}

/* ---------------- 胶囊按钮 / filter chip ---------------- */
@Composable
fun WPill(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    selected: Boolean = false,
    container: Color = Wc.surfaceContainerHigh,
    content: Color = Wc.onSurface,
    height: Dp = 26.dp,
    fontSize: Float = 10f,
    weight: FontWeight = FontWeight.Medium,
    fill: Boolean = false,
    gradient: Boolean = false,
    check: Boolean = false,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val active = pressed && enabled

    // spatial fast：按下缩一下，松手回弹（overshoot）
    val scale by animateFloatAsState(
        targetValue = if (active) 0.94f else 1f,
        animationSpec = spatialFast(),
        label = "pillScale"
    )
    // shape morph：按下时圆角从 full 收到小圆角，松手弹回
    val radius by animateDpAsState(
        targetValue = if (active) (height / 2 - height * 0.18f) else height / 2,
        animationSpec = spatialFast(),
        label = "pillMorph"
    )
    val shape = RoundedCornerShape(radius)

    val base = when {
        !enabled -> container.copy(alpha = 0.45f)
        selected -> Wc.primaryContainer
        else -> container
    }
    val fg = when {
        !enabled -> content.copy(alpha = 0.45f)
        selected -> Wc.onPrimaryContainer
        else -> content
    }
    // 状态层（M3 state layer：按下叠 12% 前景色）
    val bg by animateColorAsState(
        targetValue = if (active) lerp(base, fg, 0.12f) else base,
        animationSpec = effectsFast(),
        label = "pillBg"
    )
    val borderAlpha by animateFloatAsState(if (selected) 1f else 0f, effectsDefault(), label = "pillBorder")
    val brush = if (gradient) Brush.verticalGradient(
        listOf(lerp(bg, fg, 0.07f), bg)
    ) else null

    Box(
        modifier = modifier
            .height(height)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(shape)
            .then(if (brush != null) Modifier.background(brush) else Modifier.background(bg))
            .then(
                if (borderAlpha > 0.01f)
                    Modifier.border(1.dp, Wc.primary.copy(alpha = 0.55f * borderAlpha), shape)
                else Modifier
            )
            .clickable(interactionSource = interaction, indication = null, enabled = enabled) { onClick() },
        contentAlignment = if (leading != null) Alignment.CenterStart else Alignment.Center
    ) {
        if (leading == null) {
            Row(
                modifier = Modifier.padding(horizontal = if (fill) 6.dp else 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                if (check && selected) {
                    CheckGlyph(fg, 8.dp)
                    Spacer(Modifier.width(3.dp))
                }
                WText(text, size = fontSize, color = fg, weight = weight, maxLines = 1)
                if (trailing != null) {
                    Spacer(Modifier.width(4.dp))
                    trailing()
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                leading()
                Spacer(Modifier.width(7.dp))
                WText(text, size = fontSize, color = fg, weight = weight, maxLines = 1,
                    modifier = Modifier.weight(1f, fill = false))
                if (trailing != null) {
                    Spacer(Modifier.width(4.dp))
                    trailing()
                }
            }
        }
    }
}

/* 播放 / 停止 图标（自绘，不引 material-icons） */
@Composable
fun PlayGlyph(color: Color, size: Dp = 12.dp) {
    Canvas(Modifier.size(size)) {
        val p = Path()
        p.moveTo(this.size.width * 0.26f, this.size.height * 0.14f)
        p.lineTo(this.size.width * 0.26f, this.size.height * 0.86f)
        p.lineTo(this.size.width * 0.86f, this.size.height * 0.5f)
        p.close()
        drawPath(p, color)
    }
}

@Composable
fun StopGlyph(color: Color, size: Dp = 12.dp) {
    Canvas(Modifier.size(size)) {
        val s = this.size.width * 0.58f
        drawRoundRect(
            color = color,
            topLeft = Offset((this.size.width - s) / 2f, (this.size.height - s) / 2f),
            size = androidx.compose.ui.geometry.Size(s, s),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(2.5.dp.toPx())
        )
    }
}

/* 勾 */
@Composable
fun CheckGlyph(color: Color, size: Dp = 9.dp) {
    Canvas(Modifier.size(size)) {
        val p = Path()
        p.moveTo(this.size.width * 0.12f, this.size.height * 0.52f)
        p.lineTo(this.size.width * 0.38f, this.size.height * 0.78f)
        p.lineTo(this.size.width * 0.88f, this.size.height * 0.22f)
        drawPath(
            p, color = color,
            style = Stroke(width = this.size.width * 0.16f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}

/* 排序下拉箭头（随状态做轻微旋转） */
@Composable
fun CaretGlyph(color: Color, recent: Boolean, size: Dp = 7.dp) {
    val rot by animateFloatAsState(if (recent) 180f else 0f, spatialDefault(), label = "caret")
    Canvas(Modifier.size(size).graphicsLayer { rotationZ = rot }) {
        val p = Path()
        p.moveTo(this.size.width * 0.12f, this.size.height * 0.34f)
        p.lineTo(this.size.width * 0.5f, this.size.height * 0.72f)
        p.lineTo(this.size.width * 0.88f, this.size.height * 0.34f)
        drawPath(
            p, color = color,
            style = Stroke(width = this.size.width * 0.18f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}

/* 三道杠图标（参考截图底部的菜单图标，等比缩小 5%） */
@Composable
fun TriBarsGlyph(color: Color, width: Dp = 10.5.dp, height: Dp = 9.5.dp) {
    Canvas(Modifier.size(width, height)) {
        val t = size.width * 0.155f
        val gap = ((size.height - t * 3f) / 2f).coerceAtLeast(0.6f)
        var y = t / 2f
        repeat(3) {
            drawLine(
                color = color,
                start = Offset(0f, y),
                end = Offset(size.width, y),
                strokeWidth = t,
                cap = StrokeCap.Round
            )
            y += t + gap
        }
    }
}

/* 纯图标胶囊按钮（M3 icon button + 按压状态层 + shape morph） */
@Composable
fun WIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    container: Color = Wc.primaryContainer,
    content: Color = Wc.onPrimaryContainer,
    width: Dp = 88.dp,
    height: Dp = 34.dp,
    enabled: Boolean = true,
    icon: @Composable () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val active = pressed && enabled
    val scale by animateFloatAsState(if (active) 0.93f else 1f, spatialFast(), label = "ibScale")
    val radius by animateDpAsState(
        targetValue = if (active) height * 0.34f else height / 2f,
        animationSpec = spatialFast(), label = "ibMorph"
    )
    val bg by animateColorAsState(
        targetValue = if (active) lerp(container, content, 0.14f) else container,
        animationSpec = effectsFast(), label = "ibBg"
    )
    Box(
        modifier = modifier
            .height(height)
            .width(width)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(RoundedCornerShape(radius))
            .background(bg)
            .then(if (!enabled) Modifier.graphicsLayer { alpha = 0.5f } else Modifier)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Box(contentAlignment = Alignment.Center) { icon() }
    }
}

/* ---------------- 状态行（M3 状态点 + 文本） ---------------- */
@Composable
fun StatusLine(text: String, tone: Color) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Canvas(Modifier.size(5.dp)) {
            drawCircle(tone.copy(alpha = 0.25f), radius = this.size.minDimension / 2f)
            drawCircle(tone, radius = this.size.minDimension * 0.28f)
        }
        Spacer(Modifier.width(5.dp))
        WText(text, size = 8.5f, color = tone, maxLines = 1)
    }
}

/* ---------------- 方块容器 ---------------- */
@Composable
fun WSection(pad: Dp, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = pad), content = content)
}

/* 背景：M3E tonal surface（上浅下深，制造轻微 2.5D 层次） */
fun Modifier.watchSurface(): Modifier = this.background(
    Brush.verticalGradient(
        0f to Wc.surfaceContainer,
        0.55f to lerp(Wc.surfaceContainer, Wc.bg, 0.55f),
        1f to Wc.bg
    )
)

/* ---------------- 圆屏按弦长自动留白 ---------------- */
private class FlexParentData : ParentDataModifier {
    override fun Density.modifyParentData(parentData: Any?): Any = true
}

fun Modifier.watchFlex(): Modifier = this.then(FlexParentData())

private fun chordHalfWidth(w: Int, h: Int, top: Int, height: Int): Float {
    val r = minOf(w, h) / 2f
    val cy = h / 2f
    val d = maxOf(abs(top - cy), abs(top + height - cy))
    val inner = r * r - d * d
    return if (inner <= 0f) 0f else sqrt(inner)
}

@Composable
fun WatchColumn(
    modifier: Modifier = Modifier,
    verticalPadding: Dp = 0.dp,
    content: @Composable () -> Unit
) {
    val cached = remember { mutableStateOf(IntArray(0)) }
    Layout(content = content, modifier = modifier, measurePolicy = MeasurePolicy { measurables, c ->
        val w = c.maxWidth
        val h = c.maxHeight
        val padPx = verticalPadding.roundToPx().coerceAtLeast(0)
        val avail = (h - padPx * 2).coerceAtLeast(1)
        val n = measurables.size
        val isFlex = BooleanArray(n) { measurables[it].parentData == true }
        val last = cached.value

        fun bandInset(top: Int, ph: Int): Int =
            (w / 2f - chordHalfWidth(w, h, top, maxOf(ph, 1))).toInt().coerceAtLeast(0)

        val est = IntArray(n) { -1 }
        var estY = padPx
        measurables.forEachIndexed { i, m ->
            if (!isFlex[i]) {
                val known = if (i < last.size) last[i] else 0
                val fallback = try {
                    m.maxIntrinsicHeight(maxOf(w - 2 * bandInset(estY, 1), 1))
                } catch (_: Throwable) { 0 }
                est[i] = if (known > 0) known else if (fallback > 0) fallback else 1
                estY += est[i]
            }
        }
        var fixedSum = 0
        for (i in 0 until n) if (!isFlex[i]) fixedSum += est[i]
        val estFlexH = (avail - fixedSum).coerceAtLeast(0)

        val placeables = arrayOfNulls<Placeable>(n)
        val realH = IntArray(n) { 0 }
        var y = padPx
        measurables.forEachIndexed { i, m ->
            if (isFlex[i]) {
                y += estFlexH
            } else {
                val inset = bandInset(y, est[i])
                val p = m.measure(Constraints(maxWidth = (w - inset * 2).coerceAtLeast(1), maxHeight = avail))
                placeables[i] = p
                realH[i] = p.height
                y += p.height
            }
        }
        val realFixedSum = realH.filter { it > 0 }.sum()
        val realFlexH = (avail - realFixedSum).coerceAtLeast(0)
        var realFlexTop = padPx
        for (i in 0 until n) {
            if (isFlex[i]) {
                realFlexTop = padPx + (0 until i).sumOf { realH[it] }
                break
            }
        }
        measurables.forEachIndexed { i, m ->
            if (isFlex[i]) {
                val inset = bandInset(realFlexTop, realFlexH)
                placeables[i] = m.measure(Constraints.fixed((w - inset * 2).coerceAtLeast(1), realFlexH))
            }
        }

        layout(w, h) {
            var top = padPx
            placeables.forEachIndexed { i, p ->
                if (p != null) {
                    if (isFlex[i]) {
                        p.place((w - p.width) / 2, realFlexTop)
                        top = realFlexTop + realFlexH
                    } else {
                        p.place((w - p.width) / 2, top)
                        top += p.height
                    }
                }
            }
        }.also {
            if (last.size != n || (0 until n).any { last.getOrElse(it) { 0 } != realH[it] }) {
                cached.value = realH.copyOf()
            }
        }
    })
}

/* ---------------- 勾选圆点（M3 checkbox，自绘） ---------------- */
@Composable
fun CheckDot(checked: Boolean, size: Dp = 15.dp) {
    // spring 会过冲，作为颜色 alpha / 半径系数使用前必须夹到 0..1
    val fillRaw by animateFloatAsState(if (checked) 1f else 0f, spatialFast(), label = "dotFill")
    val markRaw by animateFloatAsState(if (checked) 1f else 0f, effectsDefault(), label = "dotMark")
    val fill = fillRaw.coerceIn(0f, 1f)
    val mark = markRaw.coerceIn(0f, 1f)
    val outlineColor = lerp(Wc.outline, Wc.primary, fill)
    Canvas(Modifier.size(size)) {
        val r = this.size.minDimension / 2f
        drawCircle(color = outlineColor, radius = r - 0.7.dp.toPx(), style = Stroke(width = 1.2.dp.toPx()))
        if (fill > 0.02f) {
            drawCircle(color = Wc.primary.copy(alpha = fill), radius = (r - 0.7.dp.toPx()) * fill)
        }
        if (mark > 0.05f) {
            val p = Path()
            p.moveTo(this.size.width * 0.26f, this.size.height * 0.52f)
            p.lineTo(this.size.width * 0.44f, this.size.height * 0.70f)
            p.lineTo(this.size.width * 0.76f, this.size.height * 0.32f)
            drawPath(
                p, color = Wc.onPrimary.copy(alpha = mark),
                style = Stroke(width = 1.7.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
        }
    }
}

/* ---------------- 应用行（M3 list item） ---------------- */
@Composable
fun AppRow(
    label: String,
    pkg: String,
    checked: Boolean,
    pinned: Boolean,
    dateText: String?,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val target = when {
        pressed -> Wc.surfaceContainerHigh
        checked -> lerp(Wc.surfaceContainer, Wc.primaryContainer, 0.62f)
        else -> Color.Transparent
    }
    val bg by animateColorAsState(target, effectsDefault(), label = "rowBg")
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(40.dp)
            .clip(Ws.medium)
            .background(bg)
            .clickable(interactionSource = interaction, indication = null) { onClick() }
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CheckDot(checked)
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (pinned) {
                    WText("跳过", size = 7.5f, color = Wc.onTertiaryContainer, weight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(Ws.xs)
                            .background(Wc.tertiaryContainer)
                            .padding(horizontal = 3.dp, vertical = 1.dp))
                    Spacer(Modifier.width(4.dp))
                }
                WText(
                    label, size = 11f, color = Wc.onSurface, weight = FontWeight.Medium,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (dateText != null) {
                    Spacer(Modifier.width(4.dp))
                    WText(dateText, size = 8f, color = Wc.onSurfaceVariant)
                }
            }
            WText(pkg, size = 8f, color = Wc.onSurfaceVariant, maxLines = 1)
        }
    }
}

/* ---------------- 日志面板 ---------------- */
@Composable
fun LogPanel(text: String, state: ScrollState, modifier: Modifier = Modifier, plain: Boolean = false) {
    Box(
        modifier
            .fillMaxWidth()
            .clip(Ws.large)
            .background(if (plain) Wc.surfaceContainerLowest.copy(alpha = 0.45f) else Wc.surfaceContainerLowest)
            .then(if (plain) Modifier else Modifier.border(1.dp, Wc.outlineVariant, Ws.large))
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(state)
                .padding(horizontal = 8.dp, vertical = 6.dp)
        ) {
            WText(text, size = 8f, color = Wc.info, mono = true, maxLines = 1000)
        }
    }
    LaunchedEffect(text) {
        if (state.maxValue > 0) state.scrollTo(state.maxValue)
    }
}

/* ---------------- 首次按下回调（用于表冠路由，不消费事件） ---------------- */
fun Modifier.onFirstPress(cb: () -> Unit): Modifier = this.pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            val e = awaitPointerEvent(PointerEventPass.Initial)
            if (e.type == PointerEventType.Press) cb()
        }
    }
}

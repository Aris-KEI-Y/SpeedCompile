@file:OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalMaterial3ExpressiveApi::class
)

package com.watch.speedcompile

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.ui.layout.ParentDataModifier
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

/* ==========================================================================
   Material 3 Expressive 主题层
   - MaterialExpressiveTheme + MotionScheme.expressive()
   - 颜色 / 字体 / 形状全部取自官方主题角色，不再自造数值
   - Wc / Ws 是主题角色的读写镜像，方便 Canvas 等非 composition 位置取色
   ========================================================================== */

/** 官方只提供 expressiveLightColorScheme，深色按同一色调族对齐 M3 深色规范 */
private val ExpressiveDarkScheme: ColorScheme = darkColorScheme(
    primary = Color(0xFFAAC7FF),
    onPrimary = Color(0xFF0A305F),
    primaryContainer = Color(0xFF284777),
    onPrimaryContainer = Color(0xFFD6E3FF),
    inversePrimary = Color(0xFF2E5C9A),
    secondary = Color(0xFFBEC6DC),
    onSecondary = Color(0xFF283141),
    secondaryContainer = Color(0xFF3E4759),
    onSecondaryContainer = Color(0xFFDAE2F9),
    tertiary = Color(0xFFFFD8A8),
    onTertiary = Color(0xFF442B00),
    tertiaryContainer = Color(0xFF624000),
    onTertiaryContainer = Color(0xFFFFDEA6),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF0B0E13),
    onBackground = Color(0xFFE2E2E9),
    surface = Color(0xFF0B0E13),
    onSurface = Color(0xFFE2E2E9),
    surfaceVariant = Color(0xFF44474F),
    onSurfaceVariant = Color(0xFFC4C6D0),
    surfaceTint = Color(0xFFAAC7FF),
    inverseSurface = Color(0xFFE2E2E9),
    inverseOnSurface = Color(0xFF2F3036),
    outline = Color(0xFF8E9099),
    outlineVariant = Color(0xFF44474F),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFF37393F),
    surfaceDim = Color(0xFF0B0E13),
    surfaceContainerLowest = Color(0xFF060810),
    surfaceContainerLow = Color(0xFF13161D),
    surfaceContainer = Color(0xFF171A21),
    surfaceContainerHigh = Color(0xFF1E2129),
    surfaceContainerHighest = Color(0xFF282A32)
)

/** M3E 形状 8 档 */
private val ExpressiveShapes: Shapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    largeIncreased = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
    extraLargeIncreased = RoundedCornerShape(32.dp),
    extraExtraLarge = RoundedCornerShape(48.dp)
)

@Composable
fun WcTheme(content: @Composable () -> Unit) {
    MaterialExpressiveTheme(
        colorScheme = ExpressiveDarkScheme,
        motionScheme = MotionScheme.expressive(),
        shapes = ExpressiveShapes,
        content = {
            Wc.bind(MaterialTheme.colorScheme)
            Ws.bind(MaterialTheme.shapes)
            content()
        }
    )
}

/* 界面样式：false = M3E 主题驱动，true = 1.2-boot-v2 手写 token 样式 */
object Style {
    var legacy by mutableStateOf(false)
    /** OLED 纯黑主题：开启后页面背景统一为纯黑 */
    var oled by mutableStateOf(false)
}

/** 点击震动回调：由 MainActivity 注入（幅度档位 + 系统触感开关都在这边判定） */
val LocalTapFeedback = staticCompositionLocalOf<() -> Unit> { {} }

/** 带震动反馈的 clickable：所有可点控件统一走这里 */
@Composable
fun Modifier.wClickable(
    interaction: MutableInteractionSource? = null,
    enabled: Boolean = true,
    role: Role? = null,
    ripple: Boolean = true,
    onClick: () -> Unit
): Modifier {
    val fb = LocalTapFeedback.current
    val click: () -> Unit = { fb(); onClick() }
    return if (interaction == null) {
        this.clickable(enabled = enabled, role = role, onClick = click)
    } else {
        this.clickable(
            interactionSource = interaction,
            indication = if (ripple) LocalIndication.current else null,
            enabled = enabled,
            role = role,
            onClick = click
        )
    }
}

/** 点击回弹：按下缩到 0.94，松开用过冲弹簧弹回 1 */
@Composable
fun Modifier.pressBounce(interaction: MutableInteractionSource): Modifier {
    val pressed by interaction.collectIsPressedAsState()
    val s by animateFloatAsState(
        targetValue = if (pressed) 0.94f else 1f,
        animationSpec = spring(dampingRatio = 0.42f, stiffness = 650f),
        label = "pressBounce"
    )
    return this.graphicsLayer { scaleX = s; scaleY = s }
}

/** 1.2-boot-v2 手写深色调色板（经典样式下 Wc 取值走这里） */
private object LegacyC {
    val bg = Color(0xFF0A0C11)
    val surfaceContainerLowest = Color(0xFF08090D)
    val surfaceContainerLow = Color(0xFF12141C)
    val surfaceContainer = Color(0xFF171A23)
    val surfaceContainerHigh = Color(0xFF20242F)
    val surfaceContainerHighest = Color(0xFF2A2F3B)
    val onSurface = Color(0xFFE6E8F0)
    val onSurfaceVariant = Color(0xFFA9AFBD)
    val outline = Color(0xFF474D5B)
    val outlineVariant = Color(0xFF2C313C)
    val primary = Color(0xFFAFC8FF)
    val onPrimary = Color(0xFF0A2140)
    val primaryContainer = Color(0xFF2C3B57)
    val onPrimaryContainer = Color(0xFFD7E2FF)
    val secondary = Color(0xFFBEC6DC)
    val onSecondary = Color(0xFF283141)
    val secondaryContainer = Color(0xFF313A4E)
    val onSecondaryContainer = Color(0xFFD9E1F5)
    val tertiary = Color(0xFFF3C58C)
    val onTertiary = Color(0xFF2B1B00)
    val tertiaryContainer = Color(0xFF4A3524)
    val onTertiaryContainer = Color(0xFFFFE2C2)
    val error = Color(0xFFFFB4AB)
    val onError = Color(0xFF690005)
    val errorContainer = Color(0xFF6E1F1B)
    val onErrorContainer = Color(0xFFFFDAD6)
    val inverseSurface = Color(0xFFE6E8F0)
    val inverseOnSurface = Color(0xFF171A23)
    val scrim = Color(0xFF000000)
    val ok = Color(0xFF8FDCA8)
    val warn = Color(0xFFF3C58C)
    val err = Color(0xFFFFB4AB)
    val info = Color(0xFFA9D8F2)
}

/** 主题色彩镜像：M3E 模式取自 MaterialTheme.colorScheme；经典模式取 1.2-boot-v2 调色板 */
object Wc {
    internal var cs by mutableStateOf(ExpressiveDarkScheme)
    internal fun bind(c: ColorScheme) { if (c !== cs) cs = c }

    val bg get() = if (Style.oled) Color.Black else if (Style.legacy) LegacyC.bg else cs.surface
    val surfaceContainerLowest get() = if (Style.legacy) LegacyC.surfaceContainerLowest else cs.surfaceContainerLowest
    val surfaceContainerLow get() = if (Style.legacy) LegacyC.surfaceContainerLow else cs.surfaceContainerLow
    val surfaceContainer get() = if (Style.legacy) LegacyC.surfaceContainer else cs.surfaceContainer
    val surfaceContainerHigh get() = if (Style.legacy) LegacyC.surfaceContainerHigh else cs.surfaceContainerHigh
    val surfaceContainerHighest get() = if (Style.legacy) LegacyC.surfaceContainerHighest else cs.surfaceContainerHighest
    val surfaceLow get() = if (Style.legacy) LegacyC.surfaceContainerLow else cs.surfaceContainerLow
    val surfaceHigh get() = if (Style.legacy) LegacyC.surfaceContainerHigh else cs.surfaceContainerHigh
    val surfaceLowest get() = if (Style.legacy) LegacyC.surfaceContainerLowest else cs.surfaceContainerLowest

    val onSurface get() = if (Style.legacy) LegacyC.onSurface else cs.onSurface
    val onSurfaceVariant get() = if (Style.legacy) LegacyC.onSurfaceVariant else cs.onSurfaceVariant
    val outline get() = if (Style.legacy) LegacyC.outline else cs.outline
    val outlineVariant get() = if (Style.legacy) LegacyC.outlineVariant else cs.outlineVariant

    val primary get() = if (Style.legacy) LegacyC.primary else cs.primary
    val onPrimary get() = if (Style.legacy) LegacyC.onPrimary else cs.onPrimary
    val primaryContainer get() = if (Style.legacy) LegacyC.primaryContainer else cs.primaryContainer
    val onPrimaryContainer get() = if (Style.legacy) LegacyC.onPrimaryContainer else cs.onPrimaryContainer

    val secondary get() = if (Style.legacy) LegacyC.secondary else cs.secondary
    val onSecondary get() = if (Style.legacy) LegacyC.onSecondary else cs.onSecondary
    val secondaryContainer get() = if (Style.legacy) LegacyC.secondaryContainer else cs.secondaryContainer
    val onSecondaryContainer get() = if (Style.legacy) LegacyC.onSecondaryContainer else cs.onSecondaryContainer

    val tertiary get() = if (Style.legacy) LegacyC.tertiary else cs.tertiary
    val onTertiary get() = if (Style.legacy) LegacyC.onTertiary else cs.onTertiary
    val tertiaryContainer get() = if (Style.legacy) LegacyC.tertiaryContainer else cs.tertiaryContainer
    val onTertiaryContainer get() = if (Style.legacy) LegacyC.onTertiaryContainer else cs.onTertiaryContainer

    val error get() = if (Style.legacy) LegacyC.error else cs.error
    val onError get() = if (Style.legacy) LegacyC.onError else cs.onError
    val errorContainer get() = if (Style.legacy) LegacyC.errorContainer else cs.errorContainer
    val onErrorContainer get() = if (Style.legacy) LegacyC.onErrorContainer else cs.onErrorContainer

    val inverseSurface get() = if (Style.legacy) LegacyC.inverseSurface else cs.inverseSurface
    val inverseOnSurface get() = if (Style.legacy) LegacyC.inverseOnSurface else cs.inverseOnSurface
    val scrim get() = if (Style.legacy) LegacyC.scrim else cs.scrim

    // 语义色：M3 没有 success 角色，这里留一个与主题同族的绿
    val ok get() = if (Style.legacy) LegacyC.ok else Color(0xFF9BD9A8)
    val warn get() = if (Style.legacy) LegacyC.warn else cs.tertiary
    val err get() = if (Style.legacy) LegacyC.err else cs.error
    val info get() = if (Style.legacy) LegacyC.info else cs.primary
}

/** 主题形状镜像 */
object Ws {
    internal var sh by mutableStateOf(ExpressiveShapes)
    internal fun bind(s: Shapes) { if (s !== sh) sh = s }

    val xs get() = sh.extraSmall
    val small get() = sh.small
    val medium get() = sh.medium
    val large get() = sh.large
    val largeIncreased get() = sh.largeIncreased
    val xl get() = sh.extraLarge
    val xlIncreased get() = sh.extraLargeIncreased
    val xxl get() = sh.extraExtraLarge
    val full: Shape = RoundedCornerShape(percent = 50)
}

/* ---------------- 类型标度：字号 → 官方 typography 令牌 ---------------- */
@Composable
private fun typeFor(size: Float) = when {
    size <= 11f -> MaterialTheme.typography.labelSmall
    size <= 12f -> MaterialTheme.typography.labelMedium
    size <= 13f -> MaterialTheme.typography.bodyMedium
    size <= 14f -> MaterialTheme.typography.titleSmall
    size <= 16f -> MaterialTheme.typography.bodyLarge
    else -> MaterialTheme.typography.titleMedium
}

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
    if (Style.legacy) {
        val realSize = if (size < 11f) 11f else size
        BasicText(
            text = text,
            modifier = modifier,
            style = TextStyle(
                color = color,
                fontSize = realSize.sp,
                fontWeight = weight,
                fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default,
                textAlign = align,
                letterSpacing = (if (tracking != 0f) tracking else legacyTrackFor(realSize)).sp,
                lineHeight = (realSize * 1.32f).sp
            ),
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
            softWrap = maxLines > 1
        )
        return
    }
    val base = typeFor(size)
    Text(
        text = text,
        modifier = modifier,
        style = base.copy(
            color = color,
            fontWeight = weight,
            fontFamily = if (mono) FontFamily.Monospace else base.fontFamily,
            textAlign = align,
            letterSpacing = if (tracking != 0f) tracking.sp else base.letterSpacing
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
    height: Dp = 32.dp,
    fontSize: Float = 11f,
    weight: FontWeight = FontWeight.Medium,
    fill: Boolean = false,
    gradient: Boolean = false,
    check: Boolean = false,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null
) {
    if (Style.legacy) {
        LegacyPill(text, onClick, modifier, enabled, selected, container, content, height, fontSize, weight, fill, gradient, check, leading, trailing)
        return
    }
    val fb = LocalTapFeedback.current
    if (check) {
        FilterChip(
            selected = selected,
            onClick = { fb(); onClick() },
            enabled = enabled,
            label = { WText(text, size = fontSize, weight = weight, maxLines = 1) },
            leadingIcon = if (selected) ({ CheckGlyph(Wc.onSecondaryContainer, 12.dp) }) else leading,
            trailingIcon = trailing,
            modifier = modifier.height(height),
            colors = FilterChipDefaults.filterChipColors(
                labelColor = Wc.onSurfaceVariant,
                selectedContainerColor = Wc.secondaryContainer,
                selectedLabelColor = Wc.onSecondaryContainer
            )
        )
        return
    }

    val colors = if (gradient || fill) {
        ButtonDefaults.buttonColors(
            containerColor = container,
            contentColor = content
        )
    } else {
        ButtonDefaults.filledTonalButtonColors(
            containerColor = container,
            contentColor = content
        )
    }

    Button(
        onClick = { fb(); onClick() },
        enabled = enabled,
        modifier = modifier.height(height),
        shape = Ws.full,
        colors = colors,
        contentPadding = PaddingValues(
            start = if (leading != null) 12.dp else 16.dp,
            end = if (trailing != null) 12.dp else 16.dp
        )
    ) {
        if (leading != null) {
            leading()
            Spacer(Modifier.width(6.dp))
        }
        WText(text, size = fontSize, color = content, weight = weight, maxLines = 1)
        if (trailing != null) {
            Spacer(Modifier.width(4.dp))
            trailing()
        }
    }
}

/* 1.2-boot-v2 经典样式的胶囊按钮：自绘背景 + 弹簧按压形变 */
@Composable
private fun LegacyPill(
    text: String, onClick: () -> Unit, modifier: Modifier, enabled: Boolean, selected: Boolean,
    container: Color, content: Color, height: Dp, fontSize: Float, weight: FontWeight,
    fill: Boolean, gradient: Boolean, check: Boolean,
    leading: (@Composable () -> Unit)?, trailing: (@Composable () -> Unit)?
) {
    val fb = LocalTapFeedback.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val corner by animateDpAsState(
        targetValue = if (pressed) 10.dp else height / 2,
        animationSpec = spring(0.8f, 380f), label = "pillCorner"
    )
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.94f else 1f,
        animationSpec = spring(0.8f, 420f), label = "pillScale"
    )
    val bg by animateColorAsState(
        targetValue = when {
            !enabled -> Wc.surfaceContainerHigh.copy(alpha = 0.5f)
            check && selected -> Wc.secondaryContainer
            else -> container
        },
        animationSpec = spring(0.8f, 380f), label = "pillBg"
    )
    val fg = when {
        !enabled -> Wc.onSurfaceVariant.copy(alpha = 0.5f)
        check -> if (selected) Wc.onSecondaryContainer else Wc.onSurfaceVariant
        else -> content
    }
    val shape = RoundedCornerShape(corner)
    Row(
        modifier = modifier
            .height(height)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(shape)
            .background(bg)
            .then(if (fill && !check && !gradient) Modifier.border(1.dp, Wc.outline, shape) else Modifier)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled) { fb(); onClick() }
            .padding(horizontal = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        if (check) {
            CheckDot(selected, 13.dp)
            Spacer(Modifier.width(3.dp))
        }
        if (leading != null) {
            leading()
            Spacer(Modifier.width(4.dp))
        }
        WText(text, size = fontSize, color = fg, weight = weight, maxLines = 1)
        if (trailing != null) {
            Spacer(Modifier.width(3.dp))
            trailing()
        }
    }
}

private fun legacyTrackFor(size: Float): Float = when {
    size <= 11f -> 0.04f
    size <= 13f -> 0.015f
    else -> 0f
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
            size = Size(s, s),
            cornerRadius = CornerRadius(2.5.dp.toPx())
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

/* 叉 */
@Composable
fun CrossGlyph(color: Color, size: Dp = 10.dp) {
    Canvas(Modifier.size(size)) {
        val t = this.size.width * 0.16f
        drawLine(color, Offset(this.size.width * 0.2f, this.size.height * 0.2f),
            Offset(this.size.width * 0.8f, this.size.height * 0.8f), strokeWidth = t, cap = StrokeCap.Round)
        drawLine(color, Offset(this.size.width * 0.8f, this.size.height * 0.2f),
            Offset(this.size.width * 0.2f, this.size.height * 0.8f), strokeWidth = t, cap = StrokeCap.Round)
    }
}

/* M3E 波浪不定进度条（官方 LinearWavyProgressIndicator）；完成后 morph 成对勾 */
@Composable
fun WMorphProgress(done: Boolean, width: Dp = 150.dp, height: Dp = 28.dp) {
    if (Style.legacy) {
        val check by animateFloatAsState(
            targetValue = if (done) 1f else 0f,
            animationSpec = spring(0.8f, 380f),
            label = "wpCheckL"
        )
        val wave = rememberInfiniteTransition(label = "waveL")
        val phase by wave.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing), RepeatMode.Restart),
            label = "wavePhase"
        )
        Box(Modifier.size(width, height), contentAlignment = Alignment.Center) {
            if (check < 0.55f) {
                Canvas(Modifier.width(width * 0.92f).height(16.dp)) {
                    val cy = this.size.height / 2f
                    val amp = 3.dp.toPx()
                    val wl = 20.dp.toPx()
                    val stroke = 4.dp.toPx()
                    drawLine(
                        Wc.secondaryContainer, Offset(0f, cy), Offset(this.size.width, cy),
                        strokeWidth = stroke, cap = StrokeCap.Round
                    )
                    val p = Path()
                    val tw = this.size.width
                    var x = 0f
                    var first = true
                    while (x <= tw) {
                        val en = sin((x / tw) * Math.PI.toFloat()).coerceIn(0f, 1f)
                        val y = cy + sin((x / wl) * 2f * Math.PI.toFloat() - phase * 2f * Math.PI.toFloat()) * amp * en
                        if (first) { p.moveTo(x, y); first = false } else p.lineTo(x, y)
                        x += 1.5f
                    }
                    drawPath(p, Wc.primary, style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
            }
            val k = check.coerceIn(0f, 1f)
            if (k > 0.05f) {
                Canvas(Modifier.size(22.dp).graphicsLayer { alpha = k; scaleX = k; scaleY = k }) {
                    val p = Path()
                    p.moveTo(this.size.width * 0.15f, this.size.height * 0.55f)
                    p.lineTo(this.size.width * 0.40f, this.size.height * 0.80f)
                    p.lineTo(this.size.width * 0.87f, this.size.height * 0.22f)
                    drawPath(
                        p, color = Wc.ok,
                        style = Stroke(width = this.size.width * 0.13f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                }
            }
        }
        return
    }
    val check by animateFloatAsState(
        targetValue = if (done) 1f else 0f,
        animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
        label = "wpCheck"
    )
    val density = LocalDensity.current
    val strokePx = with(density) { 4.dp.toPx() }
    Box(Modifier.size(width, height), contentAlignment = Alignment.Center) {
        if (check < 0.55f) {
            LinearWavyProgressIndicator(
                modifier = Modifier.width(width * 0.94f),
                color = Wc.primary,
                trackColor = Wc.secondaryContainer,
                amplitude = with(density) { 3.dp.toPx() },
                wavelength = 20.dp,
                stroke = Stroke(width = strokePx, cap = StrokeCap.Round),
                trackStroke = Stroke(width = strokePx, cap = StrokeCap.Round)
            )
        }
        val k = check.coerceIn(0f, 1f)
        if (k > 0.05f) {
            Canvas(Modifier.size(22.dp).graphicsLayer { alpha = k; scaleX = k; scaleY = k }) {
                val p = Path()
                p.moveTo(this.size.width * 0.15f, this.size.height * 0.55f)
                p.lineTo(this.size.width * 0.40f, this.size.height * 0.80f)
                p.lineTo(this.size.width * 0.87f, this.size.height * 0.22f)
                drawPath(
                    p, color = Wc.ok,
                    style = Stroke(width = this.size.width * 0.13f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
            }
        }
    }
}

/* 编译等待：M3E 用官方不定态 LoadingIndicator（持续旋转+变形，无百分比）；经典样式沿用 1.2 波浪进度 */
@Composable
fun WCompileLoader(modifier: Modifier = Modifier) {
    if (Style.legacy) {
        WMorphProgress(done = false, width = 150.dp, height = 28.dp)
        return
    }
    LoadingIndicator(
        modifier = modifier.size(48.dp).semantics { contentDescription = "正在编译" },
        color = Wc.primary
    )
}

/* 排序下拉箭头（随状态做轻微旋转，用 expressive 弹簧） */
@Composable
fun CaretGlyph(color: Color, recent: Boolean, size: Dp = 7.dp) {
    val rot by animateFloatAsState(
        if (recent) 180f else 0f,
        if (Style.legacy) spring(0.8f, 380f) else MaterialTheme.motionScheme.defaultSpatialSpec(),
        label = "caret"
    )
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

/* 三道杠图标 */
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

/* 设置图标：三条带滑块的横线（自绘） */
@Composable
fun SettingsGlyph(color: Color, size: Dp = 11.dp) {
    Canvas(Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val t = w * 0.12f
        val ys = floatArrayOf(h * 0.22f, h * 0.50f, h * 0.78f)
        val knobs = floatArrayOf(0.68f, 0.34f, 0.58f)
        for (i in 0..2) {
            val y = ys[i]
            drawLine(color.copy(alpha = 0.72f), Offset(0f, y), Offset(w, y), strokeWidth = t, cap = StrokeCap.Round)
            drawCircle(color, radius = w * 0.16f, center = Offset(w * knobs[i], y))
        }
    }
}

/* 纯图标按钮：官方 IconButton（filled tonal 容器） */
@Composable
fun WIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    container: Color = Wc.primaryContainer,
    content: Color = Wc.onPrimaryContainer,
    width: Dp = 56.dp,
    height: Dp = 56.dp,
    enabled: Boolean = true,
    corner: Dp? = null,
    label: String? = null,
    icon: @Composable () -> Unit
) {
    val fb2 = LocalTapFeedback.current
    if (Style.legacy) {
        val interaction = remember { MutableInteractionSource() }
        val pressed by interaction.collectIsPressedAsState()
        val scale by animateFloatAsState(
            targetValue = if (pressed) 0.92f else 1f,
            animationSpec = spring(0.8f, 420f), label = "ibScale"
        )
        val shape = if (corner != null) RoundedCornerShape(corner) else Ws.full
        Box(
            modifier = modifier
                .size(width, height)
                .graphicsLayer { scaleX = scale; scaleY = scale }
                .clip(shape)
                .background(if (enabled) container else container.copy(alpha = 0.38f))
                .clickable(interactionSource = interaction, indication = null, enabled = enabled) {
                    fb2(); onClick()
                }
                .then(if (label != null) Modifier.semantics { contentDescription = label } else Modifier),
            contentAlignment = Alignment.Center
        ) { icon() }
        return
    }
    IconButton(
        onClick = { fb2(); onClick() },
        enabled = enabled,
        modifier = modifier.size(width, height).then(
            if (label != null) Modifier.semantics { contentDescription = label } else Modifier
        ),
        shape = if (corner != null) RoundedCornerShape(corner) else Ws.full,
        colors = IconButtonDefaults.filledTonalIconButtonColors(
            containerColor = container,
            contentColor = content
        )
    ) {
        icon()
    }
}

/* 主操作 FAB（圆屏上收小到 48dp，仍满足触控下限；容器色必填） */
@Composable
fun WRunFab(running: Boolean, onClick: () -> Unit) {
    if (Style.legacy) {
        WIconButton(
            onClick = onClick,
            container = if (running) Wc.errorContainer else Wc.primaryContainer,
            content = if (running) Wc.err else Wc.onPrimaryContainer,
            width = 56.dp,
            height = 56.dp,
            label = if (running) "停止编译" else "开始编译"
        ) {
            if (running) StopGlyph(Wc.err, 16.dp) else PlayGlyph(Wc.onPrimaryContainer, 18.dp)
        }
        return
    }
    val fbFab = LocalTapFeedback.current
    FloatingActionButton(
        onClick = { fbFab(); onClick() },
        shape = Ws.large,
        containerColor = if (running) Wc.errorContainer else Wc.primaryContainer,
        contentColor = if (running) Wc.onErrorContainer else Wc.onPrimaryContainer,
        modifier = Modifier
            .size(48.dp)
            .semantics { contentDescription = if (running) "停止编译" else "开始编译" }
    ) {
        if (running) StopGlyph(Wc.onErrorContainer, 20.dp)
        else PlayGlyph(Wc.onPrimaryContainer, 20.dp)
    }
}

/* ---------------- 状态行（M3 状态点 + labelSmall） ---------------- */
@Composable
fun StatusLine(text: String, tone: Color) {
    val dot = if (Style.legacy) 5.dp else 6.dp
    val gap = if (Style.legacy) 5.dp else 6.dp
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Canvas(Modifier.size(dot)) {
            drawCircle(tone.copy(alpha = 0.25f), radius = this.size.minDimension / 2f)
            drawCircle(tone, radius = this.size.minDimension * 0.32f)
        }
        Spacer(Modifier.width(gap))
        WText(text, size = if (Style.legacy) 10.5f else 11f, color = tone, maxLines = 1)
    }
}

/* ---------------- 方块容器 ---------------- */
@Composable
fun WSection(pad: Dp, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = pad), content = content)
}

/* 背景：M3E 为 surfaceContainer → surface 的 tonal 渐变；OLED 主题纯黑 */
fun Modifier.watchSurface(): Modifier {
    if (Style.oled) return this.background(Color.Black)
    return this.background(
        Brush.verticalGradient(
            0f to Wc.surfaceContainer,
            0.55f to lerp(Wc.surfaceContainer, Wc.bg, 0.55f),
            1f to Wc.bg
        )
    )
}

/* 整屏页面（启动页/补编询问/设置）背景：OLED 纯黑，否则径向渐变 */
fun Modifier.pageBackdrop(): Modifier {
    if (Style.oled) return this.background(Color.Black)
    return this.background(Brush.radialGradient(listOf(Wc.surfaceHigh, Wc.bg)))
}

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

/* ---------------- 勾选框：M3E = 官方 Checkbox；经典 = 1.2-boot-v2 自绘圆点 ---------------- */
@Composable
fun CheckDot(checked: Boolean, size: Dp = 20.dp) {
    if (Style.legacy) {
        val k by animateFloatAsState(
            targetValue = if (checked) 1f else 0f,
            animationSpec = spring(0.8f, 380f), label = "dotK"
        )
        val bg by animateColorAsState(
            targetValue = if (checked) Wc.primary else Color.Transparent, label = "dotBg"
        )
        val ring by animateColorAsState(
            targetValue = if (checked) Wc.primary else Wc.outline, label = "dotRing"
        )
        Canvas(Modifier.size(size)) {
            val r = this.size.minDimension / 2f
            drawCircle(bg, radius = r)
            drawCircle(ring, radius = r - 0.75.dp.toPx(), style = Stroke(1.4.dp.toPx()))
            if (k > 0.05f) {
                val p = Path()
                p.moveTo(this.size.width * 0.24f, this.size.height * 0.52f)
                p.lineTo(this.size.width * 0.43f, this.size.height * 0.71f)
                p.lineTo(this.size.width * 0.77f, this.size.height * 0.31f)
                drawPath(
                    p, color = if (checked) Wc.onPrimary else Color.Transparent,
                    style = Stroke(
                        width = this.size.width * 0.13f, cap = StrokeCap.Round, join = StrokeJoin.Round
                    ),
                    alpha = k
                )
            }
        }
        return
    }
    Checkbox(
        checked = checked,
        onCheckedChange = null,
        modifier = Modifier.size(size),
        colors = CheckboxDefaults.colors(
            checkedColor = Wc.primary,
            checkmarkColor = Wc.onPrimary,
            uncheckedColor = Wc.onSurfaceVariant
        )
    )
}

/* ---------------- 应用行：Surface 的水波点击 + Checkbox ---------------- */
@Composable
fun AppRow(
    label: String,
    pkg: String,
    checked: Boolean,
    pinned: Boolean,
    dateText: String?,
    onClick: () -> Unit
) {
    val fbRow = LocalTapFeedback.current
    if (Style.legacy) {
        val interaction = remember { MutableInteractionSource() }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp)
                .clip(Ws.medium)
                .background(if (checked) Wc.secondaryContainer.copy(alpha = 0.55f) else Color.Transparent)
                .clickable(
                    interactionSource = interaction, indication = null,
                    role = Role.Checkbox
                ) { fbRow(); onClick() }
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CheckDot(checked)
            Spacer(Modifier.width(6.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (pinned) {
                        Box(
                            Modifier
                                .clip(Ws.small)
                                .background(Wc.tertiaryContainer)
                                .padding(horizontal = 4.dp, vertical = 1.dp)
                        ) {
                            WText("跳过", size = 11f, color = Wc.onTertiaryContainer, weight = FontWeight.SemiBold)
                        }
                        Spacer(Modifier.width(4.dp))
                    }
                    WText(
                        label, size = 11f, color = Wc.onSurface, weight = FontWeight.Medium,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (dateText != null) {
                        Spacer(Modifier.width(4.dp))
                        WText(dateText, size = 11f, color = Wc.onSurfaceVariant)
                    }
                }
                WText(pkg, size = 11f, color = Wc.onSurfaceVariant, maxLines = 1)
            }
        }
        return
    }
    Surface(
        shape = Ws.medium,
        color = if (checked) Wc.secondaryContainer.copy(alpha = 0.55f) else Color.Transparent,
        contentColor = Wc.onSurface,
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = { fbRow(); onClick() })
    ) {
        Row(
            Modifier.fillMaxSize().padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CheckDot(checked)
            Spacer(Modifier.width(6.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (pinned) {
                        Surface(
                            shape = Ws.small,
                            color = Wc.tertiaryContainer,
                            contentColor = Wc.onTertiaryContainer
                        ) {
                            WText("跳过", size = 11f, weight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp))
                        }
                        Spacer(Modifier.width(4.dp))
                    }
                    WText(
                        label, size = 11f, color = Wc.onSurface, weight = FontWeight.Medium,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (dateText != null) {
                        Spacer(Modifier.width(4.dp))
                        WText(dateText, size = 11f, color = Wc.onSurfaceVariant)
                    }
                }
                WText(pkg, size = 11f, color = Wc.onSurfaceVariant, maxLines = 1)
            }
        }
    }
}

/* ---------------- 日志面板：Surface + 等宽 labelSmall ---------------- */
@Composable
fun LogPanel(text: String, state: ScrollState, modifier: Modifier = Modifier, plain: Boolean = false) {
    if (Style.legacy) {
        Box(
            modifier
                .fillMaxWidth()
                .clip(Ws.medium)
                .background(if (plain) Wc.surfaceContainerLowest.copy(alpha = 0.55f) else Wc.surfaceContainerLowest)
                .then(if (plain) Modifier else Modifier.border(1.dp, Wc.outlineVariant, Ws.medium))
        ) {
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(state)
                    .padding(horizontal = 8.dp, vertical = 8.dp)
            ) {
                WText(text, size = 11f, color = Wc.info, mono = true, maxLines = 1000)
            }
        }
        LaunchedEffect(text) {
            if (state.maxValue > 0) state.scrollTo(state.maxValue)
        }
        return
    }
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = Ws.medium,
        color = if (plain) Wc.surfaceContainerLowest.copy(alpha = 0.55f) else Wc.surfaceContainerLowest,
        border = if (plain) null else BorderStroke(1.dp, Wc.outlineVariant)
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(state)
                .padding(horizontal = 8.dp, vertical = 8.dp)
        ) {
            WText(text, size = 11f, color = Wc.info, mono = true, maxLines = 1000)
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
package com.example.myapplication

import android.animation.ValueAnimator
import android.os.Build
import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.myapplication.ui.theme.LocalDarkTheme
import kotlin.math.abs
import kotlin.math.round

private val glassShape = RoundedCornerShape(22.dp)
private fun glassBorder(darkTheme: Boolean) = Brush.linearGradient(
    if (darkTheme) listOf(Color(0x2EFFFFFF), Color(0x0FFFFFFF))
    else listOf(Color.White, Color(0x52627C9E))
)

@Composable
internal fun AmbientCanvas() {
    val background = MaterialTheme.colorScheme.background
    val darkTheme = LocalDarkTheme.current
    val motionEnabled = remember {
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || ValueAnimator.areAnimatorsEnabled()
    }
    val drift = if (motionEnabled) {
        val transition = rememberInfiniteTransition(label = "Ambient canvas")
        transition.animateFloat(
            initialValue = -1f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(18_000, easing = EaseInOutSine), RepeatMode.Reverse),
            label = "Color drift"
        )
    } else {
        remember { mutableFloatStateOf(0f) }
    }
    Canvas(Modifier.fillMaxSize()) {
        drawRect(
            Brush.linearGradient(
                0f to if (darkTheme) Color(0xFF29456A) else Color(0xFFD4E7FC),
                0.5f to background,
                1f to if (darkTheme) Color(0xFF42325E) else Color(0xFFE4DDF8),
                end = Offset(size.width, size.height)
            )
        )
        val travel = drift.value
        val radius = size.minDimension * 0.76f
        val cyan = Offset(size.width * (0.08f + travel * 0.12f), size.height * 0.16f)
        val blue = Offset(size.width * 0.92f, size.height * (0.48f + travel * 0.09f))
        val violet = Offset(size.width * (0.33f - travel * 0.12f), size.height * 0.9f)
        drawCircle(Brush.radialGradient(listOf(Color(0x365BE7F5), Color.Transparent), cyan, radius), radius, cyan)
        drawCircle(Brush.radialGradient(listOf(Color(0x365DA1FF), Color.Transparent), blue, radius), radius, blue)
        drawCircle(Brush.radialGradient(listOf(Color(0x38AF84FF), Color.Transparent), violet, radius), radius, violet)
    }
}

@Composable
internal fun GlassPanel(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val darkTheme = LocalDarkTheme.current
    var pointer by remember { mutableStateOf(Offset.Zero) }
    var hovered by remember { mutableStateOf(false) }
    val tilt by animateOffsetAsState(
        if (hovered) pointer else Offset.Zero,
        spring(stiffness = Spring.StiffnessLow),
        label = "Card tilt"
    )
    val sheen by animateFloatAsState(if (hovered) 0.14f else 0f, label = "Card spotlight")

    Box(
        modifier
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        val mouse = event.changes.firstOrNull { it.type == PointerType.Mouse }
                        if (mouse != null && size.width > 0 && size.height > 0) {
                            hovered = event.type != PointerEventType.Exit
                            if (hovered) {
                                pointer = Offset(
                                    (mouse.position.x / size.width * 2f - 1f).coerceIn(-1f, 1f),
                                    (mouse.position.y / size.height * 2f - 1f).coerceIn(-1f, 1f)
                                )
                            }
                        }
                    }
                }
            }
            .graphicsLayer {
                cameraDistance = 1000.dp.toPx()
                rotationX = -tilt.y * 9f
                rotationY = tilt.x * 9f
            }
            .clip(glassShape)
            .background(
                Brush.linearGradient(
                    if (darkTheme) listOf(Color(0xB5395274), Color(0xC2202C49))
                    else listOf(Color(0xEAFFFFFF), Color(0xC1EEF5FF))
                )
            )
            .drawBehind {
                if (sheen > 0f) {
                    val center = Offset(size.width * (tilt.x + 1f) / 2f, size.height * (tilt.y + 1f) / 2f)
                    drawRect(Brush.radialGradient(listOf(Color.White.copy(alpha = sheen), Color.Transparent), center, size.minDimension))
                }
            }
            .border(1.dp, glassBorder(darkTheme), glassShape)
    ) {
        content()
    }
}

@Composable
internal fun GlassHeading(title: String) {
    Text(
        text = title,
        color = MaterialTheme.colorScheme.primary,
        style = MaterialTheme.typography.labelLarge
    )
}

@Composable
internal fun GlassButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    accent: Color = MaterialTheme.colorScheme.primary,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
    content: @Composable RowScope.() -> Unit
) {
    val darkTheme = LocalDarkTheme.current
    val interactions = remember { MutableInteractionSource() }
    val hovered by interactions.collectIsHoveredAsState()
    val pressed by interactions.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.97f else 1f, label = "Button press")
    val lift by animateDpAsState(
        when {
            pressed -> 2.dp
            hovered -> (-2).dp
            else -> 0.dp
        },
        label = "Button lift"
    )
    val tilt by animateFloatAsState(if (hovered && !pressed) -5f else 0f, label = "Button tilt")
    val elevation by animateDpAsState(
        when {
            !enabled || pressed -> 2.dp
            hovered -> 12.dp
            else -> 7.dp
        },
        label = "Button elevation"
    )
    val sweep by animateFloatAsState(if (hovered) 1f else 0f, tween(520), label = "Button shimmer")
    val shape = RoundedCornerShape(50)
    val edge = accent.copy(alpha = if (enabled) 0.46f else 0.12f)
    val face = if (darkTheme) {
        Brush.verticalGradient(
            0f to if (enabled) Color(0xFF405570) else Color(0xFF2B374B),
            0.46f to if (enabled) Color(0xDE243952) else Color(0xDE202D40),
            0.93f to Color(0xEB13233A),
            1f to Color(0xFF090F1C)
        )
    } else {
        Brush.verticalGradient(
            0f to Color.White,
            0.46f to if (enabled) Color(0xEDF1F7FF) else Color(0xFFEAF0F7),
            0.93f to Color(0xFFDCE8F8),
            1f to Color(0xFFC1D1E7)
        )
    }
    Button(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interactions,
        colors = ButtonDefaults.buttonColors(
            containerColor = Color.Transparent,
            contentColor = accent,
            disabledContainerColor = Color.Transparent,
            disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f)
        ),
        shape = shape,
        contentPadding = contentPadding,
        modifier = modifier
            .heightIn(min = 48.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationY = lift.toPx()
                rotationX = tilt
                cameraDistance = 500.dp.toPx()
            }
            .shadow(elevation, shape, clip = false)
            .clip(shape)
            .background(face)
            .border(
                1.dp,
                Brush.verticalGradient(listOf(if (darkTheme) edge else Color.White, if (darkTheme) Color(0x1AFFFFFF) else edge)),
                shape
            )
            .drawWithContent {
                drawContent()
                if (enabled && sweep in 0.001f..0.999f) {
                    val sweepX = size.width * (sweep * 1.8f - 0.55f)
                    drawRect(
                        Brush.linearGradient(
                            listOf(Color.Transparent, Color.White.copy(alpha = 0.32f), Color.Transparent),
                            start = Offset(sweepX - size.width * 0.28f, 0f),
                            end = Offset(sweepX, size.height)
                        )
                    )
                }
            },
        content = content
    )
}

internal enum class DashboardSection(val label: String, val icon: ImageVector) {
    Destination("Destination", Icons.Default.Flag),
    Contacts("Contacts", Icons.Default.Contacts),
    Monitoring("Monitoring", Icons.Default.Radar)
}

@Composable
internal fun DashboardFrame(
    padding: PaddingValues,
    selected: DashboardSection,
    onSelect: (DashboardSection) -> Unit,
    content: @Composable (wideLayout: Boolean) -> Unit
) {
    val keyboardVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val scrollState = rememberScrollState()
    BoxWithConstraints(
        Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding()
    ) {
        val wideLayout = maxWidth >= 840.dp
        val showDock = !wideLayout && !keyboardVisible
        Row(Modifier.fillMaxSize()) {
            if (wideLayout) {
                DashboardRail(selected, onSelect, Modifier.padding(start = 16.dp, top = 12.dp))
            }
            Column(
                modifier = Modifier.weight(1f).fillMaxHeight().verticalScroll(scrollState)
                    .padding(
                        start = 16.dp,
                        top = 12.dp,
                        end = 16.dp,
                        bottom = if (showDock) 104.dp else 16.dp
                    ),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                content(wideLayout)
            }
        }
        if (showDock) {
            DashboardDock(selected, onSelect, Modifier.align(Alignment.BottomCenter).padding(bottom = 20.dp))
        }
    }
}

private fun Modifier.glassOverlay(shape: RoundedCornerShape, darkTheme: Boolean) = this
    .clip(shape)
    .background(
        Brush.verticalGradient(
            if (darkTheme) listOf(Color(0xEB435779), Color(0xED263453))
            else listOf(Color(0xFAFFFFFF), Color(0xEDDCE9F9))
        )
    )
    .border(1.dp, glassBorder(darkTheme), shape)

@Composable
private fun DashboardDock(
    selected: DashboardSection,
    onSelect: (DashboardSection) -> Unit,
    modifier: Modifier = Modifier
) {
    val sections = DashboardSection.entries
    val darkTheme = LocalDarkTheme.current
    val accent = MaterialTheme.colorScheme.primary
    val position = animateFloatAsState(
        targetValue = selected.ordinal.toFloat(),
        animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "Dock selection"
    )
    val dockShape = RoundedCornerShape(50)
    Row(
        modifier.widthIn(max = 340.dp).fillMaxWidth()
            .padding(horizontal = 16.dp)
            .shadow(10.dp, dockShape, clip = false)
            .glassOverlay(dockShape, darkTheme)
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .drawBehind {
                val gap = 4.dp.toPx()
                val tabWidth = (size.width - gap * sections.lastIndex) / sections.size
                if (tabWidth <= 0f) return@drawBehind
                val index = position.value.coerceIn(0f, sections.lastIndex.toFloat())
                val visualIndex = if (layoutDirection == LayoutDirection.Rtl) sections.lastIndex - index else index
                val stretch = abs(index - round(index)) * 20.dp.toPx()
                val left = ((tabWidth + gap) * visualIndex - stretch / 2).coerceAtLeast(0f)
                val right = ((tabWidth + gap) * visualIndex + tabWidth + stretch / 2).coerceAtMost(size.width)
                val top = 2.dp.toPx()
                val height = size.height - top * 2
                val bounds = Size(right - left, height)
                val radius = CornerRadius(height / 2)
                val highlight = if (darkTheme) accent.copy(alpha = 0.28f) else Color.White.copy(alpha = 0.95f)
                drawRoundRect(
                    brush = Brush.verticalGradient(
                        listOf(highlight, accent.copy(alpha = if (darkTheme) 0.12f else 0.16f)),
                        startY = top,
                        endY = top + height
                    ),
                    topLeft = Offset(left, top), size = bounds, cornerRadius = radius
                )
                drawRoundRect(
                    color = accent.copy(alpha = 0.36f),
                    topLeft = Offset(left, top), size = bounds, cornerRadius = radius,
                    style = Stroke(1.dp.toPx())
                )
            },
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        sections.forEach { section ->
            GlassNavItem(
                section, section == selected, showLabel = true, stacked = true,
                onClick = { onSelect(section) }, modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun DashboardRail(
    selected: DashboardSection,
    onSelect: (DashboardSection) -> Unit,
    modifier: Modifier = Modifier
) {
    val interactions = remember { MutableInteractionSource() }
    val hovered by interactions.collectIsHoveredAsState()
    var pinned by remember { mutableStateOf(false) }
    var closedOnHover by remember { mutableStateOf(false) }
    val expanded = pinned || (hovered && !closedOnHover)
    val width by animateDpAsState(if (expanded) 240.dp else 64.dp, label = "Navigation rail width")
    LaunchedEffect(hovered) {
        if (!hovered) closedOnHover = false
    }
    Column(
        modifier.width(width).glassOverlay(glassShape, LocalDarkTheme.current).hoverable(interactions).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        IconButton(onClick = {
            pinned = !expanded
            closedOnHover = expanded
        }) {
            Icon(
                if (expanded) Icons.Default.ChevronLeft else Icons.Default.Menu,
                if (expanded) "Collapse navigation" else "Expand navigation"
            )
        }
        DashboardSection.entries.forEach { section ->
            GlassNavItem(
                section, section == selected, showLabel = expanded,
                onClick = { onSelect(section) }, modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun GlassNavItem(
    section: DashboardSection,
    selected: Boolean,
    showLabel: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    stacked: Boolean = false
) {
    val interactions = remember { MutableInteractionSource() }
    val hovered by interactions.collectIsHoveredAsState()
    val pressed by interactions.collectIsPressedAsState()
    val scale by animateFloatAsState(
        when {
            pressed -> 0.94f
            stacked && hovered -> 1.18f
            else -> 1f
        },
        label = "Navigation icon response"
    )
    val color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    val shape = RoundedCornerShape(50)
    val highlight = if (selected && !stacked) 0.23f else 0f
    val itemModifier = modifier
        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
        .clip(shape)
        .background(Brush.verticalGradient(
            listOf(color.copy(alpha = highlight), Color.Transparent)
        ))
        .border(1.dp, color.copy(alpha = highlight), shape)
        .selectable(selected, interactions, ripple(), role = Role.Tab, onClick = onClick)
    val icon: @Composable () -> Unit = {
        Icon(
            section.icon,
            contentDescription = if (showLabel) null else section.label,
            tint = color,
            modifier = Modifier.size(24.dp).graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
        )
    }
    if (stacked) {
        Column(
            itemModifier.padding(horizontal = 2.dp, vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            icon()
            Text(section.label, color = color, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
        }
    } else {
        Row(itemModifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            icon()
            if (showLabel) {
                Spacer(Modifier.width(12.dp))
                Text(section.label, color = color, maxLines = 1)
            }
        }
    }
}

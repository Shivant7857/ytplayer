package org.schabi.newpipe.views

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.PorterDuff
import android.graphics.RenderEffect as AndroidRenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewTreeObserver
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas as ComposeCanvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlinx.coroutines.launch
import org.schabi.newpipe.R

private const val LENS_REFRACTION_AGSL = """
    uniform shader content;
    uniform float2 resolution;
    uniform float strength;

    half4 main(float2 fragCoord) {
        float2 uv = fragCoord / max(resolution, float2(1.0));
        float2 centered = uv - float2(0.5, 0.5);
        float dist = length(centered * float2(1.0, 1.35));
        float edge = smoothstep(0.18, 0.52, dist);
        float2 warpedUv = uv - centered * edge * strength * 0.22;
        warpedUv = clamp(warpedUv, float2(0.0), float2(1.0));
        return content.eval(warpedUv * resolution);
    }
"""

object ConvxLiquidNavBridge {

    interface OnTabSelectedListener {
        fun onTabSelected(index: Int)
    }

    private val activeIndexState = mutableIntStateOf(0)
    private val compactModeState = mutableStateOf(false)
    private var compactHomeCallback: (() -> Unit)? = null

    @JvmStatic
    fun setSelectedIndex(index: Int) {
        activeIndexState.intValue = index.coerceIn(0, 4)
    }

    @JvmStatic
    fun setCompactMode(compact: Boolean) {
        compactModeState.value = compact
    }

    @JvmStatic
    fun setOnCompactHomeClickListener(callback: Runnable?) {
        compactHomeCallback = if (callback != null) ({ callback.run() }) else null
    }

    @JvmStatic
    fun attach(
        composeView: ComposeView,
        backdropSource: View,
        listener: OnTabSelectedListener
    ) {
        composeView.setViewCompositionStrategy(
            ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed
        )
        composeView.setContent {
            val selected by activeIndexState
            val isCompact by compactModeState
            ConvxLiquidGlassNavBar(
                selectedIndex = selected,
                compactMode = isCompact,
                backdropSource = backdropSource,
                composeHostView = composeView,
                onTabSelected = { idx ->
                    activeIndexState.intValue = idx
                    listener.onTabSelected(idx)
                },
                onCompactHomeClick = {
                    compactModeState.value = false
                    compactHomeCallback?.invoke()
                }
            )
        }
    }
}

private data class NavTabSpec(
    val label: String,
    val iconRes: Int
)

@Composable
private fun ConvxLiquidGlassNavBar(
    selectedIndex: Int,
    compactMode: Boolean,
    backdropSource: View,
    composeHostView: View,
    onTabSelected: (Int) -> Unit,
    onCompactHomeClick: () -> Unit
) {
    val tabs = remember {
        listOf(
            NavTabSpec("Home", R.drawable.ic_yt_home),
            NavTabSpec("Shorts", R.drawable.ic_yt_shorts),
            NavTabSpec("Subscriptions", R.drawable.ic_tv),
            NavTabSpec("Downloads", R.drawable.ic_file_download),
            NavTabSpec("Profile", R.drawable.ic_yt_person)
        )
    }

    val density = LocalDensity.current
    val hostView = LocalView.current
    val scope = rememberCoroutineScope()

    val isLightTheme = remember(composeHostView.context) {
        org.schabi.newpipe.util.ThemeHelper.isLightThemeSelected(composeHostView.context)
    }
    val pillBgBrush = if (isLightTheme) {
        Brush.verticalGradient(colors = listOf(Color(0xECF8F8FC), Color(0xF5FFFFFF)))
    } else {
        Brush.verticalGradient(colors = listOf(Color(0xE6181820), Color(0xF00E0E14)))
    }
    val pillBorderBrush = if (isLightTheme) {
        Brush.linearGradient(colors = listOf(Color(0x28000000), Color(0x14000000), Color(0x1A000000)))
    } else {
        Brush.linearGradient(colors = listOf(Color(0x55FFFFFF), Color(0x18FFFFFF), Color(0x10FFFFFF)))
    }
    val compactBgColor = if (isLightTheme) Color(0xECF8F8FC) else Color(0xD916161C)
    val compactBorderColor = if (isLightTheme) Color(0x24000000) else Color.White.copy(alpha = 0.22f)
    val compactIconColor = if (isLightTheme) Color(0xFF1C1C1E) else Color.White
    val inactiveTabColor = if (isLightTheme) Color(0xFF2C2C32) else Color(0xFFEBEBF5)

    // Damped spring animation states (matching Convx LiquidBottomTabs)
    val puckProgress = remember { Animatable(selectedIndex.toFloat()) }
    val dropletBloom = remember { Animatable(0f) }
    val dockInertia = remember { Animatable(0f) }
    var isDragging by remember { mutableStateOf(false) }
    var lastHapticSlot by remember { mutableIntStateOf(selectedIndex) }

    LaunchedEffect(selectedIndex) {
        if (!isDragging) {
            val delta = selectedIndex - puckProgress.value
            if (abs(delta) > 0.05f) {
                launch {
                    dropletBloom.snapTo(0.85f)
                    dropletBloom.animateTo(
                        0f,
                        spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMediumLow)
                    )
                }
                launch {
                    dockInertia.animateTo(
                        4f * sign(delta),
                        spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessMedium)
                    )
                    dockInertia.animateTo(
                        0f,
                        spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMediumLow)
                    )
                }
            }
            puckProgress.animateTo(
                selectedIndex.toFloat(),
                spring(dampingRatio = 0.72f, stiffness = 360f)
            )
        }
    }

    AnimatedContent(
        targetState = compactMode,
        transitionSpec = {
            (fadeIn(tween(260)) + scaleIn(initialScale = 0.92f, animationSpec = tween(260)))
                .togetherWith(
                    fadeOut(tween(200)) + scaleOut(targetScale = 0.94f, animationSpec = tween(200))
                )
        },
        label = "navCompactMorph"
    ) { isCompact ->
        if (isCompact) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .height(60.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                Box(
                    modifier = Modifier
                        .size(56.dp)
                        .clip(RoundedCornerShape(50))
                        .background(compactBgColor)
                        .border(
                            width = 1.dp,
                            color = compactBorderColor,
                            shape = RoundedCornerShape(50)
                        )
                        .pointerInput(Unit) {
                            detectTapGestures {
                                hostView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                onCompactHomeClick()
                            }
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        painter = painterResource(id = tabs[0].iconRes),
                        contentDescription = tabs[0].label,
                        tint = compactIconColor,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
        } else {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp)
                    .height(60.dp)
                    .offset { IntOffset(with(density) { dockInertia.value.dp.roundToPx() }, 0) },
                contentAlignment = Alignment.Center
            ) {
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(tabs.size) {
                            val slotW = size.width.toFloat() / tabs.size
                            detectTapGestures { offset ->
                                val tapped = (offset.x / slotW).toInt().coerceIn(0, tabs.size - 1)
                                hostView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                onTabSelected(tapped)
                            }
                        }
                        .pointerInput(tabs.size) {
                            val slotW = size.width.toFloat() / tabs.size
                            detectHorizontalDragGestures(
                                onDragStart = { startOffset ->
                                    isDragging = true
                                    lastHapticSlot = (startOffset.x / slotW)
                                        .toInt().coerceIn(0, tabs.size - 1)
                                    scope.launch {
                                        dropletBloom.animateTo(
                                            1f,
                                            spring(dampingRatio = 0.68f, stiffness = 420f)
                                        )
                                    }
                                },
                                onHorizontalDrag = { change, dragAmount ->
                                    change.consume()
                                    val newProg = (change.position.x / slotW - 0.5f)
                                        .coerceIn(0f, (tabs.size - 1).toFloat())
                                    val slot = (change.position.x / slotW)
                                        .toInt().coerceIn(0, tabs.size - 1)
                                    if (slot != lastHapticSlot) {
                                        lastHapticSlot = slot
                                        hostView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                    }
                                    scope.launch {
                                        puckProgress.snapTo(newProg)
                                        dockInertia.snapTo((dragAmount / 8f).coerceIn(-4.5f, 4.5f))
                                    }
                                },
                                onDragEnd = {
                                    isDragging = false
                                    val finalSlot = puckProgress.value.roundToInt()
                                        .coerceIn(0, tabs.size - 1)
                                    scope.launch {
                                        dropletBloom.animateTo(
                                            0f,
                                            spring(dampingRatio = 0.65f, stiffness = 340f)
                                        )
                                    }
                                    scope.launch {
                                        dockInertia.animateTo(
                                            0f,
                                            spring(dampingRatio = 0.65f, stiffness = 340f)
                                        )
                                    }
                                    onTabSelected(finalSlot)
                                },
                                onDragCancel = {
                                    isDragging = false
                                    scope.launch {
                                        dropletBloom.animateTo(0f)
                                        dockInertia.animateTo(0f)
                                        puckProgress.animateTo(selectedIndex.toFloat())
                                    }
                                }
                            )
                        }
                ) {
                    val dockW = constraints.maxWidth.toFloat()
                    val dockH = constraints.maxHeight.toFloat()
                    val padPx = with(density) { 4.dp.toPx() }
                    val slotW = ((dockW - padPx * 2f) / tabs.size).coerceAtLeast(1f)

                    // 1. GPU-accelerated Frosted Dark Glass Capsule (60dp)
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(50))
                            .background(pillBgBrush)
                            .border(
                                width = 1.dp,
                                brush = pillBorderBrush,
                                shape = RoundedCornerShape(50)
                            )
                    )

                    // 2. Overflowing Water-Droplet Optical Lens Puck
                    val bloom = dropletBloom.value.coerceIn(0f, 1.3f)
                    val puckW = slotW * (1f + 0.14f * bloom)
                    val basePuckH = dockH - padPx * 2f
                    val puckH = basePuckH + with(density) { (16.dp.toPx() * bloom) }
                    val puckLeft = padPx + puckProgress.value * slotW - (puckW - slotW) / 2f
                    val puckTop = (dockH - puckH) / 2f

                    val puckShape = RoundedCornerShape(50)
                    Box(
                        modifier = Modifier
                            .offset { IntOffset(puckLeft.roundToInt(), puckTop.roundToInt()) }
                            .width(with(density) { puckW.toDp() })
                            .height(with(density) { puckH.toDp() })
                            .clip(puckShape)
                            .graphicsLayer {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && bloom > 0.05f) {
                                    val shader = RuntimeShader(LENS_REFRACTION_AGSL).apply {
                                        setFloatUniform("resolution", puckW, puckH)
                                        setFloatUniform("strength", bloom)
                                    }
                                    renderEffect = AndroidRenderEffect
                                        .createRuntimeShaderEffect(shader, "content")
                                        .asComposeRenderEffect()
                                }
                            }
                    ) {
                        // Specular droplet highlight + subtle red-tint when resting
                        ComposeCanvas(modifier = Modifier.fillMaxSize()) {
                            val cr = CornerRadius(size.height / 2f, size.height / 2f)
                            val restingRedAlpha = (1f - bloom).coerceIn(0f, 1f) * 0.14f
                            if (restingRedAlpha > 0.01f) {
                                drawRoundRect(
                                    color = Color(0xFFFF2D55).copy(alpha = restingRedAlpha),
                                    cornerRadius = cr
                                )
                            }
                            drawRoundRect(
                                brush = Brush.verticalGradient(
                                    colors = listOf(
                                        Color.White.copy(alpha = 0.22f + 0.16f * bloom),
                                        Color.White.copy(alpha = 0.08f + 0.06f * bloom)
                                    )
                                ),
                                cornerRadius = cr
                            )
                            drawRoundRect(
                                brush = Brush.linearGradient(
                                    colors = listOf(
                                        Color.White.copy(alpha = 0.45f + 0.45f * bloom),
                                        Color.White.copy(alpha = 0.18f),
                                        Color.White.copy(alpha = 0.30f + 0.25f * bloom)
                                    ),
                                    start = Offset.Zero,
                                    end = Offset(size.width, size.height)
                                ),
                                size = Size(size.width, size.height),
                                cornerRadius = cr,
                                style = Stroke(width = with(density) { (1.1f + 0.6f * bloom).dp.toPx() })
                            )
                        }
                    }

                    // 3. Crisp Tab Icons & Labels on Top
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        tabs.forEachIndexed { index, tab ->
                            val isActive = index == selectedIndex
                            val tint by animateColorAsState(
                                targetValue = if (isActive) Color(0xFFFF2D55) else inactiveTabColor,
                                label = "tabTint"
                            )
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight(),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center
                            ) {
                                Icon(
                                    painter = painterResource(id = tab.iconRes),
                                    contentDescription = tab.label,
                                    tint = tint,
                                    modifier = Modifier.size(20.dp)
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = tab.label,
                                    color = tint,
                                    fontSize = 10.sp,
                                    fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

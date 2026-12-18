package org.schabi.newpipe.views

import android.graphics.RenderEffect as AndroidRenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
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
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin
import kotlinx.coroutines.launch
import org.schabi.newpipe.R
import org.schabi.newpipe.util.ThemeHelper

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

private data class MusicPillUiState(
    val visible: Boolean = false,
    val title: String = "",
    val artist: String = "",
    val thumbUrl: String? = null,
    val isPlaying: Boolean = false
)

object ConvxLiquidNavBridge {

    interface OnTabSelectedListener {
        fun onTabSelected(index: Int)
    }

    interface MusicPillCallbacks {
        fun onPillTap()
        fun onPlayPauseClick()
        fun onPreviousClick()
        fun onNextClick()
        fun onSwipeDismiss()
        fun onFlingToVideoPlayer()
        fun onVerticalDragProgress(progress: Float, locked: Boolean)
    }

    private val activeIndexState = mutableIntStateOf(0)
    private val compactModeState = mutableStateOf(false)
    private val musicState = mutableStateOf(MusicPillUiState())
    private var compactHomeCallback: (() -> Unit)? = null
    private var musicCallbacks: MusicPillCallbacks? = null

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
    fun setMusicPillCallbacks(callbacks: MusicPillCallbacks?) {
        musicCallbacks = callbacks
    }

    @JvmStatic
    fun updateMusicState(
        visible: Boolean,
        title: String,
        artist: String,
        thumbUrl: String?,
        isPlaying: Boolean
    ) {
        val next = MusicPillUiState(
            visible = visible,
            title = title,
            artist = artist,
            thumbUrl = thumbUrl,
            isPlaying = isPlaying
        )
        if (musicState.value != next) {
            musicState.value = next
        }
        if (!visible && compactModeState.value) {
            compactModeState.value = false
        }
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
            val music by musicState
            ConvxLiquidGlassNavBar(
                selectedIndex = selected,
                compactMode = isCompact,
                music = music,
                backdropSource = backdropSource,
                composeHostView = composeView,
                onTabSelected = { idx ->
                    activeIndexState.intValue = idx
                    listener.onTabSelected(idx)
                },
                onCompactExpand = {
                    compactModeState.value = false
                    compactHomeCallback?.invoke()
                },
                callbacksProvider = { musicCallbacks }
            )
        }
    }
}

private data class NavTabSpec(
    val label: String,
    val iconRes: Int
)

private enum class DragAxis {
    NONE,
    HORIZONTAL,
    VERTICAL_UP
}

@Composable
private fun ConvxLiquidGlassNavBar(
    selectedIndex: Int,
    compactMode: Boolean,
    music: MusicPillUiState,
    backdropSource: View,
    composeHostView: View,
    onTabSelected: (Int) -> Unit,
    onCompactExpand: () -> Unit,
    callbacksProvider: () -> ConvxLiquidNavBridge.MusicPillCallbacks?
) {
    val tabs = remember {
        listOf(
            NavTabSpec("Home", R.drawable.ic_yt_home),
            NavTabSpec("Shorts", R.drawable.ic_yt_shorts),
            NavTabSpec("Subs", R.drawable.ic_tv),
            NavTabSpec("Downloads", R.drawable.ic_file_download),
            NavTabSpec("Profile", R.drawable.ic_yt_person)
        )
    }

    val isLight = remember(composeHostView.context) {
        ThemeHelper.isLightThemeSelected(composeHostView.context)
    }
    val effectiveCombined = compactMode && music.visible
    val context = LocalContext.current
    var thumbBitmap by remember(music.thumbUrl) { mutableStateOf<ImageBitmap?>(null) }

    LaunchedEffect(music.thumbUrl) {
        val url = music.thumbUrl
        if (url.isNullOrBlank()) {
            thumbBitmap = null
        } else {
            val req = ImageRequest.Builder(context)
                .data(url)
                .allowHardware(false)
                .build()
            val bmp = context.imageLoader.execute(req).image?.toBitmap()
            thumbBitmap = bmp?.asImageBitmap()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer { clip = false },
        contentAlignment = Alignment.BottomCenter
    ) {
        AnimatedContent(
            targetState = effectiveCombined,
            transitionSpec = {
                (fadeIn(tween(240)) + scaleIn(initialScale = 0.94f, animationSpec = tween(260)))
                    .togetherWith(
                        fadeOut(tween(180)) + scaleOut(targetScale = 0.96f, animationSpec = tween(200))
                    )
            },
            label = "convx01LiquidFold"
        ) { combined ->
            if (combined) {
                CombinedLiquidRow(
                    selectedTab = tabs[selectedIndex],
                    music = music,
                    thumbBitmap = thumbBitmap,
                    isLight = isLight,
                    backdropSource = backdropSource,
                    onExpand = onCompactExpand,
                    callbacksProvider = callbacksProvider
                )
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp)
                        .graphicsLayer { clip = false },
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    if (music.visible) {
                        SeparatedMusicPill(
                            music = music,
                            thumbBitmap = thumbBitmap,
                            isLight = isLight,
                            backdropSource = backdropSource,
                            callbacksProvider = callbacksProvider
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                    }
                    FloatingNavCapsule(
                        tabs = tabs,
                        selectedIndex = selectedIndex,
                        isLight = isLight,
                        backdropSource = backdropSource,
                        onTabSelected = onTabSelected
                    )
                }
            }
        }
    }
}

@Composable
private fun SeparatedMusicPill(
    music: MusicPillUiState,
    thumbBitmap: ImageBitmap?,
    isLight: Boolean,
    backdropSource: View,
    callbacksProvider: () -> ConvxLiquidNavBridge.MusicPillCallbacks?
) {
    val fg = if (isLight) Color(0xFF111116) else Color.White
    val subFg = if (isLight) Color(0xFF5D5D6A) else Color(0xFFA8A8B6)

    GestureInteractiveMusicContainer(
        callbacksProvider = callbacksProvider,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp)
            .height(62.dp)
    ) { dragProgressH, dragProgressV ->
        val shape = RoundedCornerShape(31.dp)
        Box(
            modifier = Modifier
                .fillMaxSize()
                .shadow(10.dp, shape)
                .clip(shape)
        ) {
            ConvxGlassChrome(
                isLight = isLight,
                glassAlpha = if (isLight) 0.88f else 0.80f,
                cornerRadiusDp = 31f,
                backdropSource = backdropSource,
                closeProgress = dragProgressH,
                liftProgress = dragProgressV
            )

            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                PillArtworkBox(thumbBitmap = thumbBitmap, size = 38.dp, radius = 10.dp)
                Spacer(modifier = Modifier.width(10.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = music.title.ifBlank { "Playing Audio" },
                        color = fg,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = music.artist,
                        color = subFg,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(modifier = Modifier.width(6.dp))
                CompactWaveformStrip(
                    isPlaying = music.isPlaying,
                    isLight = isLight,
                    modifier = Modifier
                        .width(24.dp)
                        .height(14.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))

                UnboxedIconBtn(
                    iconRes = R.drawable.ic_apple_prev,
                    tint = fg.copy(alpha = 0.88f),
                    size = 28.dp,
                    onClick = { callbacksProvider()?.onPreviousClick() }
                )
                UnboxedIconBtn(
                    iconRes = if (music.isPlaying) R.drawable.ic_apple_pause else R.drawable.ic_apple_play,
                    tint = fg,
                    size = 34.dp,
                    onClick = { callbacksProvider()?.onPlayPauseClick() }
                )
                UnboxedIconBtn(
                    iconRes = R.drawable.ic_apple_next,
                    tint = fg.copy(alpha = 0.90f),
                    size = 28.dp,
                    onClick = { callbacksProvider()?.onNextClick() }
                )
            }
        }
    }
}

@Composable
private fun CombinedLiquidRow(
    selectedTab: NavTabSpec,
    music: MusicPillUiState,
    thumbBitmap: ImageBitmap?,
    isLight: Boolean,
    backdropSource: View,
    onExpand: () -> Unit,
    callbacksProvider: () -> ConvxLiquidNavBridge.MusicPillCallbacks?
) {
    val hostView = LocalView.current
    val fg = if (isLight) Color(0xFF111116) else Color.White
    val subFg = if (isLight) Color(0xFF5D5D6A) else Color(0xFFA8A8B6)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 12.dp)
            .graphicsLayer { clip = false },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Left Selected Tab Orb (tapping restores full 5-tab bar)
        Box(
            modifier = Modifier
                .size(48.dp)
                .shadow(8.dp, CircleShape)
                .clip(CircleShape)
                .clickable {
                    hostView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    onExpand()
                },
            contentAlignment = Alignment.Center
        ) {
            ConvxGlassChrome(
                isLight = isLight,
                glassAlpha = if (isLight) 0.88f else 0.80f,
                cornerRadiusDp = 24f,
                backdropSource = backdropSource
            )
            Icon(
                painter = painterResource(id = selectedTab.iconRes),
                contentDescription = selectedTab.label,
                tint = Color(0xFFFF3B30),
                modifier = Modifier.size(20.dp)
            )
        }

        // Right Inline MiniPlayer Pill (No Search circle — Search is already in top toolbar)
        GestureInteractiveMusicContainer(
            callbacksProvider = callbacksProvider,
            modifier = Modifier
                .weight(1f)
                .height(48.dp)
        ) { dragProgressH, dragProgressV ->
            val shape = RoundedCornerShape(24.dp)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .shadow(10.dp, shape)
                    .clip(shape)
            ) {
                ConvxGlassChrome(
                    isLight = isLight,
                    glassAlpha = if (isLight) 0.88f else 0.80f,
                    cornerRadiusDp = 24f,
                    backdropSource = backdropSource,
                    closeProgress = dragProgressH,
                    liftProgress = dragProgressV
                )
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    PillArtworkBox(thumbBitmap = thumbBitmap, size = 32.dp, radius = 9.dp)
                    Spacer(modifier = Modifier.width(6.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = music.title.ifBlank { "Playing Audio" },
                            color = fg,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = music.artist,
                            color = subFg,
                            fontSize = 10.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Spacer(modifier = Modifier.width(4.dp))
                    CompactWaveformStrip(
                        isPlaying = music.isPlaying,
                        isLight = isLight,
                        modifier = Modifier
                            .width(20.dp)
                            .height(13.dp)
                    )
                    Spacer(modifier = Modifier.width(2.dp))

                    UnboxedIconBtn(
                        iconRes = R.drawable.ic_apple_prev,
                        tint = fg.copy(alpha = 0.88f),
                        size = 26.dp,
                        onClick = { callbacksProvider()?.onPreviousClick() }
                    )
                    UnboxedIconBtn(
                        iconRes = if (music.isPlaying) {
                            R.drawable.ic_apple_pause
                        } else {
                            R.drawable.ic_apple_play
                        },
                        tint = fg,
                        size = 30.dp,
                        onClick = { callbacksProvider()?.onPlayPauseClick() }
                    )
                    UnboxedIconBtn(
                        iconRes = R.drawable.ic_apple_next,
                        tint = fg.copy(alpha = 0.88f),
                        size = 26.dp,
                        onClick = { callbacksProvider()?.onNextClick() }
                    )
                }
            }
        }
    }
}

/**
 * Dual-axis forced-spring container for the Music Pill:
 * - Horizontal Left/Right drag: heavy rubber-band resistance + detent at 42% width -> close or snap back
 * - Vertical Upward drag/fling: lifts pill toward top 16:9 drop zone -> opens Main Video Player at exact timestamp
 * - Single tap: opens MusicPlayerSheetFragment
 */
@Composable
private fun GestureInteractiveMusicContainer(
    callbacksProvider: () -> ConvxLiquidNavBridge.MusicPillCallbacks?,
    modifier: Modifier = Modifier,
    content: @Composable (closeProgress: Float, liftProgress: Float) -> Unit
) {
    val hostView = LocalView.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    val offsetX = remember { Animatable(0f) }
    val offsetY = remember { Animatable(0f) }
    val scale = remember { Animatable(1f) }
    val slopPx = with(density) { 14.dp.toPx() }
    val verticalCommitPx = with(density) { 170.dp.toPx() }

    var pillWidthPx by remember { mutableIntStateOf(900) }
    val horizontalCommitPx = (pillWidthPx * 0.42f).coerceAtLeast(with(density) { 130.dp.toPx() })
    val closeProg = (abs(offsetX.value) / horizontalCommitPx).coerceIn(0f, 1f)
    val liftProg = ((-offsetY.value) / verticalCommitPx).coerceIn(0f, 1f)

    Box(
        modifier = modifier
            .onGloballyPositioned { pillWidthPx = it.size.width.coerceAtLeast(1) }
            .graphicsLayer {
                clip = false
                translationX = offsetX.value
                translationY = offsetY.value
                scaleX = scale.value
                scaleY = scale.value
                rotationZ = (offsetX.value / pillWidthPx.toFloat()) * 4.5f
                alpha = if (offsetX.value != 0f) {
                    (1f - closeProg * 0.32f).coerceIn(0.65f, 1f)
                } else {
                    1f
                }
            }
            .pointerInput(pillWidthPx) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val tracker = VelocityTracker()
                    tracker.addPosition(down.uptimeMillis, down.position)

                    var axis = DragAxis.NONE
                    var rawDx = 0f
                    var rawDy = 0f
                    var hapticFired = false

                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            val vel = tracker.calculateVelocity()
                            when (axis) {
                                DragAxis.NONE -> {
                                    callbacksProvider()?.onVerticalDragProgress(0f, false)
                                    // Do not open the Music Sheet if a child transport button consumed this tap.
                                    if (!change.isConsumed) {
                                        callbacksProvider()?.onPillTap()
                                    }
                                }

                                DragAxis.HORIZONTAL -> {
                                    val pastDist = abs(offsetX.value) >= horizontalCommitPx
                                    val fastFlick = abs(vel.x) > 1500f &&
                                        abs(offsetX.value) >= horizontalCommitPx * 0.65f
                                    if (pastDist || fastFlick) {
                                        val dir = if (offsetX.value >= 0f) 1f else -1f
                                        scope.launch {
                                            offsetX.animateTo(
                                                dir * pillWidthPx * 1.25f,
                                                tween(190)
                                            )
                                            callbacksProvider()?.onSwipeDismiss()
                                            offsetX.snapTo(0f)
                                        }
                                    } else {
                                        scope.launch {
                                            offsetX.animateTo(
                                                0f,
                                                spring(
                                                    dampingRatio = 0.55f,
                                                    stiffness = 420f
                                                )
                                            )
                                        }
                                    }
                                }

                                DragAxis.VERTICAL_UP -> {
                                    val pastDist = (-offsetY.value) >= verticalCommitPx
                                    val fastFlingUp = vel.y < -1350f && (-offsetY.value) >= slopPx * 3f
                                    if (pastDist || fastFlingUp) {
                                        callbacksProvider()?.onVerticalDragProgress(0f, false)
                                        scope.launch {
                                            offsetY.animateTo(
                                                -verticalCommitPx * 2.2f,
                                                tween(190)
                                            )
                                            callbacksProvider()?.onFlingToVideoPlayer()
                                            offsetY.snapTo(0f)
                                            scale.snapTo(1f)
                                        }
                                    } else {
                                        callbacksProvider()?.onVerticalDragProgress(0f, false)
                                        scope.launch {
                                            offsetY.animateTo(
                                                0f,
                                                spring(
                                                    dampingRatio = 0.60f,
                                                    stiffness = 380f
                                                )
                                            )
                                        }
                                        scope.launch {
                                            scale.animateTo(
                                                1f,
                                                spring(
                                                    dampingRatio = 0.65f,
                                                    stiffness = 400f
                                                )
                                            )
                                        }
                                    }
                                }
                            }
                            break
                        }

                        val delta = change.positionChange()
                        tracker.addPosition(change.uptimeMillis, change.position)
                        rawDx += delta.x
                        rawDy += delta.y

                        if (axis == DragAxis.NONE) {
                            if (abs(rawDx) > slopPx && abs(rawDx) > abs(rawDy) * 1.15f) {
                                axis = DragAxis.HORIZONTAL
                            } else if (rawDy < -slopPx && abs(rawDy) > abs(rawDx) * 1.15f) {
                                axis = DragAxis.VERTICAL_UP
                            }
                        }

                        when (axis) {
                            DragAxis.HORIZONTAL -> {
                                change.consume()
                                // Forced rubber-band resistance (60% travel feel)
                                val resistedX = rawDx * 0.60f
                                val crossed = abs(resistedX) >= horizontalCommitPx
                                if (crossed && !hapticFired) {
                                    hapticFired = true
                                    hostView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                } else if (!crossed && hapticFired) {
                                    hapticFired = false
                                }
                                scope.launch { offsetX.snapTo(resistedX) }
                            }

                            DragAxis.VERTICAL_UP -> {
                                change.consume()
                                val clampedY = rawDy.coerceAtMost(0f)
                                val p = ((-clampedY) / verticalCommitPx).coerceIn(0f, 1f)
                                val locked = p >= 0.99f
                                if (locked && !hapticFired) {
                                    hapticFired = true
                                    hostView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                } else if (!locked && hapticFired) {
                                    hapticFired = false
                                }
                                callbacksProvider()?.onVerticalDragProgress(p, locked)
                                scope.launch {
                                    offsetY.snapTo(clampedY)
                                    scale.snapTo(1f + 0.08f * p)
                                }
                            }

                            DragAxis.NONE -> Unit
                        }
                    }
                }
            }
    ) {
        content(closeProg, liftProg)
    }
}

@Composable
private fun FloatingNavCapsule(
    tabs: List<NavTabSpec>,
    selectedIndex: Int,
    isLight: Boolean,
    backdropSource: View,
    onTabSelected: (Int) -> Unit
) {
    val density = LocalDensity.current
    val hostView = LocalView.current
    val scope = rememberCoroutineScope()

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

    val shape = RoundedCornerShape(34.dp)
    val inactiveTint = if (isLight) Color(0xFF3E3E48) else Color(0xFFD6D6E2)

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp)
            .height(68.dp)
            .offset { IntOffset(with(density) { dockInertia.value.dp.roundToPx() }, 0) }
            .shadow(10.dp, shape)
            .clip(shape)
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
                        lastHapticSlot = (startOffset.x / slotW).toInt().coerceIn(0, tabs.size - 1)
                        scope.launch {
                            dropletBloom.animateTo(1f, spring(dampingRatio = 0.68f, stiffness = 420f))
                        }
                    },
                    onHorizontalDrag = { change, dragAmount ->
                        change.consume()
                        val newProg = (change.position.x / slotW - 0.5f)
                            .coerceIn(0f, (tabs.size - 1).toFloat())
                        val slot = (change.position.x / slotW).toInt().coerceIn(0, tabs.size - 1)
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
                        val finalSlot = puckProgress.value.roundToInt().coerceIn(0, tabs.size - 1)
                        scope.launch { dropletBloom.animateTo(0f) }
                        scope.launch { dockInertia.animateTo(0f) }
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

        ConvxGlassChrome(
            isLight = isLight,
            glassAlpha = if (isLight) 0.88f else 0.80f,
            cornerRadiusDp = 34f,
            backdropSource = backdropSource
        )

        // Convx 2.0.5 Full-Slot Optical Lens Selection Puck
        val bloom = dropletBloom.value.coerceIn(0f, 1.3f)
        val puckW = slotW * (1f + 0.12f * bloom)
        val puckH = (dockH - padPx * 2f) + with(density) { 10.dp.toPx() * bloom }
        val puckLeft = padPx + puckProgress.value * slotW - (puckW - slotW) / 2f
        val puckTop = (dockH - puckH) / 2f

        Box(
            modifier = Modifier
                .offset { IntOffset(puckLeft.roundToInt(), puckTop.roundToInt()) }
                .width(with(density) { puckW.toDp() })
                .height(with(density) { puckH.toDp() })
                .clip(RoundedCornerShape(50))
                .graphicsLayer {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        bloom > 0.04f &&
                        puckW > 4f &&
                        puckH > 4f
                    ) {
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
            ComposeCanvas(modifier = Modifier.fillMaxSize()) {
                val cr = CornerRadius(size.height / 2f, size.height / 2f)
                drawRoundRect(
                    color = if (isLight) {
                        Color.Black.copy(alpha = 0.06f)
                    } else {
                        Color.White.copy(alpha = 0.09f)
                    },
                    cornerRadius = cr
                )
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.22f + 0.35f * bloom),
                    cornerRadius = cr,
                    style = Stroke(width = 1.dp.toPx())
                )
            }
        }

        // Crisp Tab Icons & Labels
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            tabs.forEachIndexed { index, tab ->
                val isActive = index == selectedIndex
                val tint by animateColorAsState(
                    targetValue = if (isActive) Color(0xFFFF3B30) else inactiveTint,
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

@Composable
private fun ConvxGlassChrome(
    isLight: Boolean,
    glassAlpha: Float,
    cornerRadiusDp: Float,
    backdropSource: View?,
    closeProgress: Float = 0f,
    liftProgress: Float = 0f
) {
    ComposeCanvas(modifier = Modifier.fillMaxSize()) {
        val crPx = cornerRadiusDp.dp.toPx()
        val cr = CornerRadius(crPx, crPx)
        val topBase = if (isLight) {
            Color(0xFFF6F6FA).copy(alpha = glassAlpha.coerceIn(0.65f, 0.96f))
        } else {
            Color(0xFF1A1A22).copy(alpha = glassAlpha.coerceIn(0.68f, 0.96f))
        }
        val botBase = if (isLight) {
            Color(0xFFFFFFFF).copy(alpha = (glassAlpha + 0.06f).coerceIn(0.72f, 0.98f))
        } else {
            Color(0xFF101016).copy(alpha = (glassAlpha + 0.08f).coerceIn(0.75f, 0.98f))
        }
        drawRoundRect(
            brush = Brush.verticalGradient(colors = listOf(topBase, botBase)),
            cornerRadius = cr
        )
        if (closeProgress > 0.05f) {
            drawRoundRect(
                color = Color(0xFFFF3B30).copy(alpha = 0.26f * closeProgress),
                cornerRadius = cr
            )
        }
        if (liftProgress > 0.05f) {
            drawRoundRect(
                color = Color(0xFFFFFFFF).copy(alpha = 0.16f * liftProgress),
                cornerRadius = cr
            )
        }
        val rimColors = if (isLight) {
            listOf(Color(0x40FFFFFF), Color(0x22000000), Color(0x28FFFFFF))
        } else {
            listOf(Color(0x48FFFFFF), Color(0x14FFFFFF), Color(0x24FFFFFF))
        }
        drawRoundRect(
            brush = Brush.linearGradient(
                colors = rimColors,
                start = Offset.Zero,
                end = Offset(size.width, size.height)
            ),
            size = Size(size.width, size.height),
            cornerRadius = cr,
            style = Stroke(width = 1.dp.toPx())
        )
    }
}

@Composable
private fun PillArtworkBox(
    thumbBitmap: ImageBitmap?,
    size: Dp,
    radius: Dp
) {
    val shape = RoundedCornerShape(radius)
    Box(
        modifier = Modifier
            .size(size)
            .clip(shape)
            .background(
                Brush.linearGradient(
                    listOf(Color(0xFF3A1C71), Color(0xFFD76D77))
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        if (thumbBitmap != null) {
            Image(
                bitmap = thumbBitmap,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Icon(
                painter = painterResource(id = R.drawable.ic_headset),
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(size * 0.48f)
            )
        }
    }
}

@Composable
private fun CompactWaveformStrip(
    isPlaying: Boolean,
    isLight: Boolean,
    modifier: Modifier = Modifier
) {
    val infiniteTransition = rememberInfiniteTransition(label = "pillWave")
    val phase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = (Math.PI * 2.0).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "pillWavePhase"
    )
    val bars = 10
    val activeCol = Color(0xFFFF3B30)
    val inactiveCol = if (isLight) Color(0x33000000) else Color(0x3DFFFFFF)

    ComposeCanvas(modifier = modifier) {
        val barW = (size.width / (bars * 1.9f)).coerceAtLeast(1.8f)
        val gap = (size.width - bars * barW) / (bars - 1).coerceAtLeast(1)
        for (i in 0 until bars) {
            val factor = if (isPlaying) {
                0.32f + 0.68f * ((sin(phase + i * 0.8f) + 1f) * 0.5f)
            } else {
                0.26f + 0.22f * ((i % 3) / 2f)
            }
            val barH = size.height * factor
            val x = i * (barW + gap)
            val y = (size.height - barH) / 2f
            drawRoundRect(
                color = if (i < 6) activeCol else inactiveCol,
                topLeft = Offset(x, y),
                size = Size(barW, barH),
                cornerRadius = CornerRadius(barW / 2f, barW / 2f)
            )
        }
    }
}

@Composable
private fun UnboxedIconBtn(
    iconRes: Int,
    tint: Color,
    size: Dp,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            painter = painterResource(id = iconRes),
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(size * 0.62f)
        )
    }
}

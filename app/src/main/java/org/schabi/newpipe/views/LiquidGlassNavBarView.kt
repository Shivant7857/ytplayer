package org.schabi.newpipe.views

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.util.AttributeSet
import android.view.Choreographer
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewOutlineProvider
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.ImageView
import kotlin.math.abs
import kotlin.math.sign

class LiquidGlassNavBarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    interface OnTabSelectedListener {
        fun onTabSelected(index: Int)
    }

    private val density = resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val tabCount = 4

    // Live backdrop capture & blur layer
    private val backdropImageView: ImageView
    private var backdropSource: View? = null
    private var backdropBitmap: Bitmap? = null
    private var backdropCanvas: Canvas? = null
    private var isCapturing = false
    private var lastCaptureMs = 0L
    private val sourceLoc = IntArray(2)
    private val dockLoc = IntArray(2)

    // Spring physics state (puck X, droplet expand 0..1, dock inertia nudge)
    private var currentPuckX = 0f
    private var targetPuckX = 0f
    private var puckVelX = 0f

    private var dropletScale = 0f // 0 = resting pill, 1 = overflowing water droplet
    private var targetDroplet = 0f
    private var dropletVel = 0f

    private var dockNudgeX = 0f
    private var targetDockNudgeX = 0f
    private var dockNudgeVel = 0f

    private var isDragging = false
    private var dragStartX = 0f
    private var lastHapticSlot = -1
    private var selectedIndex = 0
    private var springRunning = false
    private var lastFrameNs = 0L

    var onTabSelectedListener: OnTabSelectedListener? = null

    // Paints for glass rim, droplet lens, and specular highlights
    private val tintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(145, 16, 16, 22)
    }
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.1f * density
    }
    private val puckFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val puckRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.25f * density
    }
    private val puckClipPath = Path()
    private val puckRect = RectF()
    private val dockRect = RectF()
    private val lensMatrix = Matrix()

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!springRunning) return
            val dt = if (lastFrameNs == 0L) {
                0.016f
            } else {
                ((frameTimeNanos - lastFrameNs) / 1_000_000_000f).coerceIn(0.001f, 0.033f)
            }
            lastFrameNs = frameTimeNanos

            // Critically/under-damped spring step
            val stiffness = 380f
            val damping = 24f

            if (!isDragging) {
                val forceX = (targetPuckX - currentPuckX) * stiffness - puckVelX * damping
                puckVelX += forceX * dt
                currentPuckX += puckVelX * dt
            }

            val forceDrop = (targetDroplet - dropletScale) * 420f - dropletVel * 22f
            dropletVel += forceDrop * dt
            dropletScale = (dropletScale + dropletVel * dt).coerceIn(0f, 1.35f)

            val forceNudge = (targetDockNudgeX - dockNudgeX) * 340f - dockNudgeVel * 22f
            dockNudgeVel += forceNudge * dt
            dockNudgeX += dockNudgeVel * dt
            translationX = dockNudgeX

            invalidate()

            val settled = !isDragging &&
                abs(targetPuckX - currentPuckX) < 0.4f && abs(puckVelX) < 1f &&
                abs(targetDroplet - dropletScale) < 0.005f && abs(dropletVel) < 0.02f &&
                abs(targetDockNudgeX - dockNudgeX) < 0.2f && abs(dockNudgeVel) < 0.5f

            if (settled) {
                currentPuckX = targetPuckX
                dropletScale = targetDroplet
                dockNudgeX = targetDockNudgeX
                translationX = dockNudgeX
                springRunning = false
                lastFrameNs = 0L
                invalidate()
            } else {
                Choreographer.getInstance().postFrameCallback(this)
            }
        }
    }

    private val preDrawListener = ViewTreeObserver.OnPreDrawListener {
        captureBackdropIfNeeded()
        true
    }

    init {
        setWillNotDraw(false)
        clipChildren = false
        clipToPadding = false

        backdropImageView = ImageView(context).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
            scaleType = ImageView.ScaleType.FIT_XY
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, view.height / 2f)
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setRenderEffect(
                    RenderEffect.createBlurEffect(28f, 28f, Shader.TileMode.CLAMP)
                )
            }
        }
        addView(backdropImageView, 0)
    }

    fun attachBackdropSource(sourceView: View?) {
        backdropSource?.viewTreeObserver?.removeOnPreDrawListener(preDrawListener)
        backdropSource = sourceView
        sourceView?.viewTreeObserver?.addOnPreDrawListener(preDrawListener)
        post { captureBackdropIfNeeded(force = true) }
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        backdropSource?.viewTreeObserver?.removeOnPreDrawListener(preDrawListener)
        springRunning = false
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0) {
            rimPaint.shader = LinearGradient(
                0f,
                0f,
                w.toFloat(),
                h.toFloat(),
                intArrayOf(0x58FFFFFF, 0x1EFFFFFF, 0x10FFFFFF),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
            currentPuckX = slotLeftX(selectedIndex)
            targetPuckX = currentPuckX
            captureBackdropIfNeeded(force = true)
        }
    }

    private fun slotWidth(): Float {
        val pad = 5f * density
        return ((width - pad * 2f) / tabCount).coerceAtLeast(1f)
    }

    private fun slotLeftX(index: Int): Float {
        val pad = 5f * density
        return pad + index.coerceIn(0, tabCount - 1) * slotWidth()
    }

    fun selectTab(index: Int, animate: Boolean) {
        val clamped = index.coerceIn(0, tabCount - 1)
        selectedIndex = clamped
        if (width <= 0) {
            post { selectTab(clamped, animate) }
            return
        }
        val destX = slotLeftX(clamped)
        if (!animate) {
            currentPuckX = destX
            targetPuckX = destX
            dropletScale = 0f
            targetDroplet = 0f
            invalidate()
            return
        }
        val delta = destX - currentPuckX
        targetPuckX = destX
        if (abs(delta) > 2f) {
            // Brief water-droplet bloom & dock liquid inertia during tab switch
            dropletScale = 0.65f
            targetDroplet = 0f
            dockNudgeX = (4f * density) * sign(delta) * (abs(delta) / width).coerceIn(0.25f, 1f)
            targetDockNudgeX = 0f
        }
        startSpring()
    }

    private fun startSpring() {
        if (!springRunning) {
            springRunning = true
            lastFrameNs = 0L
            Choreographer.getInstance().postFrameCallback(frameCallback)
        }
    }

    private fun captureBackdropIfNeeded(force: Boolean = false) {
        val src = backdropSource ?: return
        if (isCapturing || width <= 0 || height <= 0 || src.width <= 0 || src.height <= 0) return
        val now = System.currentTimeMillis()
        if (!force && now - lastCaptureMs < 24L) return // ~40fps capture cap
        lastCaptureMs = now

        val scale = 4 // 1/4th resolution for fast GPU blur
        val bmpW = (width / scale).coerceAtLeast(1)
        val bmpH = (height / scale).coerceAtLeast(1)

        if (backdropBitmap == null || backdropBitmap?.width != bmpW || backdropBitmap?.height != bmpH) {
            backdropBitmap?.recycle()
            backdropBitmap = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
            backdropCanvas = Canvas(backdropBitmap!!)
            backdropImageView.setImageBitmap(backdropBitmap)
        }

        val c = backdropCanvas ?: return
        isCapturing = true
        try {
            src.getLocationInWindow(sourceLoc)
            getLocationInWindow(dockLoc)
            val dx = (dockLoc[0] - sourceLoc[0]).toFloat()
            val dy = (dockLoc[1] - sourceLoc[1]).toFloat()

            c.save()
            c.drawColor(Color.BLACK, PorterDuff.Mode.SRC)
            c.scale(1f / scale, 1f / scale)
            c.translate(-dx, -dy)
            src.draw(c)
            c.restore()
            backdropImageView.invalidate()
        } catch (_: Throwable) {
            // Ignore transient draw states
        } finally {
            isCapturing = false
        }
    }

    override fun drawChild(canvas: Canvas, child: View, drawingTime: Long): Boolean {
        val result = super.drawChild(canvas, child, drawingTime)
        if (child === backdropImageView) {
            drawGlassAndDropletPuck(canvas)
        }
        return result
    }

    private fun drawGlassAndDropletPuck(canvas: Canvas) {
        if (width <= 0 || height <= 0) return
        val radius = height / 2f
        dockRect.set(0.5f, 0.5f, width - 0.5f, height - 0.5f)

        // Frosted dark glass tint + two-sided specular rim over the blurred backdrop
        canvas.drawRoundRect(dockRect, radius, radius, tintPaint)
        canvas.drawRoundRect(dockRect, radius, radius, rimPaint)

        val sw = slotWidth()
        val extraW = sw * 0.14f * dropletScale
        val baseH = height - 10f * density
        val extraH = 14f * density * dropletScale // Overflows dock top & bottom when dragging!

        val left = currentPuckX - extraW / 2f
        val top = (height - baseH) / 2f - extraH / 2f
        val right = currentPuckX + sw + extraW / 2f
        val bottom = top + baseH + extraH
        val puckR = (bottom - top) / 2f

        puckRect.set(left, top, right, bottom)
        puckClipPath.reset()
        puckClipPath.addRoundRect(puckRect, puckR, puckR, Path.Direction.CW)

        // Inside the droplet puck: crystal-clear magnified slice of backdrop!
        val bmp = backdropBitmap
        if (bmp != null && dropletScale > 0.05f) {
            canvas.save()
            canvas.clipPath(puckClipPath)
            lensMatrix.reset()
            val scaleX = width.toFloat() / bmp.width
            val scaleY = height.toFloat() / bmp.height
            lensMatrix.setScale(scaleX, scaleY)
            val mag = 1f + 0.08f * dropletScale
            lensMatrix.postScale(mag, mag, puckRect.centerX(), puckRect.centerY())
            canvas.drawBitmap(bmp, lensMatrix, null)
            canvas.restore()
        }

        // Translucent frosted glass highlight inside puck
        val fillAlphaTop = (62 + (46 * dropletScale)).toInt().coerceIn(0, 140)
        val fillAlphaBot = (32 + (18 * dropletScale)).toInt().coerceIn(0, 90)
        puckFillPaint.shader = LinearGradient(
            left,
            top,
            left,
            bottom,
            Color.argb(fillAlphaTop, 255, 255, 255),
            Color.argb(fillAlphaBot, 255, 255, 255),
            Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(puckRect, puckR, puckR, puckFillPaint)

        // Bright specular water-droplet rim
        val rimTopAlpha = (120 + (110 * dropletScale)).toInt().coerceIn(0, 255)
        puckRimPaint.shader = LinearGradient(
            left,
            top,
            right,
            bottom,
            intArrayOf(
                Color.argb(rimTopAlpha, 255, 255, 255),
                Color.argb(55, 255, 255, 255),
                Color.argb(rimTopAlpha / 2, 255, 255, 255)
            ),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(puckRect, puckR, puckR, puckRimPaint)
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragStartX = ev.x
                isDragging = false
            }

            MotionEvent.ACTION_MOVE -> {
                if (abs(ev.x - dragStartX) > touchSlop) {
                    isDragging = true
                    targetDroplet = 1.0f
                    lastHapticSlot = ((ev.x - 5f * density) / slotWidth())
                        .toInt().coerceIn(0, tabCount - 1)
                    startSpring()
                    return true
                }
            }
        }
        return super.onInterceptTouchEvent(ev)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val pad = 5f * density
        val sw = slotWidth()
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragStartX = event.x
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (!isDragging && abs(event.x - dragStartX) > touchSlop) {
                    isDragging = true
                    targetDroplet = 1.0f
                    startSpring()
                }
                if (isDragging) {
                    currentPuckX = (event.x - sw / 2f).coerceIn(pad, width - pad - sw)
                    targetPuckX = currentPuckX
                    val dx = event.x - dragStartX
                    targetDockNudgeX = (4.5f * density) * (dx / width).coerceIn(-1f, 1f)
                    dockNudgeX = targetDockNudgeX
                    translationX = dockNudgeX

                    val slot = ((event.x - pad) / sw).toInt().coerceIn(0, tabCount - 1)
                    if (slot != lastHapticSlot) {
                        lastHapticSlot = slot
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    }
                    invalidate()
                }
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val finalSlot = ((event.x - pad) / sw).toInt().coerceIn(0, tabCount - 1)
                isDragging = false
                targetDroplet = 0f
                targetDockNudgeX = 0f
                selectTab(finalSlot, animate = true)
                onTabSelectedListener?.onTabSelected(finalSlot)
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}

package org.schabi.newpipe.util

import android.annotation.SuppressLint
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.OvershootInterpolator
import kotlin.math.abs
import kotlin.math.sign

object LiquidGlassHelper {

    private val springInterpolator = OvershootInterpolator(2.0f)
    private val puckInterpolator = OvershootInterpolator(1.35f)

    @JvmStatic
    @SuppressLint("ClickableViewAccessibility")
    fun applyElasticTouch(vararg views: View?) {
        for (view in views) {
            if (view == null) continue
            view.setOnTouchListener { v, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        v.animate()
                            .scaleX(0.92f)
                            .scaleY(0.92f)
                            .setDuration(85L)
                            .setInterpolator(null)
                            .start()
                    }

                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        v.animate()
                            .scaleX(1.0f)
                            .scaleY(1.0f)
                            .setDuration(240L)
                            .setInterpolator(springInterpolator)
                            .start()
                    }
                }
                false
            }
        }
    }

    @JvmStatic
    fun moveNavPuck(
        puck: View?,
        dock: View?,
        tabIndex: Int,
        tabCount: Int,
        animate: Boolean
    ) {
        if (puck == null || dock == null || tabCount <= 0) return
        val runMove = Runnable {
            val dockWidth = dock.width
            if (dockWidth <= 0) return@Runnable
            val density = dock.resources.displayMetrics.density
            val padPx = (5 * density).toInt()
            val usableWidth = (dockWidth - padPx * 2).coerceAtLeast(1)
            val slotWidth = usableWidth.toFloat() / tabCount

            val lp = puck.layoutParams
            val targetW = slotWidth.toInt()
            if (lp.width != targetW) {
                lp.width = targetW
                puck.layoutParams = lp
            }

            val targetX = padPx + (tabIndex.coerceIn(0, tabCount - 1) * slotWidth)
            val delta = targetX - puck.translationX
            val inertiaNudge = (4f * density) * sign(delta) *
                (abs(delta) / dockWidth).coerceIn(0f, 1f)

            if (animate) {
                // Whole-dock liquid inertia nudge (Convx panelOffset)
                if (abs(inertiaNudge) > 0.3f) {
                    dock.animate()
                        .translationX(inertiaNudge)
                        .setDuration(110L)
                        .withEndAction {
                            dock.animate()
                                .translationX(0f)
                                .setDuration(220L)
                                .setInterpolator(puckInterpolator)
                                .start()
                        }
                        .start()
                }
                // Puck stretch & damped spring glide
                puck.animate()
                    .translationX(targetX)
                    .scaleX(1.12f)
                    .scaleY(0.94f)
                    .setDuration(150L)
                    .withEndAction {
                        puck.animate()
                            .scaleX(1.0f)
                            .scaleY(1.0f)
                            .setDuration(220L)
                            .setInterpolator(puckInterpolator)
                            .start()
                    }
                    .start()
            } else {
                puck.translationX = targetX
            }
        }
        if (dock.width > 0) {
            runMove.run()
        } else {
            dock.post(runMove)
        }
    }

    interface OnTabSelectedListener {
        fun onTabSelected(index: Int)
    }

    @JvmStatic
    @SuppressLint("ClickableViewAccessibility")
    fun setupDraggableNavDock(
        dock: View?,
        puck: View?,
        tabCount: Int,
        listener: OnTabSelectedListener
    ) {
        if (dock == null || puck == null || tabCount <= 0) return
        val touchSlop = ViewConfiguration.get(dock.context).scaledTouchSlop
        var startX = 0f
        var dragging = false
        var lastHapticSlot = -1

        dock.setOnTouchListener { v, event ->
            val dockWidth = v.width
            if (dockWidth <= 0) return@setOnTouchListener false
            val density = v.resources.displayMetrics.density
            val padPx = (5 * density).toInt()
            val usableWidth = (dockWidth - padPx * 2).coerceAtLeast(1)
            val slotWidth = usableWidth.toFloat() / tabCount

            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = event.x
                    dragging = false
                    lastHapticSlot = ((event.x - padPx) / slotWidth)
                        .toInt().coerceIn(0, tabCount - 1)
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = event.x - startX
                    if (!dragging && abs(dx) > touchSlop) {
                        dragging = true
                        puck.animate()
                            .scaleX(1.14f)
                            .scaleY(1.06f)
                            .setDuration(90L)
                            .start()
                    }
                    if (dragging) {
                        val clampedX = (event.x - slotWidth / 2f)
                            .coerceIn(padPx.toFloat(), dockWidth - padPx - slotWidth)
                        puck.translationX = clampedX
                        // Live liquid inertia nudge on dock while dragging
                        val nudge = (4f * density) * (dx / dockWidth).coerceIn(-1f, 1f)
                        v.translationX = nudge

                        val currentSlot = ((event.x - padPx) / slotWidth)
                            .toInt().coerceIn(0, tabCount - 1)
                        if (currentSlot != lastHapticSlot) {
                            lastHapticSlot = currentSlot
                            v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        }
                        return@setOnTouchListener true
                    }
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragging) {
                        dragging = false
                        v.animate()
                            .translationX(0f)
                            .setDuration(200L)
                            .setInterpolator(puckInterpolator)
                            .start()
                        val finalSlot = ((event.x - padPx) / slotWidth)
                            .toInt().coerceIn(0, tabCount - 1)
                        moveNavPuck(puck, v, finalSlot, tabCount, true)
                        listener.onTabSelected(finalSlot)
                        return@setOnTouchListener true
                    }
                }
            }
            false
        }
    }
}

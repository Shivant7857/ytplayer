package org.schabi.newpipe.views

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.view.View

object YtSkeletonHelper {
    private val TAG_ANIM = "yt_skeleton_anim".hashCode()

    @JvmStatic
    fun show(view: View?) {
        if (view == null) return
        view.visibility = View.VISIBLE
        val existing = view.getTag(TAG_ANIM) as? ObjectAnimator
        if (existing != null && existing.isRunning) return

        val anim = ObjectAnimator.ofFloat(view, View.ALPHA, 0.45f, 1.0f).apply {
            duration = 800L
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            start()
        }
        view.setTag(TAG_ANIM, anim)
    }

    @JvmStatic
    fun hide(view: View?) {
        if (view == null) return
        (view.getTag(TAG_ANIM) as? ObjectAnimator)?.cancel()
        view.setTag(TAG_ANIM, null)
        view.alpha = 1.0f
        view.visibility = View.GONE
    }
}

package org.schabi.newpipe.views;

import android.content.Context;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Root container for {@link org.schabi.newpipe.fragments.detail.VideoDetailFragment}.
 * In normal expanded mode it behaves as a standard {@link FrameLayout}.
 * When {@code miniMode} is enabled, touches outside {@code miniTarget} pass straight
 * through to underlying views, while touches inside {@code miniTarget} allow dragging
 * or tapping to expand (except clicks on internal mini action buttons).
 */
public class InAppMiniPlayerRootLayout extends FrameLayout {

    private boolean miniMode = false;
    @Nullable
    private View miniTarget;
    @Nullable
    private Runnable onTapExpand;
    private final int touchSlop;

    private float downRawX;
    private float downRawY;
    private float startTransX;
    private float startTransY;
    private boolean isDragging = false;
    private boolean touchStartedOnButton = false;

    public InAppMiniPlayerRootLayout(@NonNull final Context context) {
        this(context, null);
    }

    public InAppMiniPlayerRootLayout(@NonNull final Context context,
                                     @Nullable final AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public InAppMiniPlayerRootLayout(@NonNull final Context context,
                                     @Nullable final AttributeSet attrs,
                                     final int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
    }

    public void setMiniMode(final boolean enabled) {
        this.miniMode = enabled;
        this.isDragging = false;
        this.touchStartedOnButton = false;
    }

    public boolean isMiniMode() {
        return miniMode;
    }

    public void setMiniTarget(@Nullable final View target) {
        this.miniTarget = target;
    }

    public void setOnTapExpand(@Nullable final Runnable callback) {
        this.onTapExpand = callback;
    }

    private RectF getMiniTargetRect() {
        if (miniTarget == null) {
            return null;
        }
        final float left = miniTarget.getLeft() + miniTarget.getTranslationX();
        final float top = miniTarget.getTop() + miniTarget.getTranslationY();
        return new RectF(left, top, left + miniTarget.getWidth(), top + miniTarget.getHeight());
    }

    private boolean isInsideInteractiveMiniButton(final float rawX, final float rawY) {
        if (miniTarget == null) {
            return false;
        }
        final int[] loc = new int[2];
        final View playBtn = miniTarget.findViewWithTag("yt_inapp_mini_play_btn");
        if (playBtn != null && playBtn.getVisibility() == View.VISIBLE) {
            playBtn.getLocationOnScreen(loc);
            if (rawX >= loc[0] && rawX <= loc[0] + playBtn.getWidth()
                    && rawY >= loc[1] && rawY <= loc[1] + playBtn.getHeight()) {
                return true;
            }
        }
        final View audioBtn = miniTarget.findViewWithTag("yt_inapp_mini_audio_btn");
        if (audioBtn != null && audioBtn.getVisibility() == View.VISIBLE) {
            audioBtn.getLocationOnScreen(loc);
            if (rawX >= loc[0] && rawX <= loc[0] + audioBtn.getWidth()
                    && rawY >= loc[1] && rawY <= loc[1] + audioBtn.getHeight()) {
                return true;
            }
        }
        final View closeBtn = miniTarget.findViewWithTag("yt_inapp_mini_close_btn");
        if (closeBtn != null && closeBtn.getVisibility() == View.VISIBLE) {
            closeBtn.getLocationOnScreen(loc);
            if (rawX >= loc[0] && rawX <= loc[0] + closeBtn.getWidth()
                    && rawY >= loc[1] && rawY <= loc[1] + closeBtn.getHeight()) {
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean dispatchTouchEvent(final MotionEvent ev) {
        if (!miniMode || miniTarget == null) {
            return super.dispatchTouchEvent(ev);
        }

        final int action = ev.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            final RectF rect = getMiniTargetRect();
            if (rect == null || !rect.contains(ev.getX(), ev.getY())) {
                return false;
            }
            downRawX = ev.getRawX();
            downRawY = ev.getRawY();
            startTransX = miniTarget.getTranslationX();
            startTransY = miniTarget.getTranslationY();
            isDragging = false;
            touchStartedOnButton = isInsideInteractiveMiniButton(downRawX, downRawY);
            super.dispatchTouchEvent(ev);
            return true;
        }

        if (touchStartedOnButton) {
            return super.dispatchTouchEvent(ev);
        }

        final float dx = ev.getRawX() - downRawX;
        final float dy = ev.getRawY() - downRawY;
        if (action == MotionEvent.ACTION_MOVE) {
            if (!isDragging && Math.hypot(dx, dy) > touchSlop) {
                isDragging = true;
                final MotionEvent cancel = MotionEvent.obtain(ev);
                cancel.setAction(MotionEvent.ACTION_CANCEL);
                super.dispatchTouchEvent(cancel);
                cancel.recycle();
            }
            if (isDragging) {
                final float minTransX = -miniTarget.getLeft();
                final float maxTransX = Math.max(0f, getWidth() - miniTarget.getWidth()
                        - miniTarget.getLeft());
                final float minTransY = -miniTarget.getTop();
                final float maxTransY = Math.max(0f, getHeight() - miniTarget.getHeight()
                        - miniTarget.getTop());
                miniTarget.setTranslationX(
                        Math.max(minTransX, Math.min(maxTransX, startTransX + dx)));
                miniTarget.setTranslationY(
                        Math.max(minTransY, Math.min(maxTransY, startTransY + dy)));
                return true;
            }
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            if (isDragging) {
                // Snap cleanly towards nearest left/right horizontal margin
                final float marginPx = 12f * getResources().getDisplayMetrics().density;
                final float curLeft = miniTarget.getLeft() + miniTarget.getTranslationX();
                final float center = curLeft + miniTarget.getWidth() * 0.5f;
                final float targetLeft = (center < getWidth() * 0.5f)
                        ? marginPx
                        : Math.max(marginPx, getWidth() - miniTarget.getWidth() - marginPx);
                miniTarget.animate()
                        .translationX(targetLeft - miniTarget.getLeft())
                        .setDuration(180L)
                        .start();
                isDragging = false;
                return true;
            } else if (action == MotionEvent.ACTION_UP && onTapExpand != null) {
                onTapExpand.run();
                return true;
            }
        }
        return super.dispatchTouchEvent(ev);
    }
}

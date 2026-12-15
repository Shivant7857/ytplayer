package org.schabi.newpipe.player.ui;

import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;
import static org.schabi.newpipe.MainActivity.DEBUG;
import static org.schabi.newpipe.player.helper.PlayerHelper.getMinimumVideoHeight;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.animation.AnticipateInterpolator;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.math.MathUtils;

import com.google.android.exoplayer2.ui.AspectRatioFrameLayout;
import com.google.android.exoplayer2.ui.SubtitleView;

import org.schabi.newpipe.R;
import org.schabi.newpipe.databinding.PlayerBinding;
import org.schabi.newpipe.databinding.PlayerPopupCloseOverlayBinding;
import org.schabi.newpipe.player.Player;
import org.schabi.newpipe.player.gesture.BasePlayerGestureListener;
import org.schabi.newpipe.player.gesture.PopupPlayerGestureListener;
import org.schabi.newpipe.player.helper.PlayerHelper;
import org.schabi.newpipe.util.DeviceUtils;
import org.schabi.newpipe.util.ThemeHelper;

public final class PopupPlayerUi extends VideoPlayerUi {
    private static final String TAG = PopupPlayerUi.class.getSimpleName();

    /**
     * Maximum opacity allowed for Android 12 and higher to allow touches on other apps when using
     * NewPipe's popup player.
     *
     * <p>
     * This value is hardcoded instead of being get dynamically with the method linked of the
     * constant documentation below, because it is not static and popup player layout parameters
     * are generated with static methods.
     * </p>
     *
     * @see WindowManager.LayoutParams#FLAG_NOT_TOUCHABLE
     */
    private static final float MAXIMUM_OPACITY_ALLOWED_FOR_S_AND_HIGHER = 0.8f;

    /*//////////////////////////////////////////////////////////////////////////
    // Popup player
    //////////////////////////////////////////////////////////////////////////*/

    private PlayerPopupCloseOverlayBinding closeOverlayBinding;

    private boolean isPopupClosing = false;

    private static final long YT_MINI_CONTROLS_HIDE_DELAY_MS = 2500L;

    private int screenWidth;
    private int screenHeight;
    private android.widget.ImageButton ytMiniPlayPauseBtn;
    private android.widget.ImageButton ytMiniCloseBtn;
    private android.widget.ProgressBar ytMiniProgressBar;
    private android.view.TextureView ytMiniTextureView;
    private View.OnLayoutChangeListener ytMiniCornerLayoutListener;
    private float ytMiniRadiusPx;
    private final Handler ytMiniControlsHandler = new Handler(Looper.getMainLooper());
    private final Runnable ytMiniHideRunnable = this::hideYtMiniOverlayControls;

    /*//////////////////////////////////////////////////////////////////////////
    // Popup player window manager
    //////////////////////////////////////////////////////////////////////////*/

    public static final int IDLE_WINDOW_FLAGS = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            | WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM;
    public static final int ONGOING_PLAYBACK_WINDOW_FLAGS = IDLE_WINDOW_FLAGS
            | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON;

    private WindowManager.LayoutParams popupLayoutParams; // null if player is not popup
    private final WindowManager windowManager;


    /*//////////////////////////////////////////////////////////////////////////
    // Constructor, setup, destroy
    //////////////////////////////////////////////////////////////////////////*/
    //region Constructor, setup, destroy

    public PopupPlayerUi(@NonNull final Player player,
                         @NonNull final PlayerBinding playerBinding) {
        super(player, playerBinding);
        windowManager = ContextCompat.getSystemService(context, WindowManager.class);
    }

    @Override
    public void setupAfterIntent() {
        super.setupAfterIntent();
        initPopup();
        initPopupCloseOverlay();
    }

    @Override
    BasePlayerGestureListener buildGestureListener() {
        return new PopupPlayerGestureListener(this);
    }

    @SuppressLint("RtlHardcoded")
    private void initPopup() {
        if (DEBUG) {
            Log.d(TAG, "initPopup() called");
        }

        // Popup is already added to windowManager
        if (popupHasParent()) {
            return;
        }

        updateScreenSize();

        popupLayoutParams = retrievePopupLayoutParamsFromPrefs();
        binding.surfaceView.setHeights(popupLayoutParams.height, popupLayoutParams.height);

        checkPopupPositionBounds();

        binding.loadingPanel.setMinimumWidth(popupLayoutParams.width);
        binding.loadingPanel.setMinimumHeight(popupLayoutParams.height);

        windowManager.addView(binding.getRoot(), popupLayoutParams);
        setupVideoSurfaceIfNeeded(); // now there is a parent, we can setup video surface
        setupYtMiniOverlay();

        // Popup doesn't have aspectRatio selector, using FIT automatically
        setResizeMode(AspectRatioFrameLayout.RESIZE_MODE_FIT);
    }

    @Override
    public void setupVideoSurfaceIfNeeded() {
        if (player.getExoPlayer() == null || binding.getRoot().getParent() == null) {
            return;
        }
        final View root = binding.getRoot();
        if (!(root instanceof android.view.ViewGroup)) {
            super.setupVideoSurfaceIfNeeded();
            return;
        }
        final android.view.ViewGroup rootGroup = (android.view.ViewGroup) root;
        if (ytMiniRadiusPx <= 0f) {
            ytMiniRadiusPx = DeviceUtils.dpToPx(18, context);
        }
        if (ytMiniTextureView == null) {
            ytMiniTextureView = new android.view.TextureView(context);
            final android.widget.RelativeLayout.LayoutParams texLp =
                    new android.widget.RelativeLayout.LayoutParams(
                            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                            android.view.ViewGroup.LayoutParams.MATCH_PARENT);
            texLp.addRule(android.widget.RelativeLayout.CENTER_IN_PARENT);
            ytMiniTextureView.setLayoutParams(texLp);
            final int surfIdx = rootGroup.indexOfChild(binding.surfaceView);
            rootGroup.addView(ytMiniTextureView, Math.max(0, surfIdx + 1));
        }
        binding.surfaceView.setVisibility(View.GONE);
        applyPopupRoundedOutline(ytMiniTextureView, ytMiniRadiusPx);
        player.getExoPlayer().clearVideoSurface();
        player.getExoPlayer().setVideoTextureView(ytMiniTextureView);
    }

    private void applyPopupRoundedOutline(@NonNull final View target, final float radiusPx) {
        target.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(final View view, final android.graphics.Outline outline) {
                if (view.getWidth() > 0 && view.getHeight() > 0) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radiusPx);
                }
            }
        });
        target.setClipToOutline(true);
        target.invalidateOutline();
    }

    private void applySurfaceCornerRadius(final float radiusPx) {
        if (binding == null) {
            return;
        }
        binding.getRoot().invalidateOutline();
        if (ytMiniTextureView != null) {
            ytMiniTextureView.invalidateOutline();
        }
        binding.surfaceView.invalidateOutline();
        binding.surfaceForeground.invalidateOutline();
        binding.loadingPanel.invalidateOutline();
        binding.endScreen.invalidateOutline();
    }

    private void clearPopupRoundedOutline(@NonNull final View target) {
        target.setClipToOutline(false);
        target.setOutlineProvider(android.view.ViewOutlineProvider.BACKGROUND);
    }

    private void setupYtMiniOverlay() {
        final View root = binding.getRoot();
        final float radiusPx = DeviceUtils.dpToPx(18, context);
        ytMiniRadiusPx = radiusPx;
        final android.graphics.drawable.GradientDrawable roundedBlackBg =
                new android.graphics.drawable.GradientDrawable();
        roundedBlackBg.setColor(android.graphics.Color.BLACK);
        roundedBlackBg.setCornerRadius(radiusPx);
        root.setBackground(roundedBlackBg);
        binding.surfaceForeground.setBackground(
                roundedBlackBg.getConstantState().newDrawable().mutate());
        binding.loadingPanel.setBackground(
                roundedBlackBg.getConstantState().newDrawable().mutate());
        applyPopupRoundedOutline(root, radiusPx);
        applyPopupRoundedOutline(binding.surfaceView, radiusPx);
        applyPopupRoundedOutline(binding.surfaceForeground, radiusPx);
        applyPopupRoundedOutline(binding.loadingPanel, radiusPx);
        applyPopupRoundedOutline(binding.endScreen, radiusPx);
        applySurfaceCornerRadius(radiusPx);

        if (ytMiniCornerLayoutListener == null) {
            ytMiniCornerLayoutListener = (v, l, t, r, b, ol, ot, or, ob) ->
                    applySurfaceCornerRadius(ytMiniRadiusPx);
            root.addOnLayoutChangeListener(ytMiniCornerLayoutListener);
            if (ytMiniTextureView != null) {
                ytMiniTextureView.addOnLayoutChangeListener(ytMiniCornerLayoutListener);
            }
        }

        if (!(root instanceof android.view.ViewGroup)) {
            return;
        }
        final android.view.ViewGroup rootGroup = (android.view.ViewGroup) root;
        if (rootGroup.findViewWithTag("yt_mini_overlay") != null) {
            return;
        }

        final android.widget.RelativeLayout overlay = new android.widget.RelativeLayout(context);
        overlay.setTag("yt_mini_overlay");
        overlay.setLayoutParams(new android.view.ViewGroup.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT));

        final int btnSize = DeviceUtils.dpToPx(36, context);
        final int btnMargin = DeviceUtils.dpToPx(8, context);
        final int btnPad = DeviceUtils.dpToPx(6, context);

        final android.graphics.drawable.GradientDrawable circleBg =
                new android.graphics.drawable.GradientDrawable();
        circleBg.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        circleBg.setColor(0x66000000);

        final View strokeFrame = new View(context);
        final android.graphics.drawable.GradientDrawable borderDrawable =
                new android.graphics.drawable.GradientDrawable();
        borderDrawable.setColor(android.graphics.Color.TRANSPARENT);
        borderDrawable.setCornerRadius(radiusPx);
        borderDrawable.setStroke(DeviceUtils.dpToPx(1, context), 0x33FFFFFF);
        strokeFrame.setBackground(borderDrawable);
        strokeFrame.setClickable(false);
        strokeFrame.setFocusable(false);
        overlay.addView(strokeFrame, new android.widget.RelativeLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT));

        // Top-Left: Play / Pause
        ytMiniPlayPauseBtn = new android.widget.ImageButton(context);
        final android.widget.RelativeLayout.LayoutParams playLp =
                new android.widget.RelativeLayout.LayoutParams(btnSize, btnSize);
        playLp.addRule(android.widget.RelativeLayout.ALIGN_PARENT_START);
        playLp.addRule(android.widget.RelativeLayout.ALIGN_PARENT_TOP);
        playLp.setMargins(btnMargin, btnMargin, 0, 0);
        ytMiniPlayPauseBtn.setLayoutParams(playLp);
        ytMiniPlayPauseBtn.setPadding(btnPad, btnPad, btnPad, btnPad);
        ytMiniPlayPauseBtn.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        ytMiniPlayPauseBtn.setBackground(circleBg);
        ytMiniPlayPauseBtn.setColorFilter(android.graphics.Color.WHITE);
        ytMiniPlayPauseBtn.setImageResource(
                player.isPlaying() ? R.drawable.ic_pause : R.drawable.ic_play_arrow);
        ytMiniPlayPauseBtn.setOnClickListener(v -> {
            player.playPause();
            updateYtMiniPlayPauseIcon();
            showYtMiniOverlayControls(player.isPlaying());
        });
        overlay.addView(ytMiniPlayPauseBtn);

        // Top-Right: Close (X)
        ytMiniCloseBtn = new android.widget.ImageButton(context);
        final android.widget.RelativeLayout.LayoutParams closeLp =
                new android.widget.RelativeLayout.LayoutParams(btnSize, btnSize);
        closeLp.addRule(android.widget.RelativeLayout.ALIGN_PARENT_END);
        closeLp.addRule(android.widget.RelativeLayout.ALIGN_PARENT_TOP);
        closeLp.setMargins(0, btnMargin, btnMargin, 0);
        ytMiniCloseBtn.setLayoutParams(closeLp);
        ytMiniCloseBtn.setPadding(btnPad, btnPad, btnPad, btnPad);
        ytMiniCloseBtn.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        ytMiniCloseBtn.setBackground(circleBg.getConstantState().newDrawable().mutate());
        ytMiniCloseBtn.setColorFilter(android.graphics.Color.WHITE);
        ytMiniCloseBtn.setImageResource(R.drawable.ic_close);
        ytMiniCloseBtn.setOnClickListener(v -> closePopup());
        overlay.addView(ytMiniCloseBtn);

        // Bottom: thin progress bar
        ytMiniProgressBar = new android.widget.ProgressBar(
                context, null, android.R.attr.progressBarStyleHorizontal);
        final android.widget.RelativeLayout.LayoutParams progLp =
                new android.widget.RelativeLayout.LayoutParams(
                        android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                        DeviceUtils.dpToPx(3, context));
        progLp.addRule(android.widget.RelativeLayout.ALIGN_PARENT_BOTTOM);
        final int progMargin = DeviceUtils.dpToPx(14, context);
        progLp.setMargins(progMargin, 0, progMargin, 0);
        ytMiniProgressBar.setLayoutParams(progLp);
        ytMiniProgressBar.setMax(1000);
        ytMiniProgressBar.setProgressTintList(
                android.content.res.ColorStateList.valueOf(0xFFFFFFFF));
        ytMiniProgressBar.setProgressBackgroundTintList(
                android.content.res.ColorStateList.valueOf(0x44FFFFFF));
        overlay.addView(ytMiniProgressBar);

        rootGroup.addView(overlay);
        showYtMiniOverlayControls(player.isPlaying());
    }

    public boolean areYtMiniControlsVisible() {
        return ytMiniPlayPauseBtn != null
                && ytMiniPlayPauseBtn.getVisibility() == View.VISIBLE
                && ytMiniPlayPauseBtn.getAlpha() > 0.2f;
    }

    public void showYtMiniOverlayControlsOnTap() {
        updateYtMiniPlayPauseIcon();
        showYtMiniOverlayControls(player.isPlaying());
    }

    private void showYtMiniOverlayControls(final boolean autoHide) {
        ytMiniControlsHandler.removeCallbacks(ytMiniHideRunnable);
        animateMiniButton(ytMiniPlayPauseBtn, true);
        animateMiniButton(ytMiniCloseBtn, true);
        if (autoHide) {
            ytMiniControlsHandler.postDelayed(ytMiniHideRunnable, YT_MINI_CONTROLS_HIDE_DELAY_MS);
        }
    }

    private void hideYtMiniOverlayControls() {
        ytMiniControlsHandler.removeCallbacks(ytMiniHideRunnable);
        animateMiniButton(ytMiniPlayPauseBtn, false);
        animateMiniButton(ytMiniCloseBtn, false);
    }

    private void animateMiniButton(@Nullable final View btn, final boolean show) {
        if (btn == null) {
            return;
        }
        btn.animate().setListener(null).cancel();
        if (show) {
            if (btn.getVisibility() != View.VISIBLE) {
                btn.setAlpha(0f);
                btn.setScaleX(0.8f);
                btn.setScaleY(0.8f);
                btn.setVisibility(View.VISIBLE);
            }
            btn.animate()
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(200)
                    .start();
        } else if (btn.getVisibility() == View.VISIBLE) {
            btn.animate()
                    .alpha(0f)
                    .scaleX(0.8f)
                    .scaleY(0.8f)
                    .setDuration(220)
                    .withEndAction(() -> btn.setVisibility(View.GONE))
                    .start();
        }
    }

    private void updateYtMiniPlayPauseIcon() {
        if (ytMiniPlayPauseBtn != null) {
            ytMiniPlayPauseBtn.setImageResource(
                    player.isPlaying() ? R.drawable.ic_pause : R.drawable.ic_play_arrow);
        }
    }

    private void cleanupYtMiniOverlay() {
        ytMiniControlsHandler.removeCallbacksAndMessages(null);
        if (binding == null) {
            return;
        }
        final View root = binding.getRoot();
        if (ytMiniCornerLayoutListener != null) {
            root.removeOnLayoutChangeListener(ytMiniCornerLayoutListener);
            if (ytMiniTextureView != null) {
                ytMiniTextureView.removeOnLayoutChangeListener(ytMiniCornerLayoutListener);
            }
            ytMiniCornerLayoutListener = null;
        }
        if (ytMiniTextureView != null) {
            if (player.getExoPlayer() != null) {
                player.getExoPlayer().clearVideoTextureView(ytMiniTextureView);
            }
            if (root instanceof android.view.ViewGroup) {
                ((android.view.ViewGroup) root).removeView(ytMiniTextureView);
            }
            ytMiniTextureView = null;
        }
        binding.surfaceView.setVisibility(View.VISIBLE);
        applySurfaceCornerRadius(0f);
        root.setBackgroundColor(android.graphics.Color.BLACK);
        binding.surfaceForeground.setBackgroundColor(android.graphics.Color.BLACK);
        binding.loadingPanel.setBackgroundColor(android.graphics.Color.BLACK);
        clearPopupRoundedOutline(root);
        clearPopupRoundedOutline(binding.surfaceView);
        clearPopupRoundedOutline(binding.surfaceForeground);
        clearPopupRoundedOutline(binding.loadingPanel);
        clearPopupRoundedOutline(binding.endScreen);
        if (root instanceof android.view.ViewGroup) {
            final android.view.ViewGroup rootGroup = (android.view.ViewGroup) root;
            final View overlay = rootGroup.findViewWithTag("yt_mini_overlay");
            if (overlay != null) {
                rootGroup.removeView(overlay);
            }
        }
        ytMiniPlayPauseBtn = null;
        ytMiniCloseBtn = null;
        ytMiniProgressBar = null;
    }

    public void expandToMainPlayer() {
        if (player.getPlayQueue() == null || isPopupClosing) {
            return;
        }
        ytMiniControlsHandler.removeCallbacksAndMessages(null);
        player.saveStreamProgressState();
        player.setRecovery();
        final org.schabi.newpipe.player.playqueue.PlayQueue queue = player.getPlayQueue();
        org.schabi.newpipe.util.NavigationHelper.playOnMainPlayer(
                context, queue, true);
    }

    @Override
    public void onUpdateProgress(final int currentProgress,
                                 final int duration,
                                 final int bufferPercent) {
        super.onUpdateProgress(currentProgress, duration, bufferPercent);
        if (ytMiniProgressBar != null && duration > 0) {
            ytMiniProgressBar.setProgress((int) (currentProgress * 1000L / duration));
        }
    }

    @SuppressLint("RtlHardcoded")
    private void initPopupCloseOverlay() {
        if (DEBUG) {
            Log.d(TAG, "initPopupCloseOverlay() called");
        }

        // closeOverlayView is already added to windowManager
        if (closeOverlayBinding != null) {
            return;
        }

        closeOverlayBinding = PlayerPopupCloseOverlayBinding.inflate(LayoutInflater.from(context));

        final WindowManager.LayoutParams closeOverlayLayoutParams = buildCloseOverlayLayoutParams();
        closeOverlayBinding.closeButton.setVisibility(View.GONE);
        windowManager.addView(closeOverlayBinding.getRoot(), closeOverlayLayoutParams);
    }

    @Override
    public void initPlayback() {
        super.initPlayback();
        // Make sure video and text tracks are enabled if the screen is turned on (which should
        // always be the case), in the case user switched from background player to popup player
        player.useVideoAndSubtitles(player.isScreenOn());
    }

    @Override
    protected void setupElementsVisibility() {
        binding.topControls.setVisibility(View.GONE);
        binding.bottomControls.setVisibility(View.GONE);
        binding.primaryControls.setVisibility(View.GONE);
        binding.secondaryControls.setVisibility(View.GONE);
        binding.fullScreenButton.setVisibility(View.GONE);
        binding.screenRotationButton.setVisibility(View.GONE);
        binding.resizeTextView.setVisibility(View.GONE);
        binding.getRoot().findViewById(R.id.metadataView).setVisibility(View.GONE);
        binding.queueButton.setVisibility(View.GONE);
        binding.segmentsButton.setVisibility(View.GONE);
        binding.moreOptionsButton.setVisibility(View.GONE);
        binding.share.setVisibility(View.GONE);
        binding.playWithKodi.setVisibility(View.GONE);
        binding.openInBrowser.setVisibility(View.GONE);
        binding.switchMute.setVisibility(View.GONE);
        binding.playerCloseButton.setVisibility(View.GONE);
        binding.playbackControlRoot.setVisibility(View.GONE);
        binding.playPauseButton.setVisibility(View.GONE);
        binding.playPreviousButton.setVisibility(View.GONE);
        binding.playNextButton.setVisibility(View.GONE);
        super.setupElementsVisibility();
    }

    private void ensureCenterPlaybackControlsHidden() {
        if (binding == null) {
            return;
        }
        binding.playbackControlRoot.animate().setListener(null).cancel();
        binding.playPauseButton.animate().setListener(null).cancel();
        binding.playPreviousButton.animate().setListener(null).cancel();
        binding.playNextButton.animate().setListener(null).cancel();
        binding.playbackControlRoot.setVisibility(View.GONE);
        binding.playPauseButton.setVisibility(View.GONE);
        binding.playPreviousButton.setVisibility(View.GONE);
        binding.playNextButton.setVisibility(View.GONE);
    }

    @Override
    public void showControlsThenHide() {
        ensureCenterPlaybackControlsHidden();
    }

    @Override
    public void showControls(final long duration) {
        ensureCenterPlaybackControlsHidden();
    }

    @Override
    public void hideControls(final long duration, final long delay) {
        ensureCenterPlaybackControlsHidden();
    }

    @Override
    protected void animatePlayButtons(final boolean show, final long duration) {
        ensureCenterPlaybackControlsHidden();
    }

    @Override
    protected void setupElementsSize(final Resources resources) {
        setupElementsSize(
                0,
                0,
                resources.getDimensionPixelSize(R.dimen.player_popup_controls_padding),
                resources.getDimensionPixelSize(R.dimen.player_popup_buttons_padding)
        );
    }

    @Override
    public void removeViewFromParent() {
        // view was added by windowManager for popup player
        windowManager.removeViewImmediate(binding.getRoot());
    }

    @Override
    public void destroy() {
        cleanupYtMiniOverlay();
        super.destroy();
        removePopupFromView();
    }
    //endregion


    /*//////////////////////////////////////////////////////////////////////////
    // Broadcast receiver
    //////////////////////////////////////////////////////////////////////////*/
    //region Broadcast receiver

    @Override
    public void onBroadcastReceived(final Intent intent) {
        super.onBroadcastReceived(intent);
        if (Intent.ACTION_CONFIGURATION_CHANGED.equals(intent.getAction())) {
            updateScreenSize();
            changePopupSize(popupLayoutParams.width);
            checkPopupPositionBounds();
        } else if (player.isPlaying() || player.isLoading()) {
            if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) {
                // Use only audio source when screen turns off while popup player is playing
                player.useVideoAndSubtitles(false);
            } else if (Intent.ACTION_SCREEN_ON.equals(intent.getAction())) {
                // Restore video source when screen turns on and user was watching video in popup
                player.useVideoAndSubtitles(true);
            }
        }
    }
    //endregion


    /*//////////////////////////////////////////////////////////////////////////
    // Popup position and size
    //////////////////////////////////////////////////////////////////////////*/
    //region Popup position and size

    /**
     * Check if {@link #popupLayoutParams}' position is within an arbitrary boundary
     * that goes from (0, 0) to (screenWidth, screenHeight).
     * <p>
     * If it's out of these boundaries, {@link #popupLayoutParams}' position is changed
     * and {@code true} is returned to represent this change.
     * </p>
     */
    public void checkPopupPositionBounds() {
        if (DEBUG) {
            Log.d(TAG, "checkPopupPositionBounds() called with: "
                    + "screenWidth = [" + screenWidth + "], "
                    + "screenHeight = [" + screenHeight + "]");
        }
        if (popupLayoutParams == null) {
            return;
        }

        popupLayoutParams.x = MathUtils.clamp(popupLayoutParams.x, 0, screenWidth
                - popupLayoutParams.width);
        popupLayoutParams.y = MathUtils.clamp(popupLayoutParams.y, 0, screenHeight
                - popupLayoutParams.height);
    }

    public void updateScreenSize() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            final var windowMetrics = windowManager.getCurrentWindowMetrics();
            final var bounds = windowMetrics.getBounds();
            final var windowInsets = windowMetrics.getWindowInsets();
            final var insets = windowInsets.getInsetsIgnoringVisibility(
                    WindowInsets.Type.navigationBars() | WindowInsets.Type.displayCutout());
            screenWidth = bounds.width() - (insets.left + insets.right);
            screenHeight = bounds.height() - (insets.top + insets.bottom);
        } else {
            final DisplayMetrics metrics = new DisplayMetrics();
            windowManager.getDefaultDisplay().getMetrics(metrics);
            screenWidth = metrics.widthPixels;
            screenHeight = metrics.heightPixels;
        }
        if (DEBUG) {
            Log.d(TAG, "updateScreenSize() called: screenWidth = ["
                    + screenWidth + "], screenHeight = [" + screenHeight + "]");
        }
    }

    /**
     * Changes the size of the popup based on the width.
     * @param width the new width, height is calculated with
     *              {@link PlayerHelper#getMinimumVideoHeight(float)}
     */
    public void changePopupSize(final int width) {
        if (DEBUG) {
            Log.d(TAG, "changePopupSize() called with: width = [" + width + "]");
        }

        if (anyPopupViewIsNull()) {
            return;
        }

        final float minimumWidth = context.getResources().getDimension(R.dimen.popup_minimum_width);
        final int actualWidth = MathUtils.clamp(width, (int) minimumWidth, screenWidth);
        final int actualHeight = (int) getMinimumVideoHeight(width);
        if (DEBUG) {
            Log.d(TAG, "updatePopupSize() updated values:"
                    + "  width = [" + actualWidth + "], height = [" + actualHeight + "]");
        }

        popupLayoutParams.width = actualWidth;
        popupLayoutParams.height = actualHeight;
        binding.surfaceView.setHeights(popupLayoutParams.height, popupLayoutParams.height);
        windowManager.updateViewLayout(binding.getRoot(), popupLayoutParams);
        applySurfaceCornerRadius(ytMiniRadiusPx);
    }

    @Override
    protected float calculateMaxEndScreenThumbnailHeight(@NonNull final Bitmap bitmap) {
        // no need for the end screen thumbnail to be resized on popup player: it's only needed
        // for the main player so that it is enlarged correctly inside the fragment
        return bitmap.getHeight();
    }
    //endregion


    /*//////////////////////////////////////////////////////////////////////////
    // Popup closing
    //////////////////////////////////////////////////////////////////////////*/
    //region Popup closing

    public void closePopup() {
        if (DEBUG) {
            Log.d(TAG, "closePopup() called, isPopupClosing = " + isPopupClosing);
        }
        if (isPopupClosing) {
            return;
        }
        isPopupClosing = true;
        ytMiniControlsHandler.removeCallbacksAndMessages(null);

        player.saveStreamProgressState();
        windowManager.removeView(binding.getRoot());

        animatePopupOverlayAndFinishService();
    }

    public boolean isPopupClosing() {
        return isPopupClosing;
    }

    public void removePopupFromView() {
        // wrap in try-catch since it could sometimes generate errors randomly
        try {
            if (popupHasParent()) {
                windowManager.removeView(binding.getRoot());
            }
        } catch (final IllegalArgumentException e) {
            Log.w(TAG, "Failed to remove popup from window manager", e);
        }

        try {
            final boolean closeOverlayHasParent = closeOverlayBinding != null
                    && closeOverlayBinding.getRoot().getParent() != null;
            if (closeOverlayHasParent) {
                windowManager.removeView(closeOverlayBinding.getRoot());
            }
        } catch (final IllegalArgumentException e) {
            Log.w(TAG, "Failed to remove popup overlay from window manager", e);
        }
    }

    private void animatePopupOverlayAndFinishService() {
        final int targetTranslationY =
                (int) (closeOverlayBinding.closeButton.getRootView().getHeight()
                        - closeOverlayBinding.closeButton.getY());

        closeOverlayBinding.closeButton.animate().setListener(null).cancel();
        closeOverlayBinding.closeButton.animate()
                .setInterpolator(new AnticipateInterpolator())
                .translationY(targetTranslationY)
                .setDuration(400)
                .setListener(new AnimatorListenerAdapter() {
                    @Override
                    public void onAnimationCancel(final Animator animation) {
                        end();
                    }

                    @Override
                    public void onAnimationEnd(final Animator animation) {
                        end();
                    }

                    private void end() {
                        if (closeOverlayBinding != null) {
                            final View root = closeOverlayBinding.getRoot();
                            if (root.isAttachedToWindow()) {
                                try {
                                    windowManager.removeView(root);
                                } catch (final IllegalArgumentException ignored) {
                                    // View already detached from WindowManager
                                }
                            }
                            closeOverlayBinding = null;
                        }
                        if (player != null && player.getService() != null) {
                            player.getService().destroyPlayerAndStopService();
                        }
                    }
                }).start();
    }
    //endregion

    /*//////////////////////////////////////////////////////////////////////////
    // Playback states
    //////////////////////////////////////////////////////////////////////////*/
    //region Playback states

    private void changePopupWindowFlags(final int flags) {
        if (DEBUG) {
            Log.d(TAG, "changePopupWindowFlags() called with: flags = [" + flags + "]");
        }

        if (!anyPopupViewIsNull()) {
            popupLayoutParams.flags = flags;
            windowManager.updateViewLayout(binding.getRoot(), popupLayoutParams);
        }
    }

    @Override
    public void onPlaying() {
        super.onPlaying();
        ensureCenterPlaybackControlsHidden();
        changePopupWindowFlags(ONGOING_PLAYBACK_WINDOW_FLAGS);
        updateYtMiniPlayPauseIcon();
        showYtMiniOverlayControls(true);
    }

    @Override
    public void onPaused() {
        super.onPaused();
        ensureCenterPlaybackControlsHidden();
        changePopupWindowFlags(IDLE_WINDOW_FLAGS);
        updateYtMiniPlayPauseIcon();
        showYtMiniOverlayControls(false);
    }

    @Override
    public void onCompleted() {
        super.onCompleted();
        ensureCenterPlaybackControlsHidden();
        changePopupWindowFlags(IDLE_WINDOW_FLAGS);
        updateYtMiniPlayPauseIcon();
        showYtMiniOverlayControls(false);
    }

    @Override
    protected void setupSubtitleView(final float captionScale) {
        binding.subtitleView.setFractionalTextSize(
                SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * captionScale);
    }

    @Override
    protected void onPlaybackSpeedClicked() {
        playbackSpeedPopupMenu.show();
        isSomePopupMenuVisible = true;
    }
    //endregion


    /*//////////////////////////////////////////////////////////////////////////
    // Gestures
    //////////////////////////////////////////////////////////////////////////*/
    //region Gestures

    private int distanceFromCloseButton(@NonNull final MotionEvent popupMotionEvent) {
        final int closeOverlayButtonX = closeOverlayBinding.closeButton.getLeft()
                + closeOverlayBinding.closeButton.getWidth() / 2;
        final int closeOverlayButtonY = closeOverlayBinding.closeButton.getTop()
                + closeOverlayBinding.closeButton.getHeight() / 2;

        final float fingerX = popupLayoutParams.x + popupMotionEvent.getX();
        final float fingerY = popupLayoutParams.y + popupMotionEvent.getY();

        return (int) Math.sqrt(Math.pow(closeOverlayButtonX - fingerX, 2)
                + Math.pow(closeOverlayButtonY - fingerY, 2));
    }

    private float getClosingRadius() {
        final int buttonRadius = closeOverlayBinding.closeButton.getWidth() / 2;
        // 20% wider than the button itself
        return buttonRadius * 1.2f;
    }

    public boolean isInsideClosingRadius(@NonNull final MotionEvent popupMotionEvent) {
        return distanceFromCloseButton(popupMotionEvent) <= getClosingRadius();
    }
    //endregion


    /*//////////////////////////////////////////////////////////////////////////
    // Popup & closing overlay layout params + saving popup position and size
    //////////////////////////////////////////////////////////////////////////*/
    //region Popup & closing overlay layout params + saving popup position and size

    /**
     * {@code screenWidth} and {@code screenHeight} must have been initialized.
     * @return the popup starting layout params
     */
    @SuppressLint("RtlHardcoded")
    public WindowManager.LayoutParams retrievePopupLayoutParamsFromPrefs() {
        final SharedPreferences prefs = getPlayer().getPrefs();
        final Context context = getPlayer().getContext();

        final boolean compactMigrated = prefs.getBoolean("popup_compact_size_v2_migrated", false);
        if (!compactMigrated) {
            prefs.edit()
                    .remove(context.getString(R.string.popup_saved_width_key))
                    .remove(context.getString(R.string.popup_saved_x_key))
                    .remove(context.getString(R.string.popup_saved_y_key))
                    .putBoolean("popup_compact_size_v2_migrated", true)
                    .apply();
        }

        final boolean popupRememberSizeAndPos = prefs.getBoolean(
                context.getString(R.string.popup_remember_size_pos_key), true);
        final float minimumWidth = context.getResources().getDimension(R.dimen.popup_minimum_width);
        final float defaultSize = Math.max(
                context.getResources().getDimension(R.dimen.popup_default_width),
                Math.min(screenWidth, screenHeight) * 0.45f);
        final float savedWidth = popupRememberSizeAndPos
                ? prefs.getFloat(context.getString(R.string.popup_saved_width_key), defaultSize)
                : defaultSize;
        final float popupWidth = Math.min(
                Math.max(savedWidth, minimumWidth),
                screenWidth - DeviceUtils.dpToPx(24, context));
        final float popupHeight = getMinimumVideoHeight(popupWidth);

        final WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                (int) popupWidth, (int) popupHeight,
                popupLayoutParamType(),
                IDLE_WINDOW_FLAGS,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.LEFT | Gravity.TOP;
        params.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE;

        final int marginPx = DeviceUtils.dpToPx(12, context);
        final int navBarHeight = ThemeHelper.getAndroidDimenPx(context, "navigation_bar_height");
        final int bottomOffsetPx = DeviceUtils.dpToPx(84, context) + navBarHeight;
        final int defaultX = Math.max(0, (int) (screenWidth - popupWidth - marginPx));
        final int defaultY = Math.max(0, (int) (screenHeight - popupHeight - bottomOffsetPx));
        params.x = popupRememberSizeAndPos
                ? prefs.getInt(context.getString(R.string.popup_saved_x_key), defaultX) : defaultX;
        params.y = popupRememberSizeAndPos
                ? prefs.getInt(context.getString(R.string.popup_saved_y_key), defaultY) : defaultY;

        return params;
    }

    public void savePopupPositionAndSizeToPrefs() {
        if (getPopupLayoutParams() != null) {
            final Context context = getPlayer().getContext();
            getPlayer().getPrefs().edit()
                    .putFloat(context.getString(R.string.popup_saved_width_key),
                            popupLayoutParams.width)
                    .putInt(context.getString(R.string.popup_saved_x_key),
                            popupLayoutParams.x)
                    .putInt(context.getString(R.string.popup_saved_y_key),
                            popupLayoutParams.y)
                    .apply();
        }
    }

    @SuppressLint("RtlHardcoded")
    public static WindowManager.LayoutParams buildCloseOverlayLayoutParams() {
        final int flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                | WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM;

        final WindowManager.LayoutParams closeOverlayLayoutParams = new WindowManager.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
                popupLayoutParamType(),
                flags,
                PixelFormat.TRANSLUCENT);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // Setting maximum opacity allowed for touch events to other apps for Android 12 and
            // higher to prevent non interaction when using other apps with the popup player
            closeOverlayLayoutParams.alpha = MAXIMUM_OPACITY_ALLOWED_FOR_S_AND_HIGHER;
        }

        closeOverlayLayoutParams.gravity = Gravity.LEFT | Gravity.TOP;
        closeOverlayLayoutParams.softInputMode =
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE;
        return closeOverlayLayoutParams;
    }

    public static int popupLayoutParamType() {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_PHONE
                : WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY;
    }
    //endregion


    /*//////////////////////////////////////////////////////////////////////////
    // Getters
    //////////////////////////////////////////////////////////////////////////*/
    //region Getters

    private boolean popupHasParent() {
        return binding != null
                && binding.getRoot().getLayoutParams() instanceof WindowManager.LayoutParams
                && binding.getRoot().getParent() != null;
    }

    private boolean anyPopupViewIsNull() {
        return popupLayoutParams == null || windowManager == null
                || binding.getRoot().getParent() == null;
    }

    public PlayerPopupCloseOverlayBinding getCloseOverlayBinding() {
        return closeOverlayBinding;
    }

    public WindowManager.LayoutParams getPopupLayoutParams() {
        return popupLayoutParams;
    }

    public WindowManager getWindowManager() {
        return windowManager;
    }

    public int getScreenHeight() {
        return screenHeight;
    }

    public int getScreenWidth() {
        return screenWidth;
    }
    //endregion
}

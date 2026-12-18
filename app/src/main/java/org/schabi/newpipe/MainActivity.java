/*
 * Created by Christian Schabesberger on 02.08.16.
 * <p>
 * Copyright (C) Christian Schabesberger 2016 <chris.schabesberger@mailbox.org>
 * DownloadActivity.java is part of NewPipe.
 * <p>
 * NewPipe is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 * <p>
 * NewPipe is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 * <p>
 * You should have received a copy of the GNU General Public License
 * along with NewPipe.  If not, see <http://www.gnu.org/licenses/>.
 */

package org.schabi.newpipe;

import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebView;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.ActionBar;
import androidx.appcompat.app.ActionBarDrawerToggle;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.view.GravityCompat;
import androidx.drawerlayout.widget.DrawerLayout;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentContainerView;
import androidx.fragment.app.FragmentManager;
import androidx.preference.PreferenceManager;

import com.google.android.material.bottomsheet.BottomSheetBehavior;

import org.schabi.newpipe.databinding.ActivityMainBinding;
import org.schabi.newpipe.databinding.DrawerHeaderBinding;
import org.schabi.newpipe.databinding.DrawerLayoutBinding;
import org.schabi.newpipe.databinding.InstanceSpinnerLayoutBinding;
import org.schabi.newpipe.databinding.ToolbarLayoutBinding;
import org.schabi.newpipe.error.ErrorUtil;
import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.StreamingService;
import org.schabi.newpipe.extractor.comments.CommentsInfoItem;
import org.schabi.newpipe.extractor.exceptions.ExtractionException;
import org.schabi.newpipe.extractor.services.peertube.PeertubeInstance;
import org.schabi.newpipe.fragments.BackPressable;
import org.schabi.newpipe.fragments.HomeFeedFragment;
import org.schabi.newpipe.fragments.MainFragment;
import org.schabi.newpipe.fragments.ProfileFragment;
import org.schabi.newpipe.fragments.ShortsFragment;
import org.schabi.newpipe.fragments.YouTubeSubscriptionsFragment;
import org.schabi.newpipe.fragments.detail.VideoDetailFragment;
import org.schabi.newpipe.fragments.list.comments.CommentRepliesFragment;
import org.schabi.newpipe.fragments.list.kiosk.KioskFragment;
import org.schabi.newpipe.fragments.list.search.SearchFragment;
import org.schabi.newpipe.local.bookmark.BookmarkFragment;
import org.schabi.newpipe.local.feed.FeedFragment;
import org.schabi.newpipe.local.history.StatisticsPlaylistFragment;
import org.schabi.newpipe.local.subscription.SubscriptionFragment;
import org.schabi.newpipe.local.feed.notifications.NotificationWorker;
import org.schabi.newpipe.player.Player;
import org.schabi.newpipe.player.event.OnKeyDownListener;
import org.schabi.newpipe.player.helper.PlayerHolder;
import org.schabi.newpipe.player.playqueue.PlayQueue;
import org.schabi.newpipe.settings.UpdateSettingsFragment;
import org.schabi.newpipe.settings.migration.MigrationManager;
import org.schabi.newpipe.util.Constants;
import org.schabi.newpipe.util.DeviceUtils;
import org.schabi.newpipe.util.KioskTranslator;
import org.schabi.newpipe.util.Localization;
import org.schabi.newpipe.util.NavigationHelper;
import org.schabi.newpipe.util.PeertubeHelper;
import org.schabi.newpipe.util.PermissionHelper;
import org.schabi.newpipe.util.ReleaseVersionUtil;
import org.schabi.newpipe.util.SerializedCache;
import org.schabi.newpipe.util.ServiceHelper;
import org.schabi.newpipe.util.StateSaver;
import org.schabi.newpipe.util.ThemeHelper;
import org.schabi.newpipe.util.external_communication.ShareUtils;
import org.schabi.newpipe.views.FocusOverlayView;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public class MainActivity extends AppCompatActivity {
    private static final String TAG = "MainActivity";
    @SuppressWarnings("ConstantConditions")
    public static final boolean DEBUG = !BuildConfig.BUILD_TYPE.equals("release");

    private ActivityMainBinding mainBinding;
    private DrawerHeaderBinding drawerHeaderBinding;
    private DrawerLayoutBinding drawerLayoutBinding;
    private ToolbarLayoutBinding toolbarLayoutBinding;

    private ActionBarDrawerToggle toggle;

    private boolean servicesShown = false;

    private BroadcastReceiver broadcastReceiver;

    private static final int ITEM_ID_SUBSCRIPTIONS = -1;
    private static final int ITEM_ID_FEED = -2;
    private static final int ITEM_ID_BOOKMARKS = -3;
    private static final int ITEM_ID_DOWNLOADS = -4;
    private static final int ITEM_ID_HISTORY = -5;
    private static final int ITEM_ID_SETTINGS = 0;
    private static final int ITEM_ID_DONATION = 1;
    private static final int ITEM_ID_ABOUT = 2;

    private static final int ORDER = 0;
    public static final String KEY_IS_IN_BACKGROUND = "is_in_background";

    private SharedPreferences sharedPreferences;
    private SharedPreferences.Editor sharedPrefEditor;
    /*//////////////////////////////////////////////////////////////////////////
    // Activity's LifeCycle
    //////////////////////////////////////////////////////////////////////////*/

    @Override
    protected void onCreate(final Bundle savedInstanceState) {
        if (DEBUG) {
            Log.d(TAG, "onCreate() called with: "
                    + "savedInstanceState = [" + savedInstanceState + "]");
        }

        Localization.migrateAppLanguageSettingIfNecessary(getApplicationContext());
        ThemeHelper.setDayNightMode(this);
        ThemeHelper.setTheme(this, ServiceHelper.getSelectedServiceId(this));

        // Fixes text color turning black in dark/black mode:
        // https://github.com/TeamNewPipe/NewPipe/issues/12016
        // For further reference see: https://issuetracker.google.com/issues/37124582
        if (DeviceUtils.supportsWebView()) {
            try {
                new WebView(this);
            } catch (final Throwable e) {
                if (DEBUG) {
                    Log.e(TAG, "Failed to create WebView", e);
                }
            }
        }

        super.onCreate(savedInstanceState);
        sharedPreferences = PreferenceManager.getDefaultSharedPreferences(this);
        sharedPrefEditor = sharedPreferences.edit();

        mainBinding = ActivityMainBinding.inflate(getLayoutInflater());
        drawerLayoutBinding = mainBinding.drawerLayout;
        drawerHeaderBinding = DrawerHeaderBinding.bind(drawerLayoutBinding.navigation
                .getHeaderView(0));
        toolbarLayoutBinding = mainBinding.toolbarLayout;
        setContentView(mainBinding.getRoot());
        getWindow().setStatusBarColor(android.graphics.Color.BLACK);
        new androidx.core.view.WindowInsetsControllerCompat(
                getWindow(), getWindow().getDecorView())
                .setAppearanceLightStatusBars(false);

        if (getSupportFragmentManager().getBackStackEntryCount() == 0) {
            initFragments();
        }

        setSupportActionBar(toolbarLayoutBinding.toolbar);
        try {
            setupDrawer();
        } catch (final Exception e) {
            ErrorUtil.showUiErrorSnackbar(this, "Setting up drawer", e);
        }
        setupYouTubeHeader();
        setupCategoryChipsBar();
        setupBottomNavigation();
        if (DeviceUtils.isTv(this)) {
            FocusOverlayView.setupFocusObserver(this);
        }
        openMiniPlayerUponPlayerStarted();

        if (PermissionHelper.checkPostNotificationsPermission(this,
                PermissionHelper.POST_NOTIFICATIONS_REQUEST_CODE)) {
            // Schedule worker for checking for new streams and creating corresponding notifications
            // if this is enabled by the user.
            NotificationWorker.initialize(this);
        }
        if (!UpdateSettingsFragment.wasUserAskedForConsent(this)
                && !App.getInstance().isFirstRun()
                && ReleaseVersionUtil.INSTANCE.isReleaseApk()) {
            UpdateSettingsFragment.askForConsentToUpdateChecks(this);
        }

        // ReleaseVersionUtil.INSTANCE.isReleaseApk() will be true only for main official build
        // We want every release build (nightly, nightly-refactor) to show the popup
        if (!DEBUG) {
            showKeepAndroidDialog();
            showApi23RequirementDialog();
        }

        MigrationManager.showUserInfoIfPresent(this);
    }

    @Override
    protected void onPostCreate(final Bundle savedInstanceState) {
        super.onPostCreate(savedInstanceState);

        final App app = App.getInstance();

        if (sharedPreferences.getBoolean(app.getString(R.string.update_app_key), false)
                && sharedPreferences
                .getBoolean(app.getString(R.string.update_check_consent_key), false)) {
            // Start the worker which is checking all conditions
            // and eventually searching for a new version.
            NewVersionWorker.enqueueNewVersionCheckingWork(app, false);
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        sharedPrefEditor.putBoolean(KEY_IS_IN_BACKGROUND, false).apply();
        Log.d(TAG, "App moved to foreground");
    }

    @Override
    protected void onStop() {
        super.onStop();
        sharedPrefEditor.putBoolean(KEY_IS_IN_BACKGROUND, true).apply();
        Log.d(TAG, "App moved to background");
    }
    private void setupDrawer() throws ExtractionException {
        addDrawerMenuForCurrentService();
        toggle = null;
        mainBinding.getRoot().setDrawerLockMode(DrawerLayout.LOCK_MODE_LOCKED_CLOSED);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(false);
            getSupportActionBar().setDisplayShowTitleEnabled(false);
        }
    }

    private final List<TextView> categoryChipsList = new ArrayList<>();
    private int currentBottomNavIndex = 0;

    private void openHomeFeed() {
        currentBottomNavIndex = 0;
        highlightBottomNav(0);
        if (!categoryChipsList.isEmpty()) {
            setActiveChip(categoryChipsList, categoryChipsList.get(0));
        }
        getSupportFragmentManager().beginTransaction()
                .setCustomAnimations(R.anim.yt_slide_in_left, R.anim.yt_slide_out_right,
                        R.anim.yt_slide_in_left, R.anim.yt_slide_out_right)
                .replace(R.id.fragment_holder, new HomeFeedFragment())
                .commit();
    }

    @Override
    public void setTitle(final CharSequence title) {
        super.setTitle("");
        if (toolbarLayoutBinding != null) {
            toolbarLayoutBinding.toolbar.setTitle("");
        }
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayShowTitleEnabled(false);
        }
    }

    @Override
    public void setTitle(final int titleId) {
        setTitle("");
    }

    private void setupYouTubeHeader() {
        toolbarLayoutBinding.ytToolbarBrand.setOnClickListener(v -> openHomeFeed());
        toolbarLayoutBinding.ytToolbarBrand.setOnLongClickListener(v -> {
            showServiceSwitcherDialog();
            return true;
        });
        toolbarLayoutBinding.ytToolbarNotifications.setOnClickListener(v -> {
            highlightBottomNav(-1);
            NavigationHelper.openFeedFragment(getSupportFragmentManager());
        });
    }

    private void showServiceSwitcherDialog() {
        final List<StreamingService> services = ServiceList.all();
        final String[] names = new String[services.size()];
        final int currentId = ServiceHelper.getSelectedServiceId(this);
        int checkedIndex = 0;
        for (int i = 0; i < services.size(); i++) {
            names[i] = services.get(i).getServiceInfo().getName();
            if (services.get(i).getServiceId() == currentId) {
                checkedIndex = i;
            }
        }
        new AlertDialog.Builder(this)
                .setTitle("Select Service")
                .setSingleChoiceItems(names, checkedIndex, (dialog, which) -> {
                    final int newId = services.get(which).getServiceId();
                    ServiceHelper.setSelectedServiceId(this, newId);
                    dialog.dismiss();
                    onServiceSwitched();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    public void onServiceSwitched() {
        setupCategoryChipsBar();
        openHomeFeed();
    }

    private String cleanKioskLabel(final String rawName) {
        if (rawName == null) {
            return "";
        }
        final String trimmed = rawName.trim();
        if (trimmed.equalsIgnoreCase("Trending")) {
            return "Trending";
        }
        final String cleaned = trimmed
                .replaceAll("(?i)^trending\\s+", "")
                .replaceAll("(?i)\\s+trends$", "")
                .trim();
        if (cleaned.isEmpty()) {
            return trimmed;
        }
        return Character.toUpperCase(cleaned.charAt(0)) + cleaned.substring(1);
    }

    private int getKioskSortRank(final String label) {
        final String lower = label.toLowerCase();
        if (lower.equals("trending")) {
            return 0;
        } else if (lower.contains("gaming")) {
            return 1;
        } else if (lower.contains("music")) {
            return 2;
        } else if (lower.equals("live")) {
            return 3;
        } else if (lower.contains("movie")) {
            return 4;
        } else if (lower.contains("podcast")) {
            return 5;
        }
        return 6;
    }

    private void setupCategoryChipsBar() {
        final LinearLayout container = mainBinding.ytMainChipsContainer;
        container.removeAllViews();
        categoryChipsList.clear();

        final float density = getResources().getDisplayMetrics().density;
        final int heightPx = (int) (32 * density);
        final int marginEndPx = (int) (8 * density);
        final int padH = (int) (12 * density);

        // 1. Default "All" chip
        final TextView allChip = createChipView("All", heightPx, marginEndPx, padH);
        allChip.setOnClickListener(v -> openHomeFeed());
        categoryChipsList.add(allChip);
        container.addView(allChip);

        try {
            final StreamingService service = ServiceHelper.getSelectedService(this);
            final List<String> kioskIds = new ArrayList<>(
                    service.getKioskList().getAvailableKiosks());
            kioskIds.sort((a, b) -> {
                final String la = cleanKioskLabel(
                        KioskTranslator.getTranslatedKioskName(a, this));
                final String lb = cleanKioskLabel(
                        KioskTranslator.getTranslatedKioskName(b, this));
                return Integer.compare(getKioskSortRank(la), getKioskSortRank(lb));
            });

            for (final String kioskId : kioskIds) {
                final String label = cleanKioskLabel(
                        KioskTranslator.getTranslatedKioskName(kioskId, this));
                final TextView chip = createChipView(label, heightPx, marginEndPx, padH);
                chip.setOnClickListener(v -> {
                    setActiveChip(categoryChipsList, chip);
                    try {
                        NavigationHelper.openKioskFragment(
                                getSupportFragmentManager(),
                                service.getServiceId(),
                                kioskId);
                    } catch (final Exception e) {
                        ErrorUtil.showUiErrorSnackbar(this, "Opening kiosk", e);
                    }
                });
                categoryChipsList.add(chip);
                container.addView(chip);
            }
        } catch (final Exception e) {
            Log.e(TAG, "Failed to populate kiosk chips", e);
        }

        // Explore chip at the end
        final TextView exploreChip = createChipView("Explore", heightPx, 0, padH);
        exploreChip.setOnClickListener(v -> {
            setActiveChip(categoryChipsList, exploreChip);
            NavigationHelper.openMainFragment(getSupportFragmentManager());
        });
        categoryChipsList.add(exploreChip);
        container.addView(exploreChip);

        setActiveChip(categoryChipsList, allChip);
    }

    private TextView createChipView(final String text, final int heightPx,
                                    final int marginEndPx, final int padH) {
        final TextView chip = new TextView(this);
        final LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, heightPx);
        lp.setMarginEnd(marginEndPx);
        chip.setLayoutParams(lp);
        chip.setGravity(Gravity.CENTER);
        chip.setPadding(padH, 0, padH, 0);
        chip.setText(text);
        chip.setTextSize(14f);
        chip.setBackgroundResource(R.drawable.convx_glass_chip_bg);
        chip.setTextColor(ThemeHelper.resolveColorFromAttr(this, R.attr.yt_text_primary));
        org.schabi.newpipe.util.LiquidGlassHelper.applyElasticTouch(chip);
        return chip;
    }

    private void setActiveChip(final List<TextView> allChips, final TextView active) {
        final int primaryText = ThemeHelper.resolveColorFromAttr(this, R.attr.yt_text_primary);
        final int activeText = ThemeHelper.resolveColorFromAttr(this, R.attr.yt_chip_active_text);
        for (final TextView c : allChips) {
            c.setBackgroundResource(R.drawable.convx_glass_chip_bg);
            c.setTextColor(primaryText);
            c.setTypeface(null, Typeface.NORMAL);
        }
        active.setBackgroundResource(R.drawable.convx_glass_chip_active_bg);
        active.setTextColor(activeText);
        active.setTypeface(null, Typeface.BOLD);
    }

    private void setupBottomNavigation() {
        org.schabi.newpipe.views.ConvxLiquidNavBridge.setOnCompactHomeClickListener(
                () -> setNavScrollMorphed(false));
        org.schabi.newpipe.views.ConvxLiquidNavBridge.setMusicPillCallbacks(
                new org.schabi.newpipe.views.ConvxLiquidNavBridge.MusicPillCallbacks() {
                    @Override
                    public void onPillTap() {
                        new org.schabi.newpipe.fragments.detail.MusicPlayerSheetFragment()
                                .show(getSupportFragmentManager(), "MusicPlayerSheet");
                    }

                    @Override
                    public void onPlayPauseClick() {
                        org.schabi.newpipe.player.helper.PlayerHolder.getInstance()
                                .getPlayer().ifPresent(p -> {
                                    p.playPause();
                                    updateMusicPillBar();
                                });
                    }

                    @Override
                    public void onPreviousClick() {
                        org.schabi.newpipe.player.helper.PlayerHolder.getInstance()
                                .getPlayer().ifPresent(
                                        org.schabi.newpipe.player.Player::playPrevious);
                    }

                    @Override
                    public void onNextClick() {
                        org.schabi.newpipe.player.helper.PlayerHolder.getInstance()
                                .getPlayer().ifPresent(
                                        org.schabi.newpipe.player.Player::playNext);
                    }

                    @Override
                    public void onSwipeDismiss() {
                        armedBackgroundPill = false;
                        org.schabi.newpipe.player.helper.PlayerHolder.getInstance()
                                .stopService();
                        updateMusicPillBar();
                    }

                    @Override
                    public void onFlingToVideoPlayer() {
                        switchAudioToMainVideoPlayer();
                    }

                    @Override
                    public void onVerticalDragProgress(final float progress, final boolean locked) {
                        updateVideoDropZoneOverlay(progress, locked);
                    }
                });
        org.schabi.newpipe.views.ConvxLiquidNavBridge.attach(
                mainBinding.ytNavCompose,
                mainBinding.fragmentHolder,
                this::switchToBottomTab
        );

        highlightBottomNav(0);
        initTabSwipeDetector();
    }

    private android.view.GestureDetector tabSwipeDetector;
    private boolean swipeStartedInHorizontalChild = false;
    private float swipeDownX = 0f;
    private float swipeDownY = 0f;
    private boolean swipeHandledThisGesture = false;

    private void initTabSwipeDetector() {
        tabSwipeDetector = new android.view.GestureDetector(this,
                new android.view.GestureDetector.SimpleOnGestureListener() {
                    @Override
                    public boolean onFling(final android.view.MotionEvent e1,
                                           final android.view.MotionEvent e2,
                                           final float velocityX,
                                           final float velocityY) {
                        if (e1 == null || e2 == null || swipeStartedInHorizontalChild
                                || swipeHandledThisGesture) {
                            return false;
                        }
                        final float dx = e2.getRawX() - e1.getRawX();
                        final float dy = e2.getRawY() - e1.getRawY();
                        final float minDist = 64f * getResources().getDisplayMetrics().density;
                        if (Math.abs(dx) > minDist
                                && Math.abs(dx) > Math.abs(dy) * 1.4f
                                && Math.abs(velocityX) > 250f) {
                            swipeHandledThisGesture = true;
                            if (dx < 0 && currentBottomNavIndex < 4) {
                                switchToBottomTab(currentBottomNavIndex + 1);
                                return true;
                            } else if (dx > 0 && currentBottomNavIndex > 0) {
                                switchToBottomTab(currentBottomNavIndex - 1);
                                return true;
                            }
                        }
                        return false;
                    }
                });
    }

    @Override
    public boolean dispatchTouchEvent(final android.view.MotionEvent ev) {
        if (tabSwipeDetector != null && mainBinding != null) {
            final int action = ev.getActionMasked();
            if (action == android.view.MotionEvent.ACTION_DOWN) {
                swipeStartedInHorizontalChild = isTouchInsideExcludedViews(ev);
                swipeDownX = ev.getRawX();
                swipeDownY = ev.getRawY();
                swipeHandledThisGesture = false;
            }
            final Fragment current = getSupportFragmentManager()
                    .findFragmentById(R.id.fragment_holder);
            final boolean isRootSwipeable = current instanceof HomeFeedFragment
                    || current instanceof ShortsFragment
                    || current instanceof MainFragment
                    || current instanceof KioskFragment
                    || current instanceof YouTubeSubscriptionsFragment
                    || current instanceof us.shandian.giga.ui.fragment.MissionsFragment
                    || current instanceof ProfileFragment;
            final Fragment playerFrag = getSupportFragmentManager()
                    .findFragmentById(R.id.fragment_player_holder);
            final boolean playerExpanded = playerFrag instanceof VideoDetailFragment
                    && ((VideoDetailFragment) playerFrag).isPlayerExpanded();
            if (isRootSwipeable && !playerExpanded && !swipeStartedInHorizontalChild) {
                tabSwipeDetector.onTouchEvent(ev);
                if (action == android.view.MotionEvent.ACTION_UP && !swipeHandledThisGesture) {
                    final float dx = ev.getRawX() - swipeDownX;
                    final float dy = ev.getRawY() - swipeDownY;
                    final float minDist = 72f * getResources().getDisplayMetrics().density;
                    if (Math.abs(dx) > minDist && Math.abs(dx) > Math.abs(dy) * 1.35f) {
                        swipeHandledThisGesture = true;
                        if (dx < 0 && currentBottomNavIndex < 4) {
                            switchToBottomTab(currentBottomNavIndex + 1);
                        } else if (dx > 0 && currentBottomNavIndex > 0) {
                            switchToBottomTab(currentBottomNavIndex - 1);
                        }
                    }
                }
            }
        }
        return super.dispatchTouchEvent(ev);
    }

    private boolean isTouchInsideExcludedViews(final android.view.MotionEvent ev) {
        final float x = ev.getRawX();
        final float y = ev.getRawY();
        if (isPointInView(mainBinding.ytMainChipsBar, x, y)
                || isPointInView(mainBinding.ytNavOverlayContainer, x, y)) {
            return true;
        }
        final Fragment current = getSupportFragmentManager()
                .findFragmentById(R.id.fragment_holder);
        if (current != null && current.getView() != null) {
            final View subChannels = current.getView().findViewById(R.id.sub_channels_recycler);
            final View profHistory = current.getView().findViewById(R.id.profile_history_recycler);
            if (isPointInView(subChannels, x, y) || isPointInView(profHistory, x, y)) {
                return true;
            }
        }
        return false;
    }

    private boolean isPointInView(final View view, final float rawX, final float rawY) {
        if (view == null || view.getVisibility() != View.VISIBLE) {
            return false;
        }
        final int[] loc = new int[2];
        view.getLocationOnScreen(loc);
        return rawX >= loc[0] && rawX <= loc[0] + view.getWidth()
                && rawY >= loc[1] && rawY <= loc[1] + view.getHeight();
    }

    private void switchToBottomTab(final int index) {
        final int clamped = Math.max(0, Math.min(4, index));
        final Fragment current = getSupportFragmentManager()
                .findFragmentById(R.id.fragment_holder);
        if (clamped == currentBottomNavIndex) {
            final boolean alreadyOnTarget = (clamped == 0 && current instanceof HomeFeedFragment)
                    || (clamped == 1 && current instanceof ShortsFragment)
                    || (clamped == 2 && current instanceof YouTubeSubscriptionsFragment)
                    || (clamped == 3
                    && current instanceof us.shandian.giga.ui.fragment.MissionsFragment)
                    || (clamped == 4 && current instanceof ProfileFragment);
            if (alreadyOnTarget) {
                return;
            }
        }

        final boolean movingRight = clamped >= currentBottomNavIndex;
        currentBottomNavIndex = clamped;
        highlightBottomNav(clamped);

        final int enterAnim = movingRight ? R.anim.yt_slide_in_right : R.anim.yt_slide_in_left;
        final int exitAnim = movingRight ? R.anim.yt_slide_out_left : R.anim.yt_slide_out_right;

        final Fragment target;
        switch (clamped) {
            case 0:
                if (!categoryChipsList.isEmpty()) {
                    setActiveChip(categoryChipsList, categoryChipsList.get(0));
                }
                target = new HomeFeedFragment();
                break;
            case 1:
                target = new ShortsFragment();
                break;
            case 2:
                target = new YouTubeSubscriptionsFragment();
                break;
            case 3:
                target = new us.shandian.giga.ui.fragment.MissionsFragment();
                break;
            case 4:
            default:
                target = new ProfileFragment();
                break;
        }

        final androidx.fragment.app.FragmentTransaction tx = getSupportFragmentManager()
                .beginTransaction()
                .setCustomAnimations(enterAnim, exitAnim, enterAnim, exitAnim)
                .replace(R.id.fragment_holder, target);
        if (clamped != 0) {
            tx.addToBackStack(null);
        }
        tx.commit();
    }

    private void highlightBottomNav(final int activeIndex) {
        org.schabi.newpipe.views.ConvxLiquidNavBridge.setSelectedIndex(activeIndex);
    }

    /**
     * Builds the drawer menu for the current service.
     *
     * @throws ExtractionException if the service didn't provide available kiosks
     */
    private void addDrawerMenuForCurrentService() throws ExtractionException {
        //Tabs
        drawerLayoutBinding.navigation.getMenu()
                .add(R.id.menu_tabs_group, ITEM_ID_SUBSCRIPTIONS, ORDER,
                        R.string.tab_subscriptions)
                .setIcon(R.drawable.ic_tv);
        drawerLayoutBinding.navigation.getMenu()
                .add(R.id.menu_tabs_group, ITEM_ID_FEED, ORDER, R.string.fragment_feed_title)
                .setIcon(R.drawable.ic_subscriptions);
        drawerLayoutBinding.navigation.getMenu()
                .add(R.id.menu_tabs_group, ITEM_ID_BOOKMARKS, ORDER, R.string.tab_bookmarks)
                .setIcon(R.drawable.ic_bookmark);
        drawerLayoutBinding.navigation.getMenu()
                .add(R.id.menu_tabs_group, ITEM_ID_DOWNLOADS, ORDER, R.string.downloads)
                .setIcon(R.drawable.ic_file_download);
        drawerLayoutBinding.navigation.getMenu()
                .add(R.id.menu_tabs_group, ITEM_ID_HISTORY, ORDER, R.string.action_history)
                .setIcon(R.drawable.ic_history);

        //Kiosks
        final int currentServiceId = ServiceHelper.getSelectedServiceId(this);
        final StreamingService service = NewPipe.getService(currentServiceId);

        int kioskMenuItemId = 0;

        for (final String ks : service.getKioskList().getAvailableKiosks()) {
            drawerLayoutBinding.navigation.getMenu()
                    .add(R.id.menu_kiosks_group, kioskMenuItemId, 0, KioskTranslator
                            .getTranslatedKioskName(ks, this))
                    .setIcon(KioskTranslator.getKioskIcon(ks));
            kioskMenuItemId++;
        }

        //Settings and About
        drawerLayoutBinding.navigation.getMenu()
                .add(R.id.menu_options_about_group, ITEM_ID_SETTINGS, ORDER, R.string.settings)
                .setIcon(R.drawable.ic_settings);
        drawerLayoutBinding.navigation.getMenu()
                .add(R.id.menu_options_about_group, ITEM_ID_DONATION, ORDER,
                        R.string.donation_title)
                .setIcon(R.drawable.volunteer_activism_ic);
        drawerLayoutBinding.navigation.getMenu()
                .add(R.id.menu_options_about_group, ITEM_ID_ABOUT, ORDER, R.string.tab_about)
                .setIcon(R.drawable.ic_info_outline);
    }

    private boolean drawerItemSelected(final MenuItem item) {
        final int groupId = item.getGroupId();
        if (groupId == R.id.menu_services_group) {
            changeService(item);
        } else if (groupId == R.id.menu_tabs_group) {
            tabSelected(item);
        } else if (groupId == R.id.menu_kiosks_group) {
            try {
                kioskSelected(item);
            } catch (final Exception e) {
                ErrorUtil.showUiErrorSnackbar(this, "Selecting drawer kiosk", e);
            }
        } else if (groupId == R.id.menu_options_about_group) {
            optionsAboutSelected(item);
        } else {
            return false;
        }

        mainBinding.getRoot().closeDrawers();
        return true;
    }

    private void changeService(final MenuItem item) {
        drawerLayoutBinding.navigation.getMenu()
                .getItem(ServiceHelper.getSelectedServiceId(this))
                .setChecked(false);
        ServiceHelper.setSelectedServiceId(this, item.getItemId());
        drawerLayoutBinding.navigation.getMenu()
                .getItem(ServiceHelper.getSelectedServiceId(this))
                .setChecked(true);
    }

    private void tabSelected(final MenuItem item) {
        switch (item.getItemId()) {
            case ITEM_ID_SUBSCRIPTIONS:
                NavigationHelper.openSubscriptionFragment(getSupportFragmentManager());
                break;
            case ITEM_ID_FEED:
                NavigationHelper.openFeedFragment(getSupportFragmentManager());
                break;
            case ITEM_ID_BOOKMARKS:
                NavigationHelper.openBookmarksFragment(getSupportFragmentManager());
                break;
            case ITEM_ID_DOWNLOADS:
                NavigationHelper.openDownloads(this);
                break;
            case ITEM_ID_HISTORY:
                NavigationHelper.openStatisticFragment(getSupportFragmentManager());
                break;
        }
    }

    private void kioskSelected(final MenuItem item) throws ExtractionException {
        final StreamingService currentService = ServiceHelper.getSelectedService(this);
        int kioskMenuItemId = 0;
        for (final String kioskId : currentService.getKioskList().getAvailableKiosks()) {
            if (kioskMenuItemId == item.getItemId()) {
                NavigationHelper.openKioskFragment(getSupportFragmentManager(),
                        currentService.getServiceId(), kioskId);
                break;
            }
            kioskMenuItemId++;
        }
    }

    private void optionsAboutSelected(final MenuItem item) {
        switch (item.getItemId()) {
            case ITEM_ID_SETTINGS:
                NavigationHelper.openSettings(this);
                break;
            case ITEM_ID_DONATION:
                ShareUtils.openUrlInBrowser(this, getString(R.string.donation_url));
                break;
            case ITEM_ID_ABOUT:
                NavigationHelper.openAbout(this);
                break;
        }
    }

    private void setupDrawerHeader() {
        drawerHeaderBinding.drawerHeaderActionButton.setOnClickListener(view -> toggleServices());

        // If the current app name is bigger than the default "NewPipe" (7 chars),
        // let the text view grow a little more as well.
        if (getString(R.string.app_name).length() > "NewPipe".length()) {
            final ViewGroup.LayoutParams layoutParams =
                    drawerHeaderBinding.drawerHeaderNewpipeTitle.getLayoutParams();
            layoutParams.width = ViewGroup.LayoutParams.WRAP_CONTENT;
            drawerHeaderBinding.drawerHeaderNewpipeTitle.setLayoutParams(layoutParams);
            drawerHeaderBinding.drawerHeaderNewpipeTitle.setMaxLines(2);
            drawerHeaderBinding.drawerHeaderNewpipeTitle.setMinWidth(getResources()
                    .getDimensionPixelSize(R.dimen.drawer_header_newpipe_title_default_width));
            drawerHeaderBinding.drawerHeaderNewpipeTitle.setMaxWidth(getResources()
                    .getDimensionPixelSize(R.dimen.drawer_header_newpipe_title_max_width));
        }
    }

    private void toggleServices() {
        servicesShown = !servicesShown;

        drawerLayoutBinding.navigation.getMenu().removeGroup(R.id.menu_services_group);
        drawerLayoutBinding.navigation.getMenu().removeGroup(R.id.menu_tabs_group);
        drawerLayoutBinding.navigation.getMenu().removeGroup(R.id.menu_kiosks_group);
        drawerLayoutBinding.navigation.getMenu().removeGroup(R.id.menu_options_about_group);

        // Show up or down arrow
        drawerHeaderBinding.drawerArrow.setImageResource(
                servicesShown ? R.drawable.ic_arrow_drop_up : R.drawable.ic_arrow_drop_down);

        if (servicesShown) {
            showServices();
        } else {
            try {
                addDrawerMenuForCurrentService();
            } catch (final Exception e) {
                ErrorUtil.showUiErrorSnackbar(this, "Showing main page tabs", e);
            }
        }
    }

    private void showServices() {
        for (final StreamingService s : NewPipe.getServices()) {
            final String title = s.getServiceInfo().getName();

            final MenuItem menuItem = drawerLayoutBinding.navigation.getMenu()
                    .add(R.id.menu_services_group, s.getServiceId(), ORDER, title)
                    .setIcon(ServiceHelper.getIcon(s.getServiceId()));

            // peertube specifics
            if (s.getServiceId() == 3) {
                enhancePeertubeMenu(menuItem);
            }
        }
        drawerLayoutBinding.navigation.getMenu()
                .getItem(ServiceHelper.getSelectedServiceId(this))
                .setChecked(true);
    }

    private void enhancePeertubeMenu(final MenuItem menuItem) {
        final PeertubeInstance currentInstance = PeertubeHelper.getCurrentInstance();
        menuItem.setTitle(currentInstance.getName());
        final Spinner spinner = InstanceSpinnerLayoutBinding.inflate(LayoutInflater.from(this))
                .getRoot();
        final List<PeertubeInstance> instances = PeertubeHelper.getInstanceList(this);
        final List<String> items = new ArrayList<>();
        int defaultSelect = 0;
        for (final PeertubeInstance instance : instances) {
            items.add(instance.getName());
            if (instance.getUrl().equals(currentInstance.getUrl())) {
                defaultSelect = items.size() - 1;
            }
        }
        final ArrayAdapter<String> adapter = new ArrayAdapter<>(this,
                R.layout.instance_spinner_item, items);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        spinner.setSelection(defaultSelect, false);
        spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(final AdapterView<?> parent, final View view,
                                       final int position, final long id) {
                final PeertubeInstance newInstance = instances.get(position);
                if (newInstance.getUrl().equals(PeertubeHelper.getCurrentInstance().getUrl())) {
                    return;
                }
                PeertubeHelper.selectInstance(newInstance, getApplicationContext());
                changeService(menuItem);
                mainBinding.getRoot().closeDrawers();
                new Handler(Looper.getMainLooper()).postDelayed(() -> {
                    getSupportFragmentManager().popBackStack(null,
                            FragmentManager.POP_BACK_STACK_INCLUSIVE);
                    ActivityCompat.recreate(MainActivity.this);
                }, 300);
            }

            @Override
            public void onNothingSelected(final AdapterView<?> parent) {

            }
        });
        menuItem.setActionView(spinner);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (!isChangingConfigurations()) {
            StateSaver.clearStateFiles();
        }
        if (broadcastReceiver != null) {
            unregisterReceiver(broadcastReceiver);
        }
    }

    @Override
    protected void onResume() {
        // Change the date format to match the selected language on resume
        Localization.initPrettyTime(Localization.resolvePrettyTime());
        super.onResume();

        // Close drawer on return, and don't show animation,
        // so it looks like the drawer isn't open when the user returns to MainActivity
        mainBinding.getRoot().closeDrawer(GravityCompat.START, false);
        try {
            final int selectedServiceId = ServiceHelper.getSelectedServiceId(this);
            final String selectedServiceName = NewPipe.getService(selectedServiceId)
                    .getServiceInfo().getName();
            drawerHeaderBinding.drawerHeaderServiceView.setText(selectedServiceName);
            drawerHeaderBinding.drawerHeaderServiceIcon.setImageResource(ServiceHelper
                    .getIcon(selectedServiceId));

            drawerHeaderBinding.drawerHeaderServiceView.post(() -> drawerHeaderBinding
                    .drawerHeaderServiceView.setSelected(true));
            drawerHeaderBinding.drawerHeaderActionButton.setContentDescription(
                    getString(R.string.drawer_header_description) + selectedServiceName);
        } catch (final Exception e) {
            ErrorUtil.showUiErrorSnackbar(this, "Setting up service toggle", e);
        }

        if (sharedPreferences.getBoolean(Constants.KEY_THEME_CHANGE, false)) {
            if (DEBUG) {
                Log.d(TAG, "Theme has changed, recreating activity...");
            }
            sharedPrefEditor.putBoolean(Constants.KEY_THEME_CHANGE, false).apply();
            ActivityCompat.recreate(this);
        }

        if (sharedPreferences.getBoolean(Constants.KEY_MAIN_PAGE_CHANGE, false)) {
            if (DEBUG) {
                Log.d(TAG, "main page has changed, recreating main fragment...");
            }
            sharedPrefEditor.putBoolean(Constants.KEY_MAIN_PAGE_CHANGE, false).apply();
            NavigationHelper.openMainActivity(this);
        }

        final boolean isHistoryEnabled = sharedPreferences.getBoolean(
                getString(R.string.enable_watch_history_key), true);
        drawerLayoutBinding.navigation.getMenu().findItem(ITEM_ID_HISTORY)
                .setVisible(isHistoryEnabled);

        setupMusicPillBar();
        musicPillHandler.removeCallbacks(musicPillTicker);
        musicPillHandler.post(musicPillTicker);
    }

    @Override
    protected void onPause() {
        musicPillHandler.removeCallbacks(musicPillTicker);
        super.onPause();
    }

    private final android.os.Handler musicPillHandler =
            new android.os.Handler(android.os.Looper.getMainLooper());
    private String lastPillUrl = "";
    private final Runnable musicPillTicker = new Runnable() {
        @Override
        public void run() {
            updateMusicPillBar();
            musicPillHandler.postDelayed(this, 600L);
        }
    };

    private void setupMusicPillBar() {
        if (mainBinding != null && mainBinding.ytMusicPillBar != null) {
            mainBinding.ytMusicPillBar.setVisibility(View.GONE);
        }
    }

    private boolean armedBackgroundPill = false;
    private boolean musicPillActive = false;
    private String lastPillTitle = "";
    private String lastPillArtist = "";
    private String lastPillThumbUrl = null;

    public void setArmedBackgroundPill(final boolean armed) {
        this.armedBackgroundPill = armed;
        updateMusicPillBar();
    }

    public void switchAudioToMainVideoPlayer() {
        armedBackgroundPill = false;
        musicPillActive = false;
        org.schabi.newpipe.views.ConvxLiquidNavBridge.updateMusicState(
                false, "", "", null, false);
        final org.schabi.newpipe.player.Player player =
                org.schabi.newpipe.player.helper.PlayerHolder.getInstance()
                        .getPlayer().orElse(null);
        if (player == null) {
            return;
        }
        player.saveStreamProgressState();
        player.setRecovery();
        final org.schabi.newpipe.player.playqueue.PlayQueue queue = player.getPlayQueue();
        if (queue != null) {
            updateVideoDropZoneOverlay(0f, false);
            NavigationHelper.playOnMainPlayer(this, queue, true);
        }
    }

    private void updateVideoDropZoneOverlay(final float progress, final boolean locked) {
        if (mainBinding == null || mainBinding.ytMusicDropTarget == null) {
            return;
        }
        if (progress <= 0.02f) {
            mainBinding.ytMusicDropTarget.setVisibility(View.GONE);
            mainBinding.ytMusicDropTarget.setAlpha(0f);
            return;
        }
        if (mainBinding.ytMusicDropTarget.getVisibility() != View.VISIBLE) {
            mainBinding.ytMusicDropTarget.setVisibility(View.VISIBLE);
        }
        mainBinding.ytMusicDropTarget.setAlpha(progress);
        final float s = 0.94f + 0.06f * progress;
        mainBinding.ytMusicDropTarget.setScaleX(s);
        mainBinding.ytMusicDropTarget.setScaleY(s);
        mainBinding.ytMusicDropTargetLabel.setText(
                locked ? "Release to open Video Player" : "Drag up for Video Player");
        mainBinding.ytMusicDropTargetLabel.setTextColor(
                locked ? 0xFFFF453A : 0xFFFFFFFF);
    }

    public void updateMusicPillBar() {
        if (mainBinding == null) {
            return;
        }
        if (mainBinding.ytMusicPillBar != null) {
            mainBinding.ytMusicPillBar.setVisibility(View.GONE);
        }
        final org.schabi.newpipe.player.helper.PlayerHolder holder =
                org.schabi.newpipe.player.helper.PlayerHolder.getInstance();
        final org.schabi.newpipe.player.Player player = holder.getPlayer().orElse(null);
        final boolean isAudio = player != null && player.audioPlayerSelected();
        final boolean videoExpanded = !bottomSheetHiddenOrCollapsed();
        if (player == null || (!isAudio && !armedBackgroundPill)
                || (videoExpanded && !armedBackgroundPill)) {
            musicPillActive = false;
            lastPillUrl = "";
            lastPillTitle = "";
            lastPillArtist = "";
            lastPillThumbUrl = null;
            org.schabi.newpipe.views.ConvxLiquidNavBridge.updateMusicState(
                    false, "", "", null, false);
            return;
        }
        if (isAudio) {
            armedBackgroundPill = false;
        }
        musicPillActive = true;

        final org.schabi.newpipe.player.mediaitem.MediaItemTag tag =
                player.getCurrentMetadata();
        final org.schabi.newpipe.extractor.stream.StreamInfo meta =
                tag != null ? tag.getMaybeStreamInfo().orElse(null) : null;
        final org.schabi.newpipe.player.playqueue.PlayQueueItem qItem =
                player.getPlayQueue() != null ? player.getPlayQueue().getItem() : null;
        final String url = meta != null ? meta.getUrl()
                : (qItem != null ? qItem.getUrl() : "");
        if (url != null && (!url.equals(lastPillUrl) || lastPillThumbUrl == null)) {
            lastPillUrl = url;
            lastPillTitle = meta != null ? meta.getName()
                    : (qItem != null ? qItem.getTitle() : "");
            lastPillArtist = meta != null ? meta.getUploaderName()
                    : (qItem != null ? qItem.getUploader() : "");
            final java.util.List<org.schabi.newpipe.extractor.Image> thumbs = meta != null
                    ? meta.getThumbnails()
                    : (qItem != null ? qItem.getThumbnails() : java.util.Collections.emptyList());
            String resolvedThumb = org.schabi.newpipe.util.image.ImageStrategy
                    .choosePreferredImage(thumbs);
            if (resolvedThumb == null && !thumbs.isEmpty()) {
                resolvedThumb = thumbs.get(0).getUrl();
            }
            lastPillThumbUrl = resolvedThumb;
        }
        org.schabi.newpipe.views.ConvxLiquidNavBridge.updateMusicState(
                true,
                lastPillTitle != null ? lastPillTitle : "",
                lastPillArtist != null ? lastPillArtist : "",
                lastPillThumbUrl,
                player.isPlaying());
    }

    private boolean isNavScrollMorphed = false;
    private final android.os.Handler navRestoreHandler =
            new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable navRestoreRunnable = () -> setNavScrollMorphed(false);

    public void updatePlayerNavVisibility(final boolean isFullscreen) {
        if (mainBinding == null) {
            return;
        }
        final Fragment currentFragment =
                getSupportFragmentManager().findFragmentById(R.id.fragment_holder);
        final boolean isSearch = currentFragment instanceof SearchFragment;
        mainBinding.ytNavOverlayContainer.setVisibility(
                (isFullscreen || isSearch) ? View.GONE : View.VISIBLE);
        mainBinding.ytBottomNav.setVisibility(isFullscreen ? View.GONE : View.VISIBLE);

        // Keep fragment_player_holder bottomMargin = 0 so BottomSheetBehavior always expands
        // flush to the top of the screen (y = 0) instead of pushing the header/player down.
        final View playerHolder = mainBinding.fragmentPlayerHolder;
        final android.view.ViewGroup.LayoutParams rawLp = playerHolder.getLayoutParams();
        if (rawLp instanceof androidx.coordinatorlayout.widget.CoordinatorLayout.LayoutParams) {
            final androidx.coordinatorlayout.widget.CoordinatorLayout.LayoutParams lp =
                    (androidx.coordinatorlayout.widget.CoordinatorLayout.LayoutParams) rawLp;
            if (lp.bottomMargin != 0) {
                lp.bottomMargin = 0;
                playerHolder.setLayoutParams(lp);
            }
        }

        if (isFullscreen) {
            setNavScrollMorphed(false);
            musicPillActive = false;
            org.schabi.newpipe.views.ConvxLiquidNavBridge.updateMusicState(
                    false, "", "", null, false);
        } else {
            updateMusicPillBar();
        }
    }

    public void onFeedScrollStateChanged(final boolean scrolling) {
        if (mainBinding == null) {
            return;
        }
        if (!musicPillActive) {
            if (isNavScrollMorphed) {
                setNavScrollMorphed(false);
            }
            return;
        }
        navRestoreHandler.removeCallbacks(navRestoreRunnable);
        if (scrolling) {
            setNavScrollMorphed(true);
        } else {
            // Auto-restore full nav bar after 30 seconds idle (or immediately on tab orb tap)
            navRestoreHandler.postDelayed(navRestoreRunnable, 30_000L);
        }
    }

    public void setNavScrollMorphed(final boolean morphed) {
        if (mainBinding == null || isNavScrollMorphed == morphed) {
            return;
        }
        if (morphed && !musicPillActive) {
            return;
        }
        isNavScrollMorphed = morphed;
        org.schabi.newpipe.views.ConvxLiquidNavBridge.setCompactMode(morphed);
    }

    @Override
    protected void onNewIntent(final Intent intent) {
        if (DEBUG) {
            Log.d(TAG, "onNewIntent() called with: intent = [" + intent + "]");
        }
        if (intent != null) {
            // Return if launched from a launcher (e.g. Nova Launcher, Pixel Launcher ...)
            // to not destroy the already created backstack
            final String action = intent.getAction();
            if ((action != null && action.equals(Intent.ACTION_MAIN))
                    && intent.hasCategory(Intent.CATEGORY_LAUNCHER)) {
                return;
            }
        }

        if (intent != null && intent.getData() != null
                && "/oauth2redirect".equals(intent.getData().getPath())) {
            org.schabi.newpipe.util.YouTubeAuthManager.INSTANCE
                    .handleRedirectUri(this, intent.getData())
                    .observeOn(io.reactivex.rxjava3.android.schedulers.AndroidSchedulers.mainThread())
                    .subscribe(profile -> {
                        android.widget.Toast.makeText(
                                this,
                                "Connected: " + profile.getName(),
                                android.widget.Toast.LENGTH_SHORT
                        ).show();
                        final Fragment current = getSupportFragmentManager()
                                .findFragmentById(R.id.fragment_holder);
                        if (current instanceof ProfileFragment) {
                            ((ProfileFragment) current).refreshAuthUi();
                        }
                    }, err -> android.widget.Toast.makeText(
                            this,
                            "Login failed: " + err.getMessage(),
                            android.widget.Toast.LENGTH_LONG
                    ).show());
            return;
        }

        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    @Override
    public boolean onKeyDown(final int keyCode, final KeyEvent event) {
        final Fragment fragment = getSupportFragmentManager()
                .findFragmentById(R.id.fragment_player_holder);
        if (fragment instanceof OnKeyDownListener
                && !bottomSheetHiddenOrCollapsed()) {
            // Provide keyDown event to fragment which then sends this event
            // to the main player service
            return ((OnKeyDownListener) fragment).onKeyDown(keyCode)
                    || super.onKeyDown(keyCode, event);
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    public void onBackPressed() {
        if (DEBUG) {
            Log.d(TAG, "onBackPressed() called");
        }

        if (DeviceUtils.isTv(this)) {
            if (mainBinding.getRoot().isDrawerOpen(drawerLayoutBinding.navigation)) {
                mainBinding.getRoot().closeDrawers();
                return;
            }
        }

        // In case bottomSheet is not visible on the screen or collapsed we can assume that the user
        // interacts with a fragment inside fragment_holder so all back presses should be
        // handled by it
        if (bottomSheetHiddenOrCollapsed()) {
            final FragmentManager fm = getSupportFragmentManager();
            final Fragment fragment = fm.findFragmentById(R.id.fragment_holder);
            // If current fragment implements BackPressable (i.e. can/wanna handle back press)
            // delegate the back press to it
            if (fragment instanceof BackPressable) {
                if (((BackPressable) fragment).onBackPressed()) {
                    return;
                }
            } else if (fragment instanceof CommentRepliesFragment) {
                // expand DetailsFragment if CommentRepliesFragment was opened
                // to show the top level comments again
                // Expand DetailsFragment if CommentRepliesFragment was opened
                // and no other CommentRepliesFragments are on top of the back stack
                // to show the top level comments again.
                openDetailFragmentFromCommentReplies(fm, false);
            }

        } else {
            final Fragment fragmentPlayer = getSupportFragmentManager()
                    .findFragmentById(R.id.fragment_player_holder);
            // If current fragment implements BackPressable (i.e. can/wanna handle back press)
            // delegate the back press to it
            if (fragmentPlayer instanceof BackPressable) {
                if (!((BackPressable) fragmentPlayer).onBackPressed()) {
                    if (fragmentPlayer instanceof VideoDetailFragment) {
                        ((VideoDetailFragment) fragmentPlayer).enterInAppMiniPlayer();
                    } else {
                        BottomSheetBehavior.from(mainBinding.fragmentPlayerHolder)
                                .setState(BottomSheetBehavior.STATE_COLLAPSED);
                    }
                }
                return;
            }
        }

        if (getSupportFragmentManager().getBackStackEntryCount() == 1) {
            finish();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    public void onRequestPermissionsResult(final int requestCode,
                                           @NonNull final String[] permissions,
                                           @NonNull final int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        for (final int i : grantResults) {
            if (i == PackageManager.PERMISSION_DENIED) {
                return;
            }
        }
        switch (requestCode) {
            case PermissionHelper.DOWNLOADS_REQUEST_CODE:
                NavigationHelper.openDownloads(this);
                break;
            case PermissionHelper.DOWNLOAD_DIALOG_REQUEST_CODE:
                final Fragment fragment = getSupportFragmentManager()
                        .findFragmentById(R.id.fragment_player_holder);
                if (fragment instanceof VideoDetailFragment) {
                    ((VideoDetailFragment) fragment).openDownloadDialog();
                }
                break;
            case PermissionHelper.POST_NOTIFICATIONS_REQUEST_CODE:
                NotificationWorker.initialize(this);
                break;
        }
    }

    /**
     * Implement the following diagram behavior for the up button:
     * <pre>
     *              +---------------+
     *              |  Main Screen  +----+
     *              +-------+-------+    |
     *                      |            |
     *                      ▲ Up         | Search Button
     *                      |            |
     *                 +----+-----+      |
     *    +------------+  Search  |◄-----+
     *    |            +----+-----+
     *    |   Open          |
     *    |  something      ▲ Up
     *    |                 |
     *    |    +------------+-------------+
     *    |    |                          |
     *    |    |  Video    <->  Channel   |
     *    +---►|  Channel  <->  Playlist  |
     *         |  Video    <->  ....      |
     *         |                          |
     *         +--------------------------+
     * </pre>
     */
    private void onHomeButtonPressed() {
        final FragmentManager fm = getSupportFragmentManager();
        final Fragment fragment = fm.findFragmentById(R.id.fragment_holder);

        if (fragment instanceof CommentRepliesFragment) {
            // Expand DetailsFragment if CommentRepliesFragment was opened
            // and no other CommentRepliesFragments are on top of the back stack
            // to show the top level comments again.
            openDetailFragmentFromCommentReplies(fm, true);
        } else if (!NavigationHelper.tryGotoSearchFragment(fm)) {
            // If search fragment wasn't found in the backstack go to the main fragment
            NavigationHelper.gotoMainFragment(fm);
        }
    }

    /*//////////////////////////////////////////////////////////////////////////
    // Menu
    //////////////////////////////////////////////////////////////////////////*/

    @Override
    public boolean onCreateOptionsMenu(final Menu menu) {
        if (DEBUG) {
            Log.d(TAG, "onCreateOptionsMenu() called with: menu = [" + menu + "]");
        }
        super.onCreateOptionsMenu(menu);

        final Fragment fragment =
                getSupportFragmentManager().findFragmentById(R.id.fragment_holder);
        final boolean isSearch = fragment instanceof SearchFragment;
        if (!isSearch) {
            toolbarLayoutBinding.toolbarSearchContainer.getRoot().setVisibility(View.GONE);
            toolbarLayoutBinding.ytToolbarBrand.setVisibility(View.VISIBLE);
            toolbarLayoutBinding.ytToolbarPageTitle.setVisibility(View.GONE);
            toolbarLayoutBinding.ytToolbarNotifications.setVisibility(View.VISIBLE);
        } else {
            toolbarLayoutBinding.ytToolbarBrand.setVisibility(View.GONE);
            toolbarLayoutBinding.ytToolbarPageTitle.setVisibility(View.GONE);
            toolbarLayoutBinding.ytToolbarNotifications.setVisibility(View.GONE);
        }

        toolbarLayoutBinding.toolbar.setTitle("");
        final ActionBar actionBar = getSupportActionBar();
        if (actionBar != null) {
            actionBar.setDisplayHomeAsUpEnabled(false);
            actionBar.setDisplayShowTitleEnabled(false);
        }

        updateDrawerNavigation();

        return true;
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull final MenuItem item) {
        if (DEBUG) {
            Log.d(TAG, "onOptionsItemSelected() called with: item = [" + item + "]");
        }

        if (item.getItemId() == android.R.id.home) {
            onHomeButtonPressed();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    /*//////////////////////////////////////////////////////////////////////////
    // Init
    //////////////////////////////////////////////////////////////////////////*/

    private void initFragments() {
        if (DEBUG) {
            Log.d(TAG, "initFragments() called");
        }
        StateSaver.clearStateFiles();
        if (getIntent() != null && getIntent().hasExtra(Constants.KEY_LINK_TYPE)) {
            // When user watch a video inside popup and then tries to open the video in main player
            // while the app is closed he will see a blank fragment on place of kiosk.
            // Let's open it first
            if (getSupportFragmentManager().getBackStackEntryCount() == 0) {
                NavigationHelper.openMainFragment(getSupportFragmentManager());
            }

            handleIntent(getIntent());
        } else {
            openHomeFeed();
        }
    }

    /*//////////////////////////////////////////////////////////////////////////
    // Utils
    //////////////////////////////////////////////////////////////////////////*/

    private void updateDrawerNavigation() {
        if (getSupportActionBar() == null) {
            return;
        }

        mainBinding.getRoot().setDrawerLockMode(DrawerLayout.LOCK_MODE_LOCKED_CLOSED);
        getSupportActionBar().setDisplayShowTitleEnabled(false);
        toolbarLayoutBinding.toolbar.setTitle("");

        final Fragment fragment = getSupportFragmentManager()
                .findFragmentById(R.id.fragment_holder);
        final boolean isRootTab = fragment instanceof HomeFeedFragment
                || fragment instanceof ShortsFragment
                || fragment instanceof MainFragment
                || fragment instanceof KioskFragment
                || fragment instanceof FeedFragment
                || fragment instanceof YouTubeSubscriptionsFragment
                || fragment instanceof SubscriptionFragment
                || fragment instanceof BookmarkFragment
                || fragment instanceof StatisticsPlaylistFragment
                || fragment instanceof us.shandian.giga.ui.fragment.MissionsFragment
                || fragment instanceof ProfileFragment;

        final boolean isFullBleedTab =
                fragment instanceof ProfileFragment || fragment instanceof ShortsFragment;
        toolbarLayoutBinding.getRoot().setVisibility(isFullBleedTab ? View.GONE : View.VISIBLE);
        final ViewGroup.MarginLayoutParams contentLp =
                (ViewGroup.MarginLayoutParams) mainBinding.ytMainContentContainer.getLayoutParams();
        if (isFullBleedTab) {
            contentLp.topMargin = 0;
        } else {
            final var tv = new android.util.TypedValue();
            if (getTheme().resolveAttribute(android.R.attr.actionBarSize, tv, true)) {
                contentLp.topMargin = android.util.TypedValue.complexToDimensionPixelSize(
                        tv.data, getResources().getDisplayMetrics());
            }
        }
        mainBinding.ytMainContentContainer.setLayoutParams(contentLp);

        if (isRootTab) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(false);
            final boolean showChips = fragment instanceof HomeFeedFragment
                    || fragment instanceof MainFragment
                    || fragment instanceof KioskFragment;
            mainBinding.ytMainChipsBar.setVisibility(showChips ? View.VISIBLE : View.GONE);
        } else {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            toolbarLayoutBinding.toolbar.setNavigationOnClickListener(v -> onHomeButtonPressed());
            mainBinding.ytMainChipsBar.setVisibility(View.GONE);
        }

        final boolean isSearch = fragment instanceof SearchFragment;
        mainBinding.ytNavOverlayContainer.setVisibility(isSearch ? View.GONE : View.VISIBLE);
    }

    private void handleIntent(final Intent intent) {
        try {
            if (DEBUG) {
                Log.d(TAG, "handleIntent() called with: intent = [" + intent + "]");
            }

            if (intent.hasExtra(Constants.KEY_LINK_TYPE)) {
                final String url = intent.getStringExtra(Constants.KEY_URL);
                final int serviceId = intent.getIntExtra(Constants.KEY_SERVICE_ID, 0);
                String title = intent.getStringExtra(Constants.KEY_TITLE);
                if (title == null) {
                    title = "";
                }

                final StreamingService.LinkType linkType = ((StreamingService.LinkType) intent
                        .getSerializableExtra(Constants.KEY_LINK_TYPE));
                assert linkType != null;
                switch (linkType) {
                    case STREAM:
                        final String intentCacheKey = intent.getStringExtra(
                                Player.PLAY_QUEUE_KEY);
                        final PlayQueue playQueue = intentCacheKey != null
                                ? SerializedCache.getInstance()
                                .take(intentCacheKey, PlayQueue.class)
                                : null;

                        final boolean switchingPlayers = intent.getBooleanExtra(
                                VideoDetailFragment.KEY_SWITCHING_PLAYERS, false);
                        NavigationHelper.openVideoDetailFragment(
                                getApplicationContext(), getSupportFragmentManager(),
                                serviceId, url, title, playQueue, switchingPlayers);
                        break;
                    case CHANNEL:
                        NavigationHelper.openChannelFragment(getSupportFragmentManager(),
                                serviceId, url, title);
                        break;
                    case PLAYLIST:
                        NavigationHelper.openPlaylistFragment(getSupportFragmentManager(),
                                serviceId, url, title);
                        break;
                }
            } else if (intent.hasExtra(Constants.KEY_OPEN_SEARCH)) {
                String searchString = intent.getStringExtra(Constants.KEY_SEARCH_STRING);
                if (searchString == null) {
                    searchString = "";
                }
                final int serviceId = intent.getIntExtra(Constants.KEY_SERVICE_ID, 0);
                NavigationHelper.openSearchFragment(
                        getSupportFragmentManager(),
                        serviceId,
                        searchString);

            } else {
                NavigationHelper.gotoMainFragment(getSupportFragmentManager());
            }
        } catch (final Exception e) {
            ErrorUtil.showUiErrorSnackbar(this, "Handling intent", e);
        }
    }

    private void openMiniPlayerIfMissing() {
        final Fragment fragmentPlayer = getSupportFragmentManager()
                .findFragmentById(R.id.fragment_player_holder);
        if (fragmentPlayer == null) {
            // We still don't have a fragment attached to the activity. It can happen when a user
            // started popup or background players without opening a stream inside the fragment.
            // Adding it in a collapsed state (only mini player will be visible).
            NavigationHelper.showMiniPlayer(getSupportFragmentManager());
        }
    }

    private void openMiniPlayerUponPlayerStarted() {
        if (getIntent().getSerializableExtra(Constants.KEY_LINK_TYPE)
                == StreamingService.LinkType.STREAM) {
            // handleIntent() already takes care of opening video detail fragment
            // due to an intent containing a STREAM link
            return;
        }

        if (PlayerHolder.getInstance().isPlayerOpen()) {
            // if the player is already open, no need for a broadcast receiver
            openMiniPlayerIfMissing();
        } else {
            // listen for player start intent being sent around
            broadcastReceiver = new BroadcastReceiver() {
                @Override
                public void onReceive(final Context context, final Intent intent) {
                    if (Objects.equals(intent.getAction(),
                            VideoDetailFragment.ACTION_PLAYER_STARTED)
                            && PlayerHolder.getInstance().isPlayerOpen()) {
                        openMiniPlayerIfMissing();
                        // At this point the player is added 100%, we can unregister. Other actions
                        // are useless since the fragment will not be removed after that.
                        unregisterReceiver(broadcastReceiver);
                        broadcastReceiver = null;
                    }
                }
            };
            final IntentFilter intentFilter = new IntentFilter();
            intentFilter.addAction(VideoDetailFragment.ACTION_PLAYER_STARTED);
            ContextCompat.registerReceiver(this, broadcastReceiver, intentFilter,
                    ContextCompat.RECEIVER_EXPORTED);

            // If the PlayerHolder is not bound yet, but the service is running, try to bind to it.
            // Once the connection is established, the ACTION_PLAYER_STARTED will be sent.
            PlayerHolder.getInstance().tryBindIfNeeded(this);
        }
    }

    private void openDetailFragmentFromCommentReplies(
            @NonNull final FragmentManager fm,
            final boolean popBackStack
    ) {
        // obtain the name of the fragment under the replies fragment that's going to be popped
        @Nullable final String fragmentUnderEntryName;
        if (fm.getBackStackEntryCount() < 2) {
            fragmentUnderEntryName = null;
        } else {
            fragmentUnderEntryName = fm.getBackStackEntryAt(fm.getBackStackEntryCount() - 2)
                    .getName();
        }

        // the root comment is the comment for which the user opened the replies page
        @Nullable final CommentRepliesFragment repliesFragment =
                (CommentRepliesFragment) fm.findFragmentByTag(CommentRepliesFragment.TAG);
        @Nullable final CommentsInfoItem rootComment =
                repliesFragment == null ? null : repliesFragment.getCommentsInfoItem();

        // sometimes this function pops the backstack, other times it's handled by the system
        if (popBackStack) {
            fm.popBackStackImmediate();
        }

        // only expand the bottom sheet back if there are no more nested comment replies fragments
        // stacked under the one that is currently being popped
        if (CommentRepliesFragment.TAG.equals(fragmentUnderEntryName)) {
            return;
        }

        final BottomSheetBehavior<FragmentContainerView> behavior = BottomSheetBehavior
                .from(mainBinding.fragmentPlayerHolder);
        // do not return to the comment if the details fragment was closed
        if (behavior.getState() == BottomSheetBehavior.STATE_HIDDEN) {
            return;
        }

        // scroll to the root comment once the bottom sheet expansion animation is finished
        behavior.addBottomSheetCallback(new BottomSheetBehavior.BottomSheetCallback() {
            @Override
            public void onStateChanged(@NonNull final View bottomSheet,
                                       final int newState) {
                if (newState == BottomSheetBehavior.STATE_EXPANDED) {
                    final Fragment detailFragment = fm.findFragmentById(
                            R.id.fragment_player_holder);
                    if (detailFragment instanceof VideoDetailFragment && rootComment != null) {
                        // should always be the case
                        ((VideoDetailFragment) detailFragment).scrollToComment(rootComment);
                    }
                    behavior.removeBottomSheetCallback(this);
                }
            }

            @Override
            public void onSlide(@NonNull final View bottomSheet, final float slideOffset) {
                // not needed, listener is removed once the sheet is expanded
            }
        });

        behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
    }

    private boolean bottomSheetHiddenOrCollapsed() {
        final Fragment playerFrag = getSupportFragmentManager()
                .findFragmentById(R.id.fragment_player_holder);
        if (playerFrag instanceof VideoDetailFragment
                && ((VideoDetailFragment) playerFrag).isInAppMiniPlayerMode()) {
            return true;
        }
        final BottomSheetBehavior<FrameLayout> bottomSheetBehavior =
                BottomSheetBehavior.from(mainBinding.fragmentPlayerHolder);

        final int sheetState = bottomSheetBehavior.getState();
        return sheetState == BottomSheetBehavior.STATE_HIDDEN
                || sheetState == BottomSheetBehavior.STATE_COLLAPSED;
    }

    private void showKeepAndroidDialog() {
        final var prefs = PreferenceManager.getDefaultSharedPreferences(this);
        final var lastCheckKey = getString(R.string.kao_last_checked_key);
        final var lastCheck = Instant.ofEpochMilli(prefs.getLong(lastCheckKey, 0));
        final var now = Instant.now();

        if (lastCheck.plus(30, ChronoUnit.DAYS).isBefore(now)) {
            final String detailsUrl = getKeepAndroidOpenDetailsUrl();

            final var dialog = new AlertDialog.Builder(this)
                    .setTitle("Keep Android Open")
                    .setCancelable(false)
                    .setMessage(R.string.kao_dialog_warning)
                    .setPositiveButton(android.R.string.ok, (d, w) -> prefs.edit()
                            .putLong(lastCheckKey, now.toEpochMilli())
                            .apply())
                    .setNeutralButton(R.string.kao_dialog_more_info, null)
                    .show();

            // If we use setNeutralButton/setNegativeButton, dialog will close after pressing the
            // buttons, but we want it to close only when positive button is pressed
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
                    .setOnClickListener(v -> ShareUtils.openUrlInBrowser(this, detailsUrl));
        }
    }

    @NonNull
    private static String getKeepAndroidOpenDetailsUrl() {
        final var supportedLanguages = List.of("fr", "de", "ca", "es", "id", "it", "pl",
                "pt", "cs", "sk", "fa", "ar", "tr", "el", "th", "ru", "uk", "ko", "zh", "ja");
        final String kaoBaseUrl = "https://keepandroidopen.org/";
        final var locale = Localization.getAppLocale();
        if (supportedLanguages.contains(locale.getLanguage())) {
            if ("zh".equals(locale.getLanguage())) {
                return kaoBaseUrl + ("TW".equals(locale.getCountry()) ? "zh-TW" : "zh-CN");
            } else {
                return kaoBaseUrl + locale.getLanguage();
            }
        } else {
            return kaoBaseUrl;
        }
    }

    private void showApi23RequirementDialog() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            return; // only show dialog on the devices that will stop being supported
        }

        final var prefs = PreferenceManager.getDefaultSharedPreferences(this);
        final var shownKey = getString(R.string.api23_requirement_dialog_shown_key);
        if (prefs.getBoolean(shownKey, false)) {
            return; // dialog was already shown in the past, no need to show it again
        }

        final var dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.api23_requirement_dialog_title)
                .setCancelable(false)
                .setMessage(R.string.api23_requirement_dialog_message)
                .setPositiveButton(android.R.string.ok, (d, w) -> prefs.edit()
                        .putBoolean(shownKey, true)
                        .apply())
                .setNegativeButton(R.string.api23_requirement_dialog_blogpost, null)
                .show();

        // If we use setNegativeButton, dialog will close after pressing the button,
        // but we want it to close only when positive button is pressed
        final var blogpostUrl = "https://newpipe.net/blog/pinned/announcement/drop-android-5/";
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE)
                .setOnClickListener(v -> ShareUtils.openUrlInBrowser(this, blogpostUrl));
    }
}

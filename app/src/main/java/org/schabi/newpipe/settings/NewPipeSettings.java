package org.schabi.newpipe.settings;

import static org.schabi.newpipe.extractor.utils.Utils.isNullOrEmpty;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.preference.PreferenceManager;

import org.schabi.newpipe.App;
import org.schabi.newpipe.R;
import org.schabi.newpipe.settings.migration.MigrationManager;
import org.schabi.newpipe.util.DeviceUtils;

import java.io.File;
import java.util.Set;

/*
 * Created by k3b on 07.01.2016.
 *
 * Copyright (C) Christian Schabesberger 2015 <chris.schabesberger@mailbox.org>
 * NewPipeSettings.java is part of NewPipe.
 *
 * NewPipe is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * NewPipe is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with NewPipe.  If not, see <http://www.gnu.org/licenses/>.
 */

/**
 * Helper class for global settings.
 */
public final class NewPipeSettings {
    private NewPipeSettings() { }

    public static void initSettings(final Context context) {
        // first run migrations, then setDefaultValues, since the latter requires the correct types
        MigrationManager.runMigrationsIfNeeded(context);

        // readAgain is true so that if new settings are added their default value is set
        PreferenceManager.setDefaultValues(context, R.xml.main_settings, true);
        PreferenceManager.setDefaultValues(context, R.xml.video_audio_settings, true);
        PreferenceManager.setDefaultValues(context, R.xml.download_settings, true);
        PreferenceManager.setDefaultValues(context, R.xml.appearance_settings, true);
        PreferenceManager.setDefaultValues(context, R.xml.history_settings, true);
        PreferenceManager.setDefaultValues(context, R.xml.content_settings, true);
        PreferenceManager.setDefaultValues(context, R.xml.player_notification_settings, true);
        PreferenceManager.setDefaultValues(context, R.xml.update_settings, true);
        PreferenceManager.setDefaultValues(context, R.xml.debug_settings, true);
        PreferenceManager.setDefaultValues(context, R.xml.backup_restore_settings, true);

        // Migrate existing installs that never chose a custom SAF tree so downloads automatically
        // land in app-owned root ytplayer/Video & ytplayer/Audio with zero folder prompts.
        final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        if (!prefs.getBoolean("yt_download_app_root_v1", false)) {
            final String videoKey = context.getString(R.string.download_path_video_key);
            final String audioKey = context.getString(R.string.download_path_audio_key);
            final SharedPreferences.Editor dlEd = prefs.edit()
                    .putBoolean("yt_download_app_root_v1", true);
            final String curV = prefs.getString(videoKey, "");
            if (isNullOrEmpty(curV) || curV.startsWith(File.separator)) {
                dlEd.putString(videoKey,
                        Uri.fromFile(getAppRootDownloadDir(context, "Video")).toString());
            }
            final String curA = prefs.getString(audioKey, "");
            if (isNullOrEmpty(curA) || curA.startsWith(File.separator)) {
                dlEd.putString(audioKey,
                        Uri.fromFile(getAppRootDownloadDir(context, "Audio")).toString());
            }
            dlEd.apply();
        }

        saveDefaultVideoDownloadDirectory(context);
        saveDefaultAudioDownloadDirectory(context);

        // Migrate existing installs that still had Wi-Fi-only autoplay persisted so video
        // thumbnails auto-play by default on mobile data (5G/LTE) as well.
        if (!prefs.getBoolean("yt_autoplay_always_migrated_v1", false)) {
            final String autoplayKey = context.getString(R.string.autoplay_key);
            final String wifiKey = context.getString(R.string.autoplay_wifi_key);
            final String alwaysKey = context.getString(R.string.autoplay_always_key);
            final String currentAutoplay = prefs.getString(autoplayKey, "");
            final SharedPreferences.Editor ed = prefs.edit()
                    .putBoolean("yt_autoplay_always_migrated_v1", true);
            if (currentAutoplay.isEmpty() || wifiKey.equals(currentAutoplay)) {
                ed.putString(autoplayKey, alwaysKey);
            }
            ed.apply();
        }

        // Unlock 2K/4K (1440p/2160p) resolutions by default for upgraded installs too.
        if (!prefs.getBoolean("yt_4k_unlocked_v1", false)) {
            prefs.edit()
                    .putBoolean("yt_4k_unlocked_v1", true)
                    .putBoolean(context.getString(R.string.show_higher_resolutions_key), true)
                    .apply();
        }

        disableMediaTunnelingIfNecessary(context);
    }

    public static void saveDefaultVideoDownloadDirectory(final Context context) {
        saveDefaultDirectory(context, R.string.download_path_video_key, "Video");
    }

    public static void saveDefaultAudioDownloadDirectory(final Context context) {
        saveDefaultDirectory(context, R.string.download_path_audio_key, "Audio");
    }

    private static void saveDefaultDirectory(final Context context, final int keyID,
                                             final String subFolder) {
        final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        final String key = context.getString(keyID);
        final String downloadPath = prefs.getString(key, null);
        if (!isNullOrEmpty(downloadPath)) {
            return;
        }
        prefs.edit().putString(key,
                Uri.fromFile(getAppRootDownloadDir(context, subFolder)).toString()).apply();
    }

    @NonNull
    public static File getAppRootDownloadDir(@NonNull final Context context,
                                             @NonNull final String subFolder) {
        File base = context.getExternalFilesDir(null);
        if (base == null) {
            base = context.getFilesDir();
        }
        final File target = new File(base, "ytplayer/" + subFolder);
        if (!target.exists()) {
            //noinspection ResultOfMethodCallIgnored
            target.mkdirs();
        }
        return target;
    }

    @NonNull
    public static File getOrganizedVideoDownloadDir(@NonNull final Context context,
                                                    @Nullable final String seriesName,
                                                    @Nullable final String seasonName) {
        final File rootVideo = getAppRootDownloadDir(context, "Video");
        final String cleanSeries = sanitizeFolderSegment(seriesName);
        if (cleanSeries.isEmpty()) {
            return rootVideo;
        }
        File target = new File(rootVideo, cleanSeries);
        final String cleanSeason = sanitizeFolderSegment(seasonName);
        if (!cleanSeason.isEmpty()) {
            target = new File(target, cleanSeason);
        }
        if (!target.exists()) {
            //noinspection ResultOfMethodCallIgnored
            target.mkdirs();
        }
        return target;
    }

    @NonNull
    public static File getAppRootMusicLinkDir(@NonNull final Context context) {
        return getAppRootDownloadDir(context, "Music");
    }

    @NonNull
    public static String sanitizeFolderSegment(@Nullable final String raw) {
        if (raw == null) {
            return "";
        }
        return raw.replaceAll("[\\\\/:*?\"<>|]", " ")
                .replaceAll("\\s+", " ")
                .trim();
    }

    public static boolean isAppOwnedDirectPath(@NonNull final Context context,
                                               @Nullable final String uriString) {
        if (uriString == null || !uriString.startsWith("file:")) {
            return false;
        }
        try {
            final File ext = context.getExternalFilesDir(null);
            final File files = context.getFilesDir();
            final String path = new File(java.net.URI.create(uriString)).getAbsolutePath();
            return (ext != null && path.startsWith(ext.getAbsolutePath()))
                    || (files != null && path.startsWith(files.getAbsolutePath()));
        } catch (final Exception ignored) {
            return false;
        }
    }

    @NonNull
    public static File getDir(final String defaultDirectoryName) {
        return new File(Environment.getExternalStorageDirectory(), defaultDirectoryName);
    }

    private static String getNewPipeChildFolderPathForDir(final File dir) {
        return new File(dir, "NewPipe").toURI().toString();
    }

    public static boolean useStorageAccessFramework(final Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            return true;
        } else if (DeviceUtils.isFireTv()) {
            // There's a FireOS bug which prevents SAF open/close dialogs from being confirmed with
            // a remote (see #6455).
            return false;
        }

        final String key = context.getString(R.string.storage_use_saf);
        final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);

        return prefs.getBoolean(key, true);
    }

    private static boolean showSearchSuggestions(final Context context,
                                                 final SharedPreferences sharedPreferences,
                                                 @StringRes final int key) {
        final Set<String> enabledSearchSuggestions = sharedPreferences.getStringSet(
                context.getString(R.string.show_search_suggestions_key), null);

        if (enabledSearchSuggestions == null) {
            return true; // defaults to true
        } else {
            return enabledSearchSuggestions.contains(context.getString(key));
        }
    }

    public static boolean showLocalSearchSuggestions(final Context context,
                                                     final SharedPreferences sharedPreferences) {
        return showSearchSuggestions(context, sharedPreferences,
                R.string.show_local_search_suggestions_key);
    }

    public static boolean showRemoteSearchSuggestions(final Context context,
                                                      final SharedPreferences sharedPreferences) {
        return showSearchSuggestions(context, sharedPreferences,
                R.string.show_remote_search_suggestions_key);
    }

    private static void disableMediaTunnelingIfNecessary(@NonNull final Context context) {
        final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        final String disabledTunnelingKey = context.getString(R.string.disable_media_tunneling_key);
        final String disabledTunnelingAutomaticallyKey =
                context.getString(R.string.disabled_media_tunneling_automatically_key);
        final String blacklistVersionKey =
                context.getString(R.string.media_tunneling_device_blacklist_version);

        final int lastMediaTunnelingUpdate = prefs.getInt(blacklistVersionKey, 0);
        final boolean wasDeviceBlacklistUpdated =
                DeviceUtils.MEDIA_TUNNELING_DEVICE_BLACKLIST_VERSION != lastMediaTunnelingUpdate;
        final boolean wasMediaTunnelingEnabledByUser =
                prefs.getInt(disabledTunnelingAutomaticallyKey, -1) == 0
                        && !prefs.getBoolean(disabledTunnelingKey, false);

        if (App.getInstance().isFirstRun()
                || (wasDeviceBlacklistUpdated && !wasMediaTunnelingEnabledByUser)) {
            setMediaTunneling(context);
        }
    }

    /**
     * Check if device does not support media tunneling
     * and disable that exoplayer feature if necessary.
     * @see DeviceUtils#shouldSupportMediaTunneling()
     * @param context
     */
    public static void setMediaTunneling(@NonNull final Context context) {
        final SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        if (!DeviceUtils.shouldSupportMediaTunneling()) {
            prefs.edit()
                    .putBoolean(context.getString(R.string.disable_media_tunneling_key), true)
                    .putInt(context.getString(
                            R.string.disabled_media_tunneling_automatically_key), 1)
                    .putInt(context.getString(R.string.media_tunneling_device_blacklist_version),
                            DeviceUtils.MEDIA_TUNNELING_DEVICE_BLACKLIST_VERSION)
                    .apply();
        } else {
            prefs.edit()
                    .putInt(context.getString(R.string.media_tunneling_device_blacklist_version),
                            DeviceUtils.MEDIA_TUNNELING_DEVICE_BLACKLIST_VERSION).apply();
        }
    }
}

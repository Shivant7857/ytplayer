package us.shandian.giga.ui.adapter;

import static android.content.Intent.FLAG_ACTIVITY_NEW_TASK;
import static android.content.Intent.FLAG_GRANT_PREFIX_URI_PERMISSION;
import static android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION;
import static android.content.Intent.createChooser;
import static us.shandian.giga.get.DownloadMission.ERROR_CONNECT_HOST;
import static us.shandian.giga.get.DownloadMission.ERROR_FILE_CREATION;
import static us.shandian.giga.get.DownloadMission.ERROR_HTTP_NO_CONTENT;
import static us.shandian.giga.get.DownloadMission.ERROR_INSUFFICIENT_STORAGE;
import static us.shandian.giga.get.DownloadMission.ERROR_NOTHING;
import static us.shandian.giga.get.DownloadMission.ERROR_PATH_CREATION;
import static us.shandian.giga.get.DownloadMission.ERROR_PERMISSION_DENIED;
import static us.shandian.giga.get.DownloadMission.ERROR_POSTPROCESSING;
import static us.shandian.giga.get.DownloadMission.ERROR_POSTPROCESSING_HOLD;
import static us.shandian.giga.get.DownloadMission.ERROR_POSTPROCESSING_STOPPED;
import static us.shandian.giga.get.DownloadMission.ERROR_PROGRESS_LOST;
import static us.shandian.giga.get.DownloadMission.ERROR_RESOURCE_GONE;
import static us.shandian.giga.get.DownloadMission.ERROR_SSL_EXCEPTION;
import static us.shandian.giga.get.DownloadMission.ERROR_TIMEOUT;
import static us.shandian.giga.get.DownloadMission.ERROR_UNKNOWN_EXCEPTION;
import static us.shandian.giga.get.DownloadMission.ERROR_UNKNOWN_HOST;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Message;
import android.util.Log;
import android.view.HapticFeedbackConstants;
import android.view.LayoutInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.MimeTypeMap;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.StringRes;
import androidx.appcompat.app.AlertDialog;
import androidx.core.content.FileProvider;
import androidx.core.os.HandlerCompat;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.RecyclerView;
import androidx.recyclerview.widget.RecyclerView.Adapter;
import androidx.recyclerview.widget.RecyclerView.ViewHolder;

import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.snackbar.Snackbar;

import org.schabi.newpipe.BuildConfig;
import org.schabi.newpipe.R;
import org.schabi.newpipe.error.ErrorInfo;
import org.schabi.newpipe.error.ErrorUtil;
import org.schabi.newpipe.error.UserAction;
import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.info_list.dialog.YtActionCardDialog;
import org.schabi.newpipe.streams.io.StoredFileHelper;
import org.schabi.newpipe.util.DownloadFolderProjection;
import org.schabi.newpipe.util.DownloadMetadataStore;
import org.schabi.newpipe.util.Localization;
import org.schabi.newpipe.util.NavigationHelper;
import org.schabi.newpipe.util.OfflineMediaPlaybackHelper;
import org.schabi.newpipe.util.external_communication.ShareUtils;
import org.schabi.newpipe.util.image.CoilHelper;

import java.io.File;
import java.net.URI;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.text.DateFormat;

import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.disposables.CompositeDisposable;
import io.reactivex.rxjava3.schedulers.Schedulers;
import us.shandian.giga.get.DownloadMission;
import us.shandian.giga.get.FinishedMission;
import us.shandian.giga.get.Mission;
import us.shandian.giga.get.MissionRecoveryInfo;
import us.shandian.giga.service.DownloadManager;
import us.shandian.giga.service.DownloadManagerService;
import us.shandian.giga.ui.common.Deleter;
import us.shandian.giga.ui.common.ProgressDrawable;
import us.shandian.giga.util.Utility;

public class MissionAdapter extends Adapter<ViewHolder> implements Handler.Callback {
    private static final String TAG = "MissionAdapter";
    private static final String UNDEFINED_PROGRESS = "--.-%";
    private static final String DEFAULT_MIME_TYPE = "*/*";
    private static final String UNDEFINED_ETA = "--:--";

    private static final String UPDATER = "updater";
    private static final String DELETE = "deleteFinishedDownloads";

    private final Context mContext;
    private final LayoutInflater mInflater;
    private final DownloadManager mDownloadManager;
    private final Deleter mDeleter;
    private int mLayout;
    private final DownloadManager.MissionIterator mIterator;
    private final ArrayList<ViewHolderItem> mPendingDownloadsItems = new ArrayList<>();
    private final Handler mHandler;
    private MenuItem mClear;
    private MenuItem mStartButton;
    private MenuItem mPauseButton;
    private final View mEmptyMessage;
    private RecoverHelper mRecover;
    private ExportCustomHelper mExportCustom;
    private final View mView;
    private final ArrayList<Mission> mHidden;
    private Snackbar mSnackbar;

    private final CompositeDisposable compositeDisposable = new CompositeDisposable();
    private final Map<String, DownloadMetadataStore.WatchStatus> mWatchCache = new ConcurrentHashMap<>();
    private BottomSheetDialog mActiveActionSheet;

    private List<DownloadFolderProjection.Row> mProjectedRows = new ArrayList<>();
    private DownloadFolderProjection.FilterTab mFilterTab = DownloadFolderProjection.FilterTab.ALL;
    private String mOpenSeries = null;
    private String mOpenSeason = null;
    private FolderChangeListener mFolderChangeListener;

    private boolean mMultiSelectActive = false;
    private final java.util.Set<String> mSelectedKeys = new java.util.LinkedHashSet<>();
    private MultiSelectListener mMultiSelectListener;

    public MissionAdapter(Context context, @NonNull DownloadManager downloadManager, View emptyMessage, View root) {
        mContext = context;
        mDownloadManager = downloadManager;

        mInflater = LayoutInflater.from(mContext);
        mLayout = R.layout.mission_item;

        mHandler = new Handler(context.getMainLooper());

        mEmptyMessage = emptyMessage;

        mIterator = downloadManager.getIterator();
        rebuildProjection();

        mDeleter = new Deleter(root, mContext, this, mDownloadManager, mIterator, mHandler);

        mView = root;

        mHidden = new ArrayList<>();

        checkEmptyMessageVisibility();
        onResume();
    }

    public void setFolderChangeListener(FolderChangeListener listener) {
        mFolderChangeListener = listener;
    }

    public void setMultiSelectListener(MultiSelectListener listener) {
        mMultiSelectListener = listener;
    }

    private String missionKey(@NonNull final Mission mission) {
        final String path = mission.storage != null && !mission.storage.isInvalid()
                ? mission.storage.getUri().toString()
                : "";
        return mission.timestamp + "|" + path;
    }

    public boolean isMultiSelectActive() {
        return mMultiSelectActive;
    }

    public boolean isViewHolderSelected(@NonNull final ViewHolder vh) {
        if (!mMultiSelectActive || !(vh instanceof ViewHolderItem h) || h.item == null) {
            return false;
        }
        return mSelectedKeys.contains(missionKey(h.item.mission));
    }

    public void toggleMissionSelection(@NonNull final Mission mission) {
        final String key = missionKey(mission);
        if (mSelectedKeys.contains(key)) {
            mSelectedKeys.remove(key);
        } else {
            mSelectedKeys.add(key);
        }
        if (mSelectedKeys.isEmpty()) {
            mMultiSelectActive = false;
        }
        notifyMultiSelectChanged();
    }

    public void clearMultiSelect() {
        mMultiSelectActive = false;
        mSelectedKeys.clear();
        notifyMultiSelectChanged();
    }

    public List<Mission> getVisibleFinishedMissions() {
        final List<Mission> out = new ArrayList<>();
        for (final DownloadFolderProjection.Row row : mProjectedRows) {
            if (row instanceof DownloadFolderProjection.Row.MissionRow mr) {
                out.add(mr.getMission());
            }
        }
        return out;
    }

    public List<Mission> getSelectedMissions() {
        final List<Mission> out = new ArrayList<>();
        for (final DownloadFolderProjection.Row row : mProjectedRows) {
            if (row instanceof DownloadFolderProjection.Row.MissionRow mr
                    && mSelectedKeys.contains(missionKey(mr.getMission()))) {
                out.add(mr.getMission());
            }
        }
        return out;
    }

    public void toggleSelectAllVisible() {
        final List<Mission> visible = getVisibleFinishedMissions();
        final List<Mission> selected = getSelectedMissions();
        if (!visible.isEmpty() && selected.size() >= visible.size()) {
            clearMultiSelect();
        } else {
            for (final Mission m : visible) {
                mSelectedKeys.add(missionKey(m));
            }
            mMultiSelectActive = !mSelectedKeys.isEmpty();
            notifyMultiSelectChanged();
        }
    }

    private void notifyMultiSelectChanged() {
        if (mMultiSelectListener != null) {
            mMultiSelectListener.onMultiSelectChanged(
                    mMultiSelectActive, getVisibleFinishedMissions(), getSelectedMissions());
        }
    }

    public void shareMissions(@NonNull final List<Mission> missions) {
        if (missions.isEmpty()) return;
        if (missions.size() == 1) {
            shareFile(missions.get(0));
            return;
        }
        final ArrayList<Uri> uris = new ArrayList<>();
        for (final Mission m : missions) {
            if (!checkInvalidFile(m)) {
                uris.add(resolveShareableUri(m));
            }
        }
        if (uris.isEmpty()) return;
        final Intent intent = new Intent(Intent.ACTION_SEND_MULTIPLE);
        intent.setType("*/*");
        intent.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
        intent.addFlags(FLAG_GRANT_READ_URI_PERMISSION | FLAG_ACTIVITY_NEW_TASK);
        final Intent chooser = createChooser(intent, "Share " + uris.size() + " files");
        chooser.addFlags(FLAG_ACTIVITY_NEW_TASK | FLAG_GRANT_READ_URI_PERMISSION);
        mContext.startActivity(chooser);
    }

    public void deleteMissionsBulk(@NonNull final List<Mission> missions) {
        for (final Mission m : missions) {
            mDownloadManager.deleteMission(m, true);
        }
        clearMultiSelect();
        applyChanges();
        checkMasterButtonsVisibility();
    }

    public void refreshProjectionNow() {
        rebuildProjection();
        notifyDataSetChanged();
        checkEmptyMessageVisibility();
    }

    public DownloadManager getDownloadManager() {
        return mDownloadManager;
    }

    public void setFilterTab(@NonNull DownloadFolderProjection.FilterTab tab) {
        mFilterTab = tab;
        mOpenSeries = null;
        mOpenSeason = null;
        rebuildProjection();
        notifyDataSetChanged();
        checkEmptyMessageVisibility();
        notifyFolderChanged();
    }

    public boolean navigateFolderUp() {
        if (mOpenSeason != null) {
            mOpenSeason = null;
        } else if (mOpenSeries != null) {
            mOpenSeries = null;
        } else {
            return false;
        }
        rebuildProjection();
        notifyDataSetChanged();
        checkEmptyMessageVisibility();
        notifyFolderChanged();
        return true;
    }

    public String getCurrentBreadcrumb() {
        if (mOpenSeries == null) return null;
        return mOpenSeason != null ? (mOpenSeries + " / " + mOpenSeason) : mOpenSeries;
    }

    private void notifyFolderChanged() {
        if (mFolderChangeListener != null) {
            mFolderChangeListener.onFolderStateChanged(mFilterTab, getCurrentBreadcrumb());
        }
    }

    private void rebuildProjection() {
        mProjectedRows = DownloadFolderProjection.build(
                mContext,
                mIterator.getSnapshotPendingMissions(),
                mIterator.getSnapshotMissions(),
                mFilterTab,
                mOpenSeries,
                mOpenSeason
        );
    }

    @Override
    @NonNull
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        switch (viewType) {
            case DownloadFolderProjection.VIEW_TYPE_PENDING_HEADER:
            case DownloadFolderProjection.VIEW_TYPE_FINISHED_HEADER:
                return new ViewHolderHeader(mInflater.inflate(R.layout.missions_header, parent, false));
            case DownloadFolderProjection.VIEW_TYPE_FOLDER:
                return new ViewHolderFolder(mInflater.inflate(R.layout.item_download_folder_card, parent, false));
        }

        return new ViewHolderItem(mInflater.inflate(mLayout, parent, false));
    }

    @Override
    public void onViewRecycled(@NonNull ViewHolder view) {
        super.onViewRecycled(view);

        if (!(view instanceof ViewHolderItem)) return;
        ViewHolderItem h = (ViewHolderItem) view;

        if (h.item != null && h.item.mission instanceof DownloadMission) {
            mPendingDownloadsItems.remove(h);
            if (mPendingDownloadsItems.size() < 1) {
                checkMasterButtonsVisibility();
            }
        }

        h.item = null;
        h.resetSpeedMeasure();
    }

    @Override
    @SuppressLint("SetTextI18n")
    public void onBindViewHolder(@NonNull ViewHolder view, @SuppressLint("RecyclerView") int pos) {
        final DownloadFolderProjection.Row row = mProjectedRows.get(pos);

        if (view instanceof ViewHolderHeader) {
            if (row instanceof DownloadFolderProjection.Row.Header hdr) {
                ((ViewHolderHeader) view).header.setText(hdr.getTitle());
                if (!hdr.isPending() && mClear != null) mClear.setVisible(true);
            }
            return;
        }

        if (view instanceof ViewHolderFolder) {
            if (row instanceof DownloadFolderProjection.Row.Folder fld) {
                final ViewHolderFolder fh = (ViewHolderFolder) view;
                fh.title.setText(fld.getSeasonName() != null ? fld.getSeasonName() : fld.getSeriesName());
                fh.subtitle.setText(fld.getSubtitle());
                fh.badge.setText(fld.getBadgeText());
                if (fld.getThumbModel() != null && !fld.getThumbModel().isEmpty()) {
                    CoilHelper.INSTANCE.loadThumbnail(fh.thumb, fld.getThumbModel());
                } else {
                    fh.thumb.setImageResource(R.drawable.placeholder_thumbnail_video);
                }
                fh.itemView.setOnClickListener(v -> {
                    mOpenSeries = fld.getSeriesName();
                    mOpenSeason = fld.getSeasonName();
                    rebuildProjection();
                    notifyDataSetChanged();
                    checkEmptyMessageVisibility();
                    notifyFolderChanged();
                });
            }
            return;
        }

        if (!(row instanceof DownloadFolderProjection.Row.MissionRow missionRow)) return;
        DownloadManager.MissionItem item = new DownloadManager.MissionItem(
                DownloadManager.SPECIAL_NOTHING, missionRow.getMission());

        ViewHolderItem h = (ViewHolderItem) view;
        h.item = item;

        Utility.FileType type = Utility.getFileType(item.mission.kind, item.mission.storage.getName());
        final DownloadMetadataStore.DownloadMeta meta =
                DownloadMetadataStore.getMetadata(
                        mContext, item.mission.storage.getName(), item.mission.source);

        if (meta != null && !meta.getThumbnailUrl().isEmpty()) {
            CoilHelper.INSTANCE.loadThumbnail(h.icon, meta.getThumbnailUrl());
        } else {
            h.icon.setImageResource(Utility.getIconForFileType(type));
        }

        if (meta != null && !meta.getTitle().isEmpty()) {
            h.name.setText(meta.getTitle());
        } else {
            h.name.setText(item.mission.storage.getName());
        }

        if (h.channelRow != null && h.channel != null) {
            final boolean hasChannel = meta != null && !meta.getUploaderName().isEmpty();
            if (hasChannel) {
                h.channel.setText(meta.getUploaderName());
            }
            if (h.channelWrap != null) {
                h.channelWrap.setVisibility(hasChannel ? View.VISIBLE : View.GONE);
                h.channelRow.setVisibility(View.VISIBLE);
            } else {
                h.channelRow.setVisibility(hasChannel ? View.VISIBLE : View.GONE);
            }
            if (h.statusDot != null) {
                h.statusDot.setVisibility(hasChannel ? View.VISIBLE : View.GONE);
            }
        }

        if (h.duration != null) {
            if (meta != null && meta.getDuration() > 0) {
                h.duration.setText(Localization.getDurationString(meta.getDuration()));
                h.duration.setVisibility(View.VISIBLE);
            } else {
                h.duration.setVisibility(View.GONE);
            }
        }

        h.progress.setColors(
                org.schabi.newpipe.util.ThemeHelper.resolveColorFromAttr(
                        mContext, R.attr.yt_divider_color),
                0xFFFF0000);

        if (h.item.mission instanceof DownloadMission) {
            if (h.progressBarView != null) h.progressBarView.setVisibility(View.VISIBLE);
            if (h.watchProgress != null) h.watchProgress.setVisibility(View.GONE);
            DownloadMission mission = (DownloadMission) item.mission;
            String length = Utility.formatBytes(mission.getLength());
            if (mission.running && !mission.isPsRunning()) length += " --.- kB/s";

            h.size.setText(length);
            updateProgress(h);
            mPendingDownloadsItems.add(h);

            h.date.setText("");
        } else {
            if (h.progressBarView != null) h.progressBarView.setVisibility(View.GONE);
            h.progress.setMarquee(false);
            h.progress.setProgress(1.0f);
            if (meta != null && meta.getViewCount() >= 0) {
                h.size.setText(Localization.shortViewCount(mContext, meta.getViewCount()));
            } else {
                h.size.setText(Utility.formatBytes(item.mission.length));
            }

            DateFormat dateFormat = DateFormat.getDateInstance(DateFormat.MEDIUM, Locale.getDefault());
            Date date = new Date(item.mission.timestamp);
            h.date.setText("• " + dateFormat.format(date));

            bindFinishedWatchStatus(h, item, meta);
        }
    }

    @Override
    public int getItemCount() {
        return mProjectedRows.size();
    }

    @Override
    public int getItemViewType(int position) {
        return mProjectedRows.get(position).getViewType();
    }

    @SuppressLint("DefaultLocale")
    private void updateProgress(ViewHolderItem h) {
        if (h == null || h.item == null || h.item.mission instanceof FinishedMission) return;

        DownloadMission mission = (DownloadMission) h.item.mission;
        double done = mission.done;
        long length = mission.getLength();
        long now = System.currentTimeMillis();
        boolean hasError = mission.errCode != ERROR_NOTHING;

        // hide on error
        // show if current resource length is not fetched
        // show if length is unknown
        h.progress.setMarquee(mission.isRecovering() || !hasError && (!mission.isInitialized() || mission.unknownLength));

        double progress;
        if (mission.unknownLength) {
            progress = Double.NaN;
            h.progress.setProgress(0.0f);
        } else {
            progress = done / length;
        }

        if (hasError) {
            h.progress.setProgress(isNotFinite(progress) ? 1d : progress);
            h.status.setText(R.string.msg_error);
        } else if (isNotFinite(progress)) {
            h.status.setText(UNDEFINED_PROGRESS);
        } else {
            h.status.setText(String.format("%.2f%%", progress * 100));
            h.progress.setProgress(progress);
        }

        @StringRes int state;
        String sizeStr = Utility.formatBytes(length).concat("  ");

        if (mission.isPsFailed() || mission.errCode == ERROR_POSTPROCESSING_HOLD) {
            h.size.setText(sizeStr);
            return;
        } else if (!mission.running) {
            state = mission.enqueued ? R.string.queued : R.string.paused;
        } else if (mission.isPsRunning()) {
            state = R.string.post_processing;
        } else if (mission.isRecovering()) {
            state = R.string.recovering;
        } else {
            state = 0;
        }

        if (state != 0) {
            // update state without download speed
            h.size.setText(sizeStr.concat("(").concat(mContext.getString(state)).concat(")"));
            h.resetSpeedMeasure();
            return;
        }

        if (h.lastTimestamp < 0) {
            h.size.setText(sizeStr);
            h.lastTimestamp = now;
            h.lastDone = done;
            return;
        }

        long deltaTime = now - h.lastTimestamp;
        double deltaDone = done - h.lastDone;

        if (h.lastDone > done) {
            h.lastDone = done;
            h.size.setText(sizeStr);
            return;
        }

        if (deltaDone > 0 && deltaTime > 0) {
            float speed = (float) ((deltaDone * 1000d) / deltaTime);
            float averageSpeed = speed;

            if (h.lastSpeedIdx < 0) {
                Arrays.fill(h.lastSpeed, speed);
                h.lastSpeedIdx = 0;
            } else {
                for (int i = 0; i < h.lastSpeed.length; i++) {
                    averageSpeed += h.lastSpeed[i];
                }
                averageSpeed /= h.lastSpeed.length + 1.0f;
            }

            String speedStr = Utility.formatSpeed(averageSpeed);
            String etaStr;

            if (mission.unknownLength) {
                etaStr = "";
            } else {
                long eta = (long) Math.ceil((length - done) / averageSpeed);
                etaStr = Utility.formatBytes((long) done) + "/" + Utility.stringifySeconds(eta) + "  ";
            }

            h.size.setText(sizeStr.concat(etaStr).concat(speedStr));

            h.lastTimestamp = now;
            h.lastDone = done;
            h.lastSpeed[h.lastSpeedIdx++] = speed;

            if (h.lastSpeedIdx >= h.lastSpeed.length) h.lastSpeedIdx = 0;
        }
    }

    private void viewWithFileProvider(Mission mission) {
        if (checkInvalidFile(mission)) return;

        String mimeType = resolveMimeType(mission);

        if (BuildConfig.DEBUG)
            Log.v(TAG, "Mime: " + mimeType + " package: " + BuildConfig.APPLICATION_ID + ".provider");

        Intent viewIntent = new Intent(Intent.ACTION_VIEW);
        viewIntent.setDataAndType(resolveShareableUri(mission), mimeType);
        viewIntent.addFlags(FLAG_GRANT_READ_URI_PERMISSION);
        viewIntent.addFlags(FLAG_GRANT_PREFIX_URI_PERMISSION);

        Intent chooserIntent = createChooser(viewIntent, null);
        chooserIntent.addFlags(FLAG_ACTIVITY_NEW_TASK);
        chooserIntent.addFlags(FLAG_GRANT_READ_URI_PERMISSION);
        chooserIntent.addFlags(FLAG_GRANT_PREFIX_URI_PERMISSION);

        ShareUtils.openIntentInApp(mContext, chooserIntent);
    }

    private void shareFile(Mission mission) {
        if (checkInvalidFile(mission)) return;

        final Intent shareIntent = new Intent(Intent.ACTION_SEND);
        shareIntent.setType(resolveMimeType(mission));
        shareIntent.putExtra(Intent.EXTRA_STREAM, resolveShareableUri(mission));
        shareIntent.addFlags(FLAG_GRANT_READ_URI_PERMISSION);

        final Intent intent = createChooser(shareIntent, null);
        // unneeded to set a title to the chooser on Android P and higher because the system
        // ignores this title on these versions
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.O_MR1) {
            intent.putExtra(Intent.EXTRA_TITLE, mContext.getString(R.string.share_dialog_title));
        }
        intent.addFlags(FLAG_ACTIVITY_NEW_TASK);
        intent.addFlags(FLAG_GRANT_READ_URI_PERMISSION);

        mContext.startActivity(intent);
    }

    /**
     * Returns an Uri which can be shared to other applications.
     *
     * @see <a href="https://stackoverflow.com/questions/38200282/android-os-fileuriexposedexception-file-storage-emulated-0-test-txt-exposed">
     * https://stackoverflow.com/questions/38200282/android-os-fileuriexposedexception-file-storage-emulated-0-test-txt-exposed</a>
     */
    private Uri resolveShareableUri(Mission mission) {
        if (mission.storage.isDirect()) {
            return FileProvider.getUriForFile(
                mContext,
                BuildConfig.APPLICATION_ID + ".provider",
                new File(URI.create(mission.storage.getUri().toString()))
            );
        } else {
            return mission.storage.getUri();
        }
    }

    private static String resolveMimeType(@NonNull Mission mission) {
        String mimeType;

        if (!mission.storage.isInvalid()) {
            mimeType = mission.storage.getType();
            if (mimeType != null && mimeType.length() > 0 && !mimeType.equals(StoredFileHelper.DEFAULT_MIME))
                return mimeType;
        }

        String ext = Utility.getFileExt(mission.storage.getName());
        if (ext == null) return DEFAULT_MIME_TYPE;

        mimeType = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext.substring(1));

        return mimeType == null ? DEFAULT_MIME_TYPE : mimeType;
    }

    private boolean checkInvalidFile(@NonNull Mission mission) {
        if (mission.storage.existsAsFile()) return false;

        Toast.makeText(mContext, R.string.missing_file, Toast.LENGTH_SHORT).show();
        return true;
    }

    private ViewHolderItem getViewHolder(Object mission) {
        for (ViewHolderItem h : mPendingDownloadsItems) {
            if (h.item.mission == mission) return h;
        }
        return null;
    }

    @Override
    public boolean handleMessage(@NonNull Message msg) {
        if (mStartButton != null && mPauseButton != null) {
            checkMasterButtonsVisibility();
        }

        switch (msg.what) {
            case DownloadManagerService.MESSAGE_ERROR:
            case DownloadManagerService.MESSAGE_FINISHED:
            case DownloadManagerService.MESSAGE_DELETED:
            case DownloadManagerService.MESSAGE_PAUSED:
                break;
            default:
                return false;
        }

        ViewHolderItem h = getViewHolder(msg.obj);
        if (h == null) return false;

        switch (msg.what) {
            case DownloadManagerService.MESSAGE_FINISHED:
            case DownloadManagerService.MESSAGE_DELETED:
                // DownloadManager should mark the download as finished
                applyChanges();
                return true;
        }

        updateProgress(h);
        return true;
    }

    private void showError(@NonNull DownloadMission mission) {
        @StringRes int msg = R.string.general_error;
        String msgEx = null;

        switch (mission.errCode) {
            case 416:
                msg = R.string.error_http_unsupported_range;
                break;
            case 404:
                msg = R.string.error_http_not_found;
                break;
            case ERROR_NOTHING:
                return;// this never should happen
            case ERROR_FILE_CREATION:
                msg = R.string.error_file_creation;
                break;
            case ERROR_HTTP_NO_CONTENT:
                msg = R.string.error_http_no_content;
                break;
            case ERROR_PATH_CREATION:
                msg = R.string.error_path_creation;
                break;
            case ERROR_PERMISSION_DENIED:
                msg = R.string.permission_denied;
                break;
            case ERROR_SSL_EXCEPTION:
                msg = R.string.error_ssl_exception;
                break;
            case ERROR_UNKNOWN_HOST:
                msg = R.string.error_unknown_host;
                break;
            case ERROR_CONNECT_HOST:
                msg = R.string.error_connect_host;
                break;
            case ERROR_POSTPROCESSING_STOPPED:
                msg = R.string.error_postprocessing_stopped;
                break;
            case ERROR_POSTPROCESSING:
            case ERROR_POSTPROCESSING_HOLD:
                showError(mission, UserAction.DOWNLOAD_POSTPROCESSING, R.string.error_postprocessing_failed);
                return;
            case ERROR_INSUFFICIENT_STORAGE:
                msg = R.string.error_insufficient_storage_left;
                break;
            case ERROR_UNKNOWN_EXCEPTION:
                if (mission.errObject != null) {
                    showError(mission, UserAction.DOWNLOAD_FAILED, R.string.general_error);
                    return;
                } else {
                    msg = R.string.msg_error;
                    break;
                }
            case ERROR_PROGRESS_LOST:
                msg = R.string.error_progress_lost;
                break;
            case ERROR_TIMEOUT:
                msg = R.string.error_timeout;
                break;
            case ERROR_RESOURCE_GONE:
                msg = R.string.error_download_resource_gone;
                break;
            default:
                if (mission.errCode >= 100 && mission.errCode < 600) {
                    msgEx = "HTTP " + mission.errCode;
                } else if (mission.errObject == null) {
                    msgEx = "(not_decelerated_error_code)";
                } else {
                    showError(mission, UserAction.DOWNLOAD_FAILED, msg);
                    return;
                }
                break;
        }

        AlertDialog.Builder builder = new AlertDialog.Builder(mContext);

        if (msgEx != null)
            builder.setMessage(msgEx);
        else
            builder.setMessage(msg);

        // add report button for non-HTTP errors (range 100-599)
        if (mission.errObject != null && (mission.errCode < 100 || mission.errCode >= 600)) {
            @StringRes final int mMsg = msg;
            builder.setPositiveButton(R.string.error_report_title, (dialog, which) ->
                    showError(mission, UserAction.DOWNLOAD_FAILED, mMsg)
            );
        }

        builder.setNegativeButton(R.string.ok, (dialog, which) -> dialog.cancel())
                .setTitle(mission.storage.getName())
                .show();
    }

    private void showError(DownloadMission mission, UserAction action, @StringRes int reason) {
        StringBuilder request = new StringBuilder(256);
        request.append(mission.source);

        request.append(" [");
        if (mission.recoveryInfo != null) {
            for (MissionRecoveryInfo recovery : mission.recoveryInfo)
                request.append(' ')
                        .append(recovery.toString())
                        .append(' ');
        }
        request.append("]");

        Integer service;
        try {
            service = NewPipe.getServiceByUrl(mission.source).getServiceId();
        } catch (Exception e) {
            service = null;
        }

        ErrorUtil.createNotification(mContext,
                new ErrorInfo(ErrorInfo.Companion.throwableToStringList(mission.errObject), action,
                        request.toString(), service, reason));
    }

    public void clearFinishedDownloads(boolean delete) {
        if (delete && mIterator.hasFinishedMissions() && mHidden.isEmpty()) {
            for (int i = 0; i < mIterator.getOldListSize(); i++) {
                FinishedMission mission = mIterator.getItem(i).mission instanceof FinishedMission ? (FinishedMission) mIterator.getItem(i).mission : null;
                if (mission != null) {
                    mIterator.hide(mission);
                    mHidden.add(mission);
                }
            }
            applyChanges();

            String msg = Localization.deletedDownloadCount(mContext, mHidden.size());
            mSnackbar = Snackbar.make(mView, msg, Snackbar.LENGTH_INDEFINITE);
            mSnackbar.setAction(R.string.undo, s -> {
                Iterator<Mission> i = mHidden.iterator();
                while (i.hasNext()) {
                    mIterator.unHide(i.next());
                    i.remove();
                }
                applyChanges();
                mHandler.removeCallbacksAndMessages(DELETE);
            });
            mSnackbar.setActionTextColor(Color.YELLOW);
            mSnackbar.show();

            HandlerCompat.postDelayed(mHandler, this::deleteFinishedDownloads, DELETE, 5000);
        } else if (!delete) {
            mDownloadManager.forgetFinishedDownloads();
            applyChanges();
        }
    }

    private void deleteFinishedDownloads() {
        if (mSnackbar != null) mSnackbar.dismiss();

        Iterator<Mission> i = mHidden.iterator();
        while (i.hasNext()) {
            Mission mission = i.next();
            if (mission != null) {
                mDownloadManager.deleteMission(mission, true);
                mContext.sendBroadcast(new Intent(Intent.ACTION_MEDIA_SCANNER_SCAN_FILE, mission.storage.getUri()));
            }
            i.remove();
        }
    }

    private void bindFinishedWatchStatus(
            @NonNull final ViewHolderItem h,
            @NonNull final DownloadManager.MissionItem item,
            final DownloadMetadataStore.DownloadMeta meta) {
        final String key = watchCacheKey(item.mission);
        final DownloadMetadataStore.WatchStatus cached = mWatchCache.get(key);
        applyWatchUi(h, cached);

        compositeDisposable.add(
                Single.fromCallable(() -> DownloadMetadataStore.resolveWatchStatus(
                                mContext, item.mission, meta))
                        .subscribeOn(Schedulers.io())
                        .observeOn(AndroidSchedulers.mainThread())
                        .subscribe(status -> {
                            mWatchCache.put(key, status);
                            if (h.item == item) {
                                applyWatchUi(h, status);
                            }
                        }, ignored -> { })
        );
    }

    private String watchCacheKey(@NonNull final Mission mission) {
        final String uri = mission.storage != null && !mission.storage.isInvalid()
                ? mission.storage.getUri().toString()
                : "";
        return uri + "|" + (mission.source != null ? mission.source : "");
    }

    @SuppressLint("SetTextI18n")
    private void applyWatchUi(
            @NonNull final ViewHolderItem h,
            final DownloadMetadataStore.WatchStatus status) {
        if (status == null || status.getFraction() <= 0f) {
            if (h.watchProgress != null) h.watchProgress.setVisibility(View.GONE);
            h.status.setText("100%");
            return;
        }
        if (h.watchProgress != null) {
            h.watchProgress.setVisibility(View.VISIBLE);
            h.watchProgress.setMax(1000);
            h.watchProgress.setProgress(Math.round(status.getFraction() * 1000f));
        }
        if (status.isWatched()) {
            h.status.setText("Watched");
        } else {
            final int pct = Math.max(1, Math.min(99, Math.round(status.getFraction() * 100f)));
            h.status.setText(pct + "% watched");
        }
    }

    private void showMissionActionCard(@NonNull final ViewHolderItem h) {
        if (h.item == null) return;
        if (mActiveActionSheet != null && mActiveActionSheet.isShowing()) {
            mActiveActionSheet.dismiss();
        }
        final Mission rawMission = h.item.mission;
        final String fileName = rawMission.storage != null ? rawMission.storage.getName() : "";
        final DownloadMetadataStore.DownloadMeta meta =
                DownloadMetadataStore.getMetadata(mContext, fileName, rawMission.source);

        final String title = (meta != null && !meta.getTitle().isEmpty())
                ? meta.getTitle()
                : (fileName != null && !fileName.isEmpty() ? fileName : "Downloaded item");

        String thumbModel = null;
        if (meta != null && !meta.getLocalThumbPath().isEmpty()) {
            final File localThumb = new File(meta.getLocalThumbPath());
            if (localThumb.exists()) {
                thumbModel = Uri.fromFile(localThumb).toString();
            }
        }
        if (thumbModel == null && meta != null && !meta.getThumbnailUrl().isEmpty()) {
            thumbModel = meta.getThumbnailUrl();
        }

        final DownloadMetadataStore.WatchStatus watchStatus =
                rawMission instanceof FinishedMission ? mWatchCache.get(watchCacheKey(rawMission)) : null;
        final StringBuilder subtitle = new StringBuilder();
        if (meta != null && !meta.getUploaderName().isEmpty()) {
            subtitle.append(meta.getUploaderName());
        } else {
            subtitle.append(Utility.formatBytes(rawMission.length));
        }
        if (watchStatus != null && watchStatus.getFraction() > 0f) {
            subtitle.append(" • ").append(watchStatus.isWatched()
                    ? "Watched"
                    : Math.round(watchStatus.getFraction() * 100f) + "% watched");
        } else if (rawMission instanceof FinishedMission && rawMission.length > 0) {
            subtitle.append(" • ").append(Utility.formatBytes(rawMission.length));
        }

        final List<YtActionCardDialog.ActionItem> actions = new ArrayList<>();
        final DownloadMission dm = rawMission instanceof DownloadMission
                ? (DownloadMission) rawMission : null;

        if (dm != null) {
            if (dm.hasInvalidStorage()) {
                actions.add(new YtActionCardDialog.ActionItem(
                        mContext.getString(R.string.retry), R.drawable.ic_refresh, false, () -> {
                    retryDownloadMission(dm);
                    return kotlin.Unit.INSTANCE;
                }));
                actions.add(new YtActionCardDialog.ActionItem(
                        mContext.getString(R.string.show_error), R.drawable.ic_info_outline, false, () -> {
                    showError(dm);
                    return kotlin.Unit.INSTANCE;
                }));
                actions.add(new YtActionCardDialog.ActionItem(
                        mContext.getString(R.string.delete_file), R.drawable.ic_delete, true, () -> {
                    deleteMissionCompletely(rawMission);
                    return kotlin.Unit.INSTANCE;
                }));
            } else if (dm.isPsRunning()) {
                if (dm.errCode == ERROR_INSUFFICIENT_STORAGE
                        || dm.errCode == ERROR_POSTPROCESSING_HOLD) {
                    actions.add(new YtActionCardDialog.ActionItem(
                            mContext.getString(R.string.retry), R.drawable.ic_refresh, false, () -> {
                        dm.psContinue(true);
                        return kotlin.Unit.INSTANCE;
                    }));
                    actions.add(new YtActionCardDialog.ActionItem(
                            mContext.getString(R.string.cancel), R.drawable.ic_close, false, () -> {
                        dm.psContinue(false);
                        return kotlin.Unit.INSTANCE;
                    }));
                    actions.add(new YtActionCardDialog.ActionItem(
                            mContext.getString(R.string.show_error), R.drawable.ic_info_outline, false, () -> {
                        showError(dm);
                        return kotlin.Unit.INSTANCE;
                    }));
                }
            } else if (dm.running) {
                final int pauseStr = dm.unknownLength ? R.string.stop : R.string.pause;
                actions.add(new YtActionCardDialog.ActionItem(
                        mContext.getString(pauseStr), R.drawable.ic_pause, false, () -> {
                    mDownloadManager.pauseMission(dm);
                    return kotlin.Unit.INSTANCE;
                }));
            } else {
                if (dm.errCode != ERROR_NOTHING) {
                    actions.add(new YtActionCardDialog.ActionItem(
                            mContext.getString(R.string.show_error), R.drawable.ic_info_outline, false, () -> {
                        showError(dm);
                        return kotlin.Unit.INSTANCE;
                    }));
                }
                final boolean canStart = !dm.isPsFailed() && dm.urls.length > 0;
                if (canStart) {
                    actions.add(new YtActionCardDialog.ActionItem(
                            mContext.getString(R.string.start), R.drawable.ic_play_arrow, false, () -> {
                        h.status.setText(UNDEFINED_PROGRESS);
                        mDownloadManager.resumeMission(dm);
                        return kotlin.Unit.INSTANCE;
                    }));
                    final String queueLabel = dm.enqueued
                            ? "Remove from queue"
                            : mContext.getString(R.string.enqueue);
                    actions.add(new YtActionCardDialog.ActionItem(
                            queueLabel,
                            dm.enqueued ? R.drawable.ic_check : R.drawable.ic_playlist_add,
                            false,
                            () -> {
                                dm.setEnqueued(!dm.enqueued);
                                updateProgress(h);
                                return kotlin.Unit.INSTANCE;
                            }));
                }
                actions.add(new YtActionCardDialog.ActionItem(
                        mContext.getString(R.string.delete_file), R.drawable.ic_delete, true, () -> {
                    deleteMissionCompletely(rawMission);
                    return kotlin.Unit.INSTANCE;
                }));
            }
        } else {
            final boolean isAudio = rawMission.kind == 'a'
                    || resolveMimeType(rawMission).startsWith("audio/");
            actions.add(new YtActionCardDialog.ActionItem(
                    isAudio ? "Play in Music Player" : "Play Offline",
                    isAudio ? R.drawable.ic_headset : R.drawable.ic_play_arrow,
                    false,
                    () -> {
                        OfflineMediaPlaybackHelper.playMissionInApp(mContext, rawMission);
                        return kotlin.Unit.INSTANCE;
                    }));
            actions.add(new YtActionCardDialog.ActionItem(
                    "Save to Gallery / Downloads",
                    R.drawable.ic_file_download,
                    false,
                    () -> {
                        showSaveToGalleryChooser(rawMission);
                        return kotlin.Unit.INSTANCE;
                    }));
            actions.add(new YtActionCardDialog.ActionItem(
                    mContext.getString(R.string.share),
                    R.drawable.ic_share,
                    false,
                    () -> {
                        shareFile(rawMission);
                        return kotlin.Unit.INSTANCE;
                    }));
        }

        if (rawMission.source != null && !rawMission.source.isEmpty()) {
            actions.add(new YtActionCardDialog.ActionItem(
                    mContext.getString(R.string.show_info),
                    R.drawable.ic_info_outline,
                    false,
                    () -> {
                        try {
                            final Intent intent = NavigationHelper.getIntentByLink(
                                    mContext, rawMission.source);
                            intent.addFlags(Intent.FLAG_ACTIVITY_PREVIOUS_IS_TOP);
                            mContext.startActivity(intent);
                        } catch (final Exception e) {
                            Log.w(TAG, "Selected item has an invalid source", e);
                        }
                        return kotlin.Unit.INSTANCE;
                    }));
        }

        if (dm == null) {
            actions.add(new YtActionCardDialog.ActionItem(
                    mContext.getString(R.string.delete_file),
                    R.drawable.ic_delete,
                    true,
                    () -> {
                        deleteMissionCompletely(rawMission);
                        return kotlin.Unit.INSTANCE;
                    }));
        }

        final int fallbackRes = rawMission.kind == 'a'
                ? R.drawable.ic_music_note
                : R.drawable.placeholder_thumbnail_video;
        mActiveActionSheet = YtActionCardDialog.show(
                mContext,
                title,
                subtitle.toString(),
                thumbModel,
                null,
                fallbackRes,
                actions
        );
    }

    private void retryDownloadMission(@NonNull final DownloadMission mission) {
        if (mission.isPsRunning()) {
            mission.psContinue(true);
        } else {
            mDownloadManager.tryRecover(mission);
            if (mission.storage.isInvalid()) {
                if (mRecover != null) mRecover.tryRecover(mission);
            } else {
                recoverMission(mission);
            }
        }
    }

    private void deleteMissionCompletely(@NonNull final Mission mission) {
        mDeleter.append(mission, true);
        applyChanges();
        checkMasterButtonsVisibility();
    }

    public void applyChanges() {
        mIterator.start();
        mIterator.end();
        rebuildProjection();
        notifyDataSetChanged();

        checkEmptyMessageVisibility();
        if (mClear != null) mClear.setVisible(mIterator.hasFinishedMissions());
    }

    public void forceUpdate() {
        mIterator.start();
        mIterator.end();
        rebuildProjection();

        for (ViewHolderItem item : mPendingDownloadsItems) {
            item.resetSpeedMeasure();
        }

        notifyDataSetChanged();
    }

    public void setLinear(boolean isLinear) {
        mLayout = isLinear ? R.layout.mission_item_linear : R.layout.mission_item;
    }

    public void setClearButton(MenuItem clearButton) {
        if (mClear == null)
            clearButton.setVisible(mIterator.hasFinishedMissions());

        mClear = clearButton;
    }

    public void setMasterButtons(MenuItem startButton, MenuItem pauseButton) {
        boolean init = mStartButton == null || mPauseButton == null;

        mStartButton = startButton;
        mPauseButton = pauseButton;

        if (init) checkMasterButtonsVisibility();
    }

    private void checkEmptyMessageVisibility() {
        int flag = mProjectedRows.size() > 0 ? View.GONE : View.VISIBLE;
        if (mEmptyMessage.getVisibility() != flag) mEmptyMessage.setVisibility(flag);
    }

    public void checkMasterButtonsVisibility() {
        boolean[] state = mIterator.hasValidPendingMissions();
        Log.d(TAG, "checkMasterButtonsVisibility() running=" + state[0] + " paused=" + state[1]);
        setButtonVisible(mPauseButton, state[0]);
        setButtonVisible(mStartButton, state[1]);
    }

    private static void setButtonVisible(MenuItem button, boolean visible) {
        if (button == null) {
            return;
        }
        if (button.isVisible() != visible)
            button.setVisible(visible);
    }

    public void refreshMissionItems() {
        for (ViewHolderItem h : mPendingDownloadsItems) {
            if (((DownloadMission) h.item.mission).running) continue;
            updateProgress(h);
            h.resetSpeedMeasure();
        }
    }

    public void onDestroy() {
        compositeDisposable.dispose();
        mDeleter.dispose();
    }

    public void onResume() {
        mDeleter.resume();
        mWatchCache.clear();
        mIterator.start();
        mIterator.end();
        rebuildProjection();
        notifyDataSetChanged();
        HandlerCompat.postDelayed(mHandler, this::updater, UPDATER, 0);
    }

    public void onPaused() {
        mDeleter.pause();
        mHandler.removeCallbacksAndMessages(UPDATER);
        if (mActiveActionSheet != null && mActiveActionSheet.isShowing()) {
            mActiveActionSheet.dismiss();
        }
    }

    public void recoverMission(DownloadMission mission) {
        ViewHolderItem h = getViewHolder(mission);
        if (h == null) return;

        mission.errObject = null;
        mission.resetState(true, false, DownloadMission.ERROR_NOTHING);

        h.status.setText(UNDEFINED_PROGRESS);
        h.size.setText(Utility.formatBytes(mission.getLength()));
        h.progress.setMarquee(true);

        mDownloadManager.resumeMission(mission);
    }

    private void updater() {
        for (ViewHolderItem h : mPendingDownloadsItems) {
            // check if the mission is running first
            if (!((DownloadMission) h.item.mission).running) continue;

            updateProgress(h);
        }

        HandlerCompat.postDelayed(mHandler, this::updater, UPDATER, 1000);
    }

    private boolean isNotFinite(double value) {
        return Double.isNaN(value) || Double.isInfinite(value);
    }

    public void setRecover(@NonNull RecoverHelper callback) {
        mRecover = callback;
    }


    class ViewHolderItem extends RecyclerView.ViewHolder {
        DownloadManager.MissionItem item;

        TextView status;
        ImageView icon;
        TextView name;
        TextView size;
        TextView date;
        View progressBarView;
        ProgressBar watchProgress;
        View channelRow;
        View channelWrap;
        View statusDot;
        TextView channel;
        TextView duration;
        ProgressDrawable progress;

        long lastTimestamp = -1;
        double lastDone;
        int lastSpeedIdx;
        float[] lastSpeed = new float[3];
        String estimatedTimeArrival = UNDEFINED_ETA;

        ViewHolderItem(View view) {
            super(view);

            progress = new ProgressDrawable();
            progressBarView = itemView.findViewById(R.id.item_bkg);
            if (progressBarView != null) {
                progressBarView.setBackground(progress);
            }
            watchProgress = itemView.findViewById(R.id.item_watch_progress);

            status = itemView.findViewById(R.id.item_status);
            name = itemView.findViewById(R.id.item_name);
            icon = itemView.findViewById(R.id.item_icon);
            size = itemView.findViewById(R.id.item_size);
            date = itemView.findViewById(R.id.item_date);
            channelRow = itemView.findViewById(R.id.item_channel_row);
            channelWrap = itemView.findViewById(R.id.item_channel_wrap);
            statusDot = itemView.findViewById(R.id.item_status_dot);
            channel = itemView.findViewById(R.id.item_channel);
            duration = itemView.findViewById(R.id.item_duration);

            name.setSelected(true);

            ImageView button = itemView.findViewById(R.id.item_more);
            button.setOnClickListener(v -> showMissionActionCard(this));

            itemView.setHapticFeedbackEnabled(true);

            itemView.setOnClickListener(v -> {
                if (item == null) return;
                if (mMultiSelectActive) {
                    toggleMissionSelection(item.mission);
                    return;
                }
                if (item.mission instanceof FinishedMission) {
                    org.schabi.newpipe.util.OfflineMediaPlaybackHelper.playMissionInApp(
                            mContext, item.mission);
                }
            });

            itemView.setOnLongClickListener(v -> {
                if (item == null) return true;
                v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                mMultiSelectActive = true;
                toggleMissionSelection(item.mission);
                return true;
            });
        }

        private void resetSpeedMeasure() {
            estimatedTimeArrival = UNDEFINED_ETA;
            lastTimestamp = -1;
            lastSpeedIdx = -1;
        }
    }

    static class ViewHolderHeader extends RecyclerView.ViewHolder {
        TextView header;

        ViewHolderHeader(View view) {
            super(view);
            header = itemView.findViewById(R.id.item_name);
        }
    }

    static class ViewHolderFolder extends RecyclerView.ViewHolder {
        ImageView thumb;
        TextView title;
        TextView subtitle;
        TextView badge;

        ViewHolderFolder(View view) {
            super(view);
            thumb = itemView.findViewById(R.id.folder_thumb);
            title = itemView.findViewById(R.id.folder_title);
            subtitle = itemView.findViewById(R.id.folder_subtitle);
            badge = itemView.findViewById(R.id.folder_count_badge);
        }
    }

    public interface FolderChangeListener {
        void onFolderStateChanged(
                @NonNull DownloadFolderProjection.FilterTab tab,
                String breadcrumb);
    }

    public interface MultiSelectListener {
        void onMultiSelectChanged(
                boolean active,
                @NonNull List<Mission> visibleMissions,
                @NonNull List<Mission> selectedMissions);
    }

    public void setExportCustom(@NonNull ExportCustomHelper helper) {
        mExportCustom = helper;
    }

    private void showSaveToGalleryChooser(@NonNull Mission mission) {
        final String mime = resolveMimeType(mission);
        final String name = mission.storage != null && mission.storage.getName() != null
                ? mission.storage.getName().toLowerCase(Locale.ROOT)
                : "";
        final boolean isAudio = mission.kind == 'a'
                || mime.startsWith("audio/")
                || name.endsWith(".mp3")
                || name.endsWith(".m4a")
                || name.endsWith(".opus")
                || name.endsWith(".ogg");
        final String presetLabel = isAudio
                ? "Move to Downloads/ytplayer/Audio"
                : "Move to Downloads/ytplayer/Video";
        if (mExportCustom == null) {
            DownloadMetadataStore.moveToGallery(
                    mContext, mission, mDownloadManager, mime, null, () -> {
                        notifyDataSetChanged();
                        return kotlin.Unit.INSTANCE;
                    });
            return;
        }
        new AlertDialog.Builder(mContext)
                .setTitle("Save to Gallery / Downloads")
                .setItems(new CharSequence[]{presetLabel, "Choose custom location..."},
                        (dialog, which) -> {
                            if (which == 0) {
                                DownloadMetadataStore.moveToGallery(
                                        mContext, mission, mDownloadManager, mime, null, () -> {
                                            notifyDataSetChanged();
                                            return kotlin.Unit.INSTANCE;
                                        });
                            } else {
                                mExportCustom.chooseLocation(mission, mime);
                            }
                        })
                .show();
    }

    public interface RecoverHelper {
        void tryRecover(DownloadMission mission);
    }

    public interface ExportCustomHelper {
        void chooseLocation(Mission mission, String mimeType);
    }
}

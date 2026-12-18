package us.shandian.giga.ui.fragment;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.IBinder;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Toast;

import androidx.activity.result.ActivityResult;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.fragment.app.Fragment;
import androidx.preference.PreferenceManager;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.nononsenseapps.filepicker.Utils;

import org.schabi.newpipe.R;
import org.schabi.newpipe.settings.NewPipeSettings;
import org.schabi.newpipe.streams.io.NoFileManagerSafeGuard;
import org.schabi.newpipe.streams.io.StoredFileHelper;
import org.schabi.newpipe.util.FilePickerActivityHelper;

import java.io.File;
import java.io.IOException;

import us.shandian.giga.get.DownloadMission;
import us.shandian.giga.service.DownloadManager;
import us.shandian.giga.service.DownloadManagerService;
import us.shandian.giga.service.DownloadManagerService.DownloadManagerBinder;
import us.shandian.giga.ui.adapter.MissionAdapter;

public class MissionsFragment extends Fragment {

    private static final String TAG = "MissionsFragment";
    private static final int SPAN_SIZE = 2;

    private SharedPreferences mPrefs;
    private boolean mLinear;
    private MenuItem mSwitch;
    private MenuItem mClear = null;
    private MenuItem mStart = null;
    private MenuItem mPause = null;

    private RecyclerView mList;
    private View mEmpty;
    private MissionAdapter mAdapter;
    private GridLayoutManager mGridManager;
    private LinearLayoutManager mLinearManager;
    private Context mContext;

    private View mBreadcrumbBar;
    private android.widget.TextView mBreadcrumbText;
    private android.widget.TextView mTabAll;
    private android.widget.TextView mTabVideo;
    private android.widget.TextView mTabAudio;
    private android.widget.TextView mTabMusic;
    private org.schabi.newpipe.util.MultiSelectActionBar mMultiSelectBar;

    private DownloadManagerBinder mBinder;
    private boolean mForceUpdate;

    private DownloadMission unsafeMissionTarget = null;
    private us.shandian.giga.get.Mission exportTargetMission = null;
    private final ActivityResultLauncher<Intent> requestDownloadSaveAsLauncher =
            registerForActivityResult(new StartActivityForResult(), this::requestDownloadSaveAsResult);
    private final ActivityResultLauncher<Intent> exportCustomLocationLauncher =
            registerForActivityResult(new StartActivityForResult(), this::exportCustomLocationResult);
    private final ServiceConnection mConnection = new ServiceConnection() {

        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            mBinder = (DownloadManagerBinder) binder;
            mBinder.clearDownloadNotifications();

            mAdapter = new MissionAdapter(mContext, mBinder.getDownloadManager(), mEmpty, getView());

            mAdapter.setRecover(MissionsFragment.this::recoverMission);
            mAdapter.setExportCustom(MissionsFragment.this::launchCustomExportPicker);
            mAdapter.setFolderChangeListener((tab, breadcrumb) ->
                    updateFolderTabsUi(tab, breadcrumb));
            mAdapter.setMultiSelectListener((active, visible, selected) ->
                    bindDownloadsMultiSelectBar(active, visible, selected));

            setAdapterButtons();

            mBinder.addMissionEventListener(mAdapter);
            mBinder.enableNotifications(false);

            updateList();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            // What to do?
        }


    };

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, ViewGroup container, Bundle savedInstanceState) {
        View v = inflater.inflate(R.layout.missions, container, false);

        mPrefs = PreferenceManager.getDefaultSharedPreferences(requireActivity());
        mLinear = true;

        // Bind the service
        mContext.bindService(new Intent(mContext, DownloadManagerService.class), mConnection, Context.BIND_AUTO_CREATE);

        // Views
        mEmpty = v.findViewById(R.id.list_empty_view);
        mList = v.findViewById(R.id.mission_recycler);

        // Init layouts managers
        mGridManager = new GridLayoutManager(getActivity(), SPAN_SIZE);
        mGridManager.setSpanSizeLookup(new GridLayoutManager.SpanSizeLookup() {
            @Override
            public int getSpanSize(int position) {
                switch (mAdapter.getItemViewType(position)) {
                    case org.schabi.newpipe.util.DownloadFolderProjection.VIEW_TYPE_PENDING_HEADER:
                    case org.schabi.newpipe.util.DownloadFolderProjection.VIEW_TYPE_FINISHED_HEADER:
                    case org.schabi.newpipe.util.DownloadFolderProjection.VIEW_TYPE_FOLDER:
                        return SPAN_SIZE;
                    default:
                        return 1;
                }
            }
        });
        mLinearManager = new LinearLayoutManager(getActivity());

        final View barView = v.findViewById(R.id.multi_select_bar_root);
        if (barView != null) {
            mMultiSelectBar = new org.schabi.newpipe.util.MultiSelectActionBar(barView);
        }
        mList.addItemDecoration(new org.schabi.newpipe.util.MultiSelectHighlightDecoration(vh ->
                mAdapter != null && mAdapter.isViewHolderSelected(vh)));

        setupFolderTabs(v);
        setupRecommendedDownloads(v);

        setHasOptionsMenu(true);

        return v;
    }

    private void setupFolderTabs(@NonNull final View root) {
        mTabAll = root.findViewById(R.id.tab_dl_all);
        mTabVideo = root.findViewById(R.id.tab_dl_video);
        mTabAudio = root.findViewById(R.id.tab_dl_audio);
        mTabMusic = root.findViewById(R.id.tab_dl_music);
        mBreadcrumbBar = root.findViewById(R.id.downloads_folder_breadcrumb);
        mBreadcrumbText = root.findViewById(R.id.downloads_breadcrumb_text);

        if (mTabAll != null) {
            mTabAll.setOnClickListener(v -> selectFilterTab(
                    org.schabi.newpipe.util.DownloadFolderProjection.FilterTab.ALL));
        }
        if (mTabVideo != null) {
            mTabVideo.setOnClickListener(v -> selectFilterTab(
                    org.schabi.newpipe.util.DownloadFolderProjection.FilterTab.VIDEO));
        }
        if (mTabAudio != null) {
            mTabAudio.setOnClickListener(v -> selectFilterTab(
                    org.schabi.newpipe.util.DownloadFolderProjection.FilterTab.AUDIO));
        }
        if (mTabMusic != null) {
            mTabMusic.setOnClickListener(v -> selectFilterTab(
                    org.schabi.newpipe.util.DownloadFolderProjection.FilterTab.MUSIC));
        }
        if (mBreadcrumbBar != null) {
            mBreadcrumbBar.setOnClickListener(v -> {
                if (mAdapter != null) mAdapter.navigateFolderUp();
            });
        }
        updateFolderTabsUi(
                org.schabi.newpipe.util.DownloadFolderProjection.FilterTab.ALL, null);
    }

    private void selectFilterTab(
            @NonNull final org.schabi.newpipe.util.DownloadFolderProjection.FilterTab tab) {
        if (mAdapter != null) {
            mAdapter.setFilterTab(tab);
        } else {
            updateFolderTabsUi(tab, null);
        }
    }

    private void updateFolderTabsUi(
            @NonNull final org.schabi.newpipe.util.DownloadFolderProjection.FilterTab activeTab,
            final String breadcrumb) {
        styleChip(mTabAll, activeTab == org.schabi.newpipe.util.DownloadFolderProjection.FilterTab.ALL);
        styleChip(mTabVideo, activeTab == org.schabi.newpipe.util.DownloadFolderProjection.FilterTab.VIDEO);
        styleChip(mTabAudio, activeTab == org.schabi.newpipe.util.DownloadFolderProjection.FilterTab.AUDIO);
        styleChip(mTabMusic, activeTab == org.schabi.newpipe.util.DownloadFolderProjection.FilterTab.MUSIC);

        if (mBreadcrumbBar != null && mBreadcrumbText != null) {
            if (breadcrumb != null && !breadcrumb.isEmpty()) {
                mBreadcrumbBar.setVisibility(View.VISIBLE);
                mBreadcrumbText.setText("Downloads / " + breadcrumb);
            } else {
                mBreadcrumbBar.setVisibility(View.GONE);
            }
        }
    }

    private void styleChip(final android.widget.TextView chip, final boolean selected) {
        if (chip == null || mContext == null) return;
        chip.setBackgroundResource(selected
                ? R.drawable.yt_chip_active_bg
                : R.drawable.yt_chip_inactive_bg);
        final int colorAttr = selected ? R.attr.yt_chip_active_text : R.attr.yt_text_primary;
        chip.setTextColor(org.schabi.newpipe.util.ThemeHelper.resolveColorFromAttr(mContext, colorAttr));
    }

    private void bindDownloadsMultiSelectBar(
            final boolean active,
            @NonNull final java.util.List<us.shandian.giga.get.Mission> visible,
            @NonNull final java.util.List<us.shandian.giga.get.Mission> selected) {
        if (mList != null) mList.invalidateItemDecorations();
        if (mMultiSelectBar == null) return;

        final java.util.List<us.shandian.giga.get.Mission> finishedSelected =
                new java.util.ArrayList<>();
        for (final us.shandian.giga.get.Mission m : selected) {
            if (m instanceof us.shandian.giga.get.FinishedMission) {
                finishedSelected.add(m);
            }
        }

        final java.util.List<org.schabi.newpipe.util.MultiSelectActionBar.DrawerAction> actions =
                new java.util.ArrayList<>();

        if (!finishedSelected.isEmpty()) {
            actions.add(new org.schabi.newpipe.util.MultiSelectActionBar.DrawerAction(
                    "Play All", R.drawable.ic_play_arrow, false, () -> {
                org.schabi.newpipe.util.OfflineMediaPlaybackHelper.playMissionsSequential(
                        mContext, finishedSelected, false);
                if (mAdapter != null) mAdapter.clearMultiSelect();
                return kotlin.Unit.INSTANCE;
            }));
            actions.add(new org.schabi.newpipe.util.MultiSelectActionBar.DrawerAction(
                    "Save Gallery", R.drawable.ic_file_download, false, () -> {
                final us.shandian.giga.service.DownloadManager dm =
                        mAdapter != null ? mAdapter.getDownloadManager() : null;
                for (final us.shandian.giga.get.Mission m : finishedSelected) {
                    org.schabi.newpipe.util.DownloadMetadataStore.moveToGallery(
                            mContext, m, dm, null, null, null);
                }
                Toast.makeText(mContext,
                        "Moving " + finishedSelected.size() + " files to Gallery/Downloads",
                        Toast.LENGTH_SHORT).show();
                if (mAdapter != null) {
                    mAdapter.clearMultiSelect();
                    mAdapter.refreshProjectionNow();
                }
                return kotlin.Unit.INSTANCE;
            }));
            actions.add(new org.schabi.newpipe.util.MultiSelectActionBar.DrawerAction(
                    "Share", R.drawable.ic_share, false, () -> {
                if (mAdapter != null) {
                    mAdapter.shareMissions(finishedSelected);
                    mAdapter.clearMultiSelect();
                }
                return kotlin.Unit.INSTANCE;
            }));
            actions.add(new org.schabi.newpipe.util.MultiSelectActionBar.DrawerAction(
                    "Move Folder", R.drawable.ic_playlist_add, false, () -> {
                showBulkMoveFolderDialog(finishedSelected);
                return kotlin.Unit.INSTANCE;
            }));
        }

        actions.add(new org.schabi.newpipe.util.MultiSelectActionBar.DrawerAction(
                "Delete Files", R.drawable.ic_delete, true, () -> {
            new AlertDialog.Builder(mContext)
                    .setTitle("Delete " + selected.size() + " downloaded files?")
                    .setMessage("This removes both entries and files permanently.")
                    .setNegativeButton(R.string.cancel, null)
                    .setPositiveButton(R.string.delete, (d, w) -> {
                        if (mAdapter != null) mAdapter.deleteMissionsBulk(selected);
                    })
                    .show();
            return kotlin.Unit.INSTANCE;
        }));

        mMultiSelectBar.bind(
                active && !selected.isEmpty(),
                selected.size(),
                !visible.isEmpty() && selected.size() >= visible.size(),
                () -> {
                    if (mAdapter != null) mAdapter.clearMultiSelect();
                    return kotlin.Unit.INSTANCE;
                },
                () -> {
                    if (mAdapter != null) mAdapter.toggleSelectAllVisible();
                    return kotlin.Unit.INSTANCE;
                },
                actions
        );
    }

    private void showBulkMoveFolderDialog(
            @NonNull final java.util.List<us.shandian.giga.get.Mission> targets) {
        final android.widget.EditText input = new android.widget.EditText(mContext);
        input.setHint("Series / Folder name (e.g. Classroom of the Elite)");
        final int pad = (int) (16 * getResources().getDisplayMetrics().density);
        final android.widget.FrameLayout box = new android.widget.FrameLayout(mContext);
        box.setPadding(pad, pad / 2, pad, 0);
        box.addView(input);

        new AlertDialog.Builder(mContext)
                .setTitle("Move " + targets.size() + " items to folder")
                .setView(box)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.ok, (d, w) -> {
                    final String folder = input.getText().toString().trim();
                    for (final us.shandian.giga.get.Mission m : targets) {
                        org.schabi.newpipe.util.DownloadMetadataStore.setCustomFolder(
                                mContext, m, folder);
                    }
                    if (mAdapter != null) {
                        mAdapter.clearMultiSelect();
                        mAdapter.refreshProjectionNow();
                    }
                })
                .show();
    }

    private void setupRecommendedDownloads(final View root) {
        final View section = root.findViewById(R.id.missions_recommended_section);
        final RecyclerView recRecycler = root.findViewById(R.id.missions_recommended_recycler);
        if (section == null || recRecycler == null) {
            return;
        }
        final java.util.List<org.schabi.newpipe.extractor.stream.StreamInfoItem> recItems =
                org.schabi.newpipe.util.YouTubeFeedEngine.INSTANCE.getCachedFeed(0);
        if (recItems.isEmpty()) {
            section.setVisibility(View.GONE);
            return;
        }
        section.setVisibility(View.VISIBLE);
        recRecycler.setLayoutManager(new LinearLayoutManager(getActivity()));
        final java.util.List<org.schabi.newpipe.extractor.stream.StreamInfoItem> limited =
                recItems.subList(0, Math.min(8, recItems.size()));
        recRecycler.setAdapter(new RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            @NonNull
            @Override
            public RecyclerView.ViewHolder onCreateViewHolder(
                    @NonNull final ViewGroup parent, final int viewType) {
                final View row = LayoutInflater.from(parent.getContext())
                        .inflate(R.layout.item_yt_channel_video, parent, false);
                return new RecyclerView.ViewHolder(row) { };
            }

            @Override
            public void onBindViewHolder(
                    @NonNull final RecyclerView.ViewHolder holder, final int position) {
                final org.schabi.newpipe.extractor.stream.StreamInfoItem item =
                        limited.get(position);
                final View row = holder.itemView;
                final android.widget.ImageView thumb = row.findViewById(R.id.yt_row_thumbnail);
                final android.widget.TextView dur = row.findViewById(R.id.yt_row_duration);
                final android.widget.TextView title = row.findViewById(R.id.yt_row_title);
                final android.widget.TextView meta = row.findViewById(R.id.yt_row_meta);
                final android.widget.ImageButton moreBtn = row.findViewById(R.id.yt_row_more);
                final View bgMusicBtn = row.findViewById(R.id.yt_row_bg_music);
                org.schabi.newpipe.info_list.dialog.YouTubeStreamMenuHelper
                        .bindBgMusicButton(bgMusicBtn, item);

                title.setText(item.getName());
                meta.setText(item.getUploaderName());
                org.schabi.newpipe.util.image.CoilHelper.INSTANCE
                        .loadThumbnail(thumb, item.getThumbnails());
                if (item.getDuration() > 0) {
                    dur.setText(org.schabi.newpipe.util.Localization
                            .getDurationString(item.getDuration()));
                    dur.setVisibility(View.VISIBLE);
                } else {
                    dur.setVisibility(View.GONE);
                }
                moreBtn.setImageResource(R.drawable.ic_file_download);
                final View.OnClickListener openStream = click -> {
                    try {
                        final Intent intent = org.schabi.newpipe.util.NavigationHelper
                                .getIntentByLink(mContext, item.getUrl());
                        intent.addFlags(Intent.FLAG_ACTIVITY_PREVIOUS_IS_TOP);
                        mContext.startActivity(intent);
                    } catch (final Exception ignored) { }
                };
                row.setOnClickListener(openStream);
                moreBtn.setOnClickListener(click -> {
                    if (getContext() == null) {
                        return;
                    }
                    org.schabi.newpipe.util.SparseItemUtil.fetchStreamInfoAndSaveToDatabase(
                            requireContext(), item.getServiceId(), item.getUrl(), info -> {
                                if (isAdded() && !isStateSaved()) {
                                    final org.schabi.newpipe.download.DownloadDialog dialog =
                                            new org.schabi.newpipe.download.DownloadDialog(
                                                    requireContext(), info);
                                    dialog.show(getChildFragmentManager(), "downloadDialog");
                                }
                            });
                });
            }

            @Override
            public int getItemCount() {
                return limited.size();
            }
        });
    }

    /**
     * Added in API level 23.
     */
    @Override
    public void onAttach(@NonNull Context context) {
        super.onAttach(context);

        // Bug: in api< 23 this is never called
        // so mActivity=null
        // so app crashes with null-pointer exception
        mContext = context;
    }

    /**
     * deprecated in API level 23,
     * but must remain to allow compatibility with api<23
     */
    @SuppressWarnings("deprecation")
    @Override
    public void onAttach(@NonNull Activity activity) {
        super.onAttach(activity);

        mContext = activity;
    }


    @Override
    public void onDestroy() {
        super.onDestroy();
        if (mBinder == null || mAdapter == null) return;

        mBinder.removeMissionEventListener(mAdapter);
        mBinder.enableNotifications(true);
        mContext.unbindService(mConnection);
        mAdapter.onDestroy();

        mBinder = null;
        mAdapter = null;
    }

    @Override
    public void onPrepareOptionsMenu(Menu menu) {
        mSwitch = menu.findItem(R.id.switch_mode);
        mClear = menu.findItem(R.id.clear_list);
        mStart = menu.findItem(R.id.start_downloads);
        mPause = menu.findItem(R.id.pause_downloads);

        if (mAdapter != null) setAdapterButtons();

        super.onPrepareOptionsMenu(menu);
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        int itemId = item.getItemId();
        if (itemId == R.id.switch_mode) {
            mLinear = !mLinear;
            updateList();
            return true;
        } else if (itemId == R.id.clear_list) {
            showClearDownloadHistoryPrompt();
            return true;
        } else if (itemId == R.id.start_downloads) {
            mBinder.getDownloadManager().startAllMissions();
            return true;
        } else if (itemId == R.id.pause_downloads) {
            mBinder.getDownloadManager().pauseAllMissions(false);
            mAdapter.refreshMissionItems();// update items view

            return super.onOptionsItemSelected(item);
        }
        return super.onOptionsItemSelected(item);
    }

    public void showClearDownloadHistoryPrompt() {
        // ask the user whether he wants to just clear history or instead delete files on disk
        new AlertDialog.Builder(mContext)
                .setTitle(R.string.clear_download_history)
                .setMessage(R.string.confirm_prompt)
                // Intentionally misusing buttons' purpose in order to achieve good order
                .setNegativeButton(R.string.clear_download_history, (dialog, which) ->
                        mAdapter.clearFinishedDownloads(false))
                .setNeutralButton(R.string.cancel, null)
                .setPositiveButton(R.string.delete_downloaded_files, (dialog, which) ->
                        showDeleteDownloadedFilesConfirmationPrompt())
                .show();
    }

    public void showDeleteDownloadedFilesConfirmationPrompt() {
        // make sure the user confirms once more before deleting files on disk
        new AlertDialog.Builder(mContext)
                .setTitle(R.string.delete_downloaded_files_confirm)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.ok, (dialog, which) ->
                        mAdapter.clearFinishedDownloads(true))
                .show();
    }

    private void updateList() {
        if (mLinear) {
            mList.setLayoutManager(mLinearManager);
        } else {
            mList.setLayoutManager(mGridManager);
        }

        // destroy all created views in the recycler
        mList.setAdapter(null);
        mAdapter.notifyDataSetChanged();

        // re-attach the adapter in grid/lineal mode
        mAdapter.setLinear(mLinear);
        mList.setAdapter(mAdapter);

        if (mSwitch != null) {
            mSwitch.setIcon(mLinear
                            ? R.drawable.ic_apps
                            : R.drawable.ic_list);
            mSwitch.setTitle(mLinear ? R.string.grid : R.string.list);
            mPrefs.edit().putBoolean("linear", mLinear).apply();
        }
    }

    private void setAdapterButtons() {
        if (mClear == null || mStart == null || mPause == null) return;

        mAdapter.setClearButton(mClear);
        mAdapter.setMasterButtons(mStart, mPause);
    }

    private void recoverMission(@NonNull DownloadMission mission) {
        unsafeMissionTarget = mission;

        final Uri initialPath;
        if (NewPipeSettings.useStorageAccessFramework(mContext)) {
            initialPath = null;
        } else {
            final File initialSavePath;
            if (DownloadManager.TAG_AUDIO.equals(mission.storage.getType())) {
                initialSavePath = NewPipeSettings.getDir(Environment.DIRECTORY_MUSIC);
            } else {
                initialSavePath = NewPipeSettings.getDir(Environment.DIRECTORY_MOVIES);
            }
            initialPath = Uri.parse(initialSavePath.getAbsolutePath());
        }

        NoFileManagerSafeGuard.launchSafe(
                requestDownloadSaveAsLauncher,
                StoredFileHelper.getNewPicker(mContext, mission.storage.getName(),
                        mission.storage.getType(), initialPath),
                TAG,
                mContext
        );
    }

    @Override
    public void onResume() {
        super.onResume();

        if (mAdapter != null) {
            mAdapter.onResume();

            if (mForceUpdate) {
                mForceUpdate = false;
                mAdapter.forceUpdate();
            }

            mBinder.addMissionEventListener(mAdapter);
            mAdapter.checkMasterButtonsVisibility();
        }
        if (mBinder != null) mBinder.enableNotifications(false);
    }

    @Override
    public void onPause() {
        super.onPause();

        if (mAdapter != null) {
            mForceUpdate = true;
            mBinder.removeMissionEventListener(mAdapter);
            mAdapter.onPaused();
        }

        if (mBinder != null) mBinder.enableNotifications(true);
    }

    private void launchCustomExportPicker(@NonNull us.shandian.giga.get.Mission mission,
                                          @NonNull String mimeType) {
        if (mission.storage == null || mission.storage.isInvalid()) {
            Toast.makeText(mContext, R.string.missing_file, Toast.LENGTH_SHORT).show();
            return;
        }
        exportTargetMission = mission;
        final Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType(mimeType)
                .putExtra(Intent.EXTRA_TITLE, mission.storage.getName());
        NoFileManagerSafeGuard.launchSafe(exportCustomLocationLauncher, intent, TAG, mContext);
    }

    private void exportCustomLocationResult(final ActivityResult result) {
        if (result.getResultCode() != Activity.RESULT_OK || result.getData() == null) {
            return;
        }
        final Uri destUri = result.getData().getData();
        if (destUri != null && exportTargetMission != null) {
            final us.shandian.giga.service.DownloadManager dm =
                    mBinder != null ? mBinder.getDownloadManager() : null;
            org.schabi.newpipe.util.DownloadMetadataStore.moveToGallery(
                    mContext, exportTargetMission, dm, null, destUri, () -> {
                        if (mAdapter != null) mAdapter.notifyDataSetChanged();
                        return kotlin.Unit.INSTANCE;
                    });
        }
    }

    private void requestDownloadSaveAsResult(final ActivityResult result) {
        if (result.getResultCode() != Activity.RESULT_OK) {
            return;
        }

        if (unsafeMissionTarget == null || result.getData() == null) {
            return;
        }

        try {
            Uri fileUri = result.getData().getData();
            if (fileUri.getAuthority() != null && FilePickerActivityHelper.isOwnFileUri(mContext, fileUri)) {
                fileUri = Uri.fromFile(Utils.getFileForUri(fileUri));
            }

            String tag = unsafeMissionTarget.storage.getTag();
            unsafeMissionTarget.storage = new StoredFileHelper(mContext, null, fileUri, tag);
            mAdapter.recoverMission(unsafeMissionTarget);
        } catch (IOException e) {
            Toast.makeText(mContext, R.string.general_error, Toast.LENGTH_LONG).show();
        }
    }
}

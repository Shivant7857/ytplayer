package org.schabi.newpipe.fragments.list.channel;

import android.os.Bundle;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AlertDialog;

import com.evernote.android.state.State;

import org.schabi.newpipe.R;
import org.schabi.newpipe.databinding.PlaylistControlBinding;
import org.schabi.newpipe.error.UserAction;
import org.schabi.newpipe.extractor.InfoItem;
import org.schabi.newpipe.extractor.ListExtractor;
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo;
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabs;
import org.schabi.newpipe.extractor.exceptions.ParsingException;
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler;
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandlerFactory;
import org.schabi.newpipe.extractor.linkhandler.ReadyChannelTabListLinkHandler;
import org.schabi.newpipe.extractor.playlist.PlaylistInfoItem;
import org.schabi.newpipe.extractor.stream.StreamInfoItem;
import org.schabi.newpipe.fragments.list.BaseListInfoFragment;
import org.schabi.newpipe.fragments.list.playlist.PlaylistControlViewHolder;
import org.schabi.newpipe.player.playqueue.ChannelTabPlayQueue;
import org.schabi.newpipe.player.playqueue.PlayQueue;
import org.schabi.newpipe.util.ChannelTabHelper;
import org.schabi.newpipe.util.ExtractorHelper;
import org.schabi.newpipe.util.PlayButtonHelper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import io.reactivex.rxjava3.core.Single;

public class ChannelTabFragment extends BaseListInfoFragment<InfoItem, ChannelTabInfo>
        implements PlaylistControlViewHolder {

    // states must be protected and not private for State being able to access them
    @State
    protected ListLinkHandler tabHandler;
    @State
    protected String channelName;

    private PlaylistControlBinding playlistControlBinding;
    private final List<InfoItem> originalLoadedItems = new ArrayList<>();
    private int currentSortMode = 0; // 0=Latest/Default, 1=Popular/Most videos, 2=Oldest/A-Z

    private View videosSortBar;
    private TextView chipLatest;
    private TextView chipPopular;
    private TextView chipOldest;
    private View playlistsSortBar;
    private TextView playlistsSortLabel;

    /**
     * Replacement for {@code tabHandler} without the raw data it may contain.
     * Created on a background thread as {@code BandcampChannelLinkHandlerFactory}
     * performs network requests, which must not be performed on the main thread.
     */
    @Nullable
    private ListLinkHandler lightweightTabHandler;

    @NonNull
    public static ChannelTabFragment getInstance(final int serviceId,
                                                 final ListLinkHandler tabHandler,
                                                 final String channelName) {
        final ChannelTabFragment instance = new ChannelTabFragment();
        instance.serviceId = serviceId;
        instance.tabHandler = tabHandler;
        instance.channelName = channelName;
        return instance;
    }

    public ChannelTabFragment() {
        super(UserAction.REQUESTED_CHANNEL);
    }

    private boolean isTabType(final String tabType) {
        return tabHandler != null && !tabHandler.getContentFilters().isEmpty()
                && tabType.equals(tabHandler.getContentFilters().get(0));
    }

    /*//////////////////////////////////////////////////////////////////////////
    // LifeCycle
    //////////////////////////////////////////////////////////////////////////*/

    @Override
    public void onCreate(final Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setHasOptionsMenu(false);
    }

    @Override
    public View onCreateView(@NonNull final LayoutInflater inflater,
                             @Nullable final ViewGroup container,
                             @Nullable final Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_channel_tab, container, false);
    }

    @Override
    protected void initViews(final View rootView, final Bundle savedInstanceState) {
        super.initViews(rootView, savedInstanceState);
        videosSortBar = rootView.findViewById(R.id.yt_videos_sort_bar);
        chipLatest = rootView.findViewById(R.id.yt_chip_latest);
        chipPopular = rootView.findViewById(R.id.yt_chip_popular);
        chipOldest = rootView.findViewById(R.id.yt_chip_oldest);
        playlistsSortBar = rootView.findViewById(R.id.yt_playlists_sort_bar);
        playlistsSortLabel = rootView.findViewById(R.id.yt_playlists_sort_label);

        if (isTabType(ChannelTabs.VIDEOS) && videosSortBar != null) {
            videosSortBar.setVisibility(View.VISIBLE);
            chipLatest.setOnClickListener(v -> applyVideoSortMode(0));
            chipPopular.setOnClickListener(v -> applyVideoSortMode(1));
            chipOldest.setOnClickListener(v -> applyVideoSortMode(2));
            updateVideoChipsUi();
        } else if (isTabType(ChannelTabs.PLAYLISTS) && playlistsSortBar != null) {
            playlistsSortBar.setVisibility(View.VISIBLE);
            final View sortBtn = rootView.findViewById(R.id.yt_playlists_sort_btn);
            if (sortBtn != null) {
                sortBtn.setOnClickListener(v -> showPlaylistSortDialog());
            }
        }
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        playlistControlBinding = null;
        videosSortBar = null;
        chipLatest = null;
        chipPopular = null;
        chipOldest = null;
        playlistsSortBar = null;
        playlistsSortLabel = null;
    }

    @Override
    protected Supplier<View> getListHeaderSupplier() {
        if (ChannelTabHelper.isStreamsTab(tabHandler) && !isTabType(ChannelTabs.VIDEOS)) {
            playlistControlBinding = PlaylistControlBinding
                    .inflate(activity.getLayoutInflater(), itemsList, false);
            return playlistControlBinding::getRoot;
        }
        return null;
    }

    @Override
    protected Single<ChannelTabInfo> loadResult(final boolean forceLoad) {
        return ExtractorHelper.getChannelTab(serviceId, tabHandler, forceLoad)
                // Creating the lightweight handler may perform network requests, so it must not
                // happen on the main thread.
                .doOnSuccess(result ->
                        lightweightTabHandler = createLightweightTabHandler(result, tabHandler));
    }

    @Override
    protected Single<ListExtractor.InfoItemsPage<InfoItem>> loadMoreItemsLogic() {
        return ExtractorHelper.getMoreChannelTabItems(serviceId, tabHandler, currentNextPage);
    }

    @Override
    public void setTitle(final String title) {
        // The channel name is displayed as title in the toolbar.
        // The title is always a description of the content of the tab fragment.
        // It should be unique for each channel because multiple channel tabs
        // can be added to the main page. Therefore, the channel name is used.
        // Using the title variable would cause the title to be the same for all channel tabs.
        super.setTitle(channelName);
    }

    /**
     * Creates a link handler with the same properties as {@code handler}, but without the raw
     * data a {@link ReadyChannelTabListLinkHandler} may contain. Must not be called on the main
     * thread, since some services perform network requests to build the link handler.
     *
     * @param result  the loaded tab info, used to get the service's channel tab factory
     * @param handler the link handler that was used to load the tab
     * @return the lightweight link handler, or {@code null} if it is not needed or could not
     *         be created
     */
    @Nullable
    private ListLinkHandler createLightweightTabHandler(final ChannelTabInfo result,
                                                        final ListLinkHandler handler) {
        // FIXME this is a really hacky workaround, to avoid storing useless data in the fragment
        //  state. The problem is, `ReadyChannelTabListLinkHandler` might contain raw JSON data that
        //  uses a lot of memory (e.g. ~800KB for YouTube). While 800KB doesn't seem much, if
        //  you combine just a couple of channel tab fragments you easily go over the 1MB
        //  save&restore transaction limit, and get `TransactionTooLargeException`s. A proper
        //  solution would require rethinking about `ReadyChannelTabListLinkHandler`s.
        if (handler instanceof ReadyChannelTabListLinkHandler) {
            try {
                // once the tab info has been loaded, the parsed data was already saved to cache, so
                // we can discard any raw data in ReadyChannelTabListLinkHandler and create a
                // link handler with identical properties, but without any raw data
                final ListLinkHandlerFactory channelTabLHFactory = result.getService()
                        .getChannelTabLHFactory();
                if (channelTabLHFactory != null) {
                    // some services do not have a ChannelTabLHFactory
                    return channelTabLHFactory.fromQuery(handler.getId(),
                            handler.getContentFilters(), handler.getSortFilter());
                }
            } catch (final ParsingException e) {
                // silently ignore the error, as the app can continue to function normally
                Log.w(TAG, "Could not recreate channel tab handler", e);
            }
        }
        return null;
    }

    @Override
    public void handleResult(@NonNull final ChannelTabInfo result) {
        super.handleResult(result);

        // Swap in the lightweight handler prepared in loadResult(), now that we are on main thread
        if (lightweightTabHandler != null) {
            tabHandler = lightweightTabHandler;
            lightweightTabHandler = null;
        }

        originalLoadedItems.clear();
        if (infoListAdapter != null) {
            originalLoadedItems.addAll(infoListAdapter.getItemsList());
        }
        if (isTabType(ChannelTabs.VIDEOS) && currentSortMode != 0) {
            applyVideoSortMode(currentSortMode);
        } else if (isTabType(ChannelTabs.PLAYLISTS) && currentSortMode != 0) {
            applyPlaylistSortMode(currentSortMode);
        }

        if (playlistControlBinding != null) {
            // PlaylistControls should be visible only if there is some item in
            // infoListAdapter other than header
            if (infoListAdapter.getItemCount() > 1) {
                playlistControlBinding.getRoot().setVisibility(View.VISIBLE);
            } else {
                playlistControlBinding.getRoot().setVisibility(View.GONE);
            }

            PlayButtonHelper.initPlaylistControlClickListener(
                    activity, playlistControlBinding, this);
        }
    }

    @Override
    public void handleNextItems(@NonNull final ListExtractor.InfoItemsPage<InfoItem> result) {
        super.handleNextItems(result);
        originalLoadedItems.addAll(result.getItems());
        if (isTabType(ChannelTabs.VIDEOS) && currentSortMode != 0) {
            applyVideoSortMode(currentSortMode);
        } else if (isTabType(ChannelTabs.PLAYLISTS) && currentSortMode != 0) {
            applyPlaylistSortMode(currentSortMode);
        }
    }

    public void applyVideoSortMode(final int mode) {
        currentSortMode = mode;
        updateVideoChipsUi();
        if (infoListAdapter == null || originalLoadedItems.isEmpty()) {
            return;
        }
        final List<InfoItem> sorted = new ArrayList<>(originalLoadedItems);
        if (mode == 1) {
            // Popular: sort by viewCount descending
            sorted.sort((a, b) -> {
                final long va = (a instanceof StreamInfoItem)
                        ? ((StreamInfoItem) a).getViewCount() : -1L;
                final long vb = (b instanceof StreamInfoItem)
                        ? ((StreamInfoItem) b).getViewCount() : -1L;
                return Long.compare(vb, va);
            });
        } else if (mode == 2) {
            // Oldest: reverse chronological order
            Collections.reverse(sorted);
        }
        infoListAdapter.clearStreamItemList();
        infoListAdapter.addInfoItemList(sorted);
    }

    private void updateVideoChipsUi() {
        if (chipLatest == null || chipPopular == null || chipOldest == null) {
            return;
        }
        final TextView[] chips = {chipLatest, chipPopular, chipOldest};
        for (int i = 0; i < chips.length; i++) {
            final boolean selected = (i == currentSortMode);
            chips[i].setBackgroundResource(
                    selected ? R.drawable.yt_chip_active_bg : R.drawable.yt_chip_inactive_bg);
            chips[i].setTextColor(org.schabi.newpipe.util.ThemeHelper.resolveColorFromAttr(
                    requireContext(),
                    selected ? R.attr.yt_chip_active_text : R.attr.yt_text_primary));
        }
    }

    private void showPlaylistSortDialog() {
        if (getContext() == null) {
            return;
        }
        final String[] options = {"Date added (default)", "Most videos", "Name (A-Z)"};
        org.schabi.newpipe.settings.IosPreferenceDialogHelper.showSingleChoiceBottomSheet(
                requireContext(),
                "Sort playlists by",
                "Choose playlist order",
                options,
                null,
                currentSortMode,
                "Done",
                which -> {
                    applyPlaylistSortMode(which);
                    return kotlin.Unit.INSTANCE;
                });
    }

    private void applyPlaylistSortMode(final int mode) {
        currentSortMode = mode;
        if (playlistsSortLabel != null) {
            switch (mode) {
                case 1:
                    playlistsSortLabel.setText("Most videos");
                    break;
                case 2:
                    playlistsSortLabel.setText("Name (A-Z)");
                    break;
                default:
                    playlistsSortLabel.setText("Sort by");
                    break;
            }
        }
        if (infoListAdapter == null || originalLoadedItems.isEmpty()) {
            return;
        }
        final List<InfoItem> sorted = new ArrayList<>(originalLoadedItems);
        if (mode == 1) {
            sorted.sort((a, b) -> {
                final long ca = (a instanceof PlaylistInfoItem)
                        ? ((PlaylistInfoItem) a).getStreamCount() : -1L;
                final long cb = (b instanceof PlaylistInfoItem)
                        ? ((PlaylistInfoItem) b).getStreamCount() : -1L;
                return Long.compare(cb, ca);
            });
        } else if (mode == 2) {
            sorted.sort(Comparator.comparing(
                    item -> item.getName() == null ? "" : item.getName(),
                    String.CASE_INSENSITIVE_ORDER));
        }
        infoListAdapter.clearStreamItemList();
        infoListAdapter.addInfoItemList(sorted);
    }

    @Override
    public PlayQueue getPlayQueue() {
        final List<StreamInfoItem> streamItems = infoListAdapter.getItemsList().stream()
                .filter(StreamInfoItem.class::isInstance)
                .map(StreamInfoItem.class::cast)
                .collect(Collectors.toList());

        return new ChannelTabPlayQueue(currentInfo.getServiceId(), tabHandler,
                currentInfo.getNextPage(), streamItems, 0);
    }
}

package org.schabi.newpipe.fragments.list.comments;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.schabi.newpipe.R;
import org.schabi.newpipe.error.UserAction;
import org.schabi.newpipe.extractor.ListExtractor;
import org.schabi.newpipe.extractor.comments.CommentsInfo;
import org.schabi.newpipe.extractor.comments.CommentsInfoItem;
import org.schabi.newpipe.fragments.list.BaseListInfoFragment;
import org.schabi.newpipe.info_list.ItemViewMode;
import org.schabi.newpipe.ktx.ViewUtils;
import org.schabi.newpipe.util.ExtractorHelper;

import io.reactivex.rxjava3.core.Single;
import io.reactivex.rxjava3.disposables.CompositeDisposable;

public class CommentsFragment extends BaseListInfoFragment<CommentsInfoItem, CommentsInfo> {
    private final CompositeDisposable disposables = new CompositeDisposable();

    private TextView emptyStateDesc;
    private TextView chipTopComments;
    private TextView chipNewestComments;
    private boolean sortByNewest = false;

    public static CommentsFragment getInstance(final int serviceId, final String url,
                                               final String name) {
        final CommentsFragment instance = new CommentsFragment();
        instance.setInitialData(serviceId, url, name);
        return instance;
    }

    public CommentsFragment() {
        super(UserAction.REQUESTED_COMMENTS);
    }

    @Override
    protected void initViews(final View rootView, final Bundle savedInstanceState) {
        super.initViews(rootView, savedInstanceState);

        emptyStateDesc = rootView.findViewById(R.id.empty_state_desc);
        chipTopComments = rootView.findViewById(R.id.chip_top_comments);
        chipNewestComments = rootView.findViewById(R.id.chip_newest_comments);

        if (chipTopComments != null && chipNewestComments != null) {
            chipTopComments.setOnClickListener(v -> selectFilterChip(false));
            chipNewestComments.setOnClickListener(v -> selectFilterChip(true));
        }
    }

    private void selectFilterChip(final boolean newest) {
        if (sortByNewest == newest) {
            return;
        }
        sortByNewest = newest;
        updateFilterChipStyles();
        if (currentInfo != null && infoListAdapter != null) {
            final java.util.List<org.schabi.newpipe.extractor.InfoItem> items =
                    new java.util.ArrayList<>(infoListAdapter.getItemsList());
            if (newest) {
                items.sort((a, b) -> {
                    if (a instanceof CommentsInfoItem ca && b instanceof CommentsInfoItem cb) {
                        if (ca.getUploadDate() != null && cb.getUploadDate() != null) {
                            return cb.getUploadDate().offsetDateTime()
                                    .compareTo(ca.getUploadDate().offsetDateTime());
                        }
                    }
                    return 0;
                });
            } else {
                items.sort((a, b) -> {
                    if (a instanceof CommentsInfoItem ca && b instanceof CommentsInfoItem cb) {
                        return Integer.compare(cb.getLikeCount(), ca.getLikeCount());
                    }
                    return 0;
                });
            }
            infoListAdapter.clearStreamItemList();
            infoListAdapter.addInfoItemList(items);
        }
    }

    private void updateFilterChipStyles() {
        if (chipTopComments == null || chipNewestComments == null || getContext() == null) {
            return;
        }
        final int activeTextColor = com.google.android.material.color.MaterialColors.getColor(
                requireContext(), R.attr.windowBackground, android.graphics.Color.BLACK);
        final int inactiveTextColor = com.google.android.material.color.MaterialColors.getColor(
                requireContext(), android.R.attr.textColorPrimary, android.graphics.Color.WHITE);

        if (sortByNewest) {
            chipTopComments.setBackgroundResource(R.drawable.bg_chip_inactive);
            chipTopComments.setTextColor(inactiveTextColor);
            chipNewestComments.setBackgroundResource(R.drawable.bg_chip_active);
            chipNewestComments.setTextColor(activeTextColor);
        } else {
            chipTopComments.setBackgroundResource(R.drawable.bg_chip_active);
            chipTopComments.setTextColor(activeTextColor);
            chipNewestComments.setBackgroundResource(R.drawable.bg_chip_inactive);
            chipNewestComments.setTextColor(inactiveTextColor);
        }
    }

    /*//////////////////////////////////////////////////////////////////////////
    // LifeCycle
    //////////////////////////////////////////////////////////////////////////*/

    @Override
    public View onCreateView(@NonNull final LayoutInflater inflater,
                             @Nullable final ViewGroup container,
                             @Nullable final Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_comments, container, false);
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        disposables.clear();
    }

    /*//////////////////////////////////////////////////////////////////////////
    // Load and handle
    //////////////////////////////////////////////////////////////////////////*/

    @Override
    protected Single<ListExtractor.InfoItemsPage<CommentsInfoItem>> loadMoreItemsLogic() {
        return ExtractorHelper.getMoreCommentItems(serviceId, currentInfo, currentNextPage);
    }

    @Override
    protected Single<CommentsInfo> loadResult(final boolean forceLoad) {
        return ExtractorHelper.getCommentsInfo(serviceId, url, forceLoad);
    }

    /*//////////////////////////////////////////////////////////////////////////
    // Contract
    //////////////////////////////////////////////////////////////////////////*/

    @Override
    public void handleResult(@NonNull final CommentsInfo result) {
        super.handleResult(result);

        emptyStateDesc.setText(
                result.isCommentsDisabled()
                        ? R.string.comments_are_disabled
                        : R.string.no_comments);

        if (itemsList != null) {
            ViewUtils.slideUp(itemsList, 120, 0, 0.04f);
        }
        disposables.clear();
    }

    /*//////////////////////////////////////////////////////////////////////////
    // Utils
    //////////////////////////////////////////////////////////////////////////*/

    @Override
    public void setTitle(final String title) { }

    @Override
    public void onCreateOptionsMenu(@NonNull final Menu menu,
                                    @NonNull final MenuInflater inflater) { }

    @Override
    protected ItemViewMode getItemViewMode() {
        return ItemViewMode.LIST;
    }

    public boolean scrollToComment(final CommentsInfoItem comment) {
        final int position = infoListAdapter.getItemsList().indexOf(comment);
        if (position < 0) {
            return false;
        }

        itemsList.scrollToPosition(position);
        return true;
    }
}

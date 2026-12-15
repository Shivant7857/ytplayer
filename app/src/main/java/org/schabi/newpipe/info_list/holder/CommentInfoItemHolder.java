package org.schabi.newpipe.info_list.holder;

import static org.schabi.newpipe.util.ServiceHelper.getServiceById;
import static org.schabi.newpipe.util.text.TouchUtils.getOffsetForHorizontalLine;

import android.graphics.Color;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.method.LinkMovementMethod;
import android.text.style.ClickableSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.URLSpan;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.text.HtmlCompat;
import androidx.fragment.app.FragmentActivity;

import org.schabi.newpipe.R;
import org.schabi.newpipe.extractor.InfoItem;
import org.schabi.newpipe.extractor.Page;
import org.schabi.newpipe.extractor.comments.CommentsInfoItem;
import org.schabi.newpipe.info_list.InfoItemBuilder;
import org.schabi.newpipe.local.history.HistoryRecordManager;
import org.schabi.newpipe.util.DeviceUtils;
import org.schabi.newpipe.util.ExtractorHelper;
import org.schabi.newpipe.util.Localization;
import org.schabi.newpipe.util.NavigationHelper;
import org.schabi.newpipe.util.external_communication.ShareUtils;
import org.schabi.newpipe.util.image.CoilHelper;
import org.schabi.newpipe.util.image.ImageStrategy;
import org.schabi.newpipe.util.text.TextEllipsizer;
import org.schabi.newpipe.views.CommentTreeConnectorView;

import java.util.ArrayList;
import java.util.List;

import io.reactivex.rxjava3.android.schedulers.AndroidSchedulers;
import io.reactivex.rxjava3.disposables.Disposable;
import io.reactivex.rxjava3.schedulers.Schedulers;

public class CommentInfoItemHolder extends InfoItemHolder {

    private static final int COMMENT_DEFAULT_LINES = 3;

    private final LinearLayout itemRoot;
    private final ImageView itemThumbnailView;
    private final View commentThreadLine;
    private final TextView itemContentView;
    private final TextView itemLikesCountView;
    private final TextView itemTitleView;
    private final View commentMoreButton;
    private final View commentReplyIcon;
    private final View detailHeartContainer;
    private final ImageView detailHeartAvatarView;
    private final ImageView itemPinnedView;
    private final LinearLayout inlineRepliesContainer;
    private final View repliesButton;
    private final CommentTreeConnectorView repliesToggleConnector;
    private final TextView repliesCountText;
    private final ImageView repliesChevronIcon;

    @NonNull
    private final TextEllipsizer textEllipsizer;

    @Nullable
    private Disposable repliesDisposable;
    private boolean repliesExpanded = false;
    private final List<CommentsInfoItem> loadedReplies = new ArrayList<>();
    @Nullable
    private Page nextRepliesPage = null;
    private String currentCommentKey = "";

    public CommentInfoItemHolder(final InfoItemBuilder infoItemBuilder,
                                 final ViewGroup parent) {
        super(infoItemBuilder, R.layout.list_comment_item, parent);

        itemRoot = itemView.findViewById(R.id.itemRoot);
        itemThumbnailView = itemView.findViewById(R.id.itemThumbnailView);
        commentThreadLine = itemView.findViewById(R.id.comment_thread_line);
        itemContentView = itemView.findViewById(R.id.itemCommentContentView);
        itemLikesCountView = itemView.findViewById(R.id.detail_thumbs_up_count_view);
        itemTitleView = itemView.findViewById(R.id.itemTitleView);
        commentMoreButton = itemView.findViewById(R.id.comment_more_button);
        commentReplyIcon = itemView.findViewById(R.id.comment_reply_icon);
        detailHeartContainer = itemView.findViewById(R.id.detail_heart_container);
        detailHeartAvatarView = itemView.findViewById(R.id.detail_heart_avatar_view);
        itemPinnedView = itemView.findViewById(R.id.detail_pinned_view);
        inlineRepliesContainer = itemView.findViewById(R.id.inline_replies_container);
        repliesButton = itemView.findViewById(R.id.replies_button);
        repliesToggleConnector = itemView.findViewById(R.id.replies_toggle_connector);
        repliesCountText = itemView.findViewById(R.id.replies_count_text);
        repliesChevronIcon = itemView.findViewById(R.id.replies_chevron_icon);

        textEllipsizer = new TextEllipsizer(itemContentView, COMMENT_DEFAULT_LINES, null);
        textEllipsizer.setStateChangeListener(isEllipsized -> {
            if (Boolean.TRUE.equals(isEllipsized)) {
                denyLinkFocus();
            } else {
                determineMovementMethod();
            }
        });
    }

    @Override
    public void updateFromItem(final InfoItem infoItem,
                               final HistoryRecordManager historyRecordManager) {
        if (!(infoItem instanceof CommentsInfoItem item)) {
            return;
        }

        final String newKey = item.getCommentId() + "_" + item.getUrl();
        if (!newKey.equals(currentCommentKey)) {
            currentCommentKey = newKey;
            if (repliesDisposable != null) {
                repliesDisposable.dispose();
                repliesDisposable = null;
            }
            repliesExpanded = false;
            loadedReplies.clear();
            nextRepliesPage = null;
            inlineRepliesContainer.removeAllViews();
            inlineRepliesContainer.setVisibility(View.GONE);
        }

        // load the author avatar
        CoilHelper.INSTANCE.loadAvatar(itemThumbnailView, item.getUploaderAvatars());
        itemThumbnailView.setVisibility(
                ImageStrategy.shouldLoadImages() ? View.VISIBLE : View.GONE);
        itemThumbnailView.setOnClickListener(view -> openCommentAuthor(item));

        // setup the top row, with pinned icon, @author name and comment date
        itemPinnedView.setVisibility(item.isPinned() ? View.VISIBLE : View.GONE);
        final String rawName = item.getUploaderName() != null ? item.getUploaderName() : "";
        final String handleName = rawName.startsWith("@")
                ? rawName : "@" + rawName.replace(" ", "");
        itemTitleView.setText(Localization.concatenateStrings(
                handleName,
                Localization.relativeTimeOrTextual(
                        itemBuilder.getContext(),
                        item.getUploadDate(),
                        item.getTextualUploadDate())));

        commentMoreButton.setOnClickListener(v -> {
            final CharSequence text = itemContentView.getText();
            if (text != null) {
                ShareUtils.copyToClipboard(itemBuilder.getContext(), text.toString());
            }
        });

        // setup bottom row, with likes, reply icon, heart and replies row
        final int likeCount = item.getLikeCount();
        if (likeCount > 0) {
            itemLikesCountView.setText(Localization.shortCount(
                    itemBuilder.getContext(), likeCount));
            itemLikesCountView.setVisibility(View.VISIBLE);
        } else {
            itemLikesCountView.setText("");
            itemLikesCountView.setVisibility(View.GONE);
        }

        detailHeartContainer.setVisibility(item.isHeartedByUploader() ? View.VISIBLE : View.GONE);
        if (item.isHeartedByUploader()) {
            CoilHelper.INSTANCE.loadAvatar(detailHeartAvatarView, item.getUploaderAvatars());
        }

        final boolean hasReplies = item.getReplies() != null;
        commentThreadLine.setVisibility(hasReplies ? View.VISIBLE : View.GONE);
        repliesToggleConnector.setMode(CommentTreeConnectorView.MODE_BRANCH_LAST);
        repliesToggleConnector.setBranchYDp(16f);

        repliesButton.setOnClickListener(hasReplies ? v -> toggleInlineReplies(item) : null);
        commentReplyIcon.setOnClickListener(hasReplies ? v -> toggleInlineReplies(item) : null);
        repliesButton.setVisibility(hasReplies ? View.VISIBLE : View.GONE);
        updateRepliesToggleLabel(item);

        // setup comment content and click listeners to expand/ellipsize it
        textEllipsizer.setStreamingService(getServiceById(item.getServiceId()));
        textEllipsizer.setStreamUrl(item.getUrl());
        textEllipsizer.setContent(item.getCommentText());
        textEllipsizer.ellipsize();

        //noinspection ClickableViewAccessibility
        itemContentView.setOnTouchListener((v, event) -> {
            final CharSequence text = itemContentView.getText();
            if (text instanceof Spanned buffer) {
                final int action = event.getAction();

                if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_DOWN) {
                    final int offset = getOffsetForHorizontalLine(itemContentView, event);
                    final var links = buffer.getSpans(offset, offset, ClickableSpan.class);

                    if (links.length != 0) {
                        if (action == MotionEvent.ACTION_UP) {
                            links[0].onClick(itemContentView);
                        }
                        return true;
                    }
                }
            }
            return false;
        });

        itemView.setOnClickListener(view -> {
            textEllipsizer.toggle();
            if (itemBuilder.getOnCommentsSelectedListener() != null) {
                itemBuilder.getOnCommentsSelectedListener().selected(item);
            }
        });

        itemView.setOnLongClickListener(view -> {
            if (DeviceUtils.isTv(itemBuilder.getContext())) {
                openCommentAuthor(item);
            } else {
                final CharSequence text = itemContentView.getText();
                if (text != null) {
                    ShareUtils.copyToClipboard(itemBuilder.getContext(), text.toString());
                }
            }
            return true;
        });
    }

    private void updateRepliesToggleLabel(@NonNull final CommentsInfoItem item) {
        if (item.getReplies() == null) {
            return;
        }
        if (repliesExpanded) {
            if (nextRepliesPage != null) {
                repliesCountText.setText("more replies");
                repliesChevronIcon.setRotation(0f);
            } else {
                repliesCountText.setText("Hide replies");
                repliesChevronIcon.setRotation(180f);
            }
        } else {
            final String replyStr = Localization.replyCount(
                    itemBuilder.getContext(), item.getReplyCount());
            repliesCountText.setText("• " + replyStr);
            repliesChevronIcon.setRotation(0f);
        }
    }

    private void toggleInlineReplies(@NonNull final CommentsInfoItem item) {
        if (repliesExpanded) {
            if (nextRepliesPage != null) {
                fetchInlineReplies(item, nextRepliesPage);
            } else {
                repliesExpanded = false;
                inlineRepliesContainer.setVisibility(View.GONE);
                updateRepliesToggleLabel(item);
            }
            return;
        }

        if (!loadedReplies.isEmpty()) {
            repliesExpanded = true;
            inlineRepliesContainer.setVisibility(View.VISIBLE);
            updateRepliesToggleLabel(item);
            return;
        }

        if (item.getReplies() != null) {
            fetchInlineReplies(item, item.getReplies());
        }
    }

    private void fetchInlineReplies(@NonNull final CommentsInfoItem parentItem,
                                    @NonNull final Page page) {
        repliesCountText.setText("Loading...");
        if (repliesDisposable != null) {
            repliesDisposable.dispose();
        }
        repliesDisposable = ExtractorHelper.getMoreCommentItems(
                parentItem.getServiceId(), parentItem.getUrl(), page)
                .subscribeOn(Schedulers.io())
                .observeOn(AndroidSchedulers.mainThread())
                .subscribe(result -> {
                    if (result.getItems() != null) {
                        loadedReplies.addAll(result.getItems());
                    }
                    nextRepliesPage = result.getNextPage();
                    repliesExpanded = true;
                    renderInlineReplies(parentItem);
                    updateRepliesToggleLabel(parentItem);
                }, throwable -> updateRepliesToggleLabel(parentItem));
    }

    private void renderInlineReplies(@NonNull final CommentsInfoItem parentItem) {
        inlineRepliesContainer.removeAllViews();
        final LayoutInflater inflater = LayoutInflater.from(itemBuilder.getContext());
        for (int i = 0; i < loadedReplies.size(); i++) {
            final CommentsInfoItem reply = loadedReplies.get(i);
            final View replyView = inflater.inflate(
                    R.layout.item_comment_reply_inline, inlineRepliesContainer, false);

            final CommentTreeConnectorView connector =
                    replyView.findViewById(R.id.reply_tree_connector);
            // Toggle row ("more replies" / "Hide replies") is always below the last reply,
            // so all replies use MODE_BRANCH_MIDDLE to continue the vertical stem down to it.
            connector.setMode(CommentTreeConnectorView.MODE_BRANCH_MIDDLE);
            connector.setBranchYDp(19f);

            final ImageView avatar = replyView.findViewById(R.id.reply_avatar_view);
            CoilHelper.INSTANCE.loadAvatar(avatar, reply.getUploaderAvatars());
            avatar.setOnClickListener(v -> openCommentAuthor(reply));

            final TextView authorTime = replyView.findViewById(R.id.reply_author_time_view);
            final String rName = reply.getUploaderName() != null ? reply.getUploaderName() : "";
            final String rHandle = rName.startsWith("@") ? rName : "@" + rName.replace(" ", "");
            authorTime.setText(Localization.concatenateStrings(
                    rHandle,
                    Localization.relativeTimeOrTextual(
                            itemBuilder.getContext(),
                            reply.getUploadDate(),
                            reply.getTextualUploadDate())));

            final TextView content = replyView.findViewById(R.id.reply_content_view);
            final String rawHtml = reply.getCommentText() != null
                    ? reply.getCommentText().content() : "";
            final String plain = HtmlCompat.fromHtml(
                    rawHtml != null ? rawHtml : "", HtmlCompat.FROM_HTML_MODE_COMPACT)
                    .toString().trim();
            content.setText(highlightMention(plain));

            final View moreBtn = replyView.findViewById(R.id.reply_more_button);
            moreBtn.setOnClickListener(v ->
                    ShareUtils.copyToClipboard(itemBuilder.getContext(), plain));

            final TextView likes = replyView.findViewById(R.id.reply_likes_count_view);
            if (reply.getLikeCount() > 0) {
                likes.setText(Localization.shortCount(
                        itemBuilder.getContext(), reply.getLikeCount()));
                likes.setVisibility(View.VISIBLE);
            } else {
                likes.setVisibility(View.GONE);
            }

            final View heartContainer = replyView.findViewById(R.id.reply_heart_container);
            final ImageView heartAvatar = replyView.findViewById(R.id.reply_heart_avatar_view);
            if (reply.isHeartedByUploader()) {
                heartContainer.setVisibility(View.VISIBLE);
                CoilHelper.INSTANCE.loadAvatar(heartAvatar, parentItem.getUploaderAvatars());
            } else {
                heartContainer.setVisibility(View.GONE);
            }

            inlineRepliesContainer.addView(replyView);
        }
        inlineRepliesContainer.setVisibility(View.VISIBLE);
    }

    private CharSequence highlightMention(@NonNull final String text) {
        if (!text.startsWith("@")) {
            return text;
        }
        final int spaceIdx = text.indexOf(' ');
        final int end = spaceIdx > 1 ? spaceIdx : text.length();
        final SpannableStringBuilder ssb = new SpannableStringBuilder(text);
        ssb.setSpan(new ForegroundColorSpan(Color.parseColor("#3EA6FF")),
                0, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return ssb;
    }

    private void openCommentAuthor(@NonNull final CommentsInfoItem item) {
        NavigationHelper.openCommentAuthorIfPresent((FragmentActivity) itemBuilder.getContext(),
                item);
    }

    private void allowLinkFocus() {
        itemContentView.setMovementMethod(LinkMovementMethod.getInstance());
    }

    private void denyLinkFocus() {
        itemContentView.setMovementMethod(null);
    }

    private boolean shouldFocusLinks() {
        if (itemView.isInTouchMode()) {
            return false;
        }

        final URLSpan[] urls = itemContentView.getUrls();

        return urls != null && urls.length != 0;
    }

    private void determineMovementMethod() {
        if (shouldFocusLinks()) {
            allowLinkFocus();
        } else {
            denyLinkFocus();
        }
    }
}

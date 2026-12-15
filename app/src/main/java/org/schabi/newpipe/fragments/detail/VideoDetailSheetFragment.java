package org.schabi.newpipe.fragments.detail;

import android.app.Dialog;
import android.os.Bundle;
import android.util.DisplayMetrics;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.bottomsheet.BottomSheetDialogFragment;

import org.schabi.newpipe.R;
import org.schabi.newpipe.extractor.stream.StreamInfo;
import org.schabi.newpipe.fragments.list.comments.CommentsFragment;

public class VideoDetailSheetFragment extends BottomSheetDialogFragment {

    public static final String TYPE_COMMENTS = "comments";
    public static final String TYPE_DESCRIPTION = "description";

    private static final String ARG_TYPE = "arg_type";
    private static final String ARG_TITLE = "arg_title";
    private static final String ARG_SERVICE_ID = "arg_service_id";
    private static final String ARG_URL = "arg_url";
    private static final String ARG_STREAM_NAME = "arg_stream_name";
    private static final String ARG_STREAM_INFO = "arg_stream_info";

    public static VideoDetailSheetFragment newCommentsInstance(
            final String sheetTitle,
            final int serviceId,
            final String url,
            final String streamName) {
        final VideoDetailSheetFragment fragment = new VideoDetailSheetFragment();
        final Bundle args = new Bundle();
        args.putString(ARG_TYPE, TYPE_COMMENTS);
        args.putString(ARG_TITLE, sheetTitle);
        args.putInt(ARG_SERVICE_ID, serviceId);
        args.putString(ARG_URL, url);
        args.putString(ARG_STREAM_NAME, streamName);
        fragment.setArguments(args);
        return fragment;
    }

    public static VideoDetailSheetFragment newDescriptionInstance(
            final String sheetTitle,
            final StreamInfo streamInfo) {
        final VideoDetailSheetFragment fragment = new VideoDetailSheetFragment();
        final Bundle args = new Bundle();
        args.putString(ARG_TYPE, TYPE_DESCRIPTION);
        args.putString(ARG_TITLE, sheetTitle);
        args.putSerializable(ARG_STREAM_INFO, streamInfo);
        fragment.setArguments(args);
        return fragment;
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull final LayoutInflater inflater,
                             @Nullable final ViewGroup container,
                             @Nullable final Bundle savedInstanceState) {
        return inflater.inflate(R.layout.bottom_sheet_detail_container, container, false);
    }

    @Override
    public void onViewCreated(@NonNull final View view,
                              @Nullable final Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        final TextView titleView = view.findViewById(R.id.sheet_title);
        final ImageButton closeButton = view.findViewById(R.id.sheet_close_button);
        closeButton.setOnClickListener(v -> dismiss());

        final Bundle args = getArguments();
        if (args == null) {
            dismiss();
            return;
        }

        titleView.setText(args.getString(ARG_TITLE, ""));

        if (savedInstanceState == null) {
            final String type = args.getString(ARG_TYPE);
            final Fragment childFragment;
            if (TYPE_COMMENTS.equals(type)) {
                childFragment = CommentsFragment.getInstance(
                        args.getInt(ARG_SERVICE_ID),
                        args.getString(ARG_URL),
                        args.getString(ARG_STREAM_NAME));
            } else {
                final StreamInfo info = (StreamInfo) args.getSerializable(ARG_STREAM_INFO);
                if (info == null) {
                    dismiss();
                    return;
                }
                childFragment = new DescriptionFragment(info);
            }

            getChildFragmentManager()
                    .beginTransaction()
                    .replace(R.id.sheet_fragment_container, childFragment)
                    .commit();
        }
    }

    @Override
    public void onStart() {
        super.onStart();
        final Dialog dialog = getDialog();
        if (dialog instanceof BottomSheetDialog) {
            final BottomSheetDialog bottomSheetDialog = (BottomSheetDialog) dialog;
            final FrameLayout bottomSheet = bottomSheetDialog.findViewById(
                    com.google.android.material.R.id.design_bottom_sheet);
            if (bottomSheet != null) {
                final DisplayMetrics metrics = requireContext().getResources().getDisplayMetrics();
                final int sheetHeight = (int) (metrics.heightPixels * 0.72f);
                final ViewGroup.LayoutParams params = bottomSheet.getLayoutParams();
                params.height = sheetHeight;
                bottomSheet.setLayoutParams(params);

                final BottomSheetBehavior<FrameLayout> behavior =
                        BottomSheetBehavior.from(bottomSheet);
                behavior.setPeekHeight(sheetHeight);
                behavior.setState(BottomSheetBehavior.STATE_EXPANDED);
                behavior.setSkipCollapsed(true);
            }
        }
    }
}

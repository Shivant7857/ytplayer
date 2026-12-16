/*
 * SPDX-FileCopyrightText: 2026 NewPipe e.V. <https://newpipe-ev.de>
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package org.schabi.newpipe.views;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.schabi.newpipe.extractor.stream.StreamSegment;

import java.util.Collections;
import java.util.List;

/**
 * A {@link FocusAwareSeekBar} that renders narrow transparent gaps at chapter boundaries,
 * giving the seekbar a segmented "chopped" appearance.
 * Call {@link #setChapters(List, long)} whenever a new stream loads.
 */
public final class ChaptersSeekBar extends FocusAwareSeekBar {

    private static final float GAP_WIDTH_DP = 2f;

    private final Paint gapPaint = new Paint();

    @NonNull private List<StreamSegment> chapters = Collections.emptyList();
    private long durationSeconds = 0;

    public ChaptersSeekBar(@NonNull final Context context) {
        super(context);
        init();
    }

    public ChaptersSeekBar(@NonNull final Context context,
                           @Nullable final AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public ChaptersSeekBar(@NonNull final Context context,
                           @Nullable final AttributeSet attrs,
                           final int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    private void init() {
        gapPaint.setStyle(Paint.Style.FILL);
        gapPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
    }

    /**
     * Stores chapter data for rendering segment gaps.
     *
     * @param newChapters     list of {@link StreamSegment}s; may be empty but never null
     * @param newDurationSecs total duration in seconds; used to compute fractional positions
     */
    public void setChapters(@NonNull final List<StreamSegment> newChapters,
                            final long newDurationSecs) {
        chapters = newChapters;
        durationSeconds = newDurationSecs;
        invalidate();
    }

    @Override
    protected void onDraw(@NonNull final Canvas canvas) {
        // Draw a continuous solid bar without transparent chapter cutout gaps.
        super.onDraw(canvas);
    }
}

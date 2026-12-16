package org.schabi.newpipe.views;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Draws YouTube-style multi-depth curved tree connector lines on the left side of inline comment
 * replies and reply-toggle rows.
 */
public class CommentTreeConnectorView extends View {
    public static final int MODE_BRANCH_MIDDLE = 0;
    public static final int MODE_BRANCH_LAST = 1;
    public static final float COLUMN_STEP_DP = 30f;
    public static final float FIRST_TRUNK_OFFSET_DP = 14f;
    public static final float FIRST_COLUMN_WIDTH_DP = 28f;

    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path branchPath = new Path();

    private int depth = 1;
    private boolean[] continueStemsBelow = new boolean[]{true};
    private float firstTrunkCenterX;
    private float columnStepPx;
    private float branchY;
    private float curveRadius;

    public CommentTreeConnectorView(final Context context) {
        this(context, null);
    }

    public CommentTreeConnectorView(final Context context, @Nullable final AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public CommentTreeConnectorView(final Context context, @Nullable final AttributeSet attrs,
                                    final int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init(context);
    }

    private void init(@NonNull final Context context) {
        final float strokePx = dp(context, 1.25f);
        firstTrunkCenterX = dp(context, FIRST_TRUNK_OFFSET_DP);
        columnStepPx = dp(context, COLUMN_STEP_DP);
        branchY = dp(context, 19f);
        curveRadius = dp(context, 9f);

        int resolvedColor = 0x55888888;
        final TypedValue tv = new TypedValue();
        if (context.getTheme().resolveAttribute(android.R.attr.textColorSecondary, tv, true)) {
            final int c = tv.resourceId != 0
                    ? context.getColor(tv.resourceId)
                    : tv.data;
            resolvedColor = (0x55 << 24) | (c & 0x00FFFFFF);
        }

        linePaint.setColor(resolvedColor);
        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeWidth(strokePx);
        linePaint.setStrokeCap(Paint.Cap.ROUND);
        linePaint.setStrokeJoin(Paint.Join.ROUND);
    }

    private static float dp(@NonNull final Context context, final float value) {
        return value * context.getResources().getDisplayMetrics().density;
    }

    public void setMode(final int mode) {
        setTreeConfig(1, mode == MODE_BRANCH_MIDDLE
                ? new boolean[]{true}
                : new boolean[]{false});
    }

    public void setBranchYDp(final float dpValue) {
        this.branchY = dp(getContext(), dpValue);
        invalidate();
    }

    /**
     * Configures multi-level tree connectors.
     *
     * @param replyDepth 1-based depth (1..3) of this row.
     * @param activeBelow length >= replyDepth; index k is true if trunk k should continue
     *                    vertically below this row to later siblings/toggles.
     */
    public void setTreeConfig(final int replyDepth, @NonNull final boolean[] activeBelow) {
        this.depth = Math.max(1, Math.min(replyDepth, 3));
        this.continueStemsBelow = new boolean[this.depth];
        System.arraycopy(activeBelow, 0, this.continueStemsBelow, 0,
                Math.min(activeBelow.length, this.depth));

        final int desiredWidthPx = Math.round(
                dp(getContext(), FIRST_COLUMN_WIDTH_DP + (this.depth - 1) * COLUMN_STEP_DP));
        final ViewGroup.LayoutParams lp = getLayoutParams();
        if (lp != null && lp.width != desiredWidthPx) {
            lp.width = desiredWidthPx;
            setLayoutParams(lp);
        }
        invalidate();
    }

    @Override
    protected void onDraw(@NonNull final Canvas canvas) {
        super.onDraw(canvas);
        final float w = getWidth();
        final float h = getHeight();
        if (w <= 0f || h <= 0f) {
            return;
        }

        final int branchColumn = depth - 1;
        for (int col = 0; col < branchColumn; col++) {
            final float stemX = firstTrunkCenterX + col * columnStepPx;
            if (col < continueStemsBelow.length && continueStemsBelow[col]) {
                canvas.drawLine(stemX, 0f, stemX, h, linePaint);
            }
        }

        final float branchStemX = firstTrunkCenterX + branchColumn * columnStepPx;
        final float targetY = Math.min(branchY, h * 0.55f);
        final float r = Math.min(curveRadius, Math.min(w - branchStemX, targetY));

        // Vertical trunk for this branch column
        final boolean drawBelow = branchColumn < continueStemsBelow.length
                && continueStemsBelow[branchColumn];
        final float verticalEnd = drawBelow ? h : Math.max(0f, targetY - r);
        if (verticalEnd > 0f) {
            canvas.drawLine(branchStemX, 0f, branchStemX, verticalEnd, linePaint);
        }

        // Smooth curved L-branch pointing into the avatar
        branchPath.reset();
        branchPath.moveTo(branchStemX, Math.max(0f, targetY - r));
        branchPath.quadTo(branchStemX, targetY, branchStemX + r, targetY);
        branchPath.lineTo(w, targetY);
        canvas.drawPath(branchPath, linePaint);
    }
}

package org.schabi.newpipe.views;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.material.color.MaterialColors;

public class CommentTreeConnectorView extends View {

    public static final int MODE_BRANCH_MIDDLE = 0;
    public static final int MODE_BRANCH_LAST = 1;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private int mode = MODE_BRANCH_LAST;
    private float branchYDp = 16f;
    private float stemXFraction = 0.5f;

    public CommentTreeConnectorView(@NonNull final Context context) {
        super(context);
        init(context);
    }

    public CommentTreeConnectorView(@NonNull final Context context,
                                    @Nullable final AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    public CommentTreeConnectorView(@NonNull final Context context,
                                    @Nullable final AttributeSet attrs,
                                    final int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init(context);
    }

    private void init(@NonNull final Context context) {
        final int baseColor = MaterialColors.getColor(
                context, android.R.attr.textColorSecondary, 0xFF777777);
        final int lineColor = (baseColor & 0x00FFFFFF) | 0x55000000;
        paint.setColor(lineColor);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dpToPx(1.25f));
        paint.setStrokeCap(Paint.Cap.ROUND);
    }

    public void setMode(final int mode) {
        if (this.mode != mode) {
            this.mode = mode;
            invalidate();
        }
    }

    public void setBranchYDp(final float branchYDp) {
        this.branchYDp = branchYDp;
        invalidate();
    }

    public void setStemXFraction(final float stemXFraction) {
        this.stemXFraction = stemXFraction;
        invalidate();
    }

    private float dpToPx(final float dp) {
        return TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, dp, getResources().getDisplayMetrics());
    }

    @Override
    protected void onDraw(@NonNull final Canvas canvas) {
        super.onDraw(canvas);
        final float w = getWidth();
        final float h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }

        final float stemX = w * stemXFraction;
        final float branchY = Math.min(h - dpToPx(2f), dpToPx(branchYDp));
        final float radius = Math.min(dpToPx(10f), Math.max(dpToPx(4f), (w - stemX) * 0.7f));

        path.reset();
        // Vertical stem from top
        path.moveTo(stemX, 0f);
        if (mode == MODE_BRANCH_MIDDLE) {
            path.lineTo(stemX, h);
            path.moveTo(stemX, Math.max(0f, branchY - radius));
        } else {
            path.lineTo(stemX, Math.max(0f, branchY - radius));
        }
        // Smooth rounded L-bend to the right
        path.quadTo(stemX, branchY, Math.min(w, stemX + radius), branchY);
        if (stemX + radius < w) {
            path.lineTo(w, branchY);
        }

        canvas.drawPath(path, paint);
    }
}

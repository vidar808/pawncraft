package org.petero.droidfish;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.LinearLayout;

/** Keep the live title above the replay actions when they cannot share a row. */
public final class ReplayHeader extends LinearLayout {
    public ReplayHeader(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        // Use the actual panel width, including in landscape and split-screen.
        int natural = getPaddingLeft() + getPaddingRight();
        int free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED);
        for (int i = 0; i < getChildCount(); i++) {
            getChildAt(i).measure(free, free);
            natural += getChildAt(i).getMeasuredWidth();
        }
        boolean stack = MeasureSpec.getMode(widthSpec) != MeasureSpec.UNSPECIFIED
                && natural > MeasureSpec.getSize(widthSpec);
        setOrientation(stack ? VERTICAL : HORIZONTAL);
        super.onMeasure(widthSpec, heightSpec);
    }
}

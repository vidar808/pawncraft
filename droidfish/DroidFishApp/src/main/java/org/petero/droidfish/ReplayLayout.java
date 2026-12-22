package org.petero.droidfish;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.LinearLayout;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;

/** Keep the same board and history when an open replay changes shape. */
public final class ReplayLayout extends LinearLayout {
    public ReplayLayout(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        // The activity handles rotation itself. The dialog is not re-inflated.
        boolean wide = MeasureSpec.getSize(widthSpec) > MeasureSpec.getSize(heightSpec);
        int orientation = wide ? HORIZONTAL : VERTICAL;
        if (getOrientation() != orientation) {
            setOrientation(orientation);
            // Keep both panes weighted equally along the new axis.
            for (int i = 0; i < getChildCount(); i++) {
                LayoutParams pane = (LayoutParams) getChildAt(i).getLayoutParams();
                pane.width = wide ? 0 : MATCH_PARENT;
                pane.height = wide ? MATCH_PARENT : 0;
            }
        }
        super.onMeasure(widthSpec, heightSpec);
    }
}

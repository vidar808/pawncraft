package org.petero.droidfish;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;
import android.widget.ListView;

import androidx.core.view.OneShotPreDrawListener;

/** Keep explicit replay navigation visible without selecting moves during browsing. */
public final class ReplayHistory extends ListView {
    public ReplayHistory(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    void showMove(int index) {
        setItemChecked(index, true);
        setSelectionFromTop(index, 0);
        // Rebinding the expanded note can restore the list's old scroll position.
        // Check once after layout, when the chosen row has its actual height.
        revealAfterLayout(index);
    }

    private void revealAfterLayout(int index) {
        OneShotPreDrawListener.add(this, () -> {
            if (index == getCheckedItemPosition() && !moveVisible(index, getHeight()))
                setSelectionFromTop(index, 0);
        });
    }

    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        int index = getCheckedItemPosition();
        // A player may have scrolled away to read a long note or another move.
        boolean follow = index != INVALID_POSITION && moveVisible(index, oldh);
        super.onSizeChanged(w, h, oldw, oldh);
        if (follow) revealAfterLayout(index);
    }

    private boolean moveVisible(int index, int height) {
        View row = getChildAt(index - getFirstVisiblePosition());
        if (row == null) return false;
        View line = row.findViewById(R.id.replay_line);
        return row.getTop() + line.getTop() >= getListPaddingTop()
                && row.getTop() + line.getBottom() <= height - getListPaddingBottom();
    }
}

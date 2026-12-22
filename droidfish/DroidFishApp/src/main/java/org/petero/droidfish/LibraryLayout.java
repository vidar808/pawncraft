package org.petero.droidfish;

import android.content.Context;
import android.content.res.Configuration;
import android.util.AttributeSet;
import android.view.Window;
import android.widget.LinearLayout;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

/** Keep the editor, list and their focus when the open library rotates. */
public final class LibraryLayout extends LinearLayout {
    private Window window;

    public LibraryLayout(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    void sizeForWindow(Window window) {
        this.window = window;
        arrange(getResources().getConfiguration());
    }

    @Override protected void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        arrange(config);
    }

    void arrange(Configuration config) {
        boolean landscape = config.orientation == Configuration.ORIENTATION_LANDSCAPE;
        boolean split = landscape && config.screenWidthDp >= 480 && config.screenHeightDp <= 400;
        boolean singleRow = landscape && !split && config.screenWidthDp >= 540;
        if (window != null) window.setLayout(landscape ? MATCH_PARENT : WRAP_CONTENT, WRAP_CONTENT);

        // The activity handles rotation without reinflating the dialog. Discard the height
        // reserved for filtering in the previous orientation, not the query or list.
        setMinimumHeight(0);
        setOrientation(split ? HORIZONTAL : VERTICAL);
        LayoutParams controls = split ? new LayoutParams(0, WRAP_CONTENT, 45)
                : new LayoutParams(MATCH_PARENT, WRAP_CONTENT);
        if (split) controls.setMarginEnd(getPaddingEnd() / 2);
        findViewById(R.id.library_controls).setLayoutParams(controls);
        findViewById(R.id.library_games).setLayoutParams(split
                ? new LayoutParams(0, WRAP_CONTENT, 55) : new LayoutParams(MATCH_PARENT, 0, 1));

        LinearLayout header = findViewById(R.id.library_header);
        header.setOrientation(singleRow ? HORIZONTAL : VERTICAL);
        for (int i = 0; i < header.getChildCount(); i++)
            header.getChildAt(i).setLayoutParams(singleRow
                    ? new LayoutParams(0, WRAP_CONTENT, 1) : new LayoutParams(MATCH_PARENT, WRAP_CONTENT));
        LinearLayout editor = findViewById(R.id.library_search_row);
        editor.setOrientation(split ? VERTICAL : HORIZONTAL);
        findViewById(R.id.library_search).setLayoutParams(split
                ? new LayoutParams(MATCH_PARENT, WRAP_CONTENT) : new LayoutParams(0, WRAP_CONTENT, 1));
    }
}

package org.petero.droidfish;

import android.content.Context;
import android.util.AttributeSet;
import android.view.KeyEvent;

import androidx.appcompat.widget.AppCompatEditText;

/** Give the library's Tab order first chance while the search editor has focus. */
public final class LibrarySearch extends AppCompatEditText {
    OnKeyListener tabListener;

    public LibrarySearch(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    @Override public boolean onKeyPreIme(int key, KeyEvent event) {
        if (key == KeyEvent.KEYCODE_TAB && tabListener != null && tabListener.onKey(this, key, event))
            return true;
        return super.onKeyPreIme(key, event);
    }
}

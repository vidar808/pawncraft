package org.petero.droidfish;

import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.res.Resources;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewTreeObserver;

import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.test.espresso.ViewAssertion;

import org.hamcrest.Matcher;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.hasFocus;
import static androidx.test.espresso.matcher.ViewMatchers.isCompletelyDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/** Observe keyboard navigation in one library dialog without replaying input. */
final class LibraryInput {
    private final Instrumentation instrumentation;
    private final UiAutomation automation;

    LibraryInput(Instrumentation instrumentation, UiAutomation automation) {
        this.instrumentation = instrumentation;
        this.automation = automation;
    }

    private static String focusName(View focus) {
        if (focus == null) return "none";
        try {
            return focus.getResources().getResourceEntryName(focus.getId());
        } catch (Resources.NotFoundException e) {
            // An unnamed layout can take focus when a tap misses the editor.
            return focus.getClass().getSimpleName();
        }
    }

    // Called on the UI thread. Retain the original view even when the window
    // has lost focus and Espresso would no longer select that root.
    void record(String phase, View view) {
        View root = view.getRootView();
        WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(root);
        Bundle evidence = new Bundle();
        evidence.putString("libraryFocus", SystemClock.uptimeMillis() + " " + phase +
                " target=" + focusName(view) +
                " focus=" + focusName(root.findFocus()) + " window=" + root.hasWindowFocus() +
                " attached=" + root.isAttachedToWindow() + " touch=" + root.isInTouchMode() +
                " ime=" + (insets == null ? "unknown" : insets.isVisible(WindowInsetsCompat.Type.ime())));
        instrumentation.sendStatus(2, evidence);
    }

    ViewAssertion traceFocus(String phase, Matcher<View> expected) {
        return (view, error) -> {
            if (error != null) throw error;
            record(phase, view);
            matches(expected).check(view, null);
        };
    }

    private View lastTabStop;

    void tapSearch() throws TimeoutException {
        // Let the dialog settle before aiming at the editor.
        automation.waitForIdle(250, 5000);
        onView(withId(R.id.library_search)).inRoot(TestWindows.focusedDialog())
                .check(traceFocus("before tap", isCompletelyDisplayed()))
                .perform(click())
                .check((view, error) -> {
                    traceFocus("after tap", hasFocus()).check(view, error);
                    lastTabStop = view;
                });
    }

    private void sendTab(boolean reverse) {
        long now = SystemClock.uptimeMillis();
        // Send the full Shift chord when leaving an editor with an active input method.
        int shift = reverse ? KeyEvent.META_SHIFT_ON | KeyEvent.META_SHIFT_LEFT_ON : 0;
        if (reverse) instrumentation.sendKeySync(new KeyEvent(now, now, KeyEvent.ACTION_DOWN,
                KeyEvent.KEYCODE_SHIFT_LEFT, 0, shift));
        try {
            for (int action : new int[]{KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP})
                instrumentation.sendKeySync(new KeyEvent(now, SystemClock.uptimeMillis(), action,
                        KeyEvent.KEYCODE_TAB, 0, shift));
        } finally {
            if (reverse) instrumentation.sendKeySync(new KeyEvent(now, SystemClock.uptimeMillis(),
                    KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SHIFT_LEFT, 0));
        }
    }

    // An idle main queue can precede the IME returning Tab to the dialog.
    // Observe the transition and the settled window without repeating the key.
    void tabTo(int id, boolean reverse) throws InterruptedException {
        View source = lastTabStop;
        CountDownLatch moved = new CountDownLatch(1);
        View[] first = new View[1];
        ViewTreeObserver.OnGlobalFocusChangeListener listener = (old, next) -> {
            if (next == null || next == source) return;
            if (first[0] == null) first[0] = next;
            if (next.getId() == id) moved.countDown();
        };
        boolean[] ready = new boolean[1];
        instrumentation.runOnMainSync(() -> {
            record("before Tab", source);
            ready[0] = source.hasWindowFocus() && source.hasFocus();
            if (ready[0]) source.getViewTreeObserver().addOnGlobalFocusChangeListener(listener);
        });
        assertTrue("Lost focus before Tab from " + focusName(source), ready[0]);
        long start = SystemClock.uptimeMillis();
        boolean observed;
        try {
            sendTab(reverse);
            observed = moved.await(2, TimeUnit.SECONDS);
        } finally {
            instrumentation.runOnMainSync(() -> {
                source.getViewTreeObserver().removeOnGlobalFocusChangeListener(listener);
                record("after Tab elapsedMs=" + (SystemClock.uptimeMillis() - start), source);
            });
        }
        String phase = (reverse ? "Shift+Tab" : "Tab") + " from=" + focusName(source)
                + " first=" + focusName(first[0]) + " elapsedMs=" + (SystemClock.uptimeMillis() - start);
        TestWindows.retry(() -> onView(withId(id)).inRoot(TestWindows.focusedDialog())
                .check((view, error) -> {
                    traceFocus(phase, hasFocus()).check(view, error);
                    assertTrue(phase, observed);
                    // GameLibrary.tabOrder selects the header row before it focuses
                    // Stats at pre-draw. ListView can first focus its Select button.
                    boolean headerRestore = source.getId() == R.id.library_games
                            && id == R.id.library_stats && first[0].getId() == R.id.library_select;
                    if (!headerRestore) assertSame(phase, view, first[0]);
                    lastTabStop = view;
                }));
    }
}

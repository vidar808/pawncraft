/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.petero.droidfish.view;

import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityEvent;

import androidx.core.view.AccessibilityDelegateCompat;
import androidx.core.view.OneShotPreDrawListener;
import androidx.core.view.ViewCompat;

import org.petero.droidfish.R;

/** One handoff to a virtual cell or move in a replacement board layout. */
final class ExplorationRestore<T> implements Runnable {
    interface Action<T> { void restore(T target); }

    // Some services pick a default target (often a clock) after window focus
    // returns. Wait for that event, with a fallback for services that do not.
    private static final int QUIET_MS = 150;
    private static final int FALLBACK_MS = 450;
    private static final int EXPIRY_MS = 2000;
    // The UI thread may be busy rebuilding the layout for several seconds.
    // Time without a focused window is separate from the service's response.
    private static final int WINDOW_RETURN_MS = 8000;

    private final View host;
    private final Action<T> action;
    private final Runnable expire = this::cancel;
    private View content;
    private InitialFocusListener listener;
    private OneShotPreDrawListener firstFrame;
    private T pending;
    // A replacement view can initially inherit focus from the outgoing window.
    // Its fallback is provisional until a late focus loss, new input or expiry.
    private enum Stage { REDRAW, INITIAL, RESTORING, PROVISIONAL, FINAL }
    private Stage stage;

    ExplorationRestore(View host, Action<T> action) {
        this.host = host;
        this.action = action;
    }

    T pending() { return stage == Stage.PROVISIONAL ? null : pending; }

    void schedule(T target, boolean rotating) {
        cancel();
        pending = target;
        stage = rotating ? Stage.INITIAL : Stage.REDRAW;
        if (rotating) {
            if (!observeInitialFocus()) {
                cancel();
                return;
            }
            // A replacement can inherit window focus while it still has zero
            // bounds. Start the service response interval only once the new
            // tree can expose its cells, even on a slow main thread.
            if (!host.isLaidOut() || host.isLayoutRequested()) {
                firstFrame = OneShotPreDrawListener.add(host, () -> {
                    firstFrame = null;
                    windowFocusChanged(host.hasWindowFocus());
                });
            }
            windowFocusChanged(host.hasWindowFocus());
        } else {
            host.postDelayed(this, 0);
        }
    }

    private static final class InitialFocusListener extends AccessibilityDelegateCompat {
        private final ExplorationRestore<?> owner;

        InitialFocusListener(ExplorationRestore<?> owner) {
            this.owner = owner;
        }

        @Override public boolean onRequestSendAccessibilityEvent(ViewGroup parent, View child,
                                                                  AccessibilityEvent event) {
            boolean accepted = super.onRequestSendAccessibilityEvent(parent, child, event);
            if (accepted && event.getEventType() == AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED)
                owner.focusAssigned(owner.isInitialTarget(parent));
            return accepted;
        }
    }

    private boolean observeInitialFocus() {
        View main = host.getRootView().findViewById(R.id.main);
        if (main == null) return true;
        AccessibilityDelegateCompat current = ViewCompat.getAccessibilityDelegate(main);
        // A second rotation can capture the automatic first cell as well as
        // the pending variation. The two views share a single handoff.
        if (current instanceof InitialFocusListener)
            ((InitialFocusListener)current).owner.cancel();
        else if (current != null)
            return false;
        content = main;
        listener = new InitialFocusListener(this);
        ViewCompat.setAccessibilityDelegate(main, listener);
        return true;
    }

    // During layout the service can visit the first square and then the
    // clock that opened a menu. Leave any other new target alone.
    private boolean isInitialTarget(View main) {
        AccessibleChessBoard board = host instanceof AccessibleChessBoard ?
                (AccessibleChessBoard)host : main.findViewById(R.id.chessboard);
        if (board != null && board.firstCellFocused()) return true;
        View white = main.findViewById(R.id.white_clock);
        View black = main.findViewById(R.id.black_clock);
        return (white != null && white.isAccessibilityFocused()) ||
                (black != null && black.isAccessibilityFocused());
    }

    void focusAssigned(boolean initial) {
        // The provider sends its own focus event synchronously during restore.
        if (pending == null) return;
        if (stage == Stage.RESTORING) {
            stage = Stage.PROVISIONAL;
            return;
        }
        if (!initial || stage == Stage.PROVISIONAL) {
            cancel();
        } else if (firstFrame == null && host.hasWindowFocus()) {
            host.removeCallbacks(this);
            host.postDelayed(this, QUIET_MS);
        }
    }

    void windowFocusChanged(boolean focused) {
        if (pending == null) return;
        if (stage == Stage.REDRAW) {
            cancel();
            return;
        }
        if (!focused) stage = Stage.FINAL;
        if (stage == Stage.PROVISIONAL) return;
        host.removeCallbacks(this);
        host.removeCallbacks(expire);
        boolean ready = focused && firstFrame == null;
        host.postDelayed(expire, ready ? EXPIRY_MS : WINDOW_RETURN_MS);
        if (ready) host.postDelayed(this, FALLBACK_MS);
    }

    void cancel() {
        if (pending == null) return;
        pending = null;
        if (firstFrame != null) {
            firstFrame.removeListener();
            firstFrame = null;
        }
        if (content != null && ViewCompat.getAccessibilityDelegate(content) == listener)
            content.setAccessibilityDelegate(null);
        content = null;
        listener = null;
        host.removeCallbacks(this);
        host.removeCallbacks(expire);
    }

    @Override public void run() {
        if (content != null && ViewCompat.getAccessibilityDelegate(content) != listener) {
            cancel();
            return;
        }
        T target = pending;
        if (target == null || !host.isShown() || !host.hasWindowFocus()) {
            cancel();
            return;
        }
        if (stage == Stage.INITIAL) {
            // Keep only the existing expiry and listener. A real loss/return
            // may clear this focus and will schedule one final handoff.
            stage = Stage.RESTORING;
            action.restore(target);
            // A no-op or rejected action produced no focus to recover.
            if (stage == Stage.RESTORING) cancel();
        } else {
            cancel();
            action.restore(target);
        }
    }
}

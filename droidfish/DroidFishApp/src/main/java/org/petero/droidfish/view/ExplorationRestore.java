/* SPDX-License-Identifier: GPL-3.0-or-later */
package org.petero.droidfish.view;

import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityEvent;

import androidx.core.view.AccessibilityDelegateCompat;
import androidx.core.view.ViewCompat;

import org.petero.droidfish.R;

/** One handoff to a virtual cell or move in a replacement board layout. */
final class ExplorationRestore<T> implements Runnable {
    interface Action<T> { void restore(T target); }

    // Some services pick a default target (often a clock) after window focus
    // returns. Wait for that event, with a fallback for services that do not.
    private static final int QUIET_MS = 150;
    private static final int FALLBACK_MS = 650;
    private static final int EXPIRY_MS = 2000;

    private final View host;
    private final Action<T> action;
    private final Runnable expire = this::cancel;
    private View content;
    private AccessibilityDelegateCompat listener;
    private T pending;
    private boolean rotation;

    ExplorationRestore(View host, Action<T> action) {
        this.host = host;
        this.action = action;
    }

    T pending() { return pending; }

    void schedule(T target, boolean rotating) {
        cancel();
        pending = target;
        rotation = rotating;
        if (rotating) {
            observeInitialFocus();
            host.postDelayed(expire, EXPIRY_MS);
            if (host.hasWindowFocus()) host.postDelayed(this, FALLBACK_MS);
        } else {
            host.postDelayed(this, 0);
        }
    }

    private void observeInitialFocus() {
        View main = host.getRootView().findViewById(R.id.main);
        if (main == null || ViewCompat.hasAccessibilityDelegate(main)) return;
        content = main;
        listener = new AccessibilityDelegateCompat() {
            @Override public boolean onRequestSendAccessibilityEvent(ViewGroup parent, View child,
                                                                      AccessibilityEvent event) {
                boolean accepted = super.onRequestSendAccessibilityEvent(parent, child, event);
                if (accepted && event.getEventType() == AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED)
                    focusAssigned(isInitialTarget(parent));
                return accepted;
            }
        };
        ViewCompat.setAccessibilityDelegate(main, listener);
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
        if (pending == null) return;
        if (!initial) {
            cancel();
        } else if (host.hasWindowFocus()) {
            host.removeCallbacks(this);
            host.postDelayed(this, QUIET_MS);
        }
    }

    void windowFocusChanged(boolean focused) {
        if (pending == null) return;
        if (!rotation) {
            cancel();
            return;
        }
        host.removeCallbacks(this);
        if (focused) host.postDelayed(this, FALLBACK_MS);
    }

    void cancel() {
        if (pending == null) return;
        pending = null;
        if (content != null && ViewCompat.getAccessibilityDelegate(content) == listener)
            content.setAccessibilityDelegate(null);
        content = null;
        listener = null;
        host.removeCallbacks(this);
        host.removeCallbacks(expire);
    }

    @Override public void run() {
        T target = pending;
        cancel();
        if (target != null && host.isShown() && host.hasWindowFocus())
            action.restore(target);
    }
}

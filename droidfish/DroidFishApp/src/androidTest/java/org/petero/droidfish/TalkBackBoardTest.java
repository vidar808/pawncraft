package org.petero.droidfish;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.View;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;

import androidx.drawerlayout.widget.DrawerLayout;

import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.Assume;
import org.junit.Test;
import org.petero.droidfish.activities.EditBoard;
import org.petero.droidfish.activities.util.ChessBoardEdit;
import org.petero.droidfish.gamelogic.Piece;
import org.petero.droidfish.gamelogic.TextIO;
import org.petero.droidfish.view.AccessibleChessBoard;
import org.petero.droidfish.view.ChessBoard;
import org.petero.droidfish.view.MoveListView;

import static org.junit.Assert.*;

/** Opt-in actual-service acceptance: touch exploration + double tap, not provider clicks. */
public class TalkBackBoardTest extends BoardTestFixture {
    private static final String SERVICE =
            "com.google.android.marvin.talkback/com.google.android.marvin.talkback.TalkBackService";

    @Test public void talkBackCanPlayInBothOrientations() throws Exception {
        withTalkBack(() -> {
            for (boolean flipped : new boolean[]{false, true}) {
                main(() -> reset(flipped));
                instrumentation.waitForIdleSync();
                exploreAndDoubleTap(board, sq("e2"), "e2,");
                main(() -> assertEquals(sq("e2"), board.selectedSquare));
                if (!flipped) rotatePlayBoard();
                exploreAndDoubleTap(board, sq("e4"), "e4,");
                main(() -> {
                    assertEquals(Piece.EMPTY, board.pos.getPiece(sq("e2")));
                    assertEquals(Piece.WPAWN, board.pos.getPiece(sq("e4")));
                });
            }
            checkGameActions();
            editWithTalkBack();
            navigateHistory();
            openSelectedMoveEditor();
            android.util.Log.i("TalkBackBoardTest", "Actual TalkBack exploration/double-tap moves passed in both orientations");
        });
    }

    @Test public void talkBackCanReachHomeRankAndRetry() throws Exception {
        withTalkBack(() -> {
            if (activity.getResources().getConfiguration().orientation == Configuration.ORIENTATION_PORTRAIT)
                rotateActivity();
            exploreAndRetry();
            rotateActivity();
            exploreAndRetry();
        });
    }

    private void exploreAndRetry() {
        main(() -> {
            GameSaveQueue saves = new androidx.lifecycle.ViewModelProvider(activity).get(GameViewModel.class).saves;
            // A null snapshot fails before either storage location is touched.
            saves.save(new GameStateStore(preferences, new ObjectCache(activity),
                    new java.io.File(activity.getCacheDir(), "unused")), null);
        });
        awaitRetry(true);
        // The warning can relayout the board after the window has settled.
        // Read b1 from the new layout before sending the single exploration.
        awaitAccessibilityIdle();
        int window = windowId(board);
        explore(window, cellBounds(board, sq("b1")), "b1,");
        Rect bounds = new Rect();
        String[] label = new String[1];
        main(() -> {
            View retry = activity.findViewById(com.google.android.material.R.id.snackbar_action);
            AccessibilityNodeInfo node = retry.createAccessibilityNodeInfo();
            node.getBoundsInScreen(bounds);
            label[0] = node.getText().toString();
            node.recycle();
        });
        explore(window, bounds, label[0]);
        activate(bounds, label[0]);
        awaitRetry(false);
        trace("TalkBack activated Retry in orientation " + activity.getResources().getConfiguration().orientation);
    }

    private void awaitRetry(boolean visible) {
        long deadline = SystemClock.uptimeMillis() + 5000;
        boolean[] ready = new boolean[1];
        do {
            main(() -> {
                View action = activity.findViewById(com.google.android.material.R.id.snackbar_action);
                ready[0] = visible ? action != null && action.isShown() && action.getHeight() > 0
                        : action == null;
            });
            if (ready[0]) return;
            SystemClock.sleep(50);
        } while (SystemClock.uptimeMillis() < deadline);
        fail("Expected Retry visibility " + visible);
    }

    @Test public void talkBackKeepsDestinationSeparateFromSelection() throws Exception {
        withTalkBack(() -> {
            main(() -> {
                reset(true);
                board.highlightLastMove = false;
            });
            instrumentation.waitForIdleSync();
            exploreAndDoubleTap(board, sq("e2"), "e2,");
            explore(windowId(board), cellBounds(board, sq("e4")), "e4,");
            main(() -> assertEquals(sq("e2"), board.selectedSquare));
            rotateActivity();
            main(() -> {
                assertTrue(board.flipped);
                assertFalse(board.highlightLastMove);
                assertTrue(board.userSelectedSquare);
                assertEquals(sq("e2"), board.selectedSquare);
            });
            int window = windowId(board);
            Rect bounds = cellBounds(board, sq("e4"));
            awaitRestoredSquare(window, bounds, "e4,");
            main(() -> assertEquals(sq("e4"), board.accessibilityFocus()));
            // Activate the retained destination without exploring it again.
            doubleTapAndWait(window, bounds, "e4,");
            main(() -> {
                assertEquals(Piece.EMPTY, board.pos.getPiece(sq("e2")));
                assertEquals(Piece.WPAWN, board.pos.getPiece(sq("e4")));
            });
            trace("Flipped board kept e2 selected and activated e4 after rotation");
        });
    }

    @Test public void talkBackKeepsVariationAfterClockMenuAndRotation() throws Exception {
        withTalkBack(() -> {
            main(() -> reset(false));
            rotateActivity();
            checkGameActions();
            navigateHistory();
        });
    }

    @Test public void lateWindowTransitionKeepsExploredVariation() throws Exception {
        withTalkBack(() -> {
            String label = exploreVariation();
            main(this::rebuildBoard);
            instrumentation.waitForIdleSync();
            Rect bounds = moveBounds(label);
            awaitExploration(windowId(board), bounds, label);
            // The old window can still report focus when the new views attach.
            // Deliver its loss and return only after the first restore, then
            // simulate TalkBack picking the first cell in the returning window.
            main(() -> {
                MoveListView moves = activity.findViewById(R.id.moveList);
                moves.onWindowFocusChanged(false);
                moves.onWindowFocusChanged(true);
                assertTrue(board.getAccessibilityNodeProvider().performAction(sq("a8"),
                        AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
                assertEquals(sq("a8"), board.accessibilityFocus());
            });
            // Let the service consume the injected event before querying its focus.
            awaitAccessibilityIdle();
            awaitExploration(windowId(board), bounds, label);
            main(() -> assertEquals(Piece.BPAWN, board.pos.getPiece(sq("e5"))));
            doubleTapAndWait(windowId(board), bounds, label);
            main(() -> assertEquals(Piece.BPAWN, board.pos.getPiece(sq("c6"))));
        });
    }

    @Test public void newerSquareWinsDuringConsecutiveRebuilds() throws Exception {
        withTalkBack(() -> {
            exploreVariation();
            // Place two accessibility focus actions inside the same main-thread
            // turn. This reproduces the race without relying on rotation speed.
            main(() -> {
                rebuildBoard();
                assertTrue(board.getAccessibilityNodeProvider().performAction(sq("a8"),
                        AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
                rebuildBoard();
                assertTrue(board.getAccessibilityNodeProvider().performAction(sq("e4"),
                        AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null));
                assertEquals(sq("e4"), board.accessibilityFocus());
            });
            instrumentation.waitForIdleSync();
            // Inspect the settled target after the fallback could have fired.
            SystemClock.sleep(1000);
            awaitExploration(windowId(board), cellBounds(board, sq("e4")), "e4,");
            main(() -> assertEquals(Piece.BPAWN, board.pos.getPiece(sq("e5"))));
            trace("New e4 focus superseded pending c6 across two board rebuilds");
        });
    }

    @Test public void talkBackCanChooseOpeningBook() throws Exception {
        withTalkBack(() -> {
            openMenu(R.id.white_clock, Gravity.LEFT, R.string.board_main_menu, R.string.white);
            activateText(R.string.option_select_book, R.id.left_drawer);
            activateText(R.string.eco_book, 0);
            TestWindows.awaitFocus(instrumentation, activity);
            awaitWindow(board);
            awaitInitialFocus(windowId(board));
            assertEquals("eco:", preferences.getString("bookFile", ""));
            trace("TalkBack selected ECO openings and returned to the board");
        });
    }

    @Test public void talkBackCanExploreTheFixedHeaderResult() throws Exception {
        withTalkBack(() -> {
            main(() -> {
                try {
                    activity.ctrl.setFENOrPGN("1. f3 e5 2. g4 Qh4# 0-1", true);
                } catch (Exception e) {
                    throw new AssertionError(e);
                }
            });
            awaitWindow(board);
            openGameActions();
            awaitWindow(board);
            activateText(R.string.edit_game, R.id.right_drawer);
            activateText(R.string.edit_headers, 0);
            String label = activity.getString(R.string.header_black_wins) + ". " +
                    activity.getString(R.string.header_checkmate);
            exploreRow(label, 0, Row.FIXED_RESULT);
            trace("TalkBack focused the fixed result and checkmate explanation");
            instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
            awaitWindow(board);
        });
    }

    // Keep the transition evidence in am instrument output even when logcat wraps.
    private void trace(String message) {
        android.util.Log.i("BoardGesture", message);
        Bundle evidence = new Bundle();
        evidence.putString("boardGesture", SystemClock.uptimeMillis() + " " + message);
        instrumentation.sendStatus(2, evidence);
    }

    private void withTalkBack(Runnable check) throws Exception {
        Assume.assumeTrue("Run with -e talkback true on a disposable emulator with TalkBack installed",
                "true".equals(androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("talkback")));
        android.content.ContentResolver resolver = activity.getContentResolver();
        automation.adoptShellPermissionIdentity("android.permission.WRITE_SECURE_SETTINGS");
        // On a fresh device TalkBack's first start asks for notification permission;
        // that system dialog takes accessibility focus away from the board.
        try (android.os.ParcelFileDescriptor pfd = automation.executeShellCommand(
                "pm grant com.google.android.marvin.talkback android.permission.POST_NOTIFICATIONS");
             java.io.InputStream done = new android.os.ParcelFileDescriptor.AutoCloseInputStream(pfd)) {
            while (done.read() != -1) { }
        }
        String services = Settings.Secure.getString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        String enabled = Settings.Secure.getString(resolver, Settings.Secure.ACCESSIBILITY_ENABLED);
        String exploration = Settings.Secure.getString(resolver, Settings.Secure.TOUCH_EXPLORATION_ENABLED);
        try {
            Settings.Secure.putString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                    services == null || services.isEmpty() ? SERVICE : services + ":" + SERVICE);
            Settings.Secure.putInt(resolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1);
            AccessibilityManager manager = (AccessibilityManager)activity.getSystemService(Context.ACCESSIBILITY_SERVICE);
            long deadline = SystemClock.uptimeMillis() + 15000;
            boolean bound = false;
            while (SystemClock.uptimeMillis() < deadline) {
                for (AccessibilityServiceInfo info : manager.getEnabledAccessibilityServiceList(
                        AccessibilityServiceInfo.FEEDBACK_ALL_MASK))
                    bound |= info.getId().contains("com.google.android.marvin.talkback");
                if (bound && manager.isTouchExplorationEnabled()) break;
                SystemClock.sleep(100);
            }
            assertTrue("TalkBack service did not bind", bound);
            assertTrue("TalkBack did not enable touch exploration", manager.isTouchExplorationEnabled());
            awaitWindow(board);
            awaitInitialFocus(windowId(board));
            check.run();
        } finally {
            Settings.Secure.putString(resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, services);
            Settings.Secure.putString(resolver, Settings.Secure.ACCESSIBILITY_ENABLED, enabled);
            Settings.Secure.putString(resolver, Settings.Secure.TOUCH_EXPLORATION_ENABLED, exploration);
            automation.dropShellPermissionIdentity();
        }
    }

    private void rotateActivity() {
        board = rotate(activity, board);
    }

    private <T extends AccessibleChessBoard> T rotate(Activity owner, T old) {
        boolean portrait = owner.getResources().getConfiguration().orientation == Configuration.ORIENTATION_PORTRAIT;
        traceBoard("Before rotation", old);
        main(() -> owner.setRequestedOrientation(portrait ? ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                : ActivityInfo.SCREEN_ORIENTATION_PORTRAIT));
        long deadline = SystemClock.uptimeMillis() + 10000;
        while (old.isAttachedToWindow() && SystemClock.uptimeMillis() < deadline)
            SystemClock.sleep(50);
        instrumentation.waitForIdleSync();
        TestWindows.awaitFocus(instrumentation, owner);
        T replacement = owner.findViewById(old.getId());
        assertNotSame(old, replacement);
        traceBoard("Replacement", replacement);
        awaitRotatedWindow(replacement, portrait);
        traceBoard("Settled", replacement);
        return replacement;
    }

    private void traceBoard(String phase, AccessibleChessBoard target) {
        main(() -> trace(phase + " " + target.getClass().getSimpleName() + " " +
                target.getWidth() + "x" + target.getHeight() + " selected=" + target.selectedSquare +
                " explored=" + target.accessibilityFocus()));
    }

    // The first square can briefly have focus after the window stops resizing.
    // Observe the service's handoff without re-exploring or assigning focus.
    private void awaitRestoredSquare(int window, Rect bounds, String label) {
        long start = SystemClock.uptimeMillis();
        awaitExploration(window, bounds, label);
        trace("Rotated focus on " + label + " in " + window + " after " +
                (SystemClock.uptimeMillis() - start) + " ms");
    }

    private void rotatePlayBoard() {
        rotateActivity();
        awaitRestoredSquare(windowId(board), cellBounds(board, sq("e2")), "e2,");
        main(() -> {
            assertEquals(sq("e2"), board.accessibilityFocus());
            assertEquals(sq("e2"), board.selectedSquare);
        });
        trace("Rotation kept e2 selection and TalkBack focus");
    }

    private String exploreVariation() {
        main(() -> {
            try {
                activity.ctrl.setFENOrPGN("1. e4 e5 (1... c6 {Caro-Kann draft} 2. Nf3) 2. Nf3 *", true);
                activity.ctrl.gotoMove(2);
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        });
        awaitWindow(board);
        String label = "Start of variation, level 1, Move 1, Black, c6, Caro-Kann draft";
        explore(windowId(board), moveBounds(label), label);
        return label;
    }

    private void navigateHistory() {
        String label = exploreVariation();
        main(() -> assertEquals(Piece.BPAWN, board.pos.getPiece(sq("e5"))));
        rotateActivity();
        Rect bounds = moveBounds(label);
        awaitExploration(windowId(board), bounds, label);
        main(() -> {
            assertEquals(Piece.BPAWN, board.pos.getPiece(sq("e5")));
            assertEquals(Piece.EMPTY, board.pos.getPiece(sq("c6")));
        });
        doubleTapAndWait(windowId(board), bounds, label);
        main(() -> {
            assertEquals(Piece.BPAWN, board.pos.getPiece(sq("c6")));
            assertEquals(Piece.EMPTY, board.pos.getPiece(sq("e5")));
        });
        trace("TalkBack followed annotated c6 through rotation and activated it");
    }

    private Rect moveBounds(String label) {
        // Main-thread idle can precede publication of the replacement virtual
        // moves. Observe availability only. Focus and activation are checked
        // separately, without sending another gesture.
        int window = windowId(board);
        long start = SystemClock.uptimeMillis();
        int samples = 0;
        do {
            ++samples;
            AccessibilityNodeInfo root = automation.getRootInActiveWindow();
            if (root != null) {
                try {
                    if (root.getWindowId() == window &&
                            activity.getPackageName().equals(root.getPackageName())) {
                        Rect bounds = findMove(root, label);
                        if (bounds != null && !bounds.isEmpty()) {
                            trace("Visible move " + label + " in " + window + " after " +
                                    (SystemClock.uptimeMillis() - start) + " ms, samples=" + samples);
                            return bounds;
                        }
                    }
                } finally {
                    root.recycle();
                }
            }
            SystemClock.sleep(50);
        } while (SystemClock.uptimeMillis() - start < 4000);
        throw new AssertionError("Missing visible move " + label + " in window " + window);
    }

    private Rect findMove(AccessibilityNodeInfo node, String label) {
        if (label.equals(String.valueOf(node.getContentDescription())) &&
                node.isVisibleToUser() && node.isClickable()) {
            Rect bounds = new Rect();
            node.getBoundsInScreen(bounds);
            return bounds;
        }
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            Rect bounds = findMove(child, label);
            child.recycle();
            if (bounds != null) return bounds;
        }
        return null;
    }

    private void checkGameActions() {
        openGameActions();
        // An open drawer alone does not establish that TalkBack can enter it.
        exploreRow(activity.getString(R.string.edit_game), R.id.right_drawer, Row.READ);
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
        awaitWindow(board);
        DrawerLayout drawers = activity.findViewById(R.id.drawer_layout);
        main(() -> assertFalse(drawers.isDrawerVisible(android.view.Gravity.RIGHT)));
    }

    private void openGameActions() {
        openMenu(R.id.black_clock, Gravity.RIGHT, R.string.board_game_menu, R.string.black);
    }

    private void openMenu(int trigger, int side, int menu, int color) {
        View clock = activity.findViewById(trigger);
        Rect bounds = new Rect();
        main(() -> {
            AccessibilityNodeInfo node = clock.createAccessibilityNodeInfo();
            assertTrue(node.getContentDescription().toString().contains(activity.getString(menu)));
            node.getBoundsInScreen(bounds);
            node.recycle();
        });
        explore(windowId(board), bounds, activity.getString(color));
        activate(bounds, activity.getString(menu));
        DrawerLayout drawers = activity.findViewById(R.id.drawer_layout);
        long deadline = SystemClock.uptimeMillis() + 4000;
        boolean[] open = new boolean[1];
        do {
            main(() -> open[0] = drawers.isDrawerOpen(side));
            if (open[0]) break;
            SystemClock.sleep(50);
        } while (SystemClock.uptimeMillis() < deadline);
        assertTrue("Double tap must open " + activity.getString(menu), open[0]);
        trace("Opened " + activity.getString(menu) + " by double tap");
    }

    // The board and both drawers share a window. The drawer can be fully open
    // before TalkBack moves focus away from the clock that opened it.
    private boolean inDrawer(AccessibilityNodeInfo node, AccessibilityNodeInfo drawer) {
        if (drawer == null) return true;  // A separate dialog has its own window.
        AccessibilityNodeInfo parent = node.getParent();
        while (parent != null) {
            boolean match = drawer.equals(parent);
            AccessibilityNodeInfo next = match ? null : parent.getParent();
            parent.recycle();
            if (match) return true;
            parent = next;
        }
        return false;
    }

    private enum Row { READ, ACTIVATE, UNCHECKED_BOOK, FIXED_RESULT }

    private Rect rowBounds(AccessibilityNodeInfo root, AccessibilityNodeInfo drawer,
                           String label, Row kind, StringBuilder state) {
        AccessibilityNodeInfo focus = automation.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY);
        try {
            state.append(", focus ").append(focus == null ? "absent" : "in " + focus.getWindowId());
            if (focus == null || focus.getWindowId() != root.getWindowId() || !focus.isVisibleToUser()
                    || !inDrawer(focus, drawer)) {
                state.append(drawer == null ? ", waiting for dialog focus" : ", waiting for drawer focus");
                return null;
            }
        } finally {
            if (focus != null) focus.recycle();
        }

        Rect bounds = null;
        for (AccessibilityNodeInfo node : root.findAccessibilityNodeInfosByText(label)) {
            try {
                if (!node.refresh() || !node.isVisibleToUser() || !inDrawer(node, drawer)) continue;
                if (kind == Row.FIXED_RESULT) {
                    if (!label.equals(node.getContentDescription())) continue;
                    assertFalse(node.isClickable());
                } else if (!node.isEnabled() || !label.contentEquals(node.getText())) {
                    continue;
                }
                assertNull("Ambiguous visible row " + label, bounds);
                if (kind == Row.UNCHECKED_BOOK) {
                    assertTrue(node.isCheckable());
                    assertFalse(node.isChecked());
                }
                bounds = new Rect();
                node.getBoundsInScreen(bounds);
            } finally {
                node.recycle();
            }
        }
        state.append(", target ").append(bounds);
        return bounds;
    }

    private void activateText(int text, int drawerId) {
        exploreRow(activity.getString(text), drawerId,
                text == R.string.eco_book ? Row.UNCHECKED_BOOK : Row.ACTIVATE);
    }

    // Dialog content can move after the node first appears. Measure it
    // again once TalkBack is inside the window, before sending any touch.
    private void exploreRow(String label, int drawerId, Row kind) {
        int boardWindow = windowId(board);
        boolean dialog = drawerId == 0;
        AccessibilityNodeInfo[] drawer = new AccessibilityNodeInfo[1];
        if (!dialog)
            main(() -> drawer[0] = activity.findViewById(drawerId).createAccessibilityNodeInfo());
        long start = SystemClock.uptimeMillis();
        int settledWindow = -1;
        int previousWindow = -1;
        Rect previousBounds = null;
        StringBuilder last = new StringBuilder();
        try {
            do {
                AccessibilityNodeInfo root = automation.getRootInActiveWindow();
                int window = root == null ? -1 : root.getWindowId();
                Rect bounds = null;
                last.setLength(0);
                last.append("active window ").append(window).append(", board ").append(boardWindow);
                if (root != null) {
                    try {
                        if (dialog == (window != boardWindow) && activity.getPackageName().equals(root.getPackageName()))
                            bounds = rowBounds(root, drawer[0], label, kind, last);
                    } finally {
                        root.recycle();
                    }
                }
                if (dialog && bounds != null && window != settledWindow) {
                    // A translated dialog can report the same bounds twice during
                    // its entrance. Discard that sample and re-read after idle.
                    awaitAccessibilityIdle();
                    settledWindow = window;
                    bounds = null;
                }
                // A transient window or a moving row must start a new pair of observations.
                if (bounds != null && !bounds.isEmpty() && window == previousWindow
                        && bounds.equals(previousBounds)) {
                    trace("Ready " + label + " after " +
                            (SystemClock.uptimeMillis() - start) + " ms, " + last);
                    explore(window, bounds, label);
                    if (kind == Row.ACTIVATE || kind == Row.UNCHECKED_BOOK)
                        activate(bounds, label);
                    return;
                }
                previousWindow = window;
                previousBounds = bounds;
                SystemClock.sleep(50);
            } while (SystemClock.uptimeMillis() - start < 6000);
            fail("No stable row " + label + ", " + last);
        } finally {
            if (drawer[0] != null) drawer[0].recycle();
        }
    }

    private void activate(Rect bounds, String label) {
        try {
            // Ignore a delayed end from the preceding exploration.
            boolean[] started = {false};
            AccessibilityEvent end = automation.executeAndWaitForEvent(() -> doubleTap(bounds), event -> {
                int type = event.getEventType();
                if (type == AccessibilityEvent.TYPE_TOUCH_INTERACTION_START) started[0] = true;
                return started[0] && type == AccessibilityEvent.TYPE_TOUCH_INTERACTION_END;
            }, 4000);
            end.recycle();
            trace("Touch interaction ended for " + label);
        } catch (TimeoutException e) {
            throw new AssertionError("No complete touch interaction after double tap on " + label, e);
        }
    }

    private void openSelectedMoveEditor() {
        openGameActions();
        awaitWindow(board);
        activateText(R.string.edit_game, R.id.right_drawer);
        AccessibilityNodeInfo root;
        String target = activity.getString(R.string.edit_selected_move, "1... c6");
        long deadline = SystemClock.uptimeMillis() + 6000;
        do {
            root = automation.getRootInActiveWindow();
            if (root != null) {
                boolean opened = root.getWindowId() != windowId(board) &&
                        !root.findAccessibilityNodeInfosByText(target).isEmpty();
                root.recycle();
                if (opened) {
                    trace("TalkBack opened Edit Game for selected 1... c6");
                    instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
                    awaitWindow(board);
                    return;
                }
            }
            SystemClock.sleep(50);
        } while (SystemClock.uptimeMillis() < deadline);
        fail("Edit Game did not expose " + target);
    }

    private void editWithTalkBack() {
        EditBoard editor = (EditBoard)instrumentation.startActivitySync(new Intent(activity, EditBoard.class)
                .setAction(TextIO.startPosFEN).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        try {
            TestWindows.awaitFocus(instrumentation, editor);
            ChessBoardEdit start = editor.findViewById(R.id.eb_chessboard);
            awaitWindow(start);
            String knight = editor.getString(R.string.board_piece, editor.getString(R.string.white),
                    editor.getString(R.string.board_knight));
            exploreAndDoubleTap(start, 64 + Piece.WKNIGHT, editor.getString(R.string.editor_palette_piece, knight));
            exploreAndDoubleTap(start, sq("e4"), "e4,");
            // The palette tool stays selected while TalkBack reads the placed piece.
            main(() -> {
                assertEquals(-2 - Piece.WKNIGHT, start.selectedSquare);
                assertEquals(Piece.WKNIGHT, start.pos.getPiece(sq("e4")));
            });
            ChessBoardEdit view = rotate(editor, start);
            main(() -> {
                assertEquals(-2 - Piece.WKNIGHT, view.selectedSquare);
                assertEquals(Piece.WKNIGHT, view.pos.getPiece(sq("e4")));
            });
            awaitRestoredSquare(windowId(view), cellBounds(view, sq("e4")), "e4,");
            main(() -> assertEquals(sq("e4"), view.accessibilityFocus()));
            exploreAndDoubleTap(view, 64, editor.getString(R.string.editor_palette_piece,
                    editor.getString(R.string.editor_remove_piece)));
            exploreAndDoubleTap(view, sq("e4"), "e4,");
            main(() -> assertEquals(Piece.EMPTY, view.pos.getPiece(sq("e4"))));
        } finally {
            TestWindows.finishAndWait(instrumentation, editor);
        }
    }

    private int windowId(ChessBoard target) {
        int[] id = new int[1];
        main(() -> {
            AccessibilityNodeInfo node = target.createAccessibilityNodeInfo();
            id[0] = node.getWindowId();
            node.recycle();
        });
        return id[0];
    }

    private void awaitAccessibilityIdle() {
        try {
            automation.waitForIdle(400, 5000);
        } catch (TimeoutException e) {
            throw new AssertionError("Accessibility window did not settle", e);
        }
    }

    // A newly attached activity may have input focus while TalkBack is still
    // processing a window change. Never send the gesture into the old window.
    private void awaitWindow(ChessBoard target) {
        instrumentation.waitForIdleSync();
        int window = windowId(target);
        long deadline = SystemClock.uptimeMillis() + 10000;
        do {
            AccessibilityNodeInfo root = automation.getRootInActiveWindow();
            if (root != null) {
                boolean active = root.getWindowId() == window
                        && activity.getPackageName().equals(root.getPackageName());
                root.recycle();
                if (active) {
                    awaitAccessibilityIdle();
                    return;
                }
            }
            SystemClock.sleep(50);
        } while (SystemClock.uptimeMillis() < deadline);
        fail("TalkBack did not reach " + target.getClass().getSimpleName());
    }

    // Focus may survive a rotation in the same window ID even before Android
    // starts the display transition. Observe the new geometry through a quiet
    // interval, restarting it when the window manager reports another change.
    private void awaitRotatedWindow(ChessBoard target, boolean wasPortrait) {
        awaitWindow(target);
        int window = windowId(target);
        long start = SystemClock.uptimeMillis();
        AtomicLong changed = new AtomicLong(start);
        Rect previous = new Rect(), previousBoard = new Rect();
        automation.setOnAccessibilityEventListener(event -> {
            int type = event.getEventType();
            if (type == AccessibilityEvent.TYPE_WINDOWS_CHANGED ||
                    type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
                changed.set(SystemClock.uptimeMillis());
        });
        try {
            do {
                AccessibilityNodeInfo root = automation.getRootInActiveWindow();
                Rect bounds = new Rect();
                if (root != null) {
                    if (root.getWindowId() == window && activity.getPackageName().equals(root.getPackageName()))
                        root.getBoundsInScreen(bounds);
                    root.recycle();
                }
                boolean rotated = wasPortrait ? bounds.width() > bounds.height() : bounds.height() > bounds.width();
                Rect boardBounds = new Rect();
                main(() -> {
                    if (target.hasWindowFocus() && !target.isLayoutRequested())
                        target.getGlobalVisibleRect(boardBounds);
                });
                if (bounds.isEmpty() || !rotated || !bounds.equals(previous) ||
                        boardBounds.isEmpty() || !boardBounds.equals(previousBoard)) {
                    previousBoard.set(boardBounds);
                    previous.set(bounds);
                    changed.set(SystemClock.uptimeMillis());
                } else if (SystemClock.uptimeMillis() - changed.get() >= 500) {
                    trace("Rotated window " + window + " stable at " + bounds + " after " +
                            (SystemClock.uptimeMillis() - start) + " ms");
                    return;
                }
                SystemClock.sleep(50);
            } while (SystemClock.uptimeMillis() - start < 8000);
            fail("Rotated window " + window + " did not settle, last bounds " + previous);
        } finally {
            automation.setOnAccessibilityEventListener(null);
        }
    }

    // The service can already be enabled and the application window active
    // while TalkBack is still assigning its first focus (often a clock).
    private void awaitInitialFocus(int window) {
        long deadline = SystemClock.uptimeMillis() + 8000;
        do {
            AccessibilityNodeInfo current = automation.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY);
            if (current != null) {
                boolean ready = current.getWindowId() == window && current.isVisibleToUser()
                        && activity.getPackageName().equals(current.getPackageName());
                current.recycle();
                if (ready) {
                    trace("Initial TalkBack focus in " + window);
                    return;
                }
            }
            SystemClock.sleep(50);
        } while (SystemClock.uptimeMillis() < deadline);
        fail("TalkBack did not assign initial focus in window " + window);
    }

    private void awaitExploration(int window, Rect bounds, String label) {
        long deadline = SystemClock.uptimeMillis() + 4000;
        String last = "none";
        do {
            AccessibilityNodeInfo node = automation.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY);
            if (node != null) {
                Rect actual = new Rect();
                node.getBoundsInScreen(actual);
                String desc = String.valueOf(node.getContentDescription() != null
                        ? node.getContentDescription() : node.getText());
                last = desc + " at " + actual + " in window " + node.getWindowId();
                boolean match = node.getWindowId() == window && bounds.equals(actual) && desc.startsWith(label);
                node.recycle();
                if (match) {
                    android.util.Log.i("BoardGesture", "Focused " + label + " in " + window + " " + bounds);
                    return;
                }
            }
            SystemClock.sleep(50);
        } while (SystemClock.uptimeMillis() < deadline);
        fail("Expected TalkBack focus on " + label + " at " + bounds + " in window " + window +
                ", last focus was " + last);
    }

    private Rect cellBounds(ChessBoard target, int id) {
        Rect bounds = new Rect();
        main(() -> {
            AccessibilityNodeInfo node = target.getAccessibilityNodeProvider().createAccessibilityNodeInfo(id);
            node.getBoundsInScreen(bounds);
            assertTrue(node.isVisibleToUser());
            assertTrue(node.isClickable());
            node.recycle();
        });
        return bounds;
    }

    private void explore(int window, Rect bounds, String label) {
        float x = bounds.exactCenterX(), y = bounds.exactCenterY();
        float offset = Math.min(bounds.width(), bounds.height()) / 4f;
        trace("Explore " + label + " in " + window + " " + bounds);
        long down = SystemClock.uptimeMillis();
        boolean explored = false;
        // Wait for Android to interpret the held finger as exploration before
        // moving it. A slow service must not see the move as a swipe or tap.
        try {
            AccessibilityEvent gesture = automation.executeAndWaitForEvent(
                    () -> touch(down, MotionEvent.ACTION_DOWN, x - offset, y),
                    event -> event.getEventType() == AccessibilityEvent.TYPE_TOUCH_EXPLORATION_GESTURE_START,
                    4000);
            gesture.recycle();
            android.util.Log.i("BoardGesture", "Exploration started for " + label + " after " +
                    (SystemClock.uptimeMillis() - down) + " ms");
            touch(down, MotionEvent.ACTION_MOVE, x + offset, y);
            SystemClock.sleep(100);
            touch(down, MotionEvent.ACTION_MOVE, x, y);
            awaitExploration(window, bounds, label);
            explored = true;
        } catch (TimeoutException e) {
            throw new AssertionError("Touch exploration never started for " + label
                    + " at " + bounds + " in window " + window, e);
        } finally {
            // Always release a held finger, even if focus verification failed.
            if (!explored) touch(down, MotionEvent.ACTION_UP, x, y);
        }
        // Focus can be correct while TalkBack is still handling the held finger.
        // Listen before lifting it so even an immediate end event is observed.
        long release = SystemClock.uptimeMillis();
        try {
            AccessibilityEvent end = automation.executeAndWaitForEvent(
                    () -> touch(down, MotionEvent.ACTION_UP, x, y),
                    event -> event.getEventType() == AccessibilityEvent.TYPE_TOUCH_INTERACTION_END
                            && event.getEventTime() >= release, 4000);
            end.recycle();
            trace("Exploration ended for " + label + " after " +
                    (SystemClock.uptimeMillis() - release) + " ms");
        } catch (TimeoutException e) {
            throw new AssertionError("Exploration did not end for " + label + " in window " + window, e);
        }
        // Binder and the accessibility service can take most of a tap interval
        // to report the lift. Start the full quiet period after that report.
        SystemClock.sleep(ViewConfiguration.getDoubleTapTimeout() + 50);
        awaitExploration(window, bounds, label);
        trace("Verified focus on " + label + " in " + window + " after exploration");
    }

    private void doubleTap(Rect bounds) {
        float x = bounds.exactCenterX(), y = bounds.exactCenterY();
        // Budget from the first down so binder latency does not get added
        // to every delay. Each event uses its actual dispatch timestamp.
        long first = SystemClock.uptimeMillis();
        touch(first, MotionEvent.ACTION_DOWN, x, y);
        sleepUntil(first + 50);
        long up = SystemClock.uptimeMillis();
        touch(first, MotionEvent.ACTION_UP, x, y);
        sleepUntil(Math.max(up + 50, first + 120));
        long second = SystemClock.uptimeMillis();
        touch(second, MotionEvent.ACTION_DOWN, x, y);
        sleepUntil(second + 50);
        touch(second, MotionEvent.ACTION_UP, x, y);
        trace("Tap timing in ms " + (up - first) + " / " +
                (second - up) + " / " + (SystemClock.uptimeMillis() - second));
    }

    private void sleepUntil(long target) {
        long delay = target - SystemClock.uptimeMillis();
        if (delay > 0) SystemClock.sleep(delay);
    }

    private void exploreAndDoubleTap(ChessBoard target, int id, String label) {
        Rect bounds = cellBounds(target, id);
        int window = windowId(target);
        explore(window, bounds, label);
        doubleTapAndWait(window, bounds, label);
    }

    private void doubleTapAndWait(int window, Rect bounds, String label) {
        // Send exactly one double tap. Wait for the virtual target's click event
        // rather than sampling game state at a fixed time after injecting it.
        long start = SystemClock.uptimeMillis();
        try {
            AccessibilityEvent click = automation.executeAndWaitForEvent(() -> doubleTap(bounds),
                    event -> event.getEventType() == AccessibilityEvent.TYPE_VIEW_CLICKED
                    && event.getWindowId() == window && event.getContentDescription() != null
                    && event.getContentDescription().toString().startsWith(label), 4000);
            click.recycle();
            trace("Clicked " + label + " after " +
                    (SystemClock.uptimeMillis() - start) + " ms from first tap");
        } catch (TimeoutException e) {
            throw new AssertionError("Double tap produced no matching click on " + label +
                    " at " + bounds + " in window " + window, e);
        }
        instrumentation.waitForIdleSync();
        SystemClock.sleep(ViewConfiguration.getDoubleTapTimeout() + 50);
    }

    private void touch(long downTime, int action, float x, float y) {
        MotionEvent event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, x, y, 0);
        event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try {
            // Normal injectInputEvent deliberately skips the accessibility input filter.
            // This Android test API sends real gestures through TalkBack instead.
            automation.getClass().getMethod("injectInputEventToInputFilter", android.view.InputEvent.class)
                    .invoke(automation, event);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("Requires Android input-filter test API and --no-hidden-api-checks", e);
        } finally {
            event.recycle();
        }
    }
}

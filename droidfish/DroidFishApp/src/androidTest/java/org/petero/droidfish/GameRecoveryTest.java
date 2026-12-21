package org.petero.droidfish;

import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.res.Configuration;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.TextView;

import androidx.test.espresso.action.GeneralClickAction;
import androidx.test.espresso.action.Press;
import androidx.test.espresso.action.Tap;
import androidx.test.runner.lifecycle.ActivityLifecycleCallback;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitor;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.petero.droidfish.GameStateStore.Result;
import org.petero.droidfish.gamelogic.Game;
import org.petero.droidfish.gamelogic.Piece;
import org.petero.droidfish.gamelogic.TextIO;

import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.isCompletelyDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.junit.Assert.*;

/** Use the same controller, preference format and cache as the play screen. */
public class GameRecoveryTest extends BoardTestFixture {
    private File backup;

    @Before public void createBackupPath() throws Exception {
        backup = File.createTempFile("recovery", ".bin", activity.getCacheDir());
        assertTrue(backup.delete());
    }

    @After public void removeBackup() {
        if (backup != null && backup.exists()) assertTrue(backup.delete());
    }

    private GameStateStore store() {
        return new GameStateStore(preferences, new ObjectCache(activity), backup);
    }

    private void move(String uci) {
        String before = activity.ctrl.getFEN();
        activity.ctrl.makeHumanMove(TextIO.UCIstringToMove(uci), false);
        assertNotEquals(before, activity.ctrl.getFEN());
    }

    @Test public void pausedRestorePreservesExactElapsedTime() {
        main(() -> {
            move("e2e4");
            activity.ctrl.setGuiPaused(true);
            byte[] paused = activity.ctrl.toByteArray();
            assertTrue(activity.ctrl.fromByteArray(paused, Game.STATE_VERSION));
            assertArrayEquals(paused, activity.ctrl.toByteArray());
            activity.ctrl.setGameMode(new GameMode(GameMode.EDIT_GAME));
            activity.ctrl.setGuiPaused(false);
            byte[] untimed = activity.ctrl.toByteArray();
            assertTrue(activity.ctrl.fromByteArray(untimed, Game.STATE_VERSION));
            assertArrayEquals(untimed, activity.ctrl.toByteArray());
        });
    }

    @Test public void laterReplySupersedesOnlyItsOwnSnapshot() {
        main(() -> {
            GameStateStore original = store();
            move("e2e4");
            String afterWhite = activity.ctrl.getFEN();
            Bundle paused = new Bundle();
            original.saveInstance(paused, activity.ctrl.toByteArray());
            Bundle otherTask = new Bundle();
            store().saveInstance(otherTask, activity.ctrl.toByteArray());
            move("e7e5");
            String afterBlack = activity.ctrl.getFEN();
            original.persist(activity.ctrl.toByteArray(), original.instance());
            GameStateStore returning = store();
            returning.restore(otherTask, activity.ctrl);
            assertTrue(returning.restoredTask());
            assertEquals(afterWhite, activity.ctrl.getFEN());
            returning.restore(paused, activity.ctrl);
            assertTrue(returning.restoredTask());
            assertEquals(afterBlack, activity.ctrl.getFEN());
            otherTask.remove("gameStateT");
            returning.restore(otherTask, activity.ctrl);
            assertFalse(returning.restoredTask());
            assertEquals(afterBlack, activity.ctrl.getFEN());
        });
    }

    @Test public void longAnnotatedBranchSurvivesUnavailableCache() throws Exception {
        // A file in place of the cache directory makes the cache write fail
        // without consuming the device's free space or touching other entries.
        File blocked = File.createTempFile("blocked", ".tmp", activity.getCacheDir());
        try {
            ObjectCache cache = new ObjectCache(new ContextWrapper(activity) {
                @Override public File getCacheDir() { return blocked; }
            });
            main(() -> {
                try {
                    activity.ctrl.setFENOrPGN(MoveHistoryTest.GAME, true);
                } catch (Exception e) {
                    throw new AssertionError(e);
                }
                activity.ctrl.gotoMove(2);
                activity.ctrl.changeVariation(1);
                Game.CommentInfo draft = activity.ctrl.getComments();
                assertEquals("c6", draft.move);
                char[] note = new char[24000]; // 72000 bytes in modified UTF-8
                Arrays.fill(note, '棋');
                draft.postComment = new String(note) + " end";
                draft.nag = 5;
                assertTrue(activity.ctrl.setComments(draft));
                activity.ctrl.setGuiPaused(true);
                String position = activity.ctrl.getFEN();
                byte[] paused = activity.ctrl.toByteArray();
                assertNotNull(paused);
                assertTrue(paused.length > ObjectCache.MAX_MEM_SIZE);
                GameStateStore original = new GameStateStore(preferences, cache, backup);
                original.persist(paused, null);
                Bundle task = new Bundle();
                original.saveInstance(task, paused);
                assertNull(cache.retrieveBytes(task.getByteArray("gameStateT")));
                reset(false);
                // Interrupt the first chunk. A partial load must not replace the board.
                assertFalse(activity.ctrl.fromByteArray(Arrays.copyOf(paused, paused.length / 2),
                        Game.STATE_VERSION));
                assertEquals(TextIO.startPosFEN, activity.ctrl.getFEN());
                new GameStateStore(preferences, cache, backup).restore(task, activity.ctrl);
                assertEquals(position, activity.ctrl.getFEN());
                assertArrayEquals(paused, activity.ctrl.toByteArray());
                assertEquals(5, activity.ctrl.getComments().nag);
                assertEquals(draft.postComment, activity.ctrl.getComments().postComment);
                activity.ctrl.changeVariation(-1);
                assertEquals("e5", activity.ctrl.getComments().move);
                assertEquals("Open game", activity.ctrl.getComments().postComment);
            });
        } finally {
            assertTrue(blocked.delete());
        }
    }

    @Test public void missingOrTruncatedCacheFallsBackToLastGoodPause() {
        main(() -> {
            move("e2e4");
            String position = activity.ctrl.getFEN();
            byte[] saved = activity.ctrl.toByteArray();
            assertEquals(Result.SAVED, store().persist(saved, null));
            assertEquals(Result.FAILED, store().persist(null, null));
            for (byte[] token : new byte[][]{null, {1, '-', '1'}, {1, '?'}, {0, 1, 2}}) {
                Bundle state = new Bundle();
                state.putByteArray("gameStateT", token);
                state.putInt("gameStateVersion", Game.STATE_VERSION);
                reset(false);
                store().restore(state, activity.ctrl);
                assertEquals(position, activity.ctrl.getFEN());
            }
            reset(false);
            assertFalse(activity.ctrl.fromByteArray(Arrays.copyOf(saved, saved.length - 1), Game.STATE_VERSION));
            assertEquals(TextIO.startPosFEN, activity.ctrl.getFEN());
            store().restore(null, activity.ctrl);
            assertEquals(position, activity.ctrl.getFEN());
        });
    }

    // Force a real commit failure without changing any app directory permissions.
    // The XML filename exceeds Android's 255-byte filesystem component limit.
    private GameStateStore unwritablePreferences(File target) {
        char[] name = new char[256];
        Arrays.fill(name, 'x');
        SharedPreferences blocked = activity.getSharedPreferences(new String(name), Context.MODE_PRIVATE);
        // Simulate the same starting generation as the durable preferences.
        assertFalse(blocked.edit().clear().putLong("gameStateSequence",
                preferences.getLong("gameStateSequence", 0)).commit());
        return new GameStateStore(blocked, new ObjectCache(activity), target);
    }

    @Test public void failedCommitRecoversReplyAndRetrySupersedesStaleCopy() {
        GameStateStore failing = unwritablePreferences(backup);
        main(() -> {
            move("e2e4");
            String white = activity.ctrl.getFEN();
            byte[] first = activity.ctrl.toByteArray();
            Bundle own = new Bundle(), other = new Bundle();
            failing.saveInstance(own, first);
            store().saveInstance(other, first);
            move("e7e5");
            String black = activity.ctrl.getFEN();
            assertEquals(Result.BACKUP, failing.persist(activity.ctrl.toByteArray(), failing.instance()));
            GameBackup copy = GameBackup.read(backup);
            assertNotNull(copy);
            reset(false);
            assertTrue(store().restore(null, activity.ctrl));
            assertEquals(black, activity.ctrl.getFEN());
            assertFalse(store().restore(other, activity.ctrl));
            assertEquals(white, activity.ctrl.getFEN());
            assertTrue(store().restore(own, activity.ctrl));
            assertEquals(black, activity.ctrl.getFEN());
            move("g1f3");
            String latest = activity.ctrl.getFEN();
            assertEquals(Result.SAVED, store().persist(activity.ctrl.toByteArray(), null));
            assertFalse(backup.exists());
            try {
                copy.write(backup); // Simulate interruption after commit, before cleanup.
            } catch (Exception e) { throw new AssertionError(e); }
            reset(false);
            assertFalse(store().restore(null, activity.ctrl));
            assertEquals(latest, activity.ctrl.getFEN());
        });
    }

    @Test public void failedBothWritesAndCorruptCopyKeepPreviousGame() throws Exception {
        GameStateStore failing = unwritablePreferences(new File(backup, "unavailable"));
        main(() -> {
            move("e2e4");
            String previous = activity.ctrl.getFEN();
            assertEquals(Result.SAVED, store().persist(activity.ctrl.toByteArray(), null));
            try { assertTrue(backup.createNewFile()); } catch (java.io.IOException e) { throw new AssertionError(e); }
            move("e7e5");
            assertEquals(Result.FAILED, failing.persist(activity.ctrl.toByteArray(), null));
            reset(false);
            store().restore(null, activity.ctrl);
            assertEquals(previous, activity.ctrl.getFEN());
            move("c7c6");
            try {
                new GameBackup(preferences.getLong("gameStateSequence", 0) + 1, null,
                        Game.STATE_VERSION, activity.ctrl.toByteArray()).write(backup);
                try (FileOutputStream out = new FileOutputStream(backup, true)) { out.write(0); }
            } catch (Exception e) { throw new AssertionError(e); }
            reset(false);
            assertFalse(store().restore(null, activity.ctrl));
            assertEquals(previous, activity.ctrl.getFEN());
        });
    }

    private void awaitSaveWarning(int message) {
        // A wrapped message can still be sliding into view when Retry
        // is fully visible. Wait for both before measuring or tapping.
        long deadline = SystemClock.uptimeMillis() + 5000;
        boolean[] ready = new boolean[1];
        do {
            main(() -> {
                View text = activity.findViewById(com.google.android.material.R.id.snackbar_text);
                View action = activity.findViewById(com.google.android.material.R.id.snackbar_action);
                ready[0] = text != null && action != null && withText(message).matches(text)
                        && isCompletelyDisplayed().matches(text) && action.isEnabled()
                        && isCompletelyDisplayed().matches(action);
            });
            if (ready[0]) return;
            SystemClock.sleep(50);
        } while (SystemClock.uptimeMillis() < deadline);
        fail("Save warning or Retry did not become visible: " + activity.getString(message));
    }

    @Test public void warningOffersRetryOnTheLiveBoard() throws Exception {
        GameStateStore failing = unwritablePreferences(backup);
        main(() -> {
            move("e2e4");
            saves(activity).save(failing, activity.ctrl.toByteArray());
        });
        awaitSaveWarning(R.string.game_recovery_copy);
        // Remove the isolated test copy. Verify Retry from the activity's own
        // preferences alone, without mixing the two stores' sequence numbers.
        assertTrue(backup.delete());
        main(() -> saves(activity).save(failing, null));
        awaitSaveWarning(R.string.game_recovery_failed);
        main(() -> move("e7e5"));
        onView(withText(R.string.retry_game_save)).perform(click());
        main(() -> saves(activity).stopping());
        instrumentation.waitForIdleSync();
        main(() -> {
            String position = activity.ctrl.getFEN();
            reset(false);
            assertFalse(store().restore(null, activity.ctrl));
            assertEquals(position, activity.ctrl.getFEN());
        });
    }

    private void tapSquare(String square) {
        // Use the accessible square bounds, but send real touch events through the window.
        onView(withId(R.id.chessboard)).perform(new GeneralClickAction(Tap.SINGLE, view -> {
            AccessibilityNodeInfo node = view.getAccessibilityNodeProvider()
                    .createAccessibilityNodeInfo(sq(square));
            Rect bounds = new Rect();
            node.getBoundsInScreen(bounds);
            assertTrue(node.isVisibleToUser() && node.isClickable());
            node.recycle();
            return new float[]{bounds.centerX(), bounds.centerY()};
        }, Press.FINGER));
    }

    private void checkWarning(int message) {
        awaitSaveWarning(message);
        main(() -> {
            TextView text = activity.findViewById(com.google.android.material.R.id.snackbar_text);
            View action = activity.findViewById(com.google.android.material.R.id.snackbar_action);
            Rect panel = new Rect(), playingArea = new Rect();
            View host = activity.findViewById(R.id.save_panel);
            assertNotNull(host);
            assertTrue(TestWindows.visibleBounds(host, panel));
            assertTrue(TestWindows.visibleBounds(board, playingArea));
            assertFalse(Rect.intersects(panel, playingArea));
            assertTrue(playingArea.width() > 0 && playingArea.height() > 0);
            for (int id : new int[]{R.id.buttons, R.id.turnRow, R.id.status,
                    R.id.white_clock, R.id.black_clock}) {
                View control = activity.findViewById(id);
                Rect bounds = new Rect();
                assertTrue(isCompletelyDisplayed().matches(control));
                assertTrue(TestWindows.visibleBounds(control, bounds));
                assertTrue(bounds.bottom <= panel.top);
            }
            // The old side-panel overlay left keyboard and TalkBack stops behind
            // the warning even when the board and Retry were both usable.
            for (int id : new int[]{R.id.scrollView, R.id.scrollViewBot}) {
                View pane = activity.findViewById(id);
                Rect bounds = new Rect();
                if (pane.isShown() && pane.hasFocusable()) {
                    assertTrue(TestWindows.visibleBounds(pane, bounds));
                    assertFalse(Rect.intersects(bounds, panel));
                }
            }
            Rect messageBounds = new Rect(), retryBounds = new Rect();
            assertTrue(TestWindows.visibleBounds(text, messageBounds) && panel.contains(messageBounds));
            assertTrue(TestWindows.visibleBounds(action, retryBounds) && panel.contains(retryBounds));
            assertFalse(Rect.intersects(messageBounds, retryBounds));
            assertTrue(isCompletelyDisplayed().matches(text));
            assertEquals(0, text.getLayout().getEllipsisCount(text.getLineCount() - 1));
            assertTrue(action.isFocusable() && action.isClickable());
            int target = Math.round(48 * action.getResources().getDisplayMetrics().density);
            assertTrue(retryBounds.width() >= target && retryBounds.height() >= target);
        });
    }

    private void requestOrientation(int orientation) {
        main(() -> activity.setRequestedOrientation(orientation == Configuration.ORIENTATION_PORTRAIT
                ? ActivityInfo.SCREEN_ORIENTATION_PORTRAIT : ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE));
        long deadline = SystemClock.uptimeMillis() + 10000;
        while (activity.getResources().getConfiguration().orientation != orientation
                && SystemClock.uptimeMillis() < deadline)
            SystemClock.sleep(50);
        instrumentation.waitForIdleSync();
        TestWindows.awaitFocus(instrumentation, activity);
        assertEquals(orientation, activity.getResources().getConfiguration().orientation);
    }

    @Test public void portraitWarningsLeaveTurnAndToolbarReachable() throws Exception {
        requestOrientation(Configuration.ORIENTATION_PORTRAIT);
        exerciseWarnings();
        onView(withId(R.id.flipButton)).perform(click());
        main(() -> assertTrue(board.flipped));
        checkWarning(R.string.game_recovery_failed);
        retryCurrentGame();
    }

    @Test public void landscapeWarningsLeaveBothHomeRanksPlayable() throws Exception {
        requestOrientation(Configuration.ORIENTATION_LANDSCAPE);
        exerciseWarnings();
        main(() -> {
            preferences.edit().putBoolean("leftHanded", true).apply();
            rebuildBoard();
            board.setFlipped(true);
        });
        checkWarning(R.string.game_recovery_failed);
        tapSquare("b8");
        tapSquare("c6");
        main(() -> assertEquals(Piece.BKNIGHT, board.pos.getPiece(sq("c6"))));
        retryCurrentGame();
        onView(withId(R.id.moveList)).check(matches(isDisplayed()));
    }

    private void exerciseWarnings() throws Exception {
        GameStateStore failing = unwritablePreferences(backup);
        main(() -> {
            preferences.edit().putBoolean("leftHanded", false).apply();
            rebuildBoard();
            move("e2e4");
            saves(activity).save(failing, activity.ctrl.toByteArray());
        });
        checkWarning(R.string.game_recovery_copy);
        assertTrue(backup.delete());
        main(() -> {
            move("e7e5");
            saves(activity).save(failing, null);
        });
        checkWarning(R.string.game_recovery_failed);
        tapSquare("b1");
        tapSquare("c3");
        main(() -> assertEquals(Piece.WKNIGHT, board.pos.getPiece(sq("c3"))));
    }

    private static GameSaveQueue saves(DroidFish board) {
        return new androidx.lifecycle.ViewModelProvider(board).get(GameViewModel.class).saves;
    }

    private GameStateStore blockedStore() throws Exception {
        assertTrue(backup.createNewFile());
        return unwritablePreferences(new File(backup, "cannot-create"));
    }

    // Swap only this board's store. Do not change the actual application directory permissions.
    private void useStore(GameStateStore replacement) throws Exception {
        Field field = DroidFish.class.getDeclaredField("gameState");
        field.setAccessible(true);
        main(() -> {
            try { field.set(activity, replacement); }
            catch (IllegalAccessException e) { throw new AssertionError(e); }
        });
    }

    private static Executor writer() throws Exception {
        Field field = GameSaveQueue.class.getDeclaredField("writer");
        field.setAccessible(true);
        return (Executor)field.get(null);
    }

    private void drainWrites() throws Exception {
        CountDownLatch drained = new CountDownLatch(1);
        writer().execute(drained::countDown);
        assertTrue(drained.await(10, TimeUnit.SECONDS));
        instrumentation.waitForIdleSync();
    }

    private DroidFish nextBoard(Runnable launch) throws InterruptedException {
        // On API 21 an ActivityMonitor can report the outgoing activity during
        // recreate(). Observe a different board reaching RESUMED after launch.
        DroidFish outgoing = activity;
        DroidFish[] next = new DroidFish[1];
        CountDownLatch resumed = new CountDownLatch(1);
        ActivityLifecycleMonitor monitor = ActivityLifecycleMonitorRegistry.getInstance();
        ActivityLifecycleCallback observer = (board, stage) -> {
            if (stage == Stage.RESUMED && board instanceof DroidFish &&
                    board != outgoing && next[0] == null) {
                next[0] = (DroidFish)board;
                resumed.countDown();
            }
        };
        monitor.addLifecycleCallback(observer);
        try {
            main(launch);
            assertTrue("No new board resumed", resumed.await(10, TimeUnit.SECONDS));
        } finally {
            monitor.removeLifecycleCallback(observer);
        }
        TestWindows.awaitFocus(instrumentation, next[0]);
        return next[0];
    }

    // The writer barrier does not wait for the Snackbar to detach.
    private void awaitRetryDismissed() {
        long deadline = SystemClock.uptimeMillis() + 5000;
        View[] action = new View[1];
        do {
            main(() -> action[0] = activity.findViewById(com.google.android.material.R.id.snackbar_action));
            if (action[0] == null) return;
            SystemClock.sleep(50);
        } while (SystemClock.uptimeMillis() < deadline);
        fail("Retry still attached after dismissal");
    }

    private void retryCurrentGame() throws Exception {
        awaitSaveWarning(R.string.game_recovery_failed);
        String position = activity.ctrl.getFEN();
        onView(withText(R.string.retry_game_save)).perform(click());
        drainWrites();
        awaitRetryDismissed();
        main(() -> {
            reset(false);
            assertFalse(store().restore(null, activity.ctrl));
            assertEquals(position, activity.ctrl.getFEN());
        });
    }

    private void switchBoards(boolean overlap) throws Exception {
        useStore(blockedStore());
        main(() -> move("e2e4"));
        // Keep A's pause write outstanding until B is visible, or until B has
        // also queued a pause write. The lifecycle must still make progress.
        long before = preferences.getLong("gameStateSequence", 0);
        GameSaveQueue[] second = new GameSaveQueue[1];
        CountDownLatch blocked = new CountDownLatch(1), release = new CountDownLatch(1);
        CountDownLatch unblocked = new CountDownLatch(1);
        writer().execute(() -> {
            blocked.countDown();
            try { release.await(30, TimeUnit.SECONDS); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            finally { unblocked.countDown(); }
        });
        DroidFish other = null;
        try {
            assertTrue(blocked.await(10, TimeUnit.SECONDS));
            other = nextBoard(() -> activity.startActivity(new Intent(activity, DroidFish.class)));
            DroidFish visible = other;
            main(() -> second[0] = saves(visible));
            if (overlap) {
                TestWindows.finishAndWait(instrumentation, other);
                assertTrue("B must have paused and finished", other.isDestroyed());
                assertEquals("Writer released before B paused", 1, unblocked.getCount());
                assertEquals(before, preferences.getLong("gameStateSequence", 0));
                other = null;
            } else {
                release.countDown();
                drainWrites();
                main(() -> assertNull("A's failed save leaked to B",
                        visible.findViewById(com.google.android.material.R.id.snackbar_action)));
            }
        } finally {
            release.countDown();
            TestWindows.finishAndWait(instrumentation, other);
        }
        TestWindows.awaitFocus(instrumentation, activity);
        drainWrites();
        // A used separate, blocked preferences. Only B could have advanced
        // the real sequence. A failed commit can update it in memory, so
        // also check the completed writer result before retrying A.
        assertEquals(before + 1, preferences.getLong("gameStateSequence", 0));
        main(() -> {
            GameSaveQueue.Listener check = result -> assertEquals(Result.SAVED, result);
            second[0].resume(check, false);
            second[0].pause(check);
        });
        useStore(store());
        retryCurrentGame();
    }

    @Test public void delayedFailureBelongsToPausedBoard() throws Exception {
        switchBoards(false);
    }

    @Test public void overlappingBoardSuccessDoesNotEraseFailure() throws Exception {
        switchBoards(true);
    }

    @Test public void recreatedBoardKeepsFailedSaveAcrossLayoutRebuild() throws Exception {
        useStore(blockedStore());
        main(() -> move("e2e4"));
        String position = activity.ctrl.getFEN();
        DroidFish original = activity;
        activity = nextBoard(original::recreate);
        assertTrue("Old board survived recreation", original.isDestroyed());
        main(() -> board = activity.findViewById(R.id.chessboard));
        drainWrites();
        assertEquals(position, activity.ctrl.getFEN());
        awaitSaveWarning(R.string.game_recovery_failed);
        main(this::rebuildBoard);
        retryCurrentGame();
    }

    @Test public void replacementInvalidatesBackgroundRetry() throws Exception {
        useStore(blockedStore());
        main(() -> {
            move("e2e4");
            activity.ctrl.setGuiPaused(true);
            activity.ctrl.repeatLastMove(); // The same callback as an engine reply while paused.
            activity.ctrl.setGuiPaused(false);
        });
        drainWrites();
        awaitSaveWarning(R.string.game_recovery_failed);
        useStore(store());
        long sequence = preferences.getLong("gameStateSequence", 0);
        main(() -> {
            View stale = activity.findViewById(com.google.android.material.R.id.snackbar_action);
            assertNotNull(stale);
            reset(false);
            stale.performClick(); // Even an already-dispatched action must not save the replacement.
        });
        drainWrites();
        assertEquals(sequence, preferences.getLong("gameStateSequence", 0));
        awaitRetryDismissed();
    }
}

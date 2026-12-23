package org.petero.droidfish;


import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.petero.droidfish.gamelogic.ChessParseError;
import org.petero.droidfish.gamelogic.Game;
import org.petero.droidfish.gamelogic.TextIO;
import org.petero.droidfish.gamelogic.TimeControlData;

import java.io.File;
import java.io.RandomAccessFile;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static androidx.test.espresso.Espresso.onData;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.hamcrest.Matchers.hasToString;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.Assert.*;

public class GameHistoryTest extends BoardTestFixture {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();
    private File dir;

    @Before public void isolateHistory() throws Exception {
        dir = temporary.newFolder();
        main(() -> activity.history = new GameHistory(activity, dir));
    }

    private List<CheckpointStore.Entry> entries() throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        GameHistory.worker.execute(done::countDown);
        assertTrue(done.await(10, TimeUnit.SECONDS));
        instrumentation.waitForIdleSync();
        return new CheckpointStore(dir).list(System.currentTimeMillis());
    }

    private void loadBranch() {
        main(() -> {
            try {
                activity.ctrl.setFENOrPGN(MoveHistoryTest.GAME, false);
            } catch (ChessParseError e) { throw new AssertionError(e); }
            activity.ctrl.gotoMove(2);
            activity.ctrl.changeVariation(1);
            assertEquals("c6", activity.ctrl.getComments().move);
        });
    }

    private void open() {
        TestWindows.awaitFocus(instrumentation, activity);
        onView(withId(R.id.white_clock)).perform(click());
        TestWindows.retry(() -> onData(hasToString(activity.getString(R.string.game_history)))
                .inAdapterView(withId(R.id.left_drawer)).perform(click()));
        TestWindows.retry(() -> onView(withText(R.string.game_history)).inRoot(isDialog())
                .check(matches(isDisplayed())));
    }

    private void button(int id) {
        TestWindows.retry(() -> onView(withId(id)).inRoot(isDialog()).perform(click()));
    }

    private void choose(int reason, boolean accept) {
        open();
        onData(hasToString(startsWith(activity.getString(reason)))).inRoot(isDialog()).perform(click());
        button(accept ? android.R.id.button1 : android.R.id.button2);
        TestWindows.awaitFocus(instrumentation, activity);
    }

    @Test public void newGameRestoreCancelAndReturnToOutgoingBoard() throws Exception {
        loadBranch();
        String selected = activity.ctrl.getFEN();
        main(() -> {
            activity.ctrl.newGame(new GameMode(GameMode.TWO_PLAYERS), new TimeControlData());
            activity.ctrl.startGame();
            activity.ctrl.makeHumanMove(TextIO.UCIstringToMove("d2d4"), false);
        });
        String replacement = activity.ctrl.getFEN();
        assertNotEquals(selected, replacement);
        assertEquals(Game.Change.NEW_GAME, entries().get(0).reason);
        choose(R.string.history_new, false);
        assertEquals(replacement, activity.ctrl.getFEN());
        choose(R.string.history_new, true);
        assertEquals(Game.Change.RESTORE, entries().get(0).reason);
        assertEquals(selected, activity.ctrl.getFEN());
        assertEquals(GameMode.EDIT_GAME, activity.ctrl.getGameMode().getModeNr());
        assertEquals("Caro-Kann draft", activity.ctrl.getComments().postComment);
        assertEquals(2, activity.ctrl.numVariations());
        assertTrue(activity.ctrl.getPGN().contains("Open game"));
        choose(R.string.history_restore_previous, true);
        entries();
        assertEquals(replacement, activity.ctrl.getFEN());
    }

    @Test public void annotationAndDeletedBranchCanBeRecovered() throws Exception {
        loadBranch();
        main(() -> {
            Game.CommentInfo note = activity.ctrl.getComments();
            note.postComment = "Revised analysis";
            note.nag = 5;
            assertTrue(activity.ctrl.setComments(note));
            activity.ctrl.removeSubTree();
            assertFalse(activity.ctrl.getPGN().contains("Revised analysis"));
        });
        List<CheckpointStore.Entry> list = entries();
        assertEquals(Game.Change.VARIATION, list.get(0).reason);
        assertEquals(Game.Change.ANNOTATION, list.get(1).reason);
        choose(R.string.history_removed_line, true);
        entries();
        assertEquals("Revised analysis", activity.ctrl.getComments().postComment);
        assertEquals(5, activity.ctrl.getComments().nag);
        choose(R.string.history_annotation, true);
        entries();
        assertEquals("Caro-Kann draft", activity.ctrl.getComments().postComment);
    }

    @Test public void discardVariationsKeepsABeforeMoveCheckpoint() throws Exception {
        loadBranch();
        main(() -> {
            preferences.edit().putBoolean("discardVariations", true).apply();
            rebuildBoard();
            activity.ctrl.gotoMove(1);
            activity.ctrl.setGuiPaused(false);
            assertTrue(activity.discardVariations());
            activity.ctrl.makeHumanMove(TextIO.UCIstringToMove("e7e5"), false);
            assertFalse(activity.ctrl.getPGN().contains("Caro-Kann draft"));
        });
        assertEquals(Game.Change.VARIATION, entries().get(0).reason);
        choose(R.string.history_removed_line, true);
        entries();
        assertEquals("1. e4", activity.ctrl.editTarget().move);
        assertTrue(activity.ctrl.getPGN().contains("Caro-Kann draft"));
        assertTrue(activity.ctrl.getPGN().contains("Open game"));
    }

    @Test public void failedImportAndStaleRestoreDoNotReplaceTheBoard() throws Exception {
        loadBranch();
        int before = entries().size();
        byte[] earlier = activity.ctrl.toByteArray();
        main(() -> {
            assertThrows(ChessParseError.class, () -> activity.ctrl.setFENOrPGN("invalid !{", false));
            assertTrue(activity.ctrl.setComments(activity.ctrl.getComments()));
        });
        assertEquals(before, entries().size());
        main(() -> {
            activity.ctrl.setHeaders(Collections.singletonMap("Event", "Edited"));
            byte[] outgoing = activity.ctrl.toByteArray();
            activity.ctrl.changeVariation(-1);
            String current = activity.ctrl.getFEN();
            assertFalse(activity.ctrl.restoreCheckpoint(earlier, Game.STATE_VERSION, outgoing));
            assertFalse(activity.ctrl.restoreCheckpoint(new byte[]{1}, Game.STATE_VERSION, activity.ctrl.toByteArray()));
            assertEquals(current, activity.ctrl.getFEN());
            reset(false);
        });
        List<CheckpointStore.Entry> list = entries();
        assertEquals(Game.Change.REPLACE, list.get(0).reason);
        assertEquals(Game.Change.HEADERS, list.get(1).reason);
    }

    @Test public void damagedCopyAndClearHistoryLeaveBoardAlone() throws Exception {
        loadBranch();
        main(() -> activity.ctrl.removeSubTree());
        String current = activity.ctrl.getPGN();
        assertEquals(1, entries().size());
        try (RandomAccessFile file = new RandomAccessFile(dir.listFiles()[0], "rw")) {
            file.setLength(file.length() - 1);
        }
        choose(R.string.history_removed_line, true);
        assertEquals(1, entries().size());
        assertEquals(current, activity.ctrl.getPGN());
        open();
        button(android.R.id.button3);
        button(android.R.id.button2);
        assertEquals(1, entries().size());
        open();
        button(android.R.id.button3);
        button(android.R.id.button1);
        TestWindows.retry(() -> onView(withText(R.string.history_empty)).inRoot(isDialog())
                .check(matches(isDisplayed())));
        button(android.R.id.button2);
        assertTrue(entries().isEmpty());
        assertEquals(current, activity.ctrl.getPGN());
    }
}

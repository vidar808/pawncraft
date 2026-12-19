package org.petero.droidfish;

import android.content.ContextWrapper;
import android.os.Bundle;

import org.junit.Test;
import org.petero.droidfish.gamelogic.Game;
import org.petero.droidfish.gamelogic.TextIO;

import java.io.File;
import java.util.Arrays;

import static org.junit.Assert.*;

/** Use the same controller, preference format and cache as the play screen. */
public class GameRecoveryTest extends BoardTestFixture {
    private GameStateStore store() {
        return new GameStateStore(preferences, new ObjectCache(activity));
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
            original.persist(activity.ctrl.toByteArray());
            store().restore(otherTask, activity.ctrl);
            assertEquals(afterWhite, activity.ctrl.getFEN());
            store().restore(paused, activity.ctrl);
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
                GameStateStore original = new GameStateStore(preferences, cache);
                original.persist(paused);
                Bundle task = new Bundle();
                original.saveInstance(task, paused);
                assertNull(cache.retrieveBytes(task.getByteArray("gameStateT")));
                reset(false);
                // Interrupt the first chunk. A partial load must not replace the board.
                assertFalse(activity.ctrl.fromByteArray(Arrays.copyOf(paused, paused.length / 2),
                        Game.STATE_VERSION));
                assertEquals(TextIO.startPosFEN, activity.ctrl.getFEN());
                new GameStateStore(preferences, cache).restore(task, activity.ctrl);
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
            store().persist(saved);
            store().persist(null);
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
}

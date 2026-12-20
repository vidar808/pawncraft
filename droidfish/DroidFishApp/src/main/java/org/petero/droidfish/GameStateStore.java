package org.petero.droidfish;

import android.content.SharedPreferences;
import android.os.Bundle;

import org.petero.droidfish.gamelogic.DroidChessController;
import org.petero.droidfish.gamelogic.Game;

import java.io.File;
import java.io.IOException;
import java.util.UUID;

/** Reconcile Android's per-task snapshot with the most recent paused game. */
final class GameStateStore {
    private static final String DATA = "gameState";
    private static final String VERSION = "gameStateVersion";
    private static final String TOKEN = "gameStateT";
    private static final String INSTANCE = "gameStateInstance";
    private static final String SUPERSEDES = "gameStateSupersedes";
    private static final String SEQUENCE = "gameStateSequence";

    enum Result { SAVED, BACKUP, FAILED }

    private final File backup;
    private final SharedPreferences preferences;
    private final ObjectCache cache;
    private String instance;
    private boolean restoredTask;

    GameStateStore(SharedPreferences preferences, ObjectCache cache, File backup) {
        this.backup = backup;
        this.preferences = preferences;
        this.cache = cache;
    }

    void saveInstance(Bundle state, byte[] data) {
        instance = UUID.randomUUID().toString();
        state.putString(INSTANCE, instance);
        state.putByteArray(TOKEN, cache.storeBytes(data));
        state.putInt(VERSION, Game.STATE_VERSION);
    }

    // Capture the task ID on the UI thread. A later onSaveInstanceState
    // must not make this earlier pause supersede the new task snapshot.
    String instance() { return instance; }

    // A missing or damaged task snapshot can fall back to another board's
    // global save. Its warnings must not follow that fallback.
    boolean restoredTask() { return restoredTask; }

    void gameReplaced() { instance = null; }

    Result persist(byte[] data, String task) {
        if (data == null) return Result.FAILED;
        GameBackup previous = GameBackup.read(backup);
        long sequence = Math.max(preferences.getLong(SEQUENCE, 0),
                previous == null ? 0 : previous.sequence) + 1;
        // Even a failed commit updates Android's in-memory preferences.
        // Change the sequence on every retry, including for identical data.
        boolean saved;
        try {
            saved = preferences.edit().putString(DATA, encode(data))
                    .putInt(VERSION, Game.STATE_VERSION).putString(SUPERSEDES, task)
                    .putLong(SEQUENCE, sequence).commit();
        } catch (SecurityException unavailable) {
            saved = false;
        }
        if (saved) {
            // Even if cleanup fails, this commit outranks the old copy.
            try { backup.delete(); } catch (SecurityException ignored) { }
            return Result.SAVED;
        }
        try {
            new GameBackup(sequence, task, Game.STATE_VERSION, data).write(backup);
            return Result.BACKUP;
        } catch (IOException | SecurityException unavailable) {
            return Result.FAILED;
        }
    }

    /** Return true when the board came from the emergency copy. */
    boolean restore(Bundle state, DroidChessController controller) {
        restoredTask = false;
        instance = state == null ? null : state.getString(INSTANCE);
        GameBackup copy = GameBackup.read(backup);
        boolean useCopy = copy != null && copy.sequence >= preferences.getLong(SEQUENCE, 0);
        String task = useCopy ? copy.supersedes : preferences.getString(SUPERSEDES, null);
        // Only a later reply to this particular task can displace its intact snapshot.
        boolean newer = instance != null && instance.equals(task);
        if (!newer && state != null && restoreInstance(state, controller))
            return false;
        if (useCopy && controller.fromByteArray(copy.data, copy.version)) {
            restoredTask = newer;
            return true;
        }
        if (newer && useCopy && restoreInstance(state, controller))
            return false;
        if (restorePreferences(controller))
            restoredTask = instance != null && instance.equals(preferences.getString(SUPERSEDES, null));
        else if (newer && !useCopy)
            restoreInstance(state, controller);
        return false;
    }

    private boolean restoreInstance(Bundle state, DroidChessController controller) {
        byte[] token = state.getByteArray(TOKEN);
        if (token == null || token.length == 0) return false;
        byte[] data;
        try {
            data = cache.retrieveBytes(token);
        } catch (NumberFormatException malformedToken) {
            return false;
        }
        restoredTask = data != null && controller.fromByteArray(data, state.getInt(VERSION, 1));
        return restoredTask;
    }

    private boolean restorePreferences(DroidChessController controller) {
        byte[] data = decode(preferences.getString(DATA, null));
        return data != null && controller.fromByteArray(data, preferences.getInt(VERSION, 1));
    }

    // Keep the original preference encoding so older games can still be read.
    private static byte[] decode(String str) {
        if (str == null || str.isEmpty() || str.length() % 2 != 0)
            return null;
        int nBytes = str.length() / 2;
        byte[] ret = new byte[nBytes];
        for (int i = 0; i < nBytes; i++) {
            int c1 = str.charAt(i * 2) - 'A';
            int c2 = str.charAt(i * 2 + 1) - 'A';
            if (c1 < 0 || c1 > 15 || c2 < 0 || c2 > 15)
                return null;
            ret[i] = (byte)(c1 * 16 + c2);
        }
        return ret;
    }

    private static String encode(byte[] data) {
        StringBuilder ret = new StringBuilder(data.length * 2);
        for (int b : data) {
            if (b < 0) b += 256;
            char c1 = (char)('A' + (b / 16));
            char c2 = (char)('A' + (b & 15));
            ret.append(c1);
            ret.append(c2);
        }
        return ret.toString();
    }
}

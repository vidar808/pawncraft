package org.petero.droidfish;

import android.app.AlertDialog;
import android.widget.Toast;

import org.petero.droidfish.gamelogic.Game;

import java.io.File;
import java.io.IOException;
import java.text.DateFormat;
import java.util.Date;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.FutureTask;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;

/** Serialize history operations across activity recreation, independently of pause recovery. */
final class GameHistory {
    static final Executor worker = Executors.newSingleThreadExecutor();
    private static final Semaphore budget = new Semaphore(CheckpointStore.MAX_BYTES);
    private final DroidFish board;
    private final CheckpointStore store;

    GameHistory(DroidFish board, File directory) {
        this.board = board;
        store = new CheckpointStore(directory);
        submit(store::maintain, R.string.history_unavailable);
    }

    private interface Work { void run() throws IOException; }

    private void submit(Work work, int error) {
        worker.execute(() -> {
            try {
                work.run();
            } catch (IOException | SecurityException unavailable) {
                onBoard(() -> warn(error));
            }
        });
    }

    private void onBoard(Runnable action) {
        board.runOnUiThread(() -> {
            if (!board.isDestroyed() && !board.isFinishing()) action.run();
        });
    }

    private void warn(int message) {
        DroidFishApp.toast(message, Toast.LENGTH_LONG);
    }

    void save(Game.Change reason, String title, byte[] data) {
        if (data == null || !budget.tryAcquire(data.length)) {
            warn(R.string.history_save_failed);
            return;
        }
        long now = System.currentTimeMillis();
        submit(() -> {
            try {
                store.save(now, reason, title, data);
            } finally {
                budget.release(data.length);
            }
        }, R.string.history_save_failed);
    }

    void show() {
        submit(() -> {
            List<CheckpointStore.Entry> entries = store.list(System.currentTimeMillis());
            onBoard(() -> showList(entries));
        }, R.string.history_unavailable);
    }

    private int reason(Game.Change reason) {
        if (reason == null) return R.string.history_damaged;
        switch (reason) {
        case NEW_GAME: return R.string.history_new;
        case REPLACE: return R.string.history_replace;
        case VARIATION: return R.string.history_removed_line;
        case ANNOTATION: return R.string.history_annotation;
        case HEADERS: return R.string.history_headers;
        case RESTORE: return R.string.history_restore_previous;
        default: throw new AssertionError(reason);
        }
    }

    private void showList(List<CheckpointStore.Entry> entries) {
        AlertDialog.Builder dialog = new AlertDialog.Builder(board)
                .setTitle(R.string.game_history).setNegativeButton(R.string.cancel, null);
        if (entries.isEmpty()) {
            dialog.setMessage(R.string.history_empty);
        } else {
            DateFormat date = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM);
            String[] rows = new String[entries.size()];
            for (int i = 0; i < rows.length; i++) {
                CheckpointStore.Entry entry = entries.get(i);
                rows[i] = board.getString(reason(entry.reason)) + " · " + date.format(new Date(entry.time))
                        + "\n" + entry.title;
            }
            dialog.setItems(rows, (d, i) -> confirmRestore(entries.get(i), rows[i]))
                    .setNeutralButton(R.string.history_clear, (d, i) -> confirmClear());
        }
        dialog.show();
    }

    private void confirmClear() {
        new AlertDialog.Builder(board).setTitle(R.string.history_clear)
                .setMessage(R.string.history_clear_question)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.history_clear, (d, i) -> submit(() -> {
                    store.clear();
                    onBoard(this::show);
                }, R.string.history_unavailable)).show();
    }

    private void confirmRestore(CheckpointStore.Entry entry, String label) {
        if (entry.reason == null) {
            warn(R.string.history_damaged);
            return;
        }
        new AlertDialog.Builder(board).setTitle(R.string.history_restore)
                .setMessage(board.getString(R.string.history_question, label))
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.history_restore, (d, i) -> restore(entry, null)).show();
    }

    void openLibraryGame(byte[] snapshot) {
        restore(null, snapshot);
    }

    private void restore(CheckpointStore.Entry entry, byte[] snapshot) {
        byte[] outgoing = board.ctrl.toByteArray();
        if (outgoing == null || outgoing.length > CheckpointStore.MAX_BYTES) {
            warn(R.string.history_restore_failed);
            return;
        }
        String title = board.ctrl.checkpointTitle();
        submit(() -> {
            int version = entry == null ? Game.STATE_VERSION : entry.version;
            CheckpointStore.SwitchBoard change = data -> switchBoard(data, version, outgoing);
            long now = System.currentTimeMillis();
            boolean restored = entry == null
                    ? store.replace(snapshot, now, title, outgoing, change)
                    : store.restore(entry, now, title, outgoing, change);
            if (!restored) onBoard(() -> warn(R.string.history_restore_failed));
        }, R.string.history_restore_failed);
    }

    // Only the worker waits. Keep subsequent writes behind this restore decision.
    private boolean switchBoard(byte[] data, int version, byte[] outgoing) {
        FutureTask<Boolean> change = new FutureTask<>(() -> {
            if (board.isDestroyed() || board.isFinishing() || board.ctrl.isGuiPaused() ||
                    !board.ctrl.restoreCheckpoint(data, version, outgoing)) return false;
            board.checkpointRestored();
            return true;
        });
        board.runOnUiThread(change);
        boolean interrupted = false;
        try {
            for (;;) {
                try {
                    return change.get();
                } catch (InterruptedException e) {
                    interrupted = true;
                } catch (ExecutionException e) {
                    throw new IllegalStateException(e.getCause());
                }
            }
        } finally {
            if (interrupted) Thread.currentThread().interrupt();
        }
    }
}

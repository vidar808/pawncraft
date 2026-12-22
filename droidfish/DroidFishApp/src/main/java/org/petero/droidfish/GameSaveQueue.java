package org.petero.droidfish;

import android.os.Handler;
import android.os.Looper;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.petero.droidfish.GameStateStore.Result;

/** One main-thread save session per board. Only the disk writer is shared. */
final class GameSaveQueue {
    interface Listener { void changed(Result result); }

    private static final Executor writer = Executors.newSingleThreadExecutor();
    private static final Handler main = new Handler(Looper.getMainLooper());
    private CountDownLatch pending;
    private Result last = Result.SAVED;
    private Listener visible;

    // Retire any late callback and Retry from the outgoing game,
    // even when both games use the same Activity.
    void gameReplaced() {
        pending = null;
        last = Result.SAVED;
        if (visible != null) visible.changed(last);
    }

    void save(GameStateStore store, byte[] data) {
        String task = store.instance();
        CountDownLatch done = new CountDownLatch(1);
        pending = done;
        writer.execute(() -> {
            Result result = store.persist(data, task);
            main.post(() -> {
                if (pending != done) return;
                pending = null;
                last = result;
                if (visible != null) visible.changed(result);
            });
            done.countDown();
        });
    }

    void resume(Listener listener, boolean restoredBackup) {
        visible = listener;
        if (restoredBackup && last == Result.SAVED) last = Result.BACKUP;
        listener.changed(last);
    }

    void pause(Listener listener) {
        if (visible == listener) visible = null;
    }

    void stopping() {
        // Let the pause write finish before the process becomes killable.
        // Never wait indefinitely for stalled storage or for a UI callback.
        if (pending != null) {
            try {
                pending.await(500, TimeUnit.MILLISECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }
}

package org.petero.droidfish;

import android.os.Handler;
import android.os.Looper;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.petero.droidfish.GameStateStore.Result;

/** One ordered writer for all board activities. All entry points run on the main thread. */
final class GameSaveQueue {
    interface Listener { void changed(Result result); }

    private static final Executor writer = Executors.newSingleThreadExecutor();
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static CountDownLatch pending;
    private static Result last = Result.SAVED;
    private static Listener visible;

    static void save(GameStateStore store, byte[] data) {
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

    static void resume(Listener listener, boolean restoredBackup) {
        visible = listener;
        if (restoredBackup) last = Result.BACKUP;
        listener.changed(last);
    }

    static void pause(Listener listener) {
        if (visible == listener) visible = null;
    }

    static void stopping() {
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

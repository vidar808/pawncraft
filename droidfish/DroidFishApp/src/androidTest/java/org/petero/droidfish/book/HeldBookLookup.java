package org.petero.droidfish.book;

import java.lang.reflect.Field;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Hold a cold database lookup without blocking the UI or engine monitor. */
public final class HeldBookLookup implements AutoCloseable {
    private final CountDownLatch gate = new CountDownLatch(1);
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    final LocalExplorerBook provider;

    public HeldBookLookup(boolean imported) throws ReflectiveOperationException {
        DroidBook book = DroidBook.getInstance();
        book.shutdownExplorer();
        Field field = DroidBook.class.getDeclaredField(imported ? "importedExplorerBook" : "localExplorerBook");
        field.setAccessible(true);
        provider = (LocalExplorerBook)field.get(book);
        Field worker = LocalExplorerBook.class.getDeclaredField("executor");
        worker.setAccessible(true);
        worker.set(provider, executor);
        executor.submit(() -> {
            try { gate.await(); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        });
    }

    public void release() {
        gate.countDown();
    }

    @Override public void close() {
        release();
        DroidBook.getInstance().shutdownExplorer();
        executor.shutdownNow();
    }
}

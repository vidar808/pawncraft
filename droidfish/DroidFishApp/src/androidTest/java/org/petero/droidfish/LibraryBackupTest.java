package org.petero.droidfish;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.net.Uri;

import androidx.core.content.FileProvider;
import androidx.test.espresso.intent.Intents;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.intent.matcher.IntentMatchers.hasAction;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.Assert.*;

public class LibraryBackupTest extends BoardTestFixture {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();
    private static final String A = "[Event \"Café\"]\n[White \"Ada\"]\n\n" + MoveHistoryTest.GAME + "\n";
    private static final String B = "1. d4 d5 {非公開} *\n";
    private static final String C = "1. c4 *\n";

    private File file(String name) {
        return new File(tmp.getRoot(), name);
    }

    private LibraryStore store(String name) {
        return new LibraryStore(activity, file(name));
    }

    private void seed(LibraryStore db) throws Exception {
        assertEquals(1, db.add(A));
        assertEquals(1, db.add(B));
        db.favorite(db.index().entries.get(1).id, true);
    }

    private byte[] backup() throws Exception {
        try (LibraryStore db = store("source")) {
            seed(db);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            int length = LibraryBackup.write(db, out);
            assertEquals(out.size(), length);
            return out.toByteArray();
        }
    }

    private void verifyCopy() throws Exception {
        try (LibraryStore db = store("copy")) {
            LibraryStore.Index index = db.index();
            assertEquals(2, index.entries.size());
            assertEquals(B, db.read(index.entries.get(0).id));
            assertFalse(index.entries.get(0).favorite);
            assertEquals(A, db.read(index.entries.get(1).id));
            assertTrue(index.entries.get(1).favorite);
        }
    }

    @Test public void mergeKeepsExistingGamesAndBothSetsOfFavorites() throws Exception {
        byte[] data = backup();
        try (LibraryStore db = store("copy")) {
            db.add(B);
            db.favorite(db.index().entries.get(0).id, true);
            db.add(C);
            LibraryStore.Summary first = db.restore(() -> new ByteArrayInputStream(data));
            assertEquals(1, first.added);
            assertEquals(1, first.starred);
            LibraryStore.Summary again = db.restore(() -> new ByteArrayInputStream(data));
            assertEquals(0, again.added);
            assertEquals(0, again.starred);
            LibraryStore.Index index = db.index();
            assertEquals(3, index.entries.size());
            for (int i = 0; i < 3; i++) {
                LibraryStore.Entry entry = index.entries.get(i);
                assertEquals(new String[]{A, C, B}[i], db.read(entry.id));
                assertEquals(i != 1, entry.favorite);
            }
        }
    }

    private void reject(LibraryStore db, byte[] data) {
        assertThrows(IOException.class, () -> db.restore(() -> new ByteArrayInputStream(data)));
    }

    @Test public void invalidOrInterruptedBackupRollsBackGamesAndStars() throws Exception {
        byte[] data = backup();
        try (LibraryStore db = store("copy")) {
            db.add(A);
            for (int cut : new int[]{0, 1, 12, 18, data.length - 33, data.length - 1, data.length + 1})
                reject(db, Arrays.copyOf(data, cut));
            for (int offset : new int[]{0, 7, 8, 12, 13, data.length - 1}) {
                byte[] broken = data.clone();
                broken[offset] ^= 0x7f;
                reject(db, broken);
            }
            // Even an intact checksum cannot turn illegal movetext into an importable game.
            byte[] illegal = data.clone();
            int second = 12 + 5 + A.getBytes(UTF_8).length + 5;
            assertEquals('4', illegal[second + 4]);
            illegal[second + 4] = '7';
            int end = illegal.length - 32;
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(Arrays.copyOf(illegal, end));
            System.arraycopy(hash, 0, illegal, end, hash.length);
            reject(db, illegal);
            assertThrows(IOException.class, () -> db.restore(() -> new ByteArrayInputStream(data) {
                @Override public void close() throws IOException { throw new IOException("provider failure"); }
            }));
            assertEquals(1, db.index().entries.size());
            assertFalse(db.index().entries.get(0).favorite);
            assertEquals(A, db.read(db.index().entries.get(0).id));
            LibraryStore.Summary result = db.restore(() -> new ByteArrayInputStream(data));
            assertEquals(1, result.starred);
            assertEquals(1, result.added);
        }
        verifyCopy();
    }

    @Test public void fullLibraryRoundTripAndCapacityRollback() throws Exception {
        File document = tmp.newFile();
        try (LibraryStore source = store("source"); FileOutputStream out = new FileOutputStream(document)) {
            String padding = new String(new char[LibraryStore.GAME_LIMIT]).replace((char) 0, 'x');
            for (int i = 0; i < LibraryStore.MAX_BYTES / LibraryStore.GAME_LIMIT; i++) {
                String start = "1. e4 {" + i + " ";
                String tail = "} *\n";
                source.add(start + padding.substring(start.length() + tail.length()) + tail);
            }
            assertEquals(LibraryStore.MAX_BYTES, source.index().bytes);
            assertTrue(LibraryBackup.write(source, out) > LibraryStore.MAX_BYTES);
        }
        try (LibraryStore db = store("copy")) {
            db.add(C);
            assertThrows(LibraryStore.Full.class, () -> db.restore(() -> new FileInputStream(document)));
            assertEquals(1, db.index().entries.size());
            long id = db.index().entries.get(0).id;
            assertEquals(C, db.read(id));
            db.delete(id);
            db.restore(() -> new FileInputStream(document));
            assertEquals(LibraryStore.MAX_BYTES, db.index().bytes);
            assertEquals(0, db.restore(() -> new FileInputStream(document)).added);
        }
    }

    private void tap(int id) {
        TestWindows.retry(() -> onView(withId(id)).inRoot(isDialog()).perform(click()));
    }

    private void drain() throws Exception {
        instrumentation.waitForIdleSync();
        CountDownLatch done = new CountDownLatch(1);
        GameLibrary.worker.execute(done::countDown);
        assertTrue(done.await(10, TimeUnit.SECONDS));
        instrumentation.waitForIdleSync();
    }

    private void show(String name) {
        main(() -> {
            activity.library = new GameLibrary(activity, file(name));
            activity.library.show();
        });
        TestWindows.retry(() -> onView(withId(R.id.library_search)).inRoot(isDialog())
                .check(matches(isDisplayed())));
    }

    @Test public void emptyLibraryAndPartialExportFailWithoutChangingSource() throws Exception {
        File folder = new File(activity.getFilesDir(), "shared");
        assertTrue(folder.isDirectory() || folder.mkdir());
        File document = File.createTempFile("partial", ".pcgames", folder);
        Uri uri = FileProvider.getUriForFile(activity, activity.getPackageName() + ".fileprovider", document);
        try (LibraryStore db = store("copy")) {
            assertThrows(IOException.class, () -> LibraryBackup.write(db, new ByteArrayOutputStream()));
            seed(db);
            assertThrows(IOException.class, () -> StorageImport.writeDocument(activity, uri, out -> {
                out.write(new byte[]{'P', 'C', 'G', 'L'});
                throw new IOException("Interrupted write");
            }));
            assertThrows(IOException.class, () -> db.restore(() -> new FileInputStream(document)));
            assertThrows(StorageImport.ExistingDocument.class, () ->
                    StorageImport.writeDocument(activity, uri, out -> LibraryBackup.write(db, out)));
        } finally {
            assertTrue(document.delete());
        }
        verifyCopy();
    }

    @Test public void filteredBackupAndConfirmedRestoreThroughDocuments() throws Exception {
        try (LibraryStore db = store("source")) { seed(db); }
        String original = activity.ctrl.libraryPgn();
        File folder = new File(activity.getFilesDir(), "shared");
        assertTrue(folder.isDirectory() || folder.mkdir());
        File document = File.createTempFile("backup", ".pcgames", folder);
        Uri uri = FileProvider.getUriForFile(activity, activity.getPackageName() + ".fileprovider", document);
        Intents.init();
        try {
            for (String action : new String[]{Intent.ACTION_CREATE_DOCUMENT, Intent.ACTION_OPEN_DOCUMENT})
                Intents.intending(hasAction(action)).respondWith(new Instrumentation.ActivityResult(
                        Activity.RESULT_OK, new Intent().setData(uri)));
            show("source");
            tap(R.id.library_favorites);
            tap(R.id.library_files);
            tap(R.id.library_backup);
            tap(android.R.id.button1);
            drain();
            Intents.intended(hasAction(Intent.ACTION_CREATE_DOCUMENT));
            assertTrue(document.length() > 0);
            byte[] before = TestFiles.read(document);
            try (LibraryStore db = store("source")) {
                assertThrows(StorageImport.ExistingDocument.class, () ->
                        StorageImport.writeDocument(activity, uri, out -> LibraryBackup.write(db, out)));
            }
            assertArrayEquals(before, TestFiles.read(document));
            show("copy");
            tap(R.id.library_files);
            tap(R.id.library_restore);
            tap(android.R.id.button2);
            drain();
            try (LibraryStore db = store("copy")) { assertTrue(db.index().entries.isEmpty()); }
            tap(R.id.library_files);
            tap(R.id.library_restore);
            tap(android.R.id.button1);
            drain();
            Intents.intended(hasAction(Intent.ACTION_OPEN_DOCUMENT), Intents.times(2));
            verifyCopy();
            assertEquals(original, activity.ctrl.libraryPgn());
            tap(android.R.id.button2);
        } finally {
            Intents.release();
            assertTrue(document.delete());
        }
    }

    @Test public void pickerCancellationAndWrongFileKeepLibrary() throws Exception {
        try (LibraryStore db = store("copy")) { seed(db); }
        Intents.init();
        try {
            Intents.intending(hasAction(Intent.ACTION_OPEN_DOCUMENT)).respondWith(
                    new Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null));
            show("copy");
            tap(R.id.library_files);
            tap(R.id.library_restore);
            tap(android.R.id.button2);
            Intents.intended(hasAction(Intent.ACTION_OPEN_DOCUMENT));
            main(() -> activity.library.result(GameLibrary.RESTORE, Activity.RESULT_OK,
                    new Intent().setData(Uri.fromFile(file("copy")))));
            onView(withText(R.string.library_restore_failed)).inRoot(isDialog()).check(matches(isDisplayed()));
            tap(android.R.id.button1);
            verifyCopy();
        } finally {
            Intents.release();
        }
    }
}

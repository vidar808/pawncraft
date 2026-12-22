package org.petero.droidfish;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import android.os.Bundle;

import androidx.core.content.FileProvider;
import androidx.test.espresso.intent.Intents;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static androidx.test.espresso.Espresso.onData;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.replaceText;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.intent.matcher.IntentMatchers.hasAction;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasToString;
import static org.hamcrest.Matchers.not;
import static org.junit.Assert.*;

public class LibraryBulkTest extends BoardTestFixture {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();
    private static final String A = "[White \"Anna\"]\n[Event \"Club\"]\n\n"
            + "1. e4 e5 $1 {Study} (1... c5) 2. Nf3 *\n";
    private static final String B = "[White \"Bob\"]\n[Event \"Other\"]\n\n1. c4 e5 *\n";
    private static final String C = "[White \"Léo\"]\n[Event \"Club\"]\n\n1. d4 d5 *\n";

    private File file() { return new File(tmp.getRoot(), "bulk.db"); }
    private LibraryStore store() { return new LibraryStore(activity, file()); }

    private void seed() throws Exception {
        try (LibraryStore db = store()) {
            assertEquals(3, db.add(A + "\n" + B + "\n" + C));
            db.organize(1, new LibraryGroups("Weekend", "Pins"));
            db.favorite(3, true);
        }
    }

    @Test public void addRemoveAndUndoPersistWithoutChangingGames() throws Exception {
        seed();
        long[] ids = {3, 1};
        LibraryGroups names = new LibraryGroups("Training", "pins, 戦術");
        try (LibraryStore db = store()) {
            assertEquals(2, db.organizeSelected(ids, names, false));
            assertEquals(0, db.organizeSelected(ids, names, false));
            assertTrue(db.index().entries.get(1).groups.isEmpty());
            assertEquals("Pins, 戦術", db.index().entries.get(2).groups.tagsText());
            assertEquals(2, db.index().undoCount);
            db.favorite(3, false);
            db.organize(2, new LibraryGroups("Own", ""));
        }
        try (LibraryStore db = store()) {
            db.undo(db.index().undoToken);
            assertFalse(db.index().entries.get(0).favorite);
            assertTrue(db.index().entries.get(0).groups.isEmpty());
            assertEquals("Own", db.index().entries.get(1).groups.collectionsText());
            assertEquals("Weekend", db.index().entries.get(2).groups.collectionsText());
            assertEquals("Pins", db.index().entries.get(2).groups.tagsText());
            assertEquals(0, db.index().undoCount);
            assertEquals(1, db.organizeSelected(ids, new LibraryGroups("", "PINS"), true));
            assertEquals("Weekend", db.index().entries.get(2).groups.collectionsText());
            assertTrue(db.index().tags.isEmpty());
            db.undo(db.index().undoToken);
            assertEquals("Pins", db.index().entries.get(2).groups.tagsText());
            assertEquals(A, db.read(1));
            assertEquals(B, db.read(2));
            assertEquals(C, db.read(3));
        }
    }

    @Test public void failedEditsRollBackAndStaleUndoCannotOverwriteChanges() throws Exception {
        seed();
        long[] ids = {1, 3};
        LibraryGroups names = new LibraryGroups("Training", "new");
        try (LibraryStore db = store()) {
            db.organize(3, new LibraryGroups("", "a,b,c,d,e,f,g,h"));
            db.organizeSelected(new long[]{1}, new LibraryGroups("First", ""), false);
            long first = db.index().undoToken;
            assertThrows(LibraryGroups.Invalid.class, () -> db.organizeSelected(ids, names, false));
            assertThrows(IOException.class, () -> db.organizeSelected(new long[]{1, 99}, names, false));
            assertThrows(IOException.class, () -> db.organizeSelected(new long[]{1, 1}, names, false));
            assertEquals(first, db.index().undoToken);
            assertFalse(db.index().collections.contains("Training"));
            assertFalse(db.index().tags.contains("new"));
            db.organizeSelected(ids, new LibraryGroups("Second", ""), false);
            long second = db.index().undoToken;
            assertThrows(IOException.class, () -> db.undo(first));
            assertEquals(second, db.index().undoToken);
            db.organize(3, new LibraryGroups("Later", ""));
            assertThrows(IOException.class, () -> db.undo(second));
            assertEquals("Later", db.index().entries.get(0).groups.collectionsText());
            db.organizeSelected(ids, names, false);
            long third = db.index().undoToken;
            db.delete(1);
            assertThrows(IOException.class, () -> db.undo(third));
            assertTrue(db.index().entries.get(0).groups.tags.contains("new"));
        }
    }

    @Test public void fullLibraryUndoIsLocalAndAConflictingMergeInvalidatesIt() throws Exception {
        StringBuilder games = new StringBuilder();
        long[] ids = new long[LibraryStore.MAX_GAMES];
        for (int i = 0; i < ids.length; i++) {
            games.append("[Event \"").append(i).append("\"]\n\n1. e4 *\n\n");
            ids[i] = i + 1;
        }
        try (LibraryStore db = store()) {
            assertEquals(ids.length, db.add(games.toString()));
            int bytes = db.index().bytes;
            LibraryGroups names = new LibraryGroups("Practice", "Pins");
            assertEquals(ids.length, db.organizeSelected(ids, names, false));
            assertEquals(ids.length, db.index().undoCount);
            db.undo(db.index().undoToken);
            assertTrue(db.index().tags.isEmpty());
            assertEquals(bytes, db.index().bytes);
            db.organizeSelected(new long[]{1, 2}, names, false);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            LibraryBackup.write(db, out);
            try (LibraryStore copy = new LibraryStore(activity, new File(tmp.getRoot(), "restored"))) {
                copy.restore(() -> new ByteArrayInputStream(out.toByteArray()));
                assertEquals(0, copy.index().undoCount);
                copy.organizeSelected(new long[]{1}, new LibraryGroups("", "Fork"), false);
                out.reset();
                LibraryBackup.write(copy, out);
            }
            long token = db.index().undoToken;
            assertEquals(0, db.restore(() -> new ByteArrayInputStream(out.toByteArray())).added);
            assertThrows(IOException.class, () -> db.undo(token));
            assertTrue(db.index().tags.contains("Fork"));
            assertEquals(bytes, db.index().bytes);
        }
    }

    @Test public void upgradeFromOrganizedLibraryPreservesMemberships() throws Exception {
        try (SQLiteDatabase db = SQLiteDatabase.openOrCreateDatabase(file(), null)) {
            db.execSQL("CREATE TABLE games (id INTEGER PRIMARY KEY AUTOINCREMENT, label TEXT NOT NULL,"
                    + "favorite INTEGER NOT NULL, pgn BLOB NOT NULL, size INTEGER NOT NULL,"
                    + "collections TEXT NOT NULL,tags TEXT NOT NULL,result TEXT NOT NULL,opening TEXT NOT NULL)");
            byte[] bytes = A.getBytes(UTF_8);
            db.execSQL("INSERT INTO games VALUES(44,'Anna',1,?,?,'Study','Tactic','*','C40')",
                    new Object[]{bytes, bytes.length});
            db.setVersion(2);
        }
        try (LibraryStore db = store()) {
            assertEquals(0, db.index().undoCount);
            assertEquals(1, db.organizeSelected(new long[]{44}, new LibraryGroups("study", "tactic"), true));
            db.undo(db.index().undoToken);
            assertTrue(db.index().entries.get(0).matches(new LibraryQuery("c40"), true, "Study", "Tactic", "*"));
            assertEquals(A, db.read(44));
        }
    }

    @Test public void exportSelectedInOrderWithHeadersAndRejectMissingIds() throws Exception {
        Bundle pending = new Bundle();
        pending.putLong("libraryExport", 44);
        Bundle restored = new Bundle();
        new GameLibrary(activity, pending).saveState(restored);
        assertArrayEquals(new long[]{44}, restored.getLongArray("libraryExportIds"));
        restored.putLongArray("libraryExportIds", new long[]{4, 3, 1});
        new GameLibrary(activity, restored).saveState(pending);
        assertArrayEquals(new long[]{4, 3, 1}, pending.getLongArray("libraryExportIds"));
        seed();
        try (LibraryStore db = store()) {
            db.add("1. Nf3 *");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            assertEquals(db.exportPgn(new long[]{4, 3, 1}, out), out.size());
            String pgn = new String(out.toByteArray(), UTF_8);
            assertEquals("[Event \"?\"]\n\n1. Nf3 *\n\n" + C + "\n" + A, pgn);
            try (LibraryStore copy = new LibraryStore(activity, new File(tmp.getRoot(), "copy"))) {
                assertEquals(3, copy.add(pgn));
                assertEquals(A, copy.read(3));
            }
            assertThrows(IOException.class, () -> db.exportPgn(new long[0], out));
            assertThrows(IOException.class, () -> db.exportPgn(new long[]{2, 2}, out));
            db.delete(2);
            assertThrows(IOException.class, () -> db.exportPgn(new long[]{1, 2}, out));
            assertEquals(A, db.read(1));
        }
    }

    private void tap(int id) {
        TestWindows.retry(() -> onView(withId(id)).inRoot(isDialog()).perform(click()));
    }

    private void expect(int id) {
        TestWindows.retry(() -> onView(withId(id)).inRoot(isDialog()).check(matches(isDisplayed())));
    }

    private void selectClub() throws Exception {
        seed();
        main(() -> {
            activity.library = new GameLibrary(activity, file());
            activity.library.show();
        });
        expect(R.id.library_search);
        onView(withId(R.id.library_search)).inRoot(isDialog()).perform(replaceText("Club"));
        tap(R.id.library_select);
        onView(withId(android.R.id.button1)).inRoot(isDialog()).check(matches(not(isEnabled())));
        tap(R.id.library_all);
        onView(withText("2 of 2 selected")).inRoot(isDialog()).check(matches(isDisplayed()));
    }

    private void changeAnna() {
        onData(hasToString(containsString("Anna"))).inAdapterView(withId(R.id.library_selection))
                .inRoot(isDialog()).perform(click());
    }

    @Test public void filteredSelectionCancelEditAndUndoOnBoard() throws Exception {
        String board = activity.ctrl.libraryPgn();
        selectClub();
        changeAnna();
        onView(withText("1 of 2 selected")).inRoot(isDialog()).check(matches(isDisplayed()));
        tap(android.R.id.button1);
        tap(android.R.id.button2);
        changeAnna();
        tap(android.R.id.button1);
        tap(android.R.id.button1);
        expect(R.id.library_names_error);
        onView(withId(R.id.library_tags)).inRoot(isDialog()).perform(replaceText("Attack"));
        tap(android.R.id.button1);
        expect(R.id.library_undo);
        try (LibraryStore db = store()) {
            assertEquals(2, db.index().undoCount);
            assertTrue(db.index().entries.get(1).groups.isEmpty());
        }
        tap(R.id.library_undo);
        tap(android.R.id.button2);
        tap(R.id.library_undo);
        tap(android.R.id.button1);
        expect(R.id.library_select);
        tap(android.R.id.button2);
        assertEquals(board, activity.ctrl.libraryPgn());
        try (LibraryStore db = store()) {
            assertEquals(0, db.index().undoCount);
            assertFalse(db.index().tags.contains("Attack"));
            assertTrue(db.index().entries.get(0).favorite);
        }
    }

    @Test public void selectedDocumentExportsOnlyMatchesAndProtectsExistingFile() throws Exception {
        selectClub();
        File folder = new File(activity.getFilesDir(), "shared");
        assertTrue(folder.isDirectory() || folder.mkdir());
        File target = File.createTempFile("selected", ".pgn", folder);
        Uri uri = FileProvider.getUriForFile(activity, activity.getPackageName() + ".fileprovider", target);
        Intents.init();
        try {
            Intents.intending(hasAction(Intent.ACTION_CREATE_DOCUMENT)).respondWith(
                    new Instrumentation.ActivityResult(Activity.RESULT_OK, new Intent().setData(uri)));
            tap(android.R.id.button3);
            instrumentation.waitForIdleSync();
            CountDownLatch done = new CountDownLatch(1);
            GameLibrary.worker.execute(done::countDown);
            assertTrue(done.await(15, TimeUnit.SECONDS));
            Intents.intended(hasAction(Intent.ACTION_CREATE_DOCUMENT));
            try (LibraryStore db = store()) {
                assertThrows(StorageImport.ExistingDocument.class, () -> StorageImport.writeDocument(
                        activity, uri, out -> db.exportPgn(new long[]{2}, out)));
                assertEquals(C + "\n" + A, new String(TestFiles.read(target), UTF_8));
            }
        } finally {
            Intents.release();
            assertTrue(target.delete());
        }
    }

    @Test public void canceledPickerAndSelectionLeaveGamesUnchanged() throws Exception {
        selectClub();
        Intents.init();
        try {
            Intents.intending(hasAction(Intent.ACTION_CREATE_DOCUMENT)).respondWith(
                    new Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null));
            tap(android.R.id.button3);
            expect(R.id.library_select);
            tap(R.id.library_select);
            tap(android.R.id.button2);
            expect(R.id.library_search);
            onView(withId(R.id.library_search)).inRoot(isDialog()).check(matches(withText("Club")));
            tap(android.R.id.button2);
            try (LibraryStore db = store()) {
                assertEquals(0, db.index().undoCount);
                assertEquals(3, db.index().entries.size());
                assertEquals(A, db.read(1));
            }
        } finally {
            Intents.release();
        }
    }
}

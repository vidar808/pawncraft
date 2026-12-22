package org.petero.droidfish;

import android.database.sqlite.SQLiteDatabase;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;

import static androidx.test.espresso.Espresso.onData;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.replaceText;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasToString;
import static org.junit.Assert.*;

public class LibraryOrganizationTest extends BoardTestFixture {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();
    private static final String A = "[White \"Anna\"]\n[Black \"Léo\"]\n[Event \"Spring\"]\n"
            + "[ECO \"C50\"]\n[Opening \"Italian Game\"]\n\n1. e4 e5 2. Nf3 Nc6 3. Bc4 {Study} *\n";
    private static final String B = "[White \"Sam\"]\n\n1. d4 d5 1-0\n";

    private File file(String name) { return new File(tmp.getRoot(), name); }
    private LibraryStore store(String name) { return new LibraryStore(activity, file(name)); }

    @Test public void upgradeKeepsOriginalGameIdBytesAndFavorite() throws Exception {
        try (SQLiteDatabase db = SQLiteDatabase.openOrCreateDatabase(file("old"), null)) {
            db.execSQL("CREATE TABLE games (id INTEGER PRIMARY KEY AUTOINCREMENT, label TEXT NOT NULL,"
                    + "favorite INTEGER NOT NULL DEFAULT 0, pgn BLOB NOT NULL, size INTEGER NOT NULL)");
            db.execSQL("CREATE INDEX game_size ON games(size)");
            byte[] game = A.getBytes(UTF_8);
            db.execSQL("INSERT INTO games VALUES (19,'Anna',1,?,?)", new Object[]{game, game.length});
            db.setVersion(1);
        }
        try (LibraryStore db = store("old")) {
            LibraryStore.Entry game = db.index().entries.get(0);
            assertEquals(19, game.id);
            assertTrue(game.favorite);
            assertTrue(game.groups.isEmpty());
            assertTrue(game.matches(new LibraryQuery("italian"), true, null, null, "*"));
            db.organize(game.id, new LibraryGroups("League, Practice", "endgame, Tactics"));
        }
        try (LibraryStore db = store("old")) {
            LibraryStore.Entry game = db.index().entries.get(0);
            assertEquals(A, db.read(19));
            assertEquals(A.getBytes(UTF_8).length, db.index().bytes);
            assertTrue(game.matches(new LibraryQuery("tacTics C50 Practice italian"), true, "PRACTICE", "tactics", "*"));
            assertFalse(game.matches(new LibraryQuery("anna"), false, "League", "end", "*"));
            assertFalse(game.matches(new LibraryQuery("anna"), false, "League", "endgame", "1-0"));
            assertEquals(0, db.add(A));
            assertEquals(2, db.index().collections.size());
            db.organize(19, LibraryGroups.EMPTY);
            assertTrue(db.index().tags.isEmpty());
            assertTrue(db.index().collections.isEmpty());
            assertTrue(db.index().entries.get(0).favorite);
        }
    }

    @Test public void normalizeNamesEnforceLimitsAndKeepSharedMemberships() throws Exception {
        LibraryGroups names = new LibraryGroups(" Training, training , ", "Café, CAFE\u0301, 戦術, 戦術");
        assertEquals(1, names.collections.size());
        assertEquals(2, names.tags.size());
        assertTrue(names.tags.contains("café"));
        String limit = "1234567890123456789012345678901234567890";
        new LibraryGroups(limit, "a,b,c,d,e,f,g,h");
        assertThrows(LibraryGroups.Invalid.class, () -> new LibraryGroups(limit + "x", ""));
        assertThrows(LibraryGroups.Invalid.class, () -> new LibraryGroups("", "a,b,c,d,e,f,g,h,i"));
        assertThrows(LibraryGroups.Invalid.class, () -> new LibraryGroups("a\nb", "x"));
        try (LibraryStore db = store("games")) {
            db.add(A + "\n" + B);
            for (LibraryStore.Entry entry : db.index().entries) db.organize(entry.id, names);
            LibraryStore.Entry first = db.index().entries.get(0);
            assertTrue(first.matches(new LibraryQuery("戦術"), false, "training", "café", "1-0"));
            db.delete(first.id);
            assertThrows(IOException.class, () -> db.organize(first.id, LibraryGroups.EMPTY));
            assertEquals(1, db.index().collections.size());
            assertEquals(2, db.index().tags.size());
            assertEquals(A, db.read(db.index().entries.get(0).id));
        }
    }

    private byte[] export(LibraryStore db) throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        LibraryBackup.write(db, bytes);
        return bytes.toByteArray();
    }

    @Test public void restoreBothFormatsAndMergeDuplicateMemberships() throws Exception {
        byte[] legacy, organized;
        try (LibraryStore db = store("source")) {
            db.add(A + "\n" + B);
            legacy = export(db);
            assertEquals(1, ByteBuffer.wrap(legacy).getInt(4));
            long id = db.index().entries.get(1).id;
            db.favorite(id, true);
            db.organize(id, new LibraryGroups("Club, Training", "戦術, Fork"));
            organized = export(db);
            assertEquals(2, ByteBuffer.wrap(organized).getInt(4));
        }
        try (LibraryStore db = store("dest")) {
            assertEquals(2, db.restore(() -> new ByteArrayInputStream(legacy)).added);
            long id = db.index().entries.get(1).id;
            db.organize(id, new LibraryGroups("Local, club", "Pins"));
            assertEquals(0, db.restore(() -> new ByteArrayInputStream(organized)).added);
            assertEquals(0, db.restore(() -> new ByteArrayInputStream(legacy)).added);
            assertEquals(0, db.restore(() -> new ByteArrayInputStream(organized)).added);
            LibraryStore.Entry game = db.index().entries.get(1);
            assertEquals(A, db.read(id));
            assertEquals(3, game.groups.collections.size());
            assertEquals(3, game.groups.tags.size());
            assertTrue(game.matches(new LibraryQuery("leo 戦術"), true, "Local", "戦術", "*"));
        }
        try (LibraryStore db = store("empty")) {
            db.restore(() -> new ByteArrayInputStream(organized));
            assertArrayEquals(organized, export(db));
            assertTrue(db.index().entries.get(0).groups.isEmpty());
        }
    }

    @Test public void conflictsAndDamageRollBackNewGamesAndMemberships() throws Exception {
        byte[] data;
        try (LibraryStore db = store("source")) {
            db.add(A + "\n" + B);
            for (LibraryStore.Entry game : db.index().entries) {
                db.favorite(game.id, true);
                db.organize(game.id, new LibraryGroups("League", "tactics"));
            }
            data = export(db);
        }
        try (LibraryStore db = store("target")) {
            db.add(B);
            long id = db.index().entries.get(0).id;
            db.organize(id, new LibraryGroups("a,b,c,d,e,f,g,h", "existing"));
            assertThrows(LibraryGroups.Invalid.class, () -> db.restore(() -> new ByteArrayInputStream(data)));
            assertEquals(1, db.index().entries.size());
            assertEquals(8, db.index().collections.size());
            db.organize(id, new LibraryGroups("a", "existing"));
            byte[] before = export(db);
            byte[] damaged = data.clone();
            damaged[damaged.length - 1] ^= 1;
            assertThrows(IOException.class, () -> db.restore(() -> new ByteArrayInputStream(damaged)));
            assertArrayEquals(before, export(db));
            byte[] oversized = data.clone();
            ByteBuffer.wrap(oversized).putShort(17 + A.getBytes(UTF_8).length, (short) 65535);
            assertThrows(LibraryGroups.Invalid.class, () -> db.restore(() -> new ByteArrayInputStream(oversized)));
            assertArrayEquals(before, export(db));
        }
    }

    private void tap(int id) {
        TestWindows.retry(() -> onView(withId(id)).inRoot(isDialog()).perform(click()));
    }

    private void edit(int id, String value) {
        onView(withId(id)).inRoot(isDialog()).perform(replaceText(value));
    }

    private void select(int id, String value) {
        tap(id);
        TestWindows.retry(() -> onView(withText(value)).inRoot(isDialog()).perform(click()));
    }

    private void preview() {
        TestWindows.retry(() -> onData(hasToString(containsString("Anna")))
                .inAdapterView(withId(R.id.library_games)).inRoot(isDialog()).perform(click()));
        tap(R.id.library_organize);
    }

    @Test public void organizeCancelFilterAndResetOnBoard() throws Exception {
        String original = activity.ctrl.libraryPgn();
        try (LibraryStore db = store("ui")) {
            db.add(A + "\n" + B);
            db.favorite(db.index().entries.get(1).id, true);
        }
        main(() -> {
            activity.library = new GameLibrary(activity, file("ui"));
            activity.library.show();
        });
        preview();
        edit(R.id.library_collections, "Discard");
        tap(android.R.id.button2);
        tap(R.id.library_organize);
        onView(withId(R.id.library_collections)).inRoot(isDialog()).check(matches(withText("")));
        edit(R.id.library_collections, "Training");
        edit(R.id.library_tags, "a,b,c,d,e,f,g,h,i");
        tap(android.R.id.button1);
        onView(withId(R.id.library_names_error)).inRoot(isDialog()).check(matches(isDisplayed()));
        edit(R.id.library_tags, "Tactics, Pins");
        tap(android.R.id.button1);
        tap(R.id.library_favorites);
        edit(R.id.library_search, "Italian");
        tap(R.id.library_filters);
        select(R.id.filter_collection, "Training");
        select(R.id.filter_tag, "Pins");
        select(R.id.filter_result, "1-0");
        tap(android.R.id.button1);
        onView(withText(R.string.library_no_matches)).inRoot(isDialog()).check(matches(isDisplayed()));
        tap(R.id.library_filters);
        select(R.id.filter_result, "*");
        tap(android.R.id.button1);
        onView(withId(R.id.library_active)).inRoot(isDialog()).check(matches(withText(containsString("Training"))));
        preview();
        edit(R.id.library_tags, "");
        tap(android.R.id.button1);
        TestWindows.retry(() -> onView(withText(R.string.library_no_matches)).inRoot(isDialog())
                .check(matches(isDisplayed())));
        tap(R.id.library_filters);
        tap(android.R.id.button3);
        onData(hasToString(containsString("Sam"))).inAdapterView(withId(R.id.library_games))
                .inRoot(isDialog()).perform(click());
        tap(android.R.id.button2);
        tap(android.R.id.button2);
        assertEquals(original, activity.ctrl.libraryPgn());
        try (LibraryStore db = store("ui")) {
            assertTrue(db.index().tags.isEmpty());
            assertEquals(1, db.index().collections.size());
        }
    }
}

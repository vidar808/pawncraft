package org.petero.droidfish;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.util.LongSparseArray;

import org.petero.droidfish.activities.util.PGNFile;
import org.petero.droidfish.gamelogic.LibraryPgn;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

import static java.nio.charset.StandardCharsets.UTF_8;

/** Private collection. No expiry, automatic replacement or destructive database recovery. */
final class LibraryStore extends SQLiteOpenHelper {
    static final int MAX_GAMES = 500, MAX_BYTES = 16 << 20;
    static final int FILE_LIMIT = 2 << 20, GAME_LIMIT = 256 << 10;
    static final class Full extends IOException { }
    static final class TooLarge extends IOException { }

    static final class Entry {
        final long id;
        final String label;
        final boolean favorite;

        final LibraryGroups groups;
        final String result, opening;
        private final String searchText;

        Entry(Cursor c) throws LibraryGroups.Invalid {
            id = c.getLong(0);
            label = c.getString(1);
            favorite = c.getInt(2) != 0;
            groups = new LibraryGroups(c.getString(4), c.getString(5));
            result = c.getString(6);
            opening = c.getString(7);
            searchText = (label + "\n" + opening + "\n" + groups.collectionsText() + "\n"
                    + groups.tagsText()).toLowerCase(Locale.ROOT);
        }

        boolean matches(String key, boolean favorites, String collection, String tag, String outcome) {
            return (!favorites || favorite) && searchText.contains(key)
                    && (collection == null || groups.collections.contains(collection))
                    && (tag == null || groups.tags.contains(tag))
                    && (outcome == null || outcome.equals(result));
        }

        @Override public String toString() {
            return (favorite ? "★ " : "") + label
                    + (opening.isEmpty() ? "" : "\n" + opening)
                    + (groups.collections.isEmpty() ? "" : "\n▸ " + groups.collectionsText())
                    + (groups.tags.isEmpty() ? "" : "\n#" + android.text.TextUtils.join("  #", groups.tags));
        }
    }

    static final class Index {
        final List<Entry> entries = new ArrayList<>();
        final Set<String> collections = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        final Set<String> tags = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        int bytes, undoCount;
        long undoToken;
    }

    LibraryStore(Context context, File file) {
        // Android's default corruption handler deletes the database.
        super(context, file.getAbsolutePath(), null, 3, db -> {
            throw new android.database.sqlite.SQLiteDatabaseCorruptException("Game library");
        });
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE games (id INTEGER PRIMARY KEY AUTOINCREMENT, label TEXT NOT NULL,"
                + "favorite INTEGER NOT NULL DEFAULT 0, pgn BLOB NOT NULL, size INTEGER NOT NULL)");
        db.execSQL("CREATE INDEX game_size ON games(size)");
        addOrganizationColumns(db);
        createUndo(db);
    }

    private static void createUndo(SQLiteDatabase db) {
        // Retain one batch of original memberships only. Never copy the game blobs.
        db.execSQL("CREATE TABLE library_undo (seq INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "game_id INTEGER NOT NULL UNIQUE, collections TEXT NOT NULL, tags TEXT NOT NULL)");
        // A later edit, merge or deletion of a changed row invalidates the entire batch.
        String invalidate = " EXISTS (SELECT 1 FROM library_undo WHERE game_id=OLD.id)"
                + " BEGIN DELETE FROM library_undo; END";
        db.execSQL("CREATE TRIGGER undo_deleted AFTER DELETE ON games WHEN" + invalidate);
        db.execSQL("CREATE TRIGGER undo_edited AFTER UPDATE OF collections,tags ON games"
                + " WHEN (OLD.collections<>NEW.collections OR OLD.tags<>NEW.tags) AND" + invalidate);
    }

    private static void addOrganizationColumns(SQLiteDatabase db) {
        for (String column : new String[]{"collections", "tags", "result", "opening"})
            db.execSQL("ALTER TABLE games ADD COLUMN " + column + " TEXT NOT NULL DEFAULT ''");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int before, int after) {
        if (after != 3 || (before != 1 && before != 2))
            throw new IllegalStateException("Unsupported library version");
        if (before == 1) upgradeHeaders(db);
        createUndo(db);
    }

    private static void upgradeHeaders(SQLiteDatabase db) {
        addOrganizationColumns(db);
        // Index existing headers once on the library worker. Preserve every original BLOB and ID.
        try (Cursor rows = db.rawQuery("SELECT id,pgn FROM games ORDER BY id", null)) {
            while (rows.moveToNext()) {
                try {
                    String pgn = UTF_8.newDecoder().decode(ByteBuffer.wrap(rows.getBlob(1))).toString();
                    ContentValues values = new ContentValues();
                    headers(values, new LibraryPgn(pgn));
                    db.update("games", values, "id=?", new String[]{rows.getString(0)});
                } catch (IOException unreadable) {
                    // Leave new header fields blank for this row and continue indexing other games.
                }
            }
        }
    }

    private static void headers(ContentValues values, LibraryPgn parsed) {
        values.put("result", parsed.result());
        values.put("opening", parsed.opening());
    }

    Index index() throws LibraryGroups.Invalid {
        Index result = new Index();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT count(*),max(seq) FROM library_undo", null)) {
            c.moveToFirst();
            result.undoCount = c.getInt(0);
            result.undoToken = c.getLong(1);
        }
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT id,label,favorite,size,collections,tags,result,opening FROM games ORDER BY id DESC", null)) {
            while (c.moveToNext()) {
                Entry entry = new Entry(c);
                result.entries.add(entry);
                result.collections.addAll(entry.groups.collections);
                result.tags.addAll(entry.groups.tags);
                result.bytes += c.getInt(3);
            }
        }
        return result;
    }

    String read(long id) throws IOException {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT pgn FROM games WHERE id=?",
                new String[]{Long.toString(id)})) {
            if (!c.moveToFirst()) throw new IOException("Game unavailable");
            return UTF_8.newDecoder().decode(ByteBuffer.wrap(c.getBlob(0))).toString();
        }
    }

    void favorite(long id, boolean value) throws IOException {
        ContentValues values = new ContentValues();
        values.put("favorite", value);
        if (getWritableDatabase().update("games", values, "id=?", new String[]{Long.toString(id)}) != 1)
            throw new IOException("Game unavailable");
    }

    private static void memberships(ContentValues values, LibraryGroups groups) {
        values.put("collections", groups.collectionsText());
        values.put("tags", groups.tagsText());
    }

    void organize(long id, LibraryGroups groups) throws IOException {
        ContentValues values = new ContentValues();
        memberships(values, groups);
        if (getWritableDatabase().update("games", values, "id=?", new String[]{Long.toString(id)}) != 1)
            throw new IOException("Game unavailable");
    }

    private static void checkSelection(long[] ids) throws IOException {
        if (ids == null || ids.length == 0 || ids.length > MAX_GAMES)
            throw new IOException("Invalid selection");
        Set<Long> unique = new HashSet<>();
        for (long id : ids)
            if (id <= 0 || !unique.add(id)) throw new IOException("Invalid game ID");
    }

    int organizeSelected(long[] ids, LibraryGroups names, boolean remove) throws IOException {
        checkSelection(ids);
        if (names.isEmpty()) throw new LibraryGroups.Invalid();
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            List<ContentValues> originals = new ArrayList<>();
            for (long id : ids) {
                LibraryGroups before;
                try (Cursor c = db.rawQuery("SELECT collections,tags FROM games WHERE id=?",
                        new String[]{Long.toString(id)})) {
                    if (!c.moveToFirst()) throw new IOException("Game unavailable");
                    before = new LibraryGroups(c.getString(0), c.getString(1));
                }
                LibraryGroups after = remove ? before.without(names) : before.union(names);
                if (before.collections.equals(after.collections) && before.tags.equals(after.tags)) continue;
                ContentValues old = new ContentValues();
                old.put("game_id", id);
                memberships(old, before);
                originals.add(old);
                organize(id, after);
            }
            // Keep the prior undo on a no-op. Install the new one after all triggers have run.
            if (!originals.isEmpty()) {
                db.delete("library_undo", null, null);
                for (ContentValues old : originals) db.insertOrThrow("library_undo", null, old);
            }
            db.setTransactionSuccessful();
            return originals.size();
        } finally {
            db.endTransaction();
        }
    }

    void undo(long token) throws IOException {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            LongSparseArray<LibraryGroups> originals = new LongSparseArray<>();
            long latest = 0;
            try (Cursor c = db.rawQuery("SELECT seq,game_id,collections,tags FROM library_undo ORDER BY seq", null)) {
                while (c.moveToNext()) {
                    latest = c.getLong(0);
                    originals.put(c.getLong(1), new LibraryGroups(c.getString(2), c.getString(3)));
                }
            }
            // A stale confirmation must never undo a newer batch.
            if (latest == 0 || latest != token) throw new IOException("Undo unavailable");
            db.delete("library_undo", null, null);
            for (int i = 0; i < originals.size(); i++)
                organize(originals.keyAt(i), originals.valueAt(i));
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    long exportPgn(long[] ids, OutputStream out) throws IOException {
        checkSelection(ids);
        long written = 0;
        for (long id : ids) {
            String game = read(id);
            // Stored games are trimmed and end in a single newline (see merge).
            if (written != 0) {
                out.write('\n');
                written++;
            }
            // PGNFile recognizes the start of each game by its first tag.
            if (ids.length > 1 && !game.startsWith("["))
                game = "[Event \"?\"]\n\n" + game;
            byte[] bytes = game.getBytes(UTF_8);
            out.write(bytes);
            written += bytes.length;
        }
        return written;
    }

    void delete(long id) throws IOException {
        if (getWritableDatabase().delete("games", "id=?", new String[]{Long.toString(id)}) != 1)
            throw new IOException("Game unavailable");
    }

    int importFile(InputStream input) throws IOException {
        if (input == null) throw new IOException("Missing input");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int n;
        while ((n = input.read(buffer)) != -1) {
            if (n == 0) throw new IOException("Short read");
            if (out.size() + n > FILE_LIMIT) throw new TooLarge();
            out.write(buffer, 0, n);
        }
        String text = UTF_8.newDecoder().decode(ByteBuffer.wrap(out.toByteArray())).toString();
        if (text.startsWith("\ufeff")) text = text.substring(1);
        return add(text);
    }

    /** PGNFile offsets are UTF-8 byte positions. Never silently skip an unindexed prefix. */
    int add(String text) throws IOException {
        byte[] bytes = text.getBytes(UTF_8);
        if (bytes.length > FILE_LIMIT) throw new TooLarge();
        List<PGNFile.GameInfo> games = PGNFile.getGameInfo(text, MAX_GAMES + 1);
        if (games.size() > MAX_GAMES) throw new TooLarge();
        if (!games.isEmpty() && !new String(bytes, 0, (int) games.get(0).startPos, UTF_8).trim().isEmpty())
            throw new IOException("Unexpected PGN prefix");
        return merge(receiver -> {
            // Also accept a single game without tags.
            for (int i = 0; i < Math.max(1, games.size()); i++) {
                String pgn = text;
                if (!games.isEmpty()) {
                    PGNFile.GameInfo game = games.get(i);
                    pgn = new String(bytes, (int) game.startPos, (int) (game.endPos - game.startPos), UTF_8);
                }
                receiver.accept(pgn, false, LibraryGroups.EMPTY);
            }
        }).added;
    }

    static final class Summary {
        int added, starred;
    }

    interface BackupSource {
        InputStream open() throws IOException;
    }

    Summary restore(BackupSource source) throws IOException {
        return merge(receiver -> {
            try (InputStream input = source.open()) {
                if (input == null) throw new IOException("Missing backup");
                LibraryBackup.read(input, receiver);
            }
        });
    }

    private interface Source {
        void read(LibraryBackup.Receiver receiver) throws IOException;
    }

    private Summary merge(Source source) throws IOException {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            Summary result = new Summary();
            Index index = index();
            source.read((text, star, groups) -> {
                String pgn = text.trim() + "\n";
                byte[] bytes = pgn.getBytes(UTF_8);
                if (bytes.length > GAME_LIMIT) throw new TooLarge();
                try (Cursor c = db.rawQuery(
                        "SELECT id,favorite,collections,tags FROM games WHERE size=? AND pgn=CAST(? AS BLOB)",
                        new String[]{Integer.toString(bytes.length), pgn})) {
                    if (c.moveToFirst()) {
                        if (!groups.isEmpty()) {
                            LibraryGroups local = new LibraryGroups(c.getString(2), c.getString(3));
                            organize(c.getLong(0), local.union(groups));
                        }
                        if (star && c.getInt(1) == 0) {
                            favorite(c.getLong(0), true);
                            result.starred++;
                        }
                        return;
                    }
                }
                if (index.entries.size() + result.added >= MAX_GAMES ||
                        index.bytes + bytes.length > MAX_BYTES) throw new Full();
                ContentValues values = new ContentValues();
                values.put("pgn", bytes);
                values.put("size", bytes.length);
                LibraryPgn parsed = new LibraryPgn(pgn);
                values.put("label", parsed.label());
                headers(values, parsed);
                memberships(values, groups);
                values.put("favorite", star);
                db.insertOrThrow("games", null, values);
                index.bytes += bytes.length;
                result.added++;
                if (star) result.starred++;
            });
            db.setTransactionSuccessful();
            return result;
        } finally {
            db.endTransaction();
        }
    }
}

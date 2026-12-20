package org.petero.droidfish;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import org.petero.droidfish.activities.util.PGNFile;
import org.petero.droidfish.gamelogic.LibraryPgn;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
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
        int bytes;
    }

    LibraryStore(Context context, File file) {
        // Android's default corruption handler deletes the database.
        super(context, file.getAbsolutePath(), null, 2, db -> {
            throw new android.database.sqlite.SQLiteDatabaseCorruptException("Game library");
        });
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE games (id INTEGER PRIMARY KEY AUTOINCREMENT, label TEXT NOT NULL,"
                + "favorite INTEGER NOT NULL DEFAULT 0, pgn BLOB NOT NULL, size INTEGER NOT NULL)");
        db.execSQL("CREATE INDEX game_size ON games(size)");
        addOrganizationColumns(db);
    }

    private static void addOrganizationColumns(SQLiteDatabase db) {
        for (String column : new String[]{"collections", "tags", "result", "opening"})
            db.execSQL("ALTER TABLE games ADD COLUMN " + column + " TEXT NOT NULL DEFAULT ''");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int before, int after) {
        if (before != 1 || after != 2) throw new IllegalStateException("Unsupported library version");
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

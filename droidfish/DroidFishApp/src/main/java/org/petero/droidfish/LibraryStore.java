package org.petero.droidfish;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.DatabaseUtils;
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

        Entry(Cursor c) {
            id = c.getLong(0);
            label = c.getString(1);
            favorite = c.getInt(2) != 0;
        }

        @Override public String toString() {
            return (favorite ? "★ " : "") + label;
        }
    }

    static final class Index {
        final List<Entry> entries = new ArrayList<>();
        int bytes;
    }

    LibraryStore(Context context, File file) {
        // Android's default corruption handler deletes the database.
        super(context, file.getAbsolutePath(), null, 1, db -> {
            throw new android.database.sqlite.SQLiteDatabaseCorruptException("Game library");
        });
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE games (id INTEGER PRIMARY KEY AUTOINCREMENT, label TEXT NOT NULL,"
                + "favorite INTEGER NOT NULL DEFAULT 0, pgn BLOB NOT NULL, size INTEGER NOT NULL)");
        db.execSQL("CREATE INDEX game_size ON games(size)");
    }

    @Override public void onUpgrade(SQLiteDatabase db, int before, int after) {
        throw new IllegalStateException("Unsupported library version");
    }

    Index index() {
        Index result = new Index();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT id,label,favorite,size FROM games ORDER BY id DESC", null)) {
            while (c.moveToNext()) {
                result.entries.add(new Entry(c));
                result.bytes += c.getInt(3);
            }
        }
        return result;
    }

    String read(long id) throws IOException {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT pgn FROM games WHERE id=?",
                new String[]{Long.toString(id)})) {
            if (!c.moveToFirst()) throw new IOException("Game unavailable");
            return new String(c.getBlob(0), UTF_8);
        }
    }

    void favorite(long id, boolean value) throws IOException {
        ContentValues values = new ContentValues();
        values.put("favorite", value);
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
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            Index index = index();
            int added = 0;
            // Also accept a single game without tags.
            for (int i = 0; i < Math.max(1, games.size()); i++) {
                String pgn = text;
                if (!games.isEmpty()) {
                    PGNFile.GameInfo game = games.get(i);
                    pgn = new String(bytes, (int) game.startPos, (int) (game.endPos - game.startPos), UTF_8);
                }
                pgn = pgn.trim() + "\n";
                byte[] data = pgn.getBytes(UTF_8);
                if (data.length > GAME_LIMIT) throw new TooLarge();
                if (DatabaseUtils.longForQuery(db,
                        "SELECT EXISTS(SELECT 1 FROM games WHERE size=? AND pgn=CAST(? AS BLOB))",
                        new String[]{Integer.toString(data.length), pgn}) != 0) continue;
                if (index.entries.size() + added >= MAX_GAMES || index.bytes + data.length > MAX_BYTES)
                    throw new Full();
                LibraryPgn parsed = new LibraryPgn(pgn);
                ContentValues values = new ContentValues();
                values.put("pgn", data);
                values.put("size", data.length);
                values.put("label", parsed.label());
                db.insertOrThrow("games", null, values);
                index.bytes += data.length;
                added++;
            }
            db.setTransactionSuccessful();
            return added;
        } finally {
            db.endTransaction();
        }
    }
}

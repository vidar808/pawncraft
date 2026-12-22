package org.petero.droidfish;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.security.DigestInputStream;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

import static java.nio.charset.StandardCharsets.UTF_8;

/** Portable .pcgames v1 and v2. Big endian, oldest game first. No SQLite files or local IDs. */
final class LibraryBackup {
    private static final int MAGIC = 0x5043474c; // PCGL
    private static final int ORGANIZED = 2;

    private static MessageDigest checksum() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }

    private static void checkCount(int count) throws IOException {
        if (count < 1 || count > LibraryStore.MAX_GAMES)
            throw new IOException("Invalid library size");
    }

    private static int remaining(int budget, int size) throws IOException {
        if (size < 1 || size > LibraryStore.GAME_LIMIT || size > budget)
            throw new IOException("Invalid game size");
        return budget - size;
    }

    // GameLibrary serializes this entire operation with edits, including across recreation.
    static int write(LibraryStore store, OutputStream target) throws IOException {
        LibraryStore.Index index = store.index();
        int count = index.entries.size();
        checkCount(count);
        MessageDigest digest = checksum();
        DigestOutputStream body = new DigestOutputStream(new BufferedOutputStream(target), digest);
        DataOutputStream out = new DataOutputStream(body);
        out.writeInt(MAGIC);
        // Continue producing v1 when no organizational metadata needs saving.
        boolean organized = !index.collections.isEmpty() || !index.tags.isEmpty();
        out.writeInt(organized ? ORGANIZED : 1);
        out.writeInt(count);
        int budget = LibraryStore.MAX_BYTES;
        for (int i = count - 1; i >= 0; i--) {
            LibraryStore.Entry entry = index.entries.get(i);
            byte[] game = store.read(entry.id).getBytes(UTF_8);
            budget = remaining(budget, game.length);
            out.writeBoolean(entry.favorite);
            out.writeInt(game.length);
            out.write(game);
            if (organized) {
                writeField(out, entry.groups.collectionsText());
                writeField(out, entry.groups.tagsText());
            }
        }
        if (LibraryStore.MAX_BYTES - budget != index.bytes)
            throw new IOException("Library size mismatch");
        body.on(false);
        out.write(digest.digest());
        out.flush();
        return out.size();
    }

    private static void writeField(DataOutputStream out, String field) throws IOException {
        byte[] bytes = field.getBytes(UTF_8);
        if (bytes.length > LibraryGroups.MAX_FIELD_BYTES) throw new LibraryGroups.Invalid();
        out.writeShort(bytes.length);
        out.write(bytes);
    }

    private static String readField(DataInputStream in) throws IOException {
        int size = in.readUnsignedShort();
        if (size > LibraryGroups.MAX_FIELD_BYTES) throw new LibraryGroups.Invalid();
        byte[] bytes = new byte[size];
        in.readFully(bytes);
        return UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
    }

    interface Receiver {
        void accept(String pgn, boolean favorite, LibraryGroups groups) throws IOException;
    }

    /** The receiver must roll back all records on failure, including a bad trailer. */
    static void read(InputStream source, Receiver receiver) throws IOException {
        MessageDigest digest = checksum();
        DigestInputStream body = new DigestInputStream(new BufferedInputStream(source), digest);
        DataInputStream in = new DataInputStream(body);
        int magic = in.readInt(), version = in.readInt();
        if (magic != MAGIC || (version != 1 && version != ORGANIZED))
            throw new IOException("Unknown backup");
        int count = in.readInt();
        checkCount(count);
        int budget = LibraryStore.MAX_BYTES;
        for (int i = 0; i < count; i++) {
            int flag = in.readUnsignedByte();
            if (flag > 1) throw new IOException("Invalid favorite");
            int size = in.readInt();
            budget = remaining(budget, size);
            byte[] bytes = new byte[size];
            in.readFully(bytes);
            String pgn = UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
            LibraryGroups groups = version == ORGANIZED
                    ? new LibraryGroups(readField(in), readField(in)) : LibraryGroups.EMPTY;
            receiver.accept(pgn, flag == 1, groups);
        }
        body.on(false);
        byte[] expected = new byte[32];
        in.readFully(expected);
        if (in.read() != -1 || !MessageDigest.isEqual(digest.digest(), expected))
            throw new IOException("Damaged backup");
    }
}

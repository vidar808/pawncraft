package org.petero.droidfish;

import org.petero.droidfish.gamelogic.Game;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.zip.CRC32;
import java.util.zip.CheckedInputStream;
import java.util.zip.CheckedOutputStream;

/** Private, single-writer store. Each file is independently replaceable and readable. */
final class CheckpointStore {
    static final int MAX_ENTRIES = 20;
    static final int MAX_BYTES = 8 * 1024 * 1024;
    static final long MAX_AGE = 30L * 24 * 60 * 60 * 1000;
    private static final String SUFFIX = ".game";
    private final File directory;

    CheckpointStore(File directory) {
        this.directory = directory;
    }

    static final class Entry {
        private final File file;
        final long time;
        final Game.Change reason;
        final String title;
        final int version;

        private Entry(File file, long time, Game.Change reason, String title, int version) {
            this.file = file;
            this.time = time;
            this.reason = reason;
            this.title = title;
            this.version = version;
        }
    }

    private static long timestamp(File file) {
        String name = file.getName();
        int end = name.indexOf('-');
        if (end > 0) {
            try { return Long.parseLong(name.substring(0, end)); }
            catch (NumberFormatException ignored) { }
        }
        return 0;
    }

    private static void delete(File file) throws IOException {
        if (!file.delete() && file.exists()) throw new IOException("Cannot remove checkpoint");
    }

    /** Repair a kill between publishing a file and pruning, including abandoned staging files. */
    private List<File> prune(long now) throws IOException {
        List<File> files = new ArrayList<>();
        if (!directory.exists()) return files;
        File[] children = directory.listFiles();
        if (children == null) throw new IOException("Cannot list checkpoints");
        for (File file : children) {
            if (!file.isFile()) continue;
            String name = file.getName();
            if (name.startsWith(".pawncraft-") && name.endsWith(".part")) {
                delete(file);
            } else if (name.endsWith(SUFFIX)) {
                if (timestamp(file) <= now - MAX_AGE || file.length() > MAX_BYTES)
                    delete(file);
                else
                    files.add(file);
            }
        }
        Collections.sort(files, (a, b) -> Long.compare(timestamp(b), timestamp(a)));
        long bytes = 0;
        for (int i = 0; i < files.size(); i++) {
            bytes += files.get(i).length();
            if (i >= MAX_ENTRIES || bytes > MAX_BYTES) {
                while (files.size() > i) delete(files.remove(files.size() - 1));
                break;
            }
        }
        return files;
    }

    void maintain() throws IOException {
        prune(System.currentTimeMillis());
    }

    void save(long now, Game.Change reason, String title, byte[] data) throws IOException {
        publish(now, reason, title, data);
        prune(now);
    }

    interface SwitchBoard {
        boolean apply(byte[] data);
    }

    /** The writer owns both files until the UI accepts or rejects the change. */
    boolean restore(Entry selected, long now, String title, byte[] outgoing, SwitchBoard board)
            throws IOException {
        return replace(read(selected, now), now, title, outgoing, board);
    }

    boolean replace(byte[] data, long now, String title, byte[] outgoing, SwitchBoard board)
            throws IOException {
        File undo = publish(now, Game.Change.RESTORE, title, outgoing);
        if (!board.apply(data)) {
            delete(undo);
            return false;
        }
        prune(now);
        return true;
    }

    private File publish(long now, Game.Change reason, String title, byte[] data) throws IOException {
        if (data == null || data.length == 0 || data.length > MAX_BYTES)
            throw new IOException("Invalid checkpoint size");
        List<File> files = prune(now);
        // Preserve order even for two edits in the same millisecond.
        long time = files.isEmpty() ? now : Math.max(now, timestamp(files.get(0)) + 1);
        File target = new File(directory, time + "-" + UUID.randomUUID() + SUFFIX);
        ByteArrayOutputStream header = new ByteArrayOutputStream();
        DataOutputStream fields = new DataOutputStream(header);
        fields.writeLong(time);
        fields.writeUTF(reason.name());
        fields.writeUTF(title);
        fields.writeInt(Game.STATE_VERSION);
        fields.writeInt(data.length);
        if (header.size() + data.length + 4 > MAX_BYTES)
            throw new IOException("Checkpoint too large");
        FileReplacement.write(target, stream -> {
            CRC32 crc = new CRC32();
            DataOutputStream out = new DataOutputStream(new CheckedOutputStream(stream, crc));
            header.writeTo(out);
            out.write(data);
            out.writeInt((int)crc.getValue());
        });
        return target;
    }

    private static Entry header(File file, DataInputStream in) throws IOException {
        long time = in.readLong();
        if (time != timestamp(file)) throw new IOException("Incorrect checkpoint time");
        try {
            Entry entry = new Entry(file, time, Game.Change.valueOf(in.readUTF()), in.readUTF(), in.readInt());
            // History began with v6. Keep those checkpoints readable across updates.
            if (entry.version < 6 || entry.version > Game.STATE_VERSION)
                throw new IOException("Incompatible checkpoint");
            return entry;
        } catch (IllegalArgumentException invalid) {
            throw new IOException("Unknown checkpoint reason", invalid);
        }
    }

    List<Entry> list(long now) throws IOException {
        List<Entry> entries = new ArrayList<>();
        for (File file : prune(now)) {
            try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(file)))) {
                entries.add(header(file, in));
            } catch (IOException damaged) {
                entries.add(new Entry(file, timestamp(file), null, "", 0));
            }
        }
        return entries;
    }

    byte[] read(Entry selected, long now) throws IOException {
        if (!prune(now).contains(selected.file)) throw new IOException("Checkpoint expired");
        CRC32 crc = new CRC32();
        try (DataInputStream in = new DataInputStream(new CheckedInputStream(
                new BufferedInputStream(new FileInputStream(selected.file)), crc))) {
            if (header(selected.file, in).version != selected.version)
                throw new IOException("Checkpoint version changed");
            int size = in.readInt();
            if (size <= 0 || size > MAX_BYTES || size != in.available() - 4)
                throw new IOException("Incomplete checkpoint");
            byte[] data = new byte[size];
            in.readFully(data);
            if ((int)crc.getValue() != in.readInt()) throw new IOException("Damaged checkpoint");
            return data;
        }
    }

    void clear() throws IOException {
        for (File file : prune(System.currentTimeMillis())) delete(file);
    }
}

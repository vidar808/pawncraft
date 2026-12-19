package org.petero.droidfish;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.zip.CRC32;
import java.util.zip.CheckedInputStream;
import java.util.zip.CheckedOutputStream;

/** One emergency snapshot in private, non-cache storage. Never overwrite it in place. */
final class GameBackup {
    final long sequence;
    final String supersedes;
    final int version;
    final byte[] data;

    GameBackup(long sequence, String supersedes, int version, byte[] data) {
        this.sequence = sequence;
        this.supersedes = supersedes;
        this.version = version;
        this.data = data;
    }

    void write(File target) throws IOException {
        FileReplacement.write(target, stream -> {
            CRC32 crc = new CRC32();
            DataOutputStream out = new DataOutputStream(new CheckedOutputStream(stream, crc));
            out.writeLong(sequence);
            out.writeUTF(supersedes == null ? "" : supersedes);
            out.writeInt(version);
            out.writeInt(data.length);
            out.write(data);
            out.writeInt((int)crc.getValue());
        });
    }

    static GameBackup read(File file) {
        CRC32 crc = new CRC32();
        try (FileInputStream stream = new FileInputStream(file);
             DataInputStream in = new DataInputStream(new CheckedInputStream(
                     new BufferedInputStream(stream), crc))) {
            long sequence = in.readLong();
            String task = in.readUTF();
            int version = in.readInt();
            int length = in.readInt();
            // available() is exact here for a regular file plus its buffered bytes.
            if (sequence <= 0 || sequence == Long.MAX_VALUE || length <= 0 ||
                    length != in.available() - 4) return null;
            byte[] data = new byte[length];
            in.readFully(data);
            if ((int)crc.getValue() != in.readInt()) return null;
            return new GameBackup(sequence, task.isEmpty() ? null : task, version, data);
        } catch (IOException | SecurityException unavailable) {
            return null;
        }
    }
}

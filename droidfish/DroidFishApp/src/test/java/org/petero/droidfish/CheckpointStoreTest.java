package org.petero.droidfish;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.petero.droidfish.gamelogic.Game;

import java.io.File;
import java.io.IOException;
import java.io.InterruptedIOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.util.List;
import java.util.zip.CRC32;

import static org.junit.Assert.*;

public class CheckpointStoreTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();
    private File dir;
    private CheckpointStore store;
    private static final long NOW = 1800000000000L;

    @Before public void setUp() throws Exception {
        dir = temporary.newFolder();
        store = new CheckpointStore(dir);
    }

    private void save(long time, int number) throws IOException {
        store.save(time, Game.Change.ANNOTATION, "Game " + number, new byte[] {(byte)number});
    }

    @Test public void previousCheckpointKeepsItsDecoderVersion() throws Exception {
        save(NOW, 1);
        CheckpointStore.Entry current = store.list(NOW).get(0);
        assertEquals(Game.STATE_VERSION, current.version);
        File file = dir.listFiles()[0];
        try (RandomAccessFile out = new RandomAccessFile(file, "rw")) {
            out.readLong();
            out.readUTF();
            out.readUTF();
            out.writeInt(6);
            CRC32 crc = new CRC32();
            byte[] bytes = Files.readAllBytes(file.toPath());
            crc.update(bytes, 0, bytes.length - 4);
            out.seek(bytes.length - 4);
            out.writeInt((int)crc.getValue());
        }
        assertThrows(IOException.class, () -> store.read(current, NOW));
        CheckpointStore.Entry previous = store.list(NOW).get(0);
        assertEquals(6, previous.version);
        assertArrayEquals(new byte[]{1}, store.read(previous, NOW));
    }

    @Test public void newestTwentySurviveReopenAndEvictedSelectionCannotRetarget() throws Exception {
        save(NOW, 0);
        CheckpointStore.Entry first = store.list(NOW).get(0);
        for (int i = 1; i <= 24; i++) save(NOW, i);
        store = new CheckpointStore(dir);
        List<CheckpointStore.Entry> entries = store.list(NOW);
        assertEquals(20, entries.size());
        assertEquals(20, dir.list().length);
        for (int i = 0; i < 20; i++) {
            assertEquals("Game " + (24-i), entries.get(i).title);
            assertArrayEquals(new byte[] {(byte)(24-i)}, store.read(entries.get(i), NOW));
        }
        assertThrows(IOException.class, () -> store.read(first, NOW));
    }

    @Test public void rejectedRestoreAtCapacityPreservesTheSelectedGame() throws Exception {
        for (int i = 0; i < 20; i++) save(NOW + i, i);
        CheckpointStore.Entry oldest = store.list(NOW + 30).get(19);
        byte[] outgoing = {42};
        assertFalse(store.restore(oldest, NOW + 31, "Live game", outgoing, data -> false));
        assertEquals(20, dir.list().length);
        assertArrayEquals(new byte[]{0}, store.read(oldest, NOW + 32));
        assertTrue(store.restore(oldest, NOW + 33, "Live game", outgoing, data -> data[0] == 0));
        assertEquals(20, dir.list().length);
        assertArrayEquals(outgoing, store.read(store.list(NOW + 34).get(0), NOW + 34));
    }

    @Test public void expiresAtThirtyDaysAndClearLeavesUnrelatedFiles() throws Exception {
        save(NOW, 1);
        File keep = new File(dir, "other.pgn");
        assertTrue(keep.createNewFile());
        File abandoned = new File(dir, ".pawncraft-dead.part");
        assertTrue(abandoned.createNewFile());
        long cutoff = NOW + 30L * 86400000;
        CheckpointStore.Entry entry = store.list(cutoff - 1).get(0);
        assertFalse(abandoned.exists());
        assertThrows(IOException.class, () -> store.read(entry, cutoff));
        assertTrue(store.list(cutoff).isEmpty());
        save(cutoff, 2);
        store.clear();
        assertArrayEquals(new String[]{"other.pgn"}, dir.list());
    }

    @Test public void byteLimitIncludesMetadataAndOversizeCannotEvict() throws Exception {
        byte[] data = new byte[4 * 1024 * 1024];
        store.save(NOW, Game.Change.REPLACE, "White", data);
        store.save(NOW + 1, Game.Change.REPLACE, "Black", data);
        assertEquals(1, dir.list().length);
        assertTrue(dir.listFiles()[0].length() < 8 * 1024 * 1024);
        assertThrows(IOException.class, () ->
                store.save(NOW + 2, Game.Change.REPLACE, "Huge", new byte[8 * 1024 * 1024]));
        assertEquals("Black", store.list(NOW + 3).get(0).title);
        assertEquals(1, dir.list().length);
    }

    @Test public void interruptionCannotReplaceLastCopyOrLeaveStagingFiles() throws Exception {
        save(NOW, 1);
        byte[] bytes = Files.readAllBytes(dir.listFiles()[0].toPath());
        Thread.currentThread().interrupt();
        try {
            assertThrows(InterruptedIOException.class, () -> save(NOW + 1, 2));
        } finally {
            Thread.interrupted();
        }
        assertEquals(1, dir.list().length);
        assertArrayEquals(bytes, Files.readAllBytes(dir.listFiles()[0].toPath()));
    }

    @Test public void corruptionAndTruncationDoNotHideIntactEntries() throws Exception {
        save(NOW, 1);
        File first = dir.listFiles()[0];
        save(NOW + 1, 2);
        try (RandomAccessFile file = new RandomAccessFile(first, "rw")) {
            file.seek(file.length() - 5);
            file.writeByte(99);
            assertThrows(IOException.class, () -> store.read(store.list(NOW).get(1), NOW));
            file.setLength(4);
        }
        List<CheckpointStore.Entry> entries = store.list(NOW);
        assertNull(entries.get(1).reason);
        assertArrayEquals(new byte[]{2}, store.read(entries.get(0), NOW));
    }

    @Test public void blockedDirectoryKeepsOriginalIntact() throws Exception {
        File blocked = temporary.newFile();
        CheckpointStore unavailable = new CheckpointStore(blocked);
        assertThrows(IOException.class, () ->
                unavailable.save(NOW, Game.Change.NEW_GAME, "Game", new byte[]{1}));
        assertTrue(blocked.isFile());
        assertEquals(0, blocked.length());
    }
}

package org.petero.droidfish.gamelogic;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.util.Arrays;

import static org.junit.Assert.*;

/** The saved-game format is shared by old and new installs. Use the host JDK as the oracle. */
public class GameTextTest {
    private static final int CHUNK = 21845;

    private static String copies(char c, int count) {
        char[] chars = new char[count];
        Arrays.fill(chars, c);
        return new String(chars);
    }

    private static void roundTrip(String value) throws IOException {
        ByteArrayOutputStream expected = new ByteArrayOutputStream();
        DataOutputStream reference = new DataOutputStream(expected);
        for (int i = 0; i <= value.length(); i += CHUNK)
            reference.writeUTF(value.substring(i, Math.min(i + CHUNK, value.length())));
        reference.writeUTF("next");

        ByteArrayOutputStream actual = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(actual);
        GameTree.writeText(out, value);
        GameTree.writeText(out, "next");
        assertArrayEquals(expected.toByteArray(), actual.toByteArray());

        DataInputStream in = new DataInputStream(new ByteArrayInputStream(actual.toByteArray()));
        assertEquals(value, GameTree.readText(in, 6));
        assertEquals("next", GameTree.readText(in, 6));
        assertEquals(0, in.available());
    }

    @Test public void preservesVersionSixBytes() throws IOException {
        for (int n : new int[] {0, 1, CHUNK - 1, CHUNK, CHUNK + 1, 2 * CHUNK, 2 * CHUNK + 1})
            roundTrip(copies('棋', n));
        roundTrip(copies('a', CHUNK - 1) + "😀\0");
        char[] all = new char[65536];
        for (int i = 0; i < all.length; i++)
            all[i] = (char)i;
        roundTrip(new String(all));
    }

    @Test public void legacyFullFieldDoesNotConsumeNextField() throws IOException {
        String value = copies('棋', CHUNK);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.writeUTF(value);
        out.writeUTF("next");
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes.toByteArray()));
        assertEquals(value, GameTree.readText(in, 5));
        assertEquals("next", GameTree.readText(in, 5));
    }

    @Test public void requiresCompleteLastChunkEvenWhenEmpty() throws IOException {
        for (String tail : new String[] {"", "棋"}) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            GameTree.writeText(new DataOutputStream(bytes), copies('棋', CHUNK) + tail);
            byte[] data = bytes.toByteArray();
            for (int length = 65536; length < data.length; length++) {
                DataInputStream in = new DataInputStream(new ByteArrayInputStream(data, 0, length));
                try {
                    GameTree.readText(in, 6);
                    fail("Accepted truncated field of " + length + " bytes");
                } catch (EOFException expected) {
                    // Missing payload, continuation length or final chunk.
                }
            }
        }
    }
}

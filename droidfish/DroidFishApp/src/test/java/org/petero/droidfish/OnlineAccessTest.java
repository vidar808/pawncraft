package org.petero.droidfish;

import android.util.AtomicFile;
import java.io.Closeable;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicInteger;
import static org.mockito.Mockito.*;
import org.junit.Test;
import static org.junit.Assert.*;

public class OnlineAccessTest {
    @Test public void invalidInputCannotUnlockAccess() {
        for (String input : new String[]{"", " 18", "+18", "-1", "18.0", "121", "999", "0018"}) {
            assertEquals(-1, OnlineAccess.parseAge(input));
            assertFalse(OnlineAccess.adult(OnlineAccess.parseAge(input)));
        }
    }

    @Test public void ageBoundaryAndLocalNumerals() {
        assertFalse(OnlineAccess.adult(OnlineAccess.parseAge("0")));
        assertFalse(OnlineAccess.adult(OnlineAccess.parseAge("17")));
        assertTrue(OnlineAccess.adult(OnlineAccess.parseAge("18")));
        assertTrue(OnlineAccess.adult(OnlineAccess.parseAge("٤٢")));
        assertTrue(OnlineAccess.adult(OnlineAccess.parseAge("100")));
    }

    @Test public void grantIsSpecificToOneFeature() {
        assertTrue(OnlineAccess.OPENINGS.granted(1));
        assertFalse(OnlineAccess.SERVERS.granted(1));
        assertTrue(OnlineAccess.SERVERS.granted(2));
        assertFalse(OnlineAccess.OPENINGS.granted(2));
        for (OnlineAccess feature : OnlineAccess.values()) {
            assertTrue(feature.granted(3));
            for (long value : new long[]{0, -1, -2, 5, Long.MIN_VALUE, Long.MAX_VALUE})
                assertFalse(feature.granted(value));
        }
    }

    @Test public void recheckNeverAutomaticallyEnablesFeatures() {
        assertTrue(OnlineAccess.restricted(-1000, 999));
        assertFalse(OnlineAccess.restricted(-1000, 1000));
        assertFalse(OnlineAccess.restricted(0, 999));
        for (OnlineAccess feature : OnlineAccess.values())
            assertFalse(feature.granted(-1000));
    }

    @Test public void malformedOrUnknownRecordsDefaultToOffline() {
        assertEquals(0, OnlineAccess.decode(new byte[0]));
        assertEquals(0, OnlineAccess.decode(new byte[12]));
        for (long value : new long[]{-1000, 0, 1, 2, 3, 7, Long.MIN_VALUE}) {
            ByteBuffer data = ByteBuffer.allocate(12).putInt(0x50434131).putLong(value);
            assertEquals(value == 7 || value == Long.MIN_VALUE ? 0 : value,
                    OnlineAccess.decode(data.array()));
            data.putInt(0, 0x50434132);
            assertEquals(0, OnlineAccess.decode(data.array()));
        }
    }

    @Test public void revokeStopsActiveRequestsAndRejectsReconnect() {
        OnlineAccess.Connections connections = new OnlineAccess.Connections(3);
        AtomicInteger closed = new AtomicInteger();
        Closeable server = closed::incrementAndGet;
        Closeable finished = () -> fail("Already finished");
        assertTrue(connections.attach(OnlineAccess.SERVERS, server));
        assertTrue(connections.attach(OnlineAccess.OPENINGS, closed::incrementAndGet));
        assertTrue(connections.attach(OnlineAccess.OPENINGS, finished));
        connections.detach(finished);
        connections.update(1);
        assertEquals(1, closed.get());
        connections.update(0);
        assertEquals(2, closed.get());
        assertFalse(connections.attach(OnlineAccess.SERVERS, server));
        connections.update(1);
        assertFalse(connections.attach(OnlineAccess.SERVERS, server));
        connections.update(0);
        assertEquals(2, closed.get());
    }

    @Test public void failedReadBackCannotLeaveANewGrant() throws Exception {
        AtomicFile storage = mock(AtomicFile.class);
        FileOutputStream output = mock(FileOutputStream.class);
        when(storage.startWrite()).thenReturn(output);
        when(storage.readFully()).thenThrow(new IOException("read error"));
        assertFalse(OnlineAccess.write(storage, new java.io.File("unused"), 1));
        verify(storage).finishWrite(output);
        verify(storage, never()).getBaseFile();
        verify(storage).delete();
    }
}

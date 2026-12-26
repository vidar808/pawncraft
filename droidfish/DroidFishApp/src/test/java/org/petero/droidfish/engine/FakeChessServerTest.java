package org.petero.droidfish.engine;

import org.junit.Test;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import javax.net.ssl.SSLContext;

import static org.junit.Assert.*;

public class FakeChessServerTest {
    @Test
    public void parallelClientsReuseOnlyTheNamedIdentity() throws Exception {
        ExecutorService clients = Executors.newFixedThreadPool(2);
        try {
            Future<String> first = clients.submit(() -> FakeChessServer.fingerprint("server"));
            Future<String> second = clients.submit(() -> FakeChessServer.fingerprint("server"));
            String pin = first.get();
            assertSame(pin, second.get());
            assertTrue(pin.matches("[0-9A-F]{2}(:[0-9A-F]{2}){31}"));
            assertNotEquals(pin, FakeChessServer.fingerprint("other"));
            Future<SSLContext> a = clients.submit(() -> FakeChessServer.serverContext("server"));
            Future<SSLContext> b = clients.submit(() -> FakeChessServer.serverContext("server"));
            assertNotSame(a.get(), b.get());
            assertSame(pin, FakeChessServer.fingerprint("server"));
        } finally {
            clients.shutdownNow();
        }
    }
}

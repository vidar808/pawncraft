package org.petero.droidfish.engine;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.petero.droidfish.engine.NetworkProfile.RouteKind;
import org.petero.droidfish.engine.RouteTest.EngineResult;
import org.petero.droidfish.engine.RouteTest.Result;
import org.petero.droidfish.engine.RouteTest.State;
import org.petero.droidfish.engine.ServerLink.Problem;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.*;
import static org.mockito.Mockito.mock;

/** The connection test against servers on real sockets. */
public class RouteTestTest {
    /** Private, and not in use on any test machine's network. */
    private static final String SILENT = "10.255.254.253";

    private FakeChessServer server;

    // The profile under test
    private String host = "127.0.0.1", token = "", fingerprint = "", external = "", mdns = "",
            engine = "Stockfish", tailscale = "", relaySession = "";
    private int port, externalPort, relayPort;
    private boolean tls;

    private InetSocketAddress announced;
    private PhoneNetwork phone = new PhoneNetwork(null);

    private final Map<RouteKind, Result> results = Collections.synchronizedMap(new HashMap<>());
    private volatile EngineResult engineResult;

    @Before
    public void start() throws Exception {
        server = new FakeChessServer();
        port = server.port();
    }

    @After
    public void stop() throws Exception {
        server.close();
    }

    private static int closedPort() throws Exception {
        try (ServerSocket s = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            return s.getLocalPort();
        }
    }

    private static PhoneNetwork phoneAt(String ip, boolean vpn) throws Exception {
        return new PhoneNetwork(Collections.singletonList(
                new PhoneNetwork.Address(InetAddress.getByName(ip), vpn ? 32 : 24, vpn)));
    }

    private NetworkProfile profile() {
        return NetworkProfile.parse(new String[] {
                "NETE", host, "" + port, tls ? "tls" : "notls", token, fingerprint, "token", "",
                relaySession.isEmpty() ? "" : "127.0.0.1", "" + relayPort, relaySession, external,
                mdns, engine, tailscale, "" + externalPort});
    }

    private void run() throws Exception {
        results.clear();
        engineResult = null;
        CountDownLatch done = new CountDownLatch(1);
        RouteTest test = new RouteTest(profile(), (name, timeout) -> {
            assertEquals(mdns, name);
            return announced;
        }, phone, new RouteTest.Listener() {
            @Override
            public void routeTested(Result r) { assertNull(results.put(r.kind, r)); }
            @Override
            public void engineTested(EngineResult r) { engineResult = r; }
            @Override
            public void finished() { done.countDown(); }
        }, mock(NetworkFileLogger.class)); // The real logger writes a file
        test.start();
        assertTrue(done.await(40, TimeUnit.SECONDS));
        assertEquals(test.kinds().size(), results.size());
    }

    private void assertWorks(RouteKind kind) {
        assertEquals(String.valueOf(results.get(kind).problem), State.WORKS, results.get(kind).state);
        assertNull(results.get(kind).problem);
        assertNotNull("engine tested", engineResult);
        assertEquals("Test engine 1", engineResult.name);
    }

    private void assertFails(RouteKind kind, Problem problem) {
        assertEquals(problem, results.get(kind).problem);
        assertEquals(State.FAILED, results.get(kind).state);
    }

    private void useTls() throws Exception {
        server.keyStore = "server";
        tls = true;
        fingerprint = FakeChessServer.fingerprint("server");
    }

    @Test
    public void refusesCredentialsBeforeOpeningAnySocket() throws Exception {
        try (ServerSocket listener = new ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))) {
            String address = "127.0.0.1";
            String portNumber = Integer.toString(listener.getLocalPort());
            for (String method : new String[]{"token", "psk", "both"}) {
                String[] lines = {"NETE", address, portNumber, "notls",
                        method.equals("psk") ? "" : "example", "", method,
                        method.equals("token") ? "" : "example", address, portNumber, "session"};
                NetworkProfile profile = NetworkProfile.parse(lines);
                assertEquals(2, profile.routes().size());
                for (NetworkProfile.Route route : profile.routes()) {
                    ServerLink link = new ServerLink(profile, null, 1000, mock(NetworkFileLogger.class));
                    try {
                        link.open(route);
                        fail("Opening a login route must require TLS");
                    } catch (ServerLink.Failure f) {
                        assertEquals(Problem.LOGIN_REQUIRES_TLS, f.problem);
                        assertSame(route, f.route);
                        assertTrue(ConnectionAdvice.pairAgain(f.problem));
                    } finally {
                        link.close();
                    }
                }
            }
            listener.setSoTimeout(200);
            try (java.net.Socket unexpected = listener.accept()) {
                fail("The listener should not receive a connection");
            } catch (java.net.SocketTimeoutException expected) {
                // No route reached the listener.
            }
        }
    }

    @Test
    public void workingServer() throws Exception {
        useTls();
        server.token = token = "secret";
        run();
        assertWorks(RouteKind.HOME);
        assertEquals(server.engines, engineResult.offered);
        assertTrue(server.received.contains("SELECT_ENGINE Stockfish"));
    }

    @Test
    public void disabledLoginIgnoresOldCredentialsOnPlainTcp() throws Exception {
        String[] lines = {"NETE", "127.0.0.1", Integer.toString(server.port()), "notls",
                "old token", "", "none", "old key"};
        try (ServerLink link = new ServerLink(NetworkProfile.parse(lines), null, 5000,
                                              mock(NetworkFileLogger.class))) {
            link.openAny();
            link.login();
            assertEquals(server.engines, link.engines());
            assertEquals(Collections.singletonList("ENGINE_LIST"), server.received);
        }
    }

    @Test
    public void serverWithoutLoginIsUsedWithSavedToken() throws Exception {
        useTls();
        token = "old";
        run();
        assertWorks(RouteKind.HOME);
        assertFalse(server.received.contains("AUTH old"));
    }

    @Test
    public void stoppedServer() throws Exception {
        port = closedPort();
        run();
        assertFails(RouteKind.HOME, Problem.REFUSED);
        assertNull(engineResult);
    }

    @Test
    public void silentAddress() throws Exception {
        host = SILENT;
        run();
        assertFails(RouteKind.HOME, Problem.UNREACHABLE);
    }

    @Test
    public void reasonsGivenByTheServer() throws Exception {
        for (String withToken : new String[]{"", "secret"}) {
            token = withToken;
            if (!token.isEmpty())
                useTls();
            server.refusal = "address";
            run();
            assertFails(RouteKind.HOME, Problem.NOT_ALLOWED);
            server.refusal = "full";
            run();
            assertFails(RouteKind.HOME, Problem.SERVER_FULL);
            server.refusal = "silently";
            run();
            assertFails(RouteKind.HOME, Problem.CLOSED);
        }
    }

    @Test
    public void missingToken() throws Exception {
        server.token = "secret";
        run();
        assertFails(RouteKind.HOME, Problem.LOGIN_MISSING);
    }

    @Test
    public void wrongTokenIsSentOnlyOnce() throws Exception {
        useTls();
        server.token = "new";
        token = "old";
        external = tailscale = "127.0.0.1"; // The same server by another name
        host = "localhost";
        run();
        assertFails(RouteKind.HOME, Problem.LOGIN_FAILED);
        assertFails(RouteKind.TAILSCALE, Problem.LOGIN_FAILED);
        assertFails(RouteKind.INTERNET, Problem.LOGIN_FAILED);
        assertEquals(1, Collections.frequency(server.received, "AUTH old"));
    }

    @Test
    public void certificates() throws Exception {
        useTls();
        server.token = token = "secret";
        run();
        assertWorks(RouteKind.HOME);

        server.received.clear();
        fingerprint = FakeChessServer.fingerprint("other");
        run();
        assertFails(RouteKind.HOME, Problem.CERTIFICATE_CHANGED);
        assertTrue(FakeChessServer.fingerprint("server")
                .equalsIgnoreCase(results.get(RouteKind.HOME).fingerprint));

        fingerprint = "";
        run();
        assertFails(RouteKind.HOME, Problem.CERTIFICATE_UNKNOWN);
        assertTrue("no token for a server that is not trusted", server.received.isEmpty());
    }

    @Test
    public void encryptionOnOneSideOnly() throws Exception {
        tls = true;
        fingerprint = FakeChessServer.fingerprint("server");
        run();
        assertFails(RouteKind.HOME, Problem.ENCRYPTION_FAILED);

        server.keyStore = "server";
        tls = false;
        run();
        assertFails(RouteKind.HOME, Problem.ENCRYPTION_NEEDED);
        server.closeSilently = 1; // The second connection looks for a certificate
        run();
        assertFails(RouteKind.HOME, Problem.ENCRYPTION_NEEDED);
        server.keyStore = "";
        server.closeSilently = 1;
        run();
        assertFails(RouteKind.HOME, Problem.CLOSED);
    }

    @Test
    public void engineProblems() throws Exception {
        engine = "Komodo";
        run();
        assertEquals(State.WORKS, results.get(RouteKind.HOME).state);
        assertEquals(Problem.ENGINE_MISSING, engineResult.problem);
        assertEquals(server.engines, engineResult.offered);

        engine = "Dragon";
        server.engineStarts = false;
        run();
        assertEquals(State.WORKS, results.get(RouteKind.HOME).state);
        assertNull(engineResult.name);
        assertEquals(Problem.CLOSED, engineResult.problem);
    }

    @Test
    public void serverWithANewAddressIsFoundByName() throws Exception {
        host = SILENT;
        mdns = "Stockfish on desk";
        announced = new InetSocketAddress("127.0.0.1", port);
        run();
        assertWorks(RouteKind.HOME);
        assertTrue(results.get(RouteKind.HOME).announced);
        assertEquals("127.0.0.1", results.get(RouteKind.HOME).host);
    }

    @Test
    public void announcedServerBehindAFirewall() throws Exception {
        host = SILENT;
        mdns = "Stockfish on desk";
        announced = new InetSocketAddress(SILENT, port);
        phone = phoneAt("10.1.2.3", false);
        run();
        assertFails(RouteKind.HOME, Problem.UNREACHABLE);
        assertTrue(results.get(RouteKind.HOME).announced);
    }

    @Test
    public void homeAddressFailsAwayFromHome() throws Exception {
        host = SILENT;
        tailscale = "127.0.0.1";
        phone = phoneAt("10.1.2.3", false);
        run();
        assertEquals(State.NOT_HERE, results.get(RouteKind.HOME).state);
        assertWorks(RouteKind.TAILSCALE);
    }

    @Test
    public void internetAddressFailsAtHome() throws Exception {
        host = "localhost";
        external = "127.0.0.1";
        externalPort = closedPort();
        run();
        assertWorks(RouteKind.HOME);
        assertEquals(State.NOT_HERE, results.get(RouteKind.INTERNET).state);

        host = SILENT;
        phone = phoneAt("10.1.2.3", false);
        run();
        assertFails(RouteKind.INTERNET, Problem.REFUSED);
    }

    @Test
    public void tailscaleSwitchedOff() throws Exception {
        host = "";
        tailscale = "100.64.0.1";
        phone = phoneAt("192.168.1.5", false);
        run();
        if (results.get(RouteKind.TAILSCALE).problem != Problem.REFUSED) { // Address in use here
            assertFails(RouteKind.TAILSCALE, Problem.UNREACHABLE);
            assertTrue(results.get(RouteKind.TAILSCALE).tailscaleOff);
        }
    }

    @Test
    public void relay() throws Exception {
        host = "";
        relaySession = "session1";
        relayPort = port;
        server.relay = "session1";
        run();
        assertWorks(RouteKind.RELAY);

        server.token = token = "secret";
        run();
        assertFails(RouteKind.RELAY, Problem.LOGIN_REQUIRES_TLS);

        useTls();
        run();
        assertWorks(RouteKind.RELAY);

        tls = false;
        token = "";
        run();
        assertFails(RouteKind.RELAY, Problem.ENCRYPTION_NEEDED);

        server.relayError = "ERROR session busy";
        run();
        assertEquals(State.IN_USE, results.get(RouteKind.RELAY).state);

        server.relayError = "ERROR max sessions reached";
        run();
        assertFails(RouteKind.RELAY, Problem.RELAY_ERROR);

        server.relayError = "";
        server.relay = "another";
        run();
        assertFails(RouteKind.RELAY, Problem.RELAY_NO_SERVER);
    }

    @Test
    public void nothingToTest() throws Exception {
        host = "";
        run();
        assertTrue(results.isEmpty());
    }
}

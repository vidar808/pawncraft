package org.petero.droidfish;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.os.SystemClock;
import android.preference.PreferenceManager;
import android.view.View;
import android.widget.TextView;

import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.platform.view.inspector.WindowInspectorCompat;
import androidx.test.runner.AndroidJUnit4;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.petero.droidfish.activities.NetworkEngineConfig;
import org.petero.droidfish.engine.FakeChessServer;
import org.petero.droidfish.engine.NetworkDiscovery;
import org.petero.droidfish.engine.NetworkEngineFiles;

import java.io.File;
import java.lang.reflect.Method;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.closeSoftKeyboard;
import static androidx.test.espresso.action.ViewActions.replaceText;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.junit.Assert.*;

/** Pairing with a chess server by the code it shows, for a device that cannot scan
 *  the QR code. The server runs in the test, on this device. */
@RunWith(AndroidJUnit4.class)
public class PairByCodeTest {
    private static final String CODE = "482913";
    private String previousServiceType;

    private Instrumentation instrumentation;
    private Context context;
    private SharedPreferences preferences;
    private Object previousEngine, previousMode;
    private FakeChessServer server;
    private File paired, pending;
    private Activity activity;

    @Before public void prepare() throws Exception {
        instrumentation = InstrumentationRegistry.getInstrumentation();
        context = instrumentation.getTargetContext();
        preferences = PreferenceManager.getDefaultSharedPreferences(context);
        previousEngine = preferences.getAll().get("engine");
        previousMode = preferences.getAll().get("gameMode");
        preferences.edit().putString("engine", "stockfish").putBoolean("guideShowOnStart", false)
                .putString("gameMode", Integer.toString(GameMode.TWO_PLAYERS)).commit();
        File folder = NetworkEngineFiles.privateDirectory(context.getNoBackupFilesDir());
        assertTrue(folder.isDirectory() || folder.mkdirs());
        paired = new File(folder, "QA Paired");
        pending = new File(folder, "QA New");
        assertTrue(!paired.exists() || paired.delete());

        previousServiceType = NetworkDiscovery.serviceType;
        // Other emulators share the network and Android can remember withdrawn services.
        // Keep a single discovery type for the entire test, including a change of port.
        NetworkDiscovery.serviceType = "_pc" + UUID.randomUUID().toString().substring(0, 8) + "._tcp.";
        // On all addresses: a server found on the network is known by that address
        server = new FakeChessServer(0, true);
        server.keyStore = "server";
        server.token = "secret";
        server.engines = java.util.Arrays.asList("QA Paired", "Stockfish");
        server.pairingCode = CODE;
        // What the server's QR code contains
        server.pairingPayload = "{\"type\":\"chess-uci-server\",\"host\":\"127.0.0.1\",\"tls\":true," +
                "\"token\":\"secret\",\"auth_method\":\"token\",\"single_port\":true,\"port\":" +
                server.port() + ",\"fingerprint\":\"" + FakeChessServer.fingerprint("server") + "\"," +
                "\"engines\":[{\"name\":\"QA Paired\",\"port\":" + server.port() + ",\"mdns_name\":\"\"}]}";
    }

    @After public void cleanup() throws Exception {
        TestWindows.finishAndWait(instrumentation, activity);
        NetworkDiscovery.serviceType = previousServiceType;
        server.close();
        assertTrue(!paired.exists() || paired.delete());
        SharedPreferences.Editor e = preferences.edit();
        if (previousEngine instanceof String) e.putString("engine", (String)previousEngine); else e.remove("engine");
        if (previousMode instanceof String) e.putString("gameMode", (String)previousMode); else e.remove("gameMode");
        e.commit();
    }

    private void start(Intent intent) {
        activity = instrumentation.startActivitySync(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        instrumentation.waitForIdleSync();
    }

    private void openSettings() {
        start(new Intent(context, NetworkEngineConfig.class)
                .putExtra(NetworkEngineConfig.EXTRA_CONFIG_PATH, pending.getPath()));
    }

    private static void await(String what, int seconds, Callable<Boolean> condition) throws Exception {
        long deadline = SystemClock.uptimeMillis() + seconds * 1000;
        while (!condition.call()) {
            assertTrue(what, SystemClock.uptimeMillis() < deadline);
            SystemClock.sleep(100);
        }
    }

    private void awaitText(int text, int seconds, boolean dialog) throws Exception {
        await("shown: " + context.getString(text), seconds, () -> textVisible(text, dialog));
    }

    private boolean textVisible(int text, boolean dialog) {
        try {
            if (dialog)
                onView(withText(text)).inRoot(isDialog()).check(matches(isDisplayed()));
            else
                onView(withText(text)).check(matches(isDisplayed()));
            return true;
        } catch (RuntimeException | AssertionError e) {
            return false;
        }
    }

    /** Choose Enter Code and type into its dialog. */
    private void enterCode(String code, String address) {
        onView(withId(R.id.net_config_enter_code)).perform(scrollTo(), click());
        typeCode(code, address);
    }

    private void typeCode(String code, String address) {
        TestWindows.retry(() -> onView(withId(R.id.pair_code)).inRoot(isDialog())
                .perform(replaceText(code)));
        onView(withId(R.id.pair_address)).inRoot(isDialog()).perform(replaceText(address), closeSoftKeyboard());
        onView(withText(R.string.pair_code_pair)).inRoot(isDialog()).perform(click());
    }

    private String address() {
        return "127.0.0.1:" + server.port();
    }

    @Test public void codeLeadsFromTheBoardToAnEngineThatPlays() throws Exception {
        start(new Intent(context, DroidFish.class));
        TestWindows.awaitFocus(instrumentation, activity);
        DroidFish app = (DroidFish)activity;
        Method settings = DroidFish.class.getDeclaredMethod("launchNetworkEngineConfig", String.class);
        settings.setAccessible(true);
        instrumentation.runOnMainSync(() -> {
            try { settings.invoke(app, pending.getPath()); }
            catch (ReflectiveOperationException e) { throw new AssertionError(e); }
        });
        TestWindows.retry(() -> enterCode("482 913", address())); // As the server prints it

        awaitText(R.string.conn_ready, 40, false);
        assertTrue(paired.isFile());
        assertEquals("stockfish", preferences.getString("engine", ""));
        onView(withText(R.string.conn_use_engine)).perform(scrollTo(), click());
        await("engine in use", 10, () -> paired.getPath().equals(preferences.getString("engine", "")));
        assertFalse("the code is not sent", server.received.toString().contains(CODE));
        assertTrue(server.received.contains("AUTH secret"));
    }

    @Test public void wrongCodeCanBeCorrected() throws Exception {
        openSettings();
        enterCode("000000", address());
        awaitText(R.string.pair_code_wrong, 40, true);
        assertFalse(paired.exists());
        onView(withText(R.string.pair_code_try_again)).inRoot(isDialog()).perform(click());
        // What was typed is still there
        TestWindows.retry(() -> onView(withId(R.id.pair_address)).inRoot(isDialog())
                .check(matches(withText(address()))));
        typeCode(CODE, address());
        await("paired", 40, () -> paired.isFile() && activity.isDestroyed());
        assertEquals(3, server.pairingTries); // Each run counts, also the one that works
    }

    @Test public void codeNeedsSixDigits() throws Exception {
        openSettings();
        enterCode("48291", address());
        onView(withId(R.id.pair_code)).inRoot(isDialog()).check(matches(isDisplayed())); // Still open
        assertTrue(server.received.isEmpty());
    }

    @Test public void serverWithoutACodeSaysSo() throws Exception {
        server.pairingCode = "";
        openSettings();
        enterCode(CODE, address());
        awaitText(R.string.pair_code_closed, 40, true);
        onView(withText(R.string.conn_close)).inRoot(isDialog()).perform(click());
        assertFalse(paired.exists());
    }

    private final class Announcement implements NsdManager.RegistrationListener, AutoCloseable {
        private final NsdManager manager = (NsdManager)context.getSystemService(Context.NSD_SERVICE);
        private final CountDownLatch registered = new CountDownLatch(1);
        private final CountDownLatch removed = new CountDownLatch(1);

        private int registrationError = -1, removalError = -1;

        Announcement(int port) throws InterruptedException {
            this(port, "QA-Chess-" + port);
        }

        Announcement(int port, String name) throws InterruptedException {
            NsdServiceInfo service = new NsdServiceInfo();
            service.setServiceName(name);
            service.setServiceType(NetworkDiscovery.serviceType);
            service.setPort(port);
            manager.registerService(service, NsdManager.PROTOCOL_DNS_SD, this);
            if (!registered.await(20, TimeUnit.SECONDS)) {
                manager.unregisterService(this);
                fail("Timed out announcing the test server");
            }
            assertEquals("NSD registration error", -1, registrationError);
        }

        @Override public void onServiceRegistered(NsdServiceInfo info) { registered.countDown(); }
        @Override public void onRegistrationFailed(NsdServiceInfo info, int error) {
            registrationError = error;
            registered.countDown();
        }
        @Override public void onServiceUnregistered(NsdServiceInfo info) { removed.countDown(); }
        @Override public void onUnregistrationFailed(NsdServiceInfo info, int error) {
            removalError = error;
            removed.countDown();
        }

        @Override public void close() throws InterruptedException {
            manager.unregisterService(this);
            assertTrue("withdrawn", removed.await(10, TimeUnit.SECONDS));
            assertEquals("NSD unregistration error", -1, removalError);
        }
    }

    @Test public void serverIsFoundOnTheNetwork() throws Exception {
        try (Announcement live = new Announcement(server.port())) {
            openSettings();
            enterCode(CODE, "");
            await("paired", 40, () -> paired.isFile() && activity.isDestroyed());
            assertEquals(4, server.pairingTries);
        }
    }

    private int retiredPort() throws Exception {
        try (FakeChessServer old = new FakeChessServer(0, true)) {
            return old.port();
        }
    }

    // Registration can finish before Android resolves the announcement. Establish
    // only the retired fixture here. Pairing still has to discover it independently,
    // observe refusal and find the replacement within the original search deadline.
    private void awaitRetiredService(int port) throws Exception {
        NetworkDiscovery probe = new NetworkDiscovery(context);
        long start = SystemClock.uptimeMillis();
        try {
            probe.startDiscovery(null);
            await("Retired test service was not discoverable", 10, () -> {
                for (NetworkDiscovery.DiscoveredEngine engine : probe.getDiscoveredEngines())
                    if (engine.port == port) return true;
                return false;
            });
        } finally {
            probe.stopDiscovery();
        }
        android.os.Bundle evidence = new android.os.Bundle();
        evidence.putString("pairingFixture", "Retired service resolved after " +
                (SystemClock.uptimeMillis() - start) + " ms");
        instrumentation.sendStatus(2, evidence);
    }

    // The refresh message exists only between refusal and the original discovery
    // deadline. An Espresso lookup on the outgoing code dialog can outlast it.
    private void awaitRefresh() throws Exception {
        String expected = context.getString(R.string.pair_code_refreshing);
        long start = SystemClock.uptimeMillis();
        String[] last = {"no focused message"};
        boolean[] seen = {false};
        do {
            instrumentation.runOnMainSync(() -> {
                try {
                    for (View root : WindowInspectorCompat.getGlobalWindowViews()) {
                        if (!root.hasWindowFocus()) continue;
                        TextView message = root.findViewById(android.R.id.message);
                        if (message == null || !isDisplayed().matches(message)) continue;
                        last[0] = message.getText().toString();
                        seen[0] = expected.equals(last[0]);
                    }
                } catch (WindowInspectorCompat.ViewRetrievalException e) {
                    throw new AssertionError(e);
                }
            });
            if (seen[0]) {
                android.os.Bundle evidence = new android.os.Bundle();
                evidence.putString("pairingFixture", "Refresh visible after " +
                        (SystemClock.uptimeMillis() - start) + " ms");
                instrumentation.sendStatus(2, evidence);
                return;
            }
            SystemClock.sleep(50);
        } while (SystemClock.uptimeMillis() - start < 8000);
        fail("Expected " + expected + ", last message: " + last[0]);
    }

    @Test public void serverChangesPortDuringDiscovery() throws Exception {
        int oldPort = retiredPort();
        // Keep the retired endpoint visible, as if Android had cached its record.
        try (Announcement stale = new Announcement(oldPort)) {
            openSettings();
            awaitRetiredService(oldPort);
            enterCode(CODE, "");
            // Prove that the old port actually refused a connection before the live
            // port is even advertised. Discovery must still be listening.
            awaitRefresh();
            try (Announcement live = new Announcement(server.port())) {
                await("paired on the replacement port", 15, () -> paired.isFile() && activity.isDestroyed());
                assertEquals(4, server.pairingTries);
            }
        }
    }

    @Test public void restartKeepsServiceName() throws Exception {
        String name = "QA-Chess-Stable";
        int oldPort = retiredPort();
        try (Announcement stale = new Announcement(oldPort, name)) {
            openSettings();
            awaitRetiredService(oldPort);
            enterCode(CODE, "");
            awaitRefresh();
        }
        try (Announcement live = new Announcement(server.port(), name)) {
            if (android.os.Build.VERSION.SDK_INT < 34 && !paired.isFile()) {
                // Older Android versions may only report the initial resolution.
                await("paired or offered manual entry", 15, () -> paired.isFile() ||
                        textVisible(R.string.pair_code_port_changed, true));
            } else {
                await("paired after restart", 15, () -> paired.isFile() && activity.isDestroyed());
            }
            assertEquals(paired.isFile() ? 4 : 5, server.pairingTries);
        }
    }

    @Test public void retiredPortOffersManualPairing() throws Exception {
        try (Announcement stale = new Announcement(retiredPort())) {
            openSettings();
            enterCode(CODE, "");
            awaitText(R.string.pair_code_port_changed, 12, true);
            assertFalse(paired.exists());
            onView(withText(R.string.pair_code_try_again)).inRoot(isDialog()).perform(click());
            typeCode(CODE, address());
            await("paired by address", 15, () -> paired.isFile() && activity.isDestroyed());
            assertEquals(4, server.pairingTries);
        }
    }

    @Test public void cancellingDiscoveryIgnoresLaterAnnouncements() throws Exception {
        openSettings();
        enterCode(CODE, "");
        onView(withText(R.string.cancel)).inRoot(isDialog()).perform(click());
        try (Announcement live = new Announcement(server.port())) {
            // The original discovery deadline must not reopen a dialog or use the code.
            SystemClock.sleep(4500);
            onView(withId(R.id.net_config_enter_code)).check(matches(isDisplayed()));
            assertFalse(paired.exists());
            assertEquals(5, server.pairingTries);
        }
    }

    @Test public void closingSettingsStopsPairing() throws Exception {
        try (ServerSocket pendingServer = new ServerSocket(0);
             Announcement live = new Announcement(pendingServer.getLocalPort())) {
            pendingServer.setSoTimeout(10000);
            openSettings();
            enterCode(CODE, "");
            try (Socket client = pendingServer.accept()) {
                // The server has accepted the connection but has not replied yet.
                TestWindows.finishAndWait(instrumentation, activity);
                assertTrue(activity.isDestroyed());
                client.setSoTimeout(3000);
                while (client.getInputStream().read() != -1) { /* drain the initial request */ }
                assertFalse(paired.exists());
            }
        }
    }

    @Test public void noServerOnTheNetworkAsksForTheAddress() throws Exception {
        openSettings();
        enterCode(CODE, "");
        awaitText(R.string.pair_code_not_found, 40, true);
        assertTrue(server.received.isEmpty());
    }
}

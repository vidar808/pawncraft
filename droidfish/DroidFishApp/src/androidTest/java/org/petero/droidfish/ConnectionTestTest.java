package org.petero.droidfish;

import android.app.Activity;
import android.app.Instrumentation;
import android.app.UiAutomation;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.content.SharedPreferences;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;
import android.os.SystemClock;
import android.preference.PreferenceManager;
import android.provider.Settings;
import android.widget.TextView;

import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.AndroidJUnit4;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.petero.droidfish.activities.ConnectionTest;
import org.petero.droidfish.activities.NetworkEngineConfig;
import org.petero.droidfish.book.BookOptions;
import org.petero.droidfish.book.HeldBookLookup;
import org.petero.droidfish.engine.FakeChessServer;
import org.petero.droidfish.gamelogic.TextIO;
import org.petero.droidfish.gamelogic.TimeControlData;
import org.petero.droidfish.engine.NetworkEngineFiles;
import org.petero.droidfish.view.MoveListView;

import java.io.File;
import java.io.FileWriter;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.isCompletelyDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.isEnabled;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.hamcrest.Matchers.allOf;
import static org.junit.Assert.*;

/** Pairing with a chess server, the connection test that follows, and the way back
 *  into a game after a failure. The server runs in the test, on this device. */
@RunWith(AndroidJUnit4.class)
public class ConnectionTestTest {
    private Instrumentation instrumentation;
    private Context context;
    private SharedPreferences preferences;
    private Map<String, ?> previous;
    private FakeChessServer server;
    private File profile;
    private Activity activity;

    @Before public void prepare() throws Exception {
        instrumentation = InstrumentationRegistry.getInstrumentation();
        context = instrumentation.getTargetContext();
        preferences = PreferenceManager.getDefaultSharedPreferences(context);
        previous = preferences.getAll();
        preferences.edit().putString("engine", "stockfish").putBoolean("guideShowOnStart", false)
                .putString("gameMode", Integer.toString(GameMode.TWO_PLAYERS)).commit();
        server = new FakeChessServer();
        server.keyStore = "server";
        server.token = "secret";
        profile = new File(folder(), "QA Dragon");
    }

    @After public void cleanup() throws Exception {
        TestWindows.finishAndWait(instrumentation, activity);
        server.close();
        assertTrue(!profile.exists() || profile.delete());
        File options = new File(profile.getPath() + ".ini");
        assertTrue(!options.exists() || options.delete());
        SharedPreferences.Editor e = preferences.edit();
        for (String key : new String[]{"engine", "gameMode", "guideShowOnStart", "bookFile",
                                       "ponderMode", "lichessExplorerEnabled", "gameState"}) {
            Object old = previous.get(key);
            if (old instanceof String) e.putString(key, (String)old);
            else if (old instanceof Boolean) e.putBoolean(key, (Boolean)old);
            else if (old == null) e.remove(key);
        }
        e.commit();
    }

    private File folder() {
        File folder = NetworkEngineFiles.privateDirectory(context.getNoBackupFilesDir());
        assertTrue(folder.isDirectory() || folder.mkdirs());
        return folder;
    }

    private void writeProfile(String token, String fingerprint) throws Exception {
        try (FileWriter w = new FileWriter(profile)) {
            w.write("NETE\n127.0.0.1\n" + server.port() + "\n" +
                    (server.keyStore.isEmpty() ? "notls" : "tls") + "\n" + token + "\n" +
                    fingerprint + "\ntoken\n\n\n0\n\n\n\nDragon\n\n\n");
        }
    }

    private void start(Intent intent) {
        activity = instrumentation.startActivitySync(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        instrumentation.waitForIdleSync();
    }

    private void startTest(boolean paired) {
        start(new Intent(context, ConnectionTest.class)
                .putExtra(ConnectionTest.EXTRA_ENGINE, profile.getPath())
                .putExtra(ConnectionTest.EXTRA_PAIRED, paired));
    }

    private static void await(String what, int seconds, Callable<Boolean> condition) throws Exception {
        long deadline = SystemClock.uptimeMillis() + seconds * 1000;
        while (!condition.call()) {
            assertTrue(what, SystemClock.uptimeMillis() < deadline);
            SystemClock.sleep(100);
        }
    }

    // Retry observations only. Keep the last Espresso failure, including
    // the view hierarchy, when the expected state never appears.
    private static void awaitView(int seconds, Runnable check) {
        long deadline = SystemClock.uptimeMillis() + seconds * 1000;
        while (true) {
            try {
                check.run();
                return;
            } catch (RuntimeException | AssertionError e) {
                if (SystemClock.uptimeMillis() >= deadline) throw e;
                SystemClock.sleep(100);
            }
        }
    }

    /** The message can be readable while its Test action is still sliding in. */
    private void tapTest() {
        int button = com.google.android.material.R.id.snackbar_action;
        androidx.test.espresso.ViewInteraction action =
                onView(allOf(withId(button), withText(R.string.conn_test_short)));
        awaitView(20, () -> action.check((view, error) -> {
            if (error != null) throw error;
            Rect visible = new Rect();
            view.getGlobalVisibleRect(visible);
            Bundle evidence = new Bundle();
            evidence.putString("retryAction", SystemClock.uptimeMillis()
                    + " visible=" + visible.toShortString() + " enabled=" + view.isEnabled());
            instrumentation.sendStatus(2, evidence);
            matches(allOf(isEnabled(), isCompletelyDisplayed())).check(view, null);
        }));
        action.perform(click());
    }

    /** Wait until a view shows the text, in the activity in front or a dialog. */
    private static void awaitText(int text, int seconds) {
        awaitView(seconds, () -> onView(withText(text)).perform(scrollToIfNeeded())
                .check(matches(isDisplayed())));
    }

    private static androidx.test.espresso.ViewAction scrollToIfNeeded() {
        return new androidx.test.espresso.ViewAction() {
            @Override public org.hamcrest.Matcher<android.view.View> getConstraints() {
                return org.hamcrest.Matchers.any(android.view.View.class);
            }
            @Override public String getDescription() { return "scroll to the view"; }
            @Override public void perform(androidx.test.espresso.UiController ui, android.view.View view) {
                view.requestRectangleOnScreen(new android.graphics.Rect(0, 0, view.getWidth(), view.getHeight()), true);
                ui.loopMainThreadUntilIdle();
            }
        };
    }

    @Test public void workingServerAfterPairing() throws Exception {
        writeProfile("secret", FakeChessServer.fingerprint("server"));
        startTest(true);
        awaitText(R.string.conn_ready, 40);
        onView(withText(context.getString(R.string.conn_ready_detail, "Test engine 1")))
                .check(matches(isDisplayed()));
        onView(withText(R.string.conn_state_works)).check(matches(isDisplayed()));
        onView(withText(R.string.conn_home_only)).perform(scrollTo()).check(matches(isDisplayed()));
        onView(withText(R.string.conn_use_engine)).perform(scrollTo(), click());
        await("closed", 10, () -> activity.isDestroyed());
    }

    @Test public void loginWithoutTlsAsksToPairAgain() throws Exception {
        server.keyStore = "";
        writeProfile("secret", "");
        startTest(true);
        awaitText(R.string.conn_failed, 40);
        awaitText(R.string.conn_login_requires_tls, 1);
        onView(withText(R.string.conn_pair_again)).perform(scrollTo()).check(matches(isDisplayed()));
        assertTrue(server.received.isEmpty());
    }

    @Test public void rejectedTokenAsksToPairAgain() throws Exception {
        writeProfile("old", FakeChessServer.fingerprint("server"));
        startTest(true);
        awaitText(R.string.conn_failed, 40);
        assertTrue("test server received the obsolete token", server.received.contains("AUTH old"));
        awaitText(R.string.conn_login_failed, 5);
        awaitText(R.string.conn_saved, 5);
        awaitText(R.string.conn_pair_again, 5);
    }

    @Test public void stoppedServerCanBeTestedAgain() throws Exception {
        writeProfile("secret", FakeChessServer.fingerprint("server"));
        int port = server.port();
        server.close();
        startTest(false);
        awaitText(R.string.conn_failed, 40);
        onView(withText(context.getString(R.string.conn_not_running, port))).check(matches(isDisplayed()));
        awaitText(R.string.conn_server_check, 1);
        server = new FakeChessServer(port);
        server.keyStore = "server";
        server.token = "secret";
        onView(withId(R.id.conn_again)).perform(scrollTo(), click());
        awaitText(R.string.conn_ready, 40);
    }

    @Test public void certificateIsConfirmedBeforeTheTokenIsSent() throws Exception {
        writeProfile("secret", FakeChessServer.fingerprint("other"));
        start(new Intent(context, NetworkEngineConfig.class)
                .putExtra(NetworkEngineConfig.EXTRA_CONFIG_PATH, profile.getPath()));
        onView(withId(R.id.net_config_test)).perform(scrollTo(), click());
        awaitText(R.string.conn_certificate_changed, 40);
        assertTrue("token kept back", server.received.isEmpty());
        onView(withText(R.string.conn_review_certificate)).perform(scrollTo(), click());
        TestWindows.retry(() -> onView(withText(R.string.net_config_cert_changed_title))
                .inRoot(isDialog()).check(matches(isDisplayed())));
        onView(withText(R.string.net_config_trust_cert_button)).inRoot(isDialog()).perform(click());
        awaitText(R.string.conn_ready, 40);
        assertTrue(server.received.contains("AUTH secret"));
        onView(withId(R.id.conn_close)).perform(scrollTo(), click());
        // Back in the settings: the confirmed certificate is in the form
        await("fingerprint in the form", 10, () -> {
            String[] text = new String[1];
            instrumentation.runOnMainSync(() -> text[0] = ((TextView)activity.findViewById(
                    R.id.net_config_fingerprint_value)).getText().toString());
            return FakeChessServer.fingerprint("server").equalsIgnoreCase(text[0]);
        });
    }

    @Test public void firstCertificateIsShownBeforeTheTest() throws Exception {
        writeProfile("secret", "");
        start(new Intent(context, NetworkEngineConfig.class)
                .putExtra(NetworkEngineConfig.EXTRA_CONFIG_PATH, profile.getPath()));
        onView(withId(R.id.net_config_fetch_engines)).perform(scrollTo(), click());
        await("asked", 40, () -> {
            try {
                onView(withText(R.string.net_config_trust_cert_title)).inRoot(isDialog())
                        .check(matches(isDisplayed()));
                return true;
            } catch (RuntimeException e) {
                return false;
            }
        });
        assertTrue("token kept back", server.received.isEmpty());
        onView(withText(R.string.net_config_trust_cert_button)).inRoot(isDialog()).perform(click());
        await("engine list", 40, () -> {
            try {
                onView(withText("Stockfish")).inRoot(isDialog()).perform(click());
                return true;
            } catch (RuntimeException e) {
                return false;
            }
        });
        onView(withId(R.id.net_config_selected_engine)).perform(scrollTo())
                .check(matches(withText(context.getString(R.string.server_engine_selected, "Stockfish"))));
    }

    private DroidFish startApp() {
        start(new Intent(context, DroidFish.class));
        TestWindows.awaitFocus(instrumentation, activity);
        return (DroidFish)activity;
    }

    @Test public void importedConnectionIsTestedThenUsed() throws Exception {
        DroidFish app = startApp();
        File file = new File(context.getCacheDir(), "qa.chessuci");
        try (FileWriter w = new FileWriter(file)) {
            w.write("{\"type\":\"chess-uci-server\",\"version\":1,\"single_port\":true,\"port\":" +
                    server.port() + ",\"security\":{\"tls\":true,\"fingerprint\":\"" + FakeChessServer.fingerprint("server") +
                    "\",\"auth_method\":\"token\",\"token\":\"secret\"}," +
                    "\"engines\":[{\"name\":\"QA Dragon\",\"port\":" + server.port() +
                    ",\"endpoints\":{\"lan\":{\"host\":\"127.0.0.1\",\"port\":" + server.port() + "}}}]}");
        }
        server.engines = java.util.Arrays.asList("QA Dragon", "Stockfish");
        Method handle = DroidFish.class.getDeclaredMethod("handleChessUciImport", Uri.class);
        handle.setAccessible(true);
        instrumentation.runOnMainSync(() -> {
            try { handle.invoke(app, Uri.fromFile(file)); }
            catch (ReflectiveOperationException e) { throw new AssertionError(e); }
        });
        awaitText(R.string.conn_ready, 40);
        assertEquals("not used before the test", "stockfish", preferences.getString("engine", ""));
        onView(withText(R.string.conn_use_engine)).perform(scrollTo(), click());
        await("engine chosen", 10, () -> profile.getPath().equals(preferences.getString("engine", "")));
        assertTrue(file.delete());
    }

    @Test public void pairedEngineIsNotUsedUnlessChosen() throws Exception {
        DroidFish app = startApp();
        writeProfile("secret", FakeChessServer.fingerprint("server"));
        Method test = DroidFish.class.getDeclaredMethod("testConnection", String.class, boolean.class);
        test.setAccessible(true);
        instrumentation.runOnMainSync(() -> {
            try { test.invoke(app, profile.getPath(), true); }
            catch (ReflectiveOperationException e) { throw new AssertionError(e); }
        });
        awaitText(R.string.conn_ready, 40);
        onView(withId(R.id.conn_close)).perform(scrollTo(), click());
        TestWindows.awaitFocus(instrumentation, app);
        instrumentation.waitForIdleSync();
        assertEquals("stockfish", preferences.getString("engine", ""));
    }

    /** A search that fails is tried again a few times. Each time the board is told,
     *  and the message must stay in place: a new one would take the tap on "Test". */
    @Test public void repeatedFailureKeepsItsMessage() throws Exception {
        writeProfile("secret", FakeChessServer.fingerprint("server"));
        preferences.edit().putString("engine", profile.getPath())
                .putString("gameMode", Integer.toString(GameMode.TWO_PLAYERS)).commit();
        DroidFish app = startApp();
        // This test injects errors directly. Retire the startup search first so its
        // real readyok callback cannot dismiss the synthetic error between taps.
        instrumentation.runOnMainSync(app.ctrl::shutdownEngine);
        instrumentation.waitForIdleSync();
        assertEquals(profile.getPath(), app.ctrl.getEngine());
        int button = com.google.android.material.R.id.snackbar_action;
        View[] shown = new View[2];
        instrumentation.runOnMainSync(() -> app.reportEngineError("QA: nothing answered"));
        awaitText(R.string.conn_test_short, 20);
        instrumentation.runOnMainSync(() -> {
            shown[0] = app.findViewById(button);
            app.reportEngineError("QA: nothing answered");
        });
        SystemClock.sleep(1500); // Time for a new message to take the place
        instrumentation.runOnMainSync(() -> shown[1] = app.findViewById(button));
        assertNotNull(shown[0]);
        assertSame(shown[0], shown[1]);
        assertTrue(shown[0].isShown());

        instrumentation.runOnMainSync(() -> app.reportEngineError("QA: refused")); // Something new
        await("new message", 20, () -> {
            try {
                onView(withText("QA: refused")).check(matches(isDisplayed()));
                return true;
            } catch (RuntimeException | AssertionError e) {
                return false;
            }
        });
        tapTest();
        awaitText(R.string.conn_ready, 40);
    }

    @Test public void failedGameLeadsToTheTestAndResumes() throws Exception {
        writeProfile("old", FakeChessServer.fingerprint("server")); // Rejected at once, without retries
        preferences.edit().putString("engine", profile.getPath())
                .putString("gameMode", Integer.toString(GameMode.ANALYSIS)).commit();
        startApp();
        awaitText(R.string.conn_test_short, 30);
        tapTest();
        awaitText(R.string.conn_failed, 40); // The message on the board has the next text too
        awaitText(R.string.conn_login_failed, 40);

        server.token = "old"; // Solved on the server
        server.received.clear();
        onView(withId(R.id.conn_again)).perform(scrollTo(), click());
        awaitText(R.string.conn_ready, 40);
        onView(withId(R.id.conn_close)).perform(scrollTo(), click());
        await("analysis goes on", 40, () -> {
            for (String line : server.received.toArray(new String[0]))
                if (line.startsWith("go"))
                    return true;
            return false;
        });
    }

    private DroidFish timedGame(int drops) throws Exception {
        return timedGame(drops, false);
    }

    private DroidFish timedGame(int drops, boolean ponder) throws Exception {
        writeProfile("secret", FakeChessServer.fingerprint("server"));
        server.dropSearches = drops;
        server.reply = "g8f6";
        try (FileWriter out = new FileWriter(profile.getPath() + ".ini")) {
            out.write("Style=42\n");
        }
        preferences.edit().putString("engine", profile.getPath())
                .putString("bookFile", "nobook:").putBoolean("ponderMode", ponder)
                .putBoolean("lichessExplorerEnabled", false).remove("gameState")
                .putString("gameMode", Integer.toString(GameMode.PLAYER_WHITE)).commit();
        DroidFish app = startApp();
        instrumentation.runOnMainSync(() -> {
            try { app.ctrl.setFENOrPGN(TextIO.startPosFEN, false); }
            catch (Exception e) { throw new AssertionError(e); }
        });
        return app;
    }

    private void play(DroidFish app, String uci) {
        instrumentation.runOnMainSync(() -> app.ctrl.makeHumanMove(TextIO.UCIstringToMove(uci), false));
    }

    private List<String> commands(String prefix) {
        List<String> lines = new ArrayList<>();
        for (String line : server.received.toArray(new String[0]))
            if (line != null && line.startsWith(prefix))
                lines.add(line);
        return lines;
    }

    private String blackThinking(DroidFish app) {
        return app.getString(R.string.thinking, app.getString(R.string.black));
    }

    private String turn(DroidFish app) {
        return textOnBoard(app, R.id.status);
    }

    private String textOnBoard(DroidFish app, int id) {
        String[] text = new String[1];
        instrumentation.runOnMainSync(() ->
                text[0] = ((TextView)app.findViewById(id)).getText().toString());
        return text[0];
    }

    private void awaitRetry(DroidFish app) throws Exception {
        String expected = app.getString(R.string.conn_reconnecting, 1, 3);
        await("first reconnect", 20, () -> turn(app).contains(expected));
        assertFalse(turn(app).contains(blackThinking(app)));
    }

    private void awaitReply(DroidFish app, String... moves) throws Exception {
        List<String> expected = new ArrayList<>();
        expected.add(TextIO.startPosFEN);
        expected.addAll(Arrays.asList(moves));
        await("one reply on the original line", 20, () -> app.ctrl.getExplorerLine().equals(expected));
        await("normal turn restored", 5, () -> turn(app).endsWith(app.getString(R.string.whites_move)));
        // A reply can beat the exit animation. The old message must be gone
        // well before its normal ten-second timeout.
        await("old connection message dismissed", 3, () -> {
            boolean[] gone = new boolean[1];
            instrumentation.runOnMainSync(() -> gone[0] =
                    app.findViewById(com.google.android.material.R.id.snackbar_action) == null &&
                    !app.findViewById(R.id.testEngineConnection).isShown());
            return gone[0];
        });
    }

    @Test public void idleDisconnectDuringBookLookupRecoversTheWaitingTurn() throws Exception {
        try (HeldBookLookup lookup = new HeldBookLookup(false)) {
            DroidFish app = timedGame(0);
            await("idle engine", 10, app.ctrl::engineInitialized);
            instrumentation.runOnMainSync(() -> app.ctrl.setBookOptions(new BookOptions()));
            play(app, "g1f3");
            assertTrue(turn(app).endsWith(blackThinking(app)));
            assertTrue(commands("go ").isEmpty());
            server.disconnectPlayers();
            awaitRetry(app);
            instrumentation.runOnMainSync(() -> assertFalse(app.findViewById(R.id.moveProgress).isShown()));
            lookup.release();
            await("reply after interrupted lookup", 12, () -> app.ctrl.getExplorerLine().size() == 3);
            assertEquals("g1f3", app.ctrl.getExplorerLine().get(1));
            assertTrue(turn(app).endsWith(app.getString(R.string.whites_move)));
        }
    }

    @Test public void interruptedTurnResumesFromSamePosition() throws Exception {
        DroidFish app = timedGame(1);
        play(app, "g1f3");
        awaitRetry(app);
        verifyResumedTurn(app, 1);
    }

    private void verifyResumedTurn(DroidFish app, int minimumElapsedMs) throws Exception {
        awaitReply(app, "g1f3", "g8f6");
        List<String> positions = commands("position ");
        assertEquals(2, positions.size());
        assertEquals("position fen " + TextIO.startPosFEN + " moves g1f3", positions.get(0));
        assertEquals(positions.get(0), positions.get(1));
        assertEquals(2, commands("setoption name Style value 42").size());
        List<String> clocks = commands("go wtime ");
        assertEquals(2, clocks.size());
        String[] first = clocks.get(0).split(" ");
        String[] second = clocks.get(1).split(" ");
        assertEquals("white clock stopped", first[2], second[2]);
        int elapsed = Integer.parseInt(first[4]) - Integer.parseInt(second[4]);
        assertTrue("black clock spent " + elapsed + " ms", elapsed >= minimumElapsedMs);
    }

    private DroidFish quietSearch(boolean answerPings) throws Exception {
        server.holdFirstSearch = true;
        server.answerPings = answerPings;
        DroidFish app = timedGame(0);
        play(app, "g1f3");
        await("search heartbeat", 30, () -> !commands("PING").isEmpty());
        assertTrue(turn(app).contains(blackThinking(app)));
        return app;
    }

    private void awaitCheck(DroidFish app) throws Exception {
        await("checking before timeout", 6, () -> turn(app).contains(app.getString(R.string.conn_checking)));
        String text = turn(app);
        assertFalse(text.contains(blackThinking(app)));
        assertFalse(text.contains(app.getString(R.string.analyzing)));
        assertEquals(1, commands("go ").size());
        instrumentation.runOnMainSync(() -> {
            View status = app.findViewById(R.id.status);
            assertTrue(status.isShown());
            assertEquals(View.ACCESSIBILITY_LIVE_REGION_POLITE, status.getAccessibilityLiveRegion());
            assertFalse(app.findViewById(R.id.testEngineConnection).isShown());
            assertNull(app.findViewById(com.google.android.material.R.id.snackbar_action));
        });
    }

    @Test public void silentSocketChecksBeforeRetrying() throws Exception {
        DroidFish app = quietSearch(false);
        List<Rect> before = boardControls(app);
        awaitCheck(app);
        assertEquals(before, boardControls(app));
        assertTrue(turn(app).contains(app.getString(R.string.blacks_move)));
        await("first reconnect after timeout", 40,
                () -> turn(app).contains(app.getString(R.string.conn_reconnecting, 1, 3)));
        assertFalse(turn(app).contains(app.getString(R.string.conn_checking)));
        assertEquals(before, boardControls(app));
        verifyResumedTurn(app, 40000); // The silent wait also costs clock time.
        assertEquals(before, boardControls(app));
    }

    private List<Rect> boardControls(DroidFish app) throws Exception {
        // On API 21 Espresso can wait for the thinking animation to end, by
        // which time a held search has already triggered the connection check.
        // Measure the laid-out controls together while the animation is running.
        List<Rect> bounds = new ArrayList<>();
        Runnable measure = () -> {
            TextView status = app.findViewById(R.id.status);
            if (!status.hasWindowFocus() || status.getRootView().isLayoutRequested() ||
                    status.getLayout() == null)
                return;
            assertTrue("Turn must be fully visible", isCompletelyDisplayed().matches(status));
            assertTrue("Full turn text must fit", status.getHeight() >= status.getLayout().getHeight()
                    + status.getCompoundPaddingTop() + status.getCompoundPaddingBottom());
            TextView test = app.findViewById(R.id.testEngineConnection);
            if (test.isShown()) {
                int target = Math.round(48 * app.getResources().getDisplayMetrics().density);
                assertTrue(test.getWidth() >= target && test.getHeight() >= target);
                assertEquals(1, test.getLineCount());
                MoveListView moves = app.findViewById(R.id.moveList);
                assertTrue("History still visible", app.findViewById(R.id.scrollView).getHeight()
                        >= moves.getLineHeight());
                CharSequence label = test.getContentDescription();
                assertEquals(app.getString(R.string.conn_test_game), label != null ? label : test.getText());
            }
            for (int id : new int[]{R.id.chessboard, R.id.quickPlayButton, R.id.flipButton,
                                    R.id.undoButton, R.id.redoButton}) {
                View target = app.findViewById(id);
                Rect rect = new Rect();
                assertTrue(target.getGlobalVisibleRect(rect));
                assertEquals(target.getHeight(), rect.height());
                assertEquals(target.getWidth(), rect.width());
                bounds.add(rect);
            }
        };
        await("board controls laid out", 5, () -> {
            instrumentation.runOnMainSync(measure);
            return !bounds.isEmpty();
        });
        return bounds;
    }

    private DroidFish requestHeldMove() throws Exception {
        server.holdFirstSearch = true;
        DroidFish app = timedGame(0);
        instrumentation.runOnMainSync(app.ctrl::stopSearch);
        assertTrue(turn(app).endsWith(app.getString(R.string.whites_move)));
        play(app, "g1f3");
        await("active search", 10, server::hasHeldSearch);
        assertTrue(commands("stop").isEmpty());
        assertTrue(turn(app).endsWith(blackThinking(app)));
        instrumentation.runOnMainSync(() -> assertTrue(app.findViewById(R.id.moveProgress).isShown()));
        List<Rect> before = boardControls(app);
        instrumentation.runOnMainSync(() -> {
            UIAction force = app.actionFactory.getAction("forceMove");
            force.run();
            force.run();
        });
        await("move request reached engine", 5, () -> !commands("stop").isEmpty());
        assertMoveRequested(app);
        assertEquals(before, boardControls(app));
        return app;
    }

    private void assertMoveRequested(DroidFish app) {
        String text = turn(app);
        assertTrue(text, text.contains(app.getString(R.string.move_requested)));
        assertFalse(text.contains(blackThinking(app)));
        assertFalse(text.contains(app.getString(R.string.conn_checking)));
        instrumentation.runOnMainSync(() -> {
            assertFalse(app.findViewById(R.id.moveProgress).isShown());
            assertEquals(View.ACCESSIBILITY_LIVE_REGION_POLITE,
                    app.findViewById(R.id.status).getAccessibilityLiveRegion());
        });
    }

    private DroidFish fastGame(boolean ponder) throws Exception {
        server.holdFirstSearch = true;
        server.answerPings = true;
        DroidFish app = timedGame(0, ponder);
        instrumentation.runOnMainSync(() -> {
            TimeControlData tc = new TimeControlData();
            tc.setTimeControl(900000, 0, 10000);
            app.ctrl.newGame(new GameMode(GameMode.PLAYER_WHITE), tc, true);
            app.ctrl.startGame();
        });
        await("engine ready", 10, app.ctrl::engineInitialized);
        return app;
    }

    @Test public void fastReplyRequestsOneMoveWithoutChangingTheClock() throws Exception {
        DroidFish app = fastGame(false);
        long start = SystemClock.elapsedRealtime();
        play(app, "g1f3");
        await("active search", 10, server::hasHeldSearch);
        String go = commands("go ").get(0);
        assertTrue(go, go.startsWith("go wtime ") && go.contains(" btime "));
        assertTrue(go, Integer.parseInt(go.split(" ")[4]) > 870000);
        assertTrue(go, go.contains(" winc 10000 binc 10000"));
        assertFalse(go, go.contains("movetime"));
        await("automatic move request", 5, () -> !commands("stop").isEmpty());
        long elapsed = SystemClock.elapsedRealtime() - start;
        assertTrue("requested after " + elapsed + " ms", elapsed >= 2300 && elapsed < 5000);
        assertMoveRequested(app);
        instrumentation.runOnMainSync(app.ctrl::stopSearch);
        server.sendToHeldSearch("bestmove g8f6");
        awaitReply(app, "g1f3", "g8f6");
        assertArrayEquals(new int[]{900000, 0, 10000}, app.ctrl.getTimeLimit());
        assertEquals(1, commands("stop").size());
    }

    @Test public void fastReplyStartsAtPonderHitAndAllowsAnEarlyMove() throws Exception {
        DroidFish app = fastGame(true);
        play(app, "g1f3");
        await("first search", 10, server::hasHeldSearch);
        server.reply = "";
        server.sendToHeldSearch("bestmove g8f6 ponder b1c3");
        await("ponder search", 5, () -> commands("go ").size() == 2);
        SystemClock.sleep(3000);
        assertTrue(turn(app).contains(app.getString(R.string.ponder)));
        assertTrue(commands("stop").isEmpty());
        long hit = SystemClock.elapsedRealtime();
        play(app, "b1c3");
        await("ponder hit", 5, () -> !commands("ponderhit").isEmpty());
        await("automatic move request after hit", 5, () -> !commands("stop").isEmpty());
        assertTrue(SystemClock.elapsedRealtime() - hit >= 2300);
        server.sendToHeldSearch("bestmove b8c6");
        awaitReply(app, "g1f3", "g8f6", "b1c3", "b8c6");
        assertEquals(1, commands("stop").size());
    }

    @Test public void fastReplyCannotStopAReplacementOrdinaryGame() throws Exception {
        DroidFish app = fastGame(false);
        play(app, "g1f3");
        await("first search", 10, server::hasHeldSearch);
        server.reply = "";
        instrumentation.runOnMainSync(() -> {
            app.ctrl.stopSearch();
            app.ctrl.newGame(new GameMode(GameMode.PLAYER_WHITE), new TimeControlData());
            app.ctrl.startGame();
        });
        server.sendToHeldSearch("bestmove g8f6");
        play(app, "b1c3");
        await("ordinary game search", 10, () -> commands("go ").size() == 2);
        SystemClock.sleep(3000);
        assertTrue(turn(app).endsWith(blackThinking(app)));
        assertEquals(1, commands("stop").size());
        server.sendToHeldSearch("bestmove b8c6");
        awaitReply(app, "b1c3", "b8c6");
    }

    @Test public void forceMoveOnceUntilReplyAcrossRotation() throws Exception {
        DroidFish app = requestHeldMove();
        String white = textOnBoard(app, R.id.white_clock);
        String black = textOnBoard(app, R.id.black_clock);
        await("computer clock still running", 4, () -> !black.equals(textOnBoard(app, R.id.black_clock)));
        assertEquals(white, textOnBoard(app, R.id.white_clock));
        onRotatedBoard(app, () -> {
            assertMoveRequested(app);
            List<Rect> before = boardControls(app);
            server.sendToHeldSearch("bestmove g8f6");
            awaitReply(app, "g1f3", "g8f6");
            assertEquals(before, boardControls(app));
        });
        assertEquals(1, commands("stop").size());
        assertEquals(1, commands("go ").size());
    }

    @Test public void forceMoveWaitsForPonderHit() throws Exception {
        server.holdFirstSearch = true;
        DroidFish app = timedGame(0, true);
        play(app, "g1f3");
        await("first search", 10, server::hasHeldSearch);
        server.reply = ""; // Hold the ponder search too, on the same socket.
        server.sendToHeldSearch("bestmove g8f6 ponder b1c3");
        await("ponder search", 5, () -> commands("go ").size() == 2);
        instrumentation.runOnMainSync(app.ctrl::stopSearch);
        assertTrue(turn(app).contains(app.getString(R.string.ponder)));
        play(app, "b1c3");
        await("predicted move played", 5, () -> !commands("ponderhit").isEmpty());
        assertTrue(commands("stop").isEmpty());
        instrumentation.runOnMainSync(app.ctrl::stopSearch);
        await("now allowed to force", 5, () -> commands("stop").size() == 1);
        assertMoveRequested(app);
        server.sendToHeldSearch("bestmove b8c6");
        awaitReply(app, "g1f3", "g8f6", "b1c3", "b8c6");
    }

    @Test public void replacingForcedSearchIgnoresItsReply() throws Exception {
        DroidFish app = requestHeldMove();
        instrumentation.runOnMainSync(() -> app.ctrl.setGameMode(new GameMode(GameMode.TWO_PLAYERS)));
        assertTrue(turn(app).endsWith(app.getString(R.string.blacks_move)));
        // The replacement cannot start until the old search returns its bestmove.
        instrumentation.runOnMainSync(() -> {
            app.ctrl.setGameMode(new GameMode(GameMode.PLAYER_WHITE));
            app.ctrl.stopSearch();
        });
        assertTrue(turn(app).contains(blackThinking(app)));
        assertFalse(turn(app).contains(app.getString(R.string.move_requested)));
        server.sendToHeldSearch("bestmove b8c6");
        awaitReply(app, "g1f3", "g8f6");
        assertEquals(1, commands("stop").size());
        assertEquals(2, commands("go ").size());
    }

    @Test public void droppedForcedSearchReturnsToNormalPlay() throws Exception {
        DroidFish app = requestHeldMove();
        server.disconnectPlayers();
        awaitRetry(app);
        assertFalse(turn(app).contains(app.getString(R.string.move_requested)));
        verifyResumedTurn(app, 1);
        assertEquals(1, commands("stop").size());
    }

    @Test public void forceMoveKeepsCheckUntilContact() throws Exception {
        DroidFish app = quietSearch(false);
        awaitCheck(app);
        instrumentation.runOnMainSync(app.ctrl::stopSearch);
        await("force move requested", 5, () -> !commands("stop").isEmpty());
        // The player still needs an answer. Wait through two watchdog ticks.
        SystemClock.sleep(2500);
        assertTrue(turn(app), turn(app).contains(app.getString(R.string.conn_checking)));
        assertFalse(turn(app).contains(app.getString(R.string.move_requested)));
        List<Rect> before = boardControls(app);
        server.sendToHeldSearch("PONG");
        await("request still pending after contact", 5,
                () -> turn(app).contains(app.getString(R.string.move_requested)));
        assertMoveRequested(app);
        assertEquals(before, boardControls(app));
        server.sendToHeldSearch("bestmove g8f6");
        awaitReply(app, "g1f3", "g8f6");
        assertEquals(1, commands("go ").size());
    }

    @Test public void latePongRestoresSameSearch() throws Exception {
        DroidFish app = quietSearch(false);
        awaitCheck(app);
        server.sendToHeldSearch("PONG");
        finishSameSearch(app);
    }

    private void finishSameSearch(DroidFish app) throws Exception {
        await("still thinking on the original connection", 5,
                () -> turn(app).contains(blackThinking(app)));
        assertFalse(turn(app).contains(app.getString(R.string.conn_checking)));
        server.sendToHeldSearch("bestmove g8f6");
        awaitReply(app, "g1f3", "g8f6");
        assertEquals(1, commands("go ").size());
    }

    @Test public void promptPongKeepsThinking() throws Exception {
        DroidFish app = quietSearch(true);
        verifyStillThinking(app);
        finishSameSearch(app);
    }

    private void verifyStillThinking(DroidFish app) {
        // Stay in the same search beyond the notice delay and a watchdog tick.
        long until = SystemClock.uptimeMillis() + 3500;
        while (SystemClock.uptimeMillis() < until) {
            assertTrue(turn(app).contains(blackThinking(app)));
            SystemClock.sleep(100);
        }
    }

    private DroidFish legacySearch() throws Exception {
        server.holdFirstSearch = true;
        server.legacyProbes = true;
        DroidFish app = timedGame(0);
        play(app, "g1f3");
        await("probe after successful trial", 30, () -> server.searchProbes == 2);
        assertTrue(commands("PING").isEmpty());
        assertTrue(turn(app).contains(blackThinking(app)));
        return app;
    }

    @Test public void promptAndLateReadyokKeepSameSearch() throws Exception {
        DroidFish app = legacySearch();
        server.sendToHeldSearch("readyok");
        verifyStillThinking(app);
        await("next probe", 25, () -> server.searchProbes == 3);
        awaitCheck(app);
        server.sendToHeldSearch("readyok");
        finishSameSearch(app);
    }

    @Test public void unansweredProbeSurvivesRotationAndRetries() throws Exception {
        DroidFish app = legacySearch();
        awaitCheck(app);
        onRotatedBoard(app, () -> {
            assertTrue(turn(app).contains(app.getString(R.string.conn_checking)));
            onView(withId(R.id.status)).check(matches(isCompletelyDisplayed()));
            await("retry after probe timeout", 40,
                    () -> turn(app).contains(app.getString(R.string.conn_reconnecting, 1, 3)));
            verifyResumedTurn(app, 40000);
        });
    }

    @Test public void leavingAnalysisClearsConnectionCheck() throws Exception {
        server.holdFirstSearch = true;
        DroidFish app = timedGame(0);
        instrumentation.runOnMainSync(() -> app.ctrl.setGameMode(new GameMode(GameMode.ANALYSIS)));
        await("analysis heartbeat", 30, () -> !commands("PING").isEmpty());
        instrumentation.runOnMainSync(app.ctrl::stopSearch);
        assertTrue(turn(app).contains(app.getString(R.string.analyzing)));
        awaitCheck(app);
        assertTrue(commands("stop").isEmpty());
        instrumentation.runOnMainSync(() -> app.ctrl.setGameMode(new GameMode(GameMode.TWO_PLAYERS)));
        assertTrue(turn(app).endsWith(app.getString(R.string.whites_move)));
        await("analysis canceled", 5, () -> !commands("stop").isEmpty());
        server.sendToHeldSearch("bestmove e2e4");
        await("ready after stop", 5, () -> server.received.indexOf("stop") < server.received.lastIndexOf("isready"));
        assertTrue(turn(app).endsWith(app.getString(R.string.whites_move)));
        assertEquals(1, commands("go ").size());
        assertEquals(Arrays.asList(TextIO.startPosFEN), app.ctrl.getExplorerLine());
    }

    @Test public void disconnectWhileThinkingKeepsPlayersMove() throws Exception {
        DroidFish app = timedGame(0);
        play(app, "g1f3");
        awaitReply(app, "g1f3", "g8f6");
        server.disconnectPlayers();
        awaitText(R.string.conn_test_short, 10);
        assertTrue(turn(app).endsWith(app.getString(R.string.whites_move)));
        assertEquals(1, commands("go ").size());
        server.reply = "b8c6";
        play(app, "b1c3");
        awaitReply(app, "g1f3", "g8f6", "b1c3", "b8c6");
        assertTrue(commands("position ").get(1).endsWith(" moves g1f3 g8f6 b1c3"));
    }

    @Test public void interruptedTurnCanBeResumedAfterLastRetry() throws Exception {
        DroidFish app = timedGame(4);
        List<Rect> before = boardControls(app);
        play(app, "g1f3");
        await("automatic recovery stopped", 35,
                () -> turn(app).contains(app.getString(R.string.conn_stopped)));
        assertEquals(4, commands("go ").size());
        assertEquals(Arrays.asList(TextIO.startPosFEN, "g1f3"), app.ctrl.getExplorerLine());
        assertFalse(turn(app).contains(blackThinking(app)));
        onView(withId(R.id.testEngineConnection)).check(matches(isCompletelyDisplayed()));
        assertEquals(before, boardControls(app));
        onRotatedBoard(app, () -> resumeOnRotatedBoard(app));
    }

    private interface BoardCheck {
        void run() throws Exception;
    }

    private void onRotatedBoard(DroidFish app, BoardCheck check) throws Exception {
        // Rotate the display as a player would. Rotating just the board
        // forces the connection test and Back to rotate the screen again,
        // even while Espresso sees the new buttons as ready to tap.
        UiAutomation ui = instrumentation.getUiAutomation();
        int rotation = app.getWindowManager().getDefaultDisplay().getRotation();
        boolean autoRotate = Settings.System.getInt(context.getContentResolver(),
                Settings.System.ACCELEROMETER_ROTATION, 0) != 0;
        try {
            rotateBoard(app, ui, rotation);
            check.run();
        } finally {
            assertTrue(ui.setRotation(autoRotate ? UiAutomation.ROTATION_UNFREEZE : rotation));
        }
    }

    private void rotateBoard(DroidFish app, UiAutomation ui, int rotation) throws Exception {
        boolean portrait = app.getResources().getConfiguration().orientation == Configuration.ORIENTATION_PORTRAIT;
        View[] old = new View[1];
        instrumentation.runOnMainSync(() -> old[0] = app.findViewById(R.id.testEngineConnection));
        // Surface rotation constants 0/1 and 2/3 are quarter-turn pairs.
        int target = rotation ^ 1;
        assertTrue(ui.setRotation(target));
        // The old window can keep focus until Android rotates its input
        // surface. A tap during that transition is canceled by the system.
        await("rotated board", 10, () -> {
            boolean[] ready = new boolean[1];
            instrumentation.runOnMainSync(() -> {
                View root = app.getWindow().getDecorView();
                ready[0] = app.getWindowManager().getDefaultDisplay().getRotation() == target
                        && !old[0].isAttachedToWindow() && root.hasWindowFocus()
                        && (portrait ? root.getWidth() > root.getHeight() : root.getHeight() > root.getWidth());
            });
            return ready[0];
        });
        ui.waitForIdle(600, 10000);
    }

    private void resumeOnRotatedBoard(DroidFish app) throws Exception {
        assertTrue(turn(app).contains(app.getString(R.string.conn_stopped)));
        onView(withId(R.id.testEngineConnection)).check(matches(isCompletelyDisplayed())).perform(click());
        awaitText(R.string.conn_ready, 30);
        // A successful test offers to resume. Back must leave that choice open.
        androidx.test.espresso.Espresso.pressBack();
        TestWindows.awaitFocus(instrumentation, app);
        assertTrue("Back must leave the turn interrupted",
                turn(app).contains(app.getString(R.string.conn_stopped)));
        assertEquals(4, commands("go ").size());
        onView(withId(R.id.testEngineConnection)).check(matches(isCompletelyDisplayed())).perform(click());
        awaitText(R.string.conn_ready, 30);
        onView(withId(R.id.conn_close)).perform(scrollTo())
                .check(matches(withText(R.string.conn_resume_game))).perform(click());
        TestWindows.awaitFocus(instrumentation, app);
        awaitReply(app, "g1f3", "g8f6");
        assertEquals(5, commands("go wtime ").size());
    }

    @Test public void refusalDuringRetryKeepsSpecificAdvice() throws Exception {
        DroidFish app = timedGame(1);
        play(app, "g1f3");
        awaitRetry(app);
        server.token = "changed";
        awaitText(R.string.conn_login_failed, 15);
        await("no more automatic retries", 5,
                () -> turn(app).endsWith(app.getString(R.string.blacks_move)));
        assertEquals(1, commands("go ").size());
        assertEquals(Arrays.asList(TextIO.startPosFEN, "g1f3"), app.ctrl.getExplorerLine());

        tapTest();
        awaitText(R.string.conn_failed, 40);
        awaitText(R.string.conn_login_failed, 5);
    }

    @Test public void changingModeCancelsThePendingRetry() throws Exception {
        DroidFish app = timedGame(1);
        play(app, "g1f3");
        awaitRetry(app);
        instrumentation.runOnMainSync(() -> app.ctrl.setGameMode(new GameMode(GameMode.TWO_PLAYERS)));
        SystemClock.sleep(1600); // Beyond the pending one-second retry.
        assertEquals(1, commands("go ").size());
        assertTrue(turn(app).endsWith(app.getString(R.string.blacks_move)));
        assertEquals(Arrays.asList(TextIO.startPosFEN, "g1f3"), app.ctrl.getExplorerLine());
    }
}

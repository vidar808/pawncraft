package org.petero.droidfish;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Intent;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewTreeObserver;
import android.widget.ArrayAdapter;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import androidx.core.content.FileProvider;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.test.espresso.ViewAssertion;
import androidx.test.espresso.intent.Intents;

import org.hamcrest.Matcher;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.petero.droidfish.gamelogic.ChessParseError;
import org.petero.droidfish.gamelogic.Game;
import org.petero.droidfish.gamelogic.TextIO;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static androidx.test.espresso.Espresso.onData;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.replaceText;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.intent.matcher.IntentMatchers.hasAction;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.hasFocus;
import static androidx.test.espresso.matcher.ViewMatchers.isCompletelyDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.isEnabled;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasToString;
import static org.hamcrest.Matchers.not;
import static org.junit.Assert.*;

public class GameLibraryTest extends BoardTestFixture {
    private static final String A = "[Event \"Café\"]\n[White \"Anna\"]\n[Black \"Bob\"]\n\n"
            + MoveHistoryTest.GAME + "\n";
    private static final String B = "[Event \"Final\"]\n[White \"Lin\"]\n\n1. d4 d5 *\n";
    @Rule public TemporaryFolder tmp = new TemporaryFolder();
    private File library, history;

    @Before public void isolate() throws Exception {
        library = new File(tmp.getRoot(), "library.db");
        history = tmp.newFolder();
        main(() -> {
            activity.library = new GameLibrary(activity, library);
            activity.history = new GameHistory(activity, history);
        });
    }

    private LibraryStore store() {
        return new LibraryStore(activity, library);
    }

    private void drain(Executor worker) throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        worker.execute(done::countDown);
        assertTrue(done.await(15, TimeUnit.SECONDS));
        instrumentation.waitForIdleSync();
    }

    private void open() {
        TestWindows.awaitFocus(instrumentation, activity);
        onView(withId(R.id.white_clock)).perform(click());
        TestWindows.retry(() -> onData(hasToString(activity.getString(R.string.game_library)))
                .inAdapterView(withId(R.id.left_drawer)).perform(click()));
        TestWindows.retry(() -> onView(withId(R.id.library_search)).inRoot(isDialog())
                .check(matches(isDisplayed())));
    }

    private void tap(int id) {
        TestWindows.retry(() -> onView(withId(id)).inRoot(isDialog()).perform(click()));
    }

    private void openFiles() throws TimeoutException {
        // Filtering or deleting can resize and recenter the dialog. Espresso can see
        // the new button bounds before a touch at those coordinates reaches Files.
        automation.waitForIdle(250, 5000);
        onView(withId(R.id.library_files)).inRoot(isDialog())
                .check(matches(isCompletelyDisplayed())).perform(click());
        TestWindows.retry(() -> onView(withId(R.id.library_backup)).inRoot(isDialog())
                .check(matches(isDisplayed())));
    }

    private void choose(String label) {
        TestWindows.retry(() -> onData(hasToString(containsString(label)))
                .inAdapterView(withId(R.id.library_games)).inRoot(isDialog()).perform(click()));
        TestWindows.retry(() -> onView(withId(R.id.library_star)).inRoot(isDialog())
                .check(matches(isDisplayed())));
    }

    private static String focusName(View focus) {
        if (focus == null) return "none";
        try {
            return focus.getResources().getResourceEntryName(focus.getId());
        } catch (Resources.NotFoundException e) {
            // An unnamed layout can take focus when a tap misses the editor.
            return focus.getClass().getSimpleName();
        }
    }

    // Record the actual focus and check the target in the same UI thread callback.
    private ViewAssertion traceFocus(String phase, Matcher<View> expected) {
        return (view, error) -> {
            if (error != null) throw error;
            View root = view.getRootView();
            WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(root);
            Bundle evidence = new Bundle();
            evidence.putString("libraryFocus", SystemClock.uptimeMillis() + " " + phase +
                    " target=" + focusName(view) +
                    " focus=" + focusName(root.findFocus()) + " window=" + root.hasWindowFocus() +
                    " touch=" + root.isInTouchMode() + " ime=" +
                    (insets == null ? "unknown" : insets.isVisible(WindowInsetsCompat.Type.ime())));
            instrumentation.sendStatus(2, evidence);
            matches(expected).check(view, null);
        };
    }

    private View lastTabStop;

    private void tapSearch() throws TimeoutException {
        // Let the dialog settle before aiming at the editor.
        automation.waitForIdle(250, 5000);
        onView(withId(R.id.library_search)).inRoot(isDialog())
                .check(traceFocus("before tap", isCompletelyDisplayed()))
                .perform(click())
                .check((view, error) -> {
                    traceFocus("after tap", hasFocus()).check(view, error);
                    lastTabStop = view;
                });
    }

    private void sendTab(boolean reverse) {
        long now = SystemClock.uptimeMillis();
        // Send the full Shift chord when leaving an editor with an active input method.
        int shift = reverse ? KeyEvent.META_SHIFT_ON | KeyEvent.META_SHIFT_LEFT_ON : 0;
        if (reverse) instrumentation.sendKeySync(new KeyEvent(now, now, KeyEvent.ACTION_DOWN,
                KeyEvent.KEYCODE_SHIFT_LEFT, 0, shift));
        try {
            for (int action : new int[]{KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP})
                instrumentation.sendKeySync(new KeyEvent(now, SystemClock.uptimeMillis(), action,
                        KeyEvent.KEYCODE_TAB, 0, shift));
        } finally {
            if (reverse) instrumentation.sendKeySync(new KeyEvent(now, SystemClock.uptimeMillis(),
                    KeyEvent.ACTION_UP, KeyEvent.KEYCODE_SHIFT_LEFT, 0));
        }
    }

    // An idle main queue can precede the IME returning Tab to the dialog.
    // Observe the transition and the settled window without repeating the key.
    private void tabTo(int id, boolean reverse) throws InterruptedException {
        View source = lastTabStop;
        CountDownLatch moved = new CountDownLatch(1);
        View[] first = new View[1];
        ViewTreeObserver.OnGlobalFocusChangeListener listener = (old, next) -> {
            if (next == null || next == source) return;
            if (first[0] == null) first[0] = next;
            if (next.getId() == id) moved.countDown();
        };
        instrumentation.runOnMainSync(() ->
                source.getViewTreeObserver().addOnGlobalFocusChangeListener(listener));
        long start = SystemClock.uptimeMillis();
        boolean observed;
        try {
            sendTab(reverse);
            observed = moved.await(2, TimeUnit.SECONDS);
        } finally {
            instrumentation.runOnMainSync(() ->
                    source.getViewTreeObserver().removeOnGlobalFocusChangeListener(listener));
        }
        String phase = (reverse ? "Shift+Tab" : "Tab") + " from=" + focusName(source)
                + " first=" + focusName(first[0]) + " elapsedMs=" + (SystemClock.uptimeMillis() - start);
        TestWindows.retry(() -> onView(withId(id)).inRoot(TestWindows.focusedDialog())
                .check((view, error) -> {
                    traceFocus(phase, hasFocus()).check(view, error);
                    assertTrue(phase, observed);
                    // GameLibrary.tabOrder selects the header row before it focuses
                    // Stats at pre-draw. ListView can first focus its Select button.
                    boolean headerRestore = source.getId() == R.id.library_games
                            && id == R.id.library_stats && first[0].getId() == R.id.library_select;
                    if (!headerRestore) assertSame(phase, view, first[0]);
                    lastTabStop = view;
                }));
    }

    @Test public void tabVisitsLibraryActionsAndLeavesTheGameList() throws Exception {
        try (LibraryStore db = store()) {
            assertEquals(2, db.add(A + "\n" + B));
        }
        String before = activity.ctrl.libraryPgn();
        open();
        tapSearch();
        tabTo(R.id.library_files, true);
        // A full-screen keyboard can still cover Search as Files gains focus.
        // Dismiss it between visits. Each Tab still follows a real editor tap.
        TestWindows.hideKeyboard();
        tapSearch();
        tabTo(R.id.library_favorites, false);
        for (int id : new int[]{R.id.library_select, R.id.library_filters, R.id.library_stats,
                R.id.library_games, android.R.id.button2, android.R.id.button1,
                R.id.library_files, R.id.library_search})
            tabTo(id, false);
        tabTo(R.id.library_files, true);
        tabTo(android.R.id.button1, true);
        tabTo(android.R.id.button2, true);
        tabTo(R.id.library_games, true);
        tabTo(R.id.library_stats, true);

        onView(withId(R.id.library_search)).inRoot(isDialog()).perform(replaceText("Anna"));
        tapSearch();
        tabTo(R.id.library_favorites, false);
        tabTo(R.id.library_search, true);
        // On short screens the keyboard can cover Cancel even when Espresso
        // considers the entire button visible inside the dialog window.
        TestWindows.hideKeyboard();
        automation.waitForIdle(250, 5000);
        onView(withId(R.id.library_search)).inRoot(isDialog()).check(matches(withText("Anna")));
        onView(withId(android.R.id.button2)).inRoot(isDialog())
                .check(matches(isCompletelyDisplayed())).perform(click());
        TestWindows.awaitFocus(instrumentation, activity);
        assertEquals(before, activity.ctrl.libraryPgn());
        try (LibraryStore db = store()) {
            LibraryStore.Index index = db.index();
            assertEquals(2, index.entries.size());
            assertEquals(B, db.read(index.entries.get(0).id));
            assertEquals(A, db.read(index.entries.get(1).id));
            for (LibraryStore.Entry entry : index.entries)
                assertFalse(entry.favorite);
        }
    }

    // Exercise the open dialog across size changes without rotating the shared test device.
    private void checkLibraryResize() {
        LibraryLayout panel = (LibraryLayout) activity.getLayoutInflater().inflate(R.layout.game_library, null);
        ListView list = panel.findViewById(R.id.library_games);
        View actions = activity.getLayoutInflater().inflate(R.layout.library_actions, list, false);
        actions.findViewById(R.id.library_empty).setVisibility(View.GONE);
        list.addHeaderView(actions);
        list.setAdapter(new ArrayAdapter<>(activity, android.R.layout.simple_list_item_1,
                new String[]{"Ada – Céline   1/2-1/2\nClub · ????.??.??\ne4 c5 d4 --\nB20 Sicilian Defense"}));
        LibrarySearch query = panel.findViewById(R.id.library_search);
        query.setText("sicilian celine");
        Configuration config = new Configuration(panel.getResources().getConfiguration());
        float density = panel.getResources().getDisplayMetrics().density;
        for (boolean wide : new boolean[]{false, true, false, true}) {
            config.orientation = wide ? Configuration.ORIENTATION_LANDSCAPE : Configuration.ORIENTATION_PORTRAIT;
            config.screenWidthDp = wide ? 520 : 320;
            config.screenHeightDp = wide ? 296 : 520;
            panel.arrange(config);
            int width = Math.round((wide ? 488 : 288) * density);
            int height = Math.round((wide ? 184 : 420) * density);
            panel.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
            panel.layout(0, 0, width, height);
            assertEquals("sicilian celine", query.getText().toString());
            assertEquals(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL, panel.getOrientation());
            assertEquals(2, list.getChildCount());
            assertTrue("First result clipped", list.getChildAt(1).getBottom() <= list.getHeight());
        }
    }

    @Test public void shortLibraryScrollsActionsWithoutLosingCancelOrGames() throws Exception {
        main(this::checkLibraryResize);
        try (LibraryStore db = store()) {
            assertEquals(2, db.add(A + "\n" + B));
        }
        String before = activity.ctrl.libraryPgn();
        open();
        // Constrain only this dialog, without changing device settings for other tests.
        onView(withId(R.id.library_games)).inRoot(isDialog()).check((view, error) -> {
            if (error != null) throw error;
            ListView list = (ListView) view;
            LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) list.getLayoutParams();
            params.height = Math.round(128 * list.getResources().getDisplayMetrics().density);
            params.weight = 0;
            list.setLayoutParams(params);
            for (int id : new int[]{R.id.library_select, R.id.library_filters, R.id.library_stats}) {
                TextView button = list.findViewById(id);
                button.setTextSize(TypedValue.COMPLEX_UNIT_PX, 1.3f * button.getTextSize());
            }
        });
        instrumentation.waitForIdleSync();
        onView(withId(R.id.library_games)).inRoot(isDialog()).check((view, error) -> {
            if (error != null) throw error;
            ListView list = (ListView) view;
            assertTrue(list.canScrollVertically(1));
            assertTrue("The first game should be visible below the actions", list.getChildCount() > 1);
            list.scrollListBy(list.getChildAt(0).getHeight());
        });
        for (int id : new int[]{R.id.library_files, android.R.id.button1, android.R.id.button2})
            onView(withId(id)).inRoot(isDialog()).check(matches(isCompletelyDisplayed()));
        choose("Anna");
        onView(withId(R.id.library_pgn)).inRoot(isDialog()).check(matches(withText(A)));
        tap(android.R.id.button2);
        tap(android.R.id.button2);
        assertEquals(before, activity.ctrl.libraryPgn());
    }

    @Test public void filesAndStorageRespectLibraryAndKeepSearch() throws Exception {
        String before = activity.ctrl.libraryPgn();
        open();
        onView(withId(R.id.library_title)).inRoot(isDialog()).check((title, error) -> {
            if (error != null) throw error;
            assertTrue(ViewCompat.isAccessibilityHeading(title));
        });
        onView(withId(R.id.library_import)).inRoot(isDialog()).check(matches(isDisplayed()));
        openFiles();
        onView(withId(R.id.library_backup)).inRoot(isDialog()).check(matches(not(isEnabled())));
        onView(withId(R.id.library_restore)).inRoot(isDialog()).check(matches(isEnabled()));
        tap(android.R.id.button2);
        tap(android.R.id.button2);
        try (LibraryStore db = store()) { db.add(A + "\n" + B); }
        open();
        onView(withId(R.id.library_search)).inRoot(isDialog()).perform(replaceText("missing"));
        onView(withText(R.string.library_no_matches)).inRoot(isDialog()).check(matches(isDisplayed()));
        onView(withId(R.id.library_import)).inRoot(isDialog()).check(matches(not(isDisplayed())));
        openFiles();
        onView(withId(R.id.library_backup)).inRoot(isDialog()).check(matches(isEnabled()));
        onView(withId(R.id.library_usage)).inRoot(isDialog()).check(matches(not(isDisplayed())));
        tap(R.id.library_storage);
        onView(withId(R.id.library_usage)).inRoot(isDialog())
                .check(matches(withText(containsString("2 of 500 games"))));
        tap(R.id.library_storage);
        onView(withId(R.id.library_usage)).inRoot(isDialog()).check(matches(not(isDisplayed())));
        tap(R.id.library_backup);
        tap(android.R.id.button2);
        onView(withId(R.id.library_search)).inRoot(isDialog()).check(matches(withText("missing")));
        tap(android.R.id.button2);
        assertEquals(before, activity.ctrl.libraryPgn());
    }

    @Test public void searchFavoriteAndConfirmDeletion() throws Exception {
        try (LibraryStore db = store()) {
            assertEquals(2, db.add(A + "\n" + B));
        }
        String original = activity.ctrl.getFEN();
        open();
        onView(withId(R.id.library_search)).inRoot(isDialog()).perform(replaceText("cAFÉ"));
        choose("Anna");
        onView(withId(R.id.library_pgn)).inRoot(isDialog()).check(matches(withText(A)));
        tap(R.id.library_star);
        tap(android.R.id.button2);
        tap(R.id.library_favorites);
        onView(withId(R.id.library_search)).inRoot(isDialog()).perform(replaceText("lin"));
        onView(withText(R.string.library_no_matches)).inRoot(isDialog()).check(matches(isDisplayed()));
        onView(withId(R.id.library_search)).inRoot(isDialog()).perform(replaceText("bob  CAFE anna"));
        choose("★ Anna");
        onView(withId(R.id.library_delete)).inRoot(isDialog()).perform(scrollTo(), click());
        tap(android.R.id.button2);
        try (LibraryStore db = store()) {
            assertEquals(2, db.index().entries.size());
            assertTrue(db.index().entries.get(1).favorite);
        }
        onView(withId(R.id.library_delete)).inRoot(isDialog()).perform(scrollTo(), click());
        tap(android.R.id.button1);
        drain(GameLibrary.worker);
        try (LibraryStore db = store()) {
            assertEquals(1, db.index().entries.size());
            assertEquals(B, db.read(db.index().entries.get(0).id));
        }
        assertEquals(original, activity.ctrl.getFEN());
        openFiles();
        tap(R.id.library_storage);
        onView(withId(R.id.library_usage)).inRoot(isDialog())
                .check(matches(withText(containsString("1 of 500 games"))));
        tap(android.R.id.button2);
        tap(android.R.id.button2);
    }

    @Test public void saveOpenAndClearHistoryIndependently() throws Exception {
        main(() -> {
            try {
                activity.ctrl.setFENOrPGN(A, false);
            } catch (ChessParseError e) { throw new AssertionError(e); }
        });
        open();
        onView(withId(android.R.id.button1)).inRoot(isDialog()).check(matches(withText(R.string.library_save)));
        tap(android.R.id.button1);
        tap(android.R.id.button2);
        main(() -> {
            try {
                activity.ctrl.setFENOrPGN(B, false);
                activity.ctrl.gotoMove(2);
            } catch (ChessParseError e) { throw new AssertionError(e); }
        });
        open();
        choose("Anna");
        assertNotEquals(TextIO.startPosFEN, activity.ctrl.getFEN());
        tap(android.R.id.button1);
        drain(GameHistory.worker);
        assertEquals(TextIO.startPosFEN, activity.ctrl.getFEN());
        assertEquals(GameMode.EDIT_GAME, activity.ctrl.getGameMode().getModeNr());
        assertTrue(activity.ctrl.libraryPgn().contains("Caro-Kann draft"));
        assertTrue(activity.ctrl.libraryPgn().contains("$1"));
        CheckpointStore checkpoints = new CheckpointStore(history);
        assertEquals(Game.Change.RESTORE, checkpoints.list(System.currentTimeMillis()).get(0).reason);
        checkpoints.clear();
        try (LibraryStore db = store()) {
            assertEquals(1, db.index().entries.size());
        }
    }

    @Test public void rejectBadBatchAndOverflowWithoutEviction() throws Exception {
        try (LibraryStore db = store()) {
            assertEquals(1, db.add(A));
            long first = db.index().entries.get(0).id;
            db.favorite(first, true);
            assertEquals(0, db.add(A + "\n" + A));
            assertThrows(IOException.class, () -> db.add(B + "\n[Event \"Bad\"]\n1. e4 e5 2. e6 *"));
            assertThrows(IOException.class, () -> db.add("1. d4 d5 (1... e6 2. Bh6)"));
            assertThrows(IOException.class, () -> db.add("garbage"));
            assertThrows(IOException.class, () -> db.importFile(new ByteArrayInputStream(new byte[]{-1})));
            assertThrows(LibraryStore.TooLarge.class, () -> db.importFile(
                    new ByteArrayInputStream(new byte[LibraryStore.FILE_LIMIT + 1])));
            assertEquals(1, db.index().entries.size());
            assertEquals(A.getBytes(UTF_8).length, db.index().bytes);
            assertTrue(db.index().entries.get(0).favorite);
            StringBuilder games = new StringBuilder();
            for (int i = 1; i < LibraryStore.MAX_GAMES; i++)
                games.append("[Event \"").append(i).append("\"]\n\n1. d4 *\n\n");
            assertEquals(LibraryStore.MAX_GAMES - 1, db.add(games.toString()));
            assertThrows(LibraryStore.Full.class, () -> db.add(B));
            assertEquals(A, db.read(first));
            db.delete(first);
            assertEquals(1, db.add(B));
            assertThrows(IOException.class, () -> db.read(first));
        }
        open();
        onView(withId(R.id.library_capacity)).inRoot(isDialog())
                .check(matches(withText(containsString("500 of 500 games"))));
        tap(android.R.id.button2);
    }

    @Test public void byteLimitAndHeaderlessGameSurviveReopen() throws Exception {
        int size = LibraryStore.GAME_LIMIT;
        String padding = new String(new char[size]).replace('\0', 'x');
        try (LibraryStore db = store()) {
            assertThrows(LibraryStore.TooLarge.class, () -> db.add("1. e4 {" + padding + "} *"));
            int count = LibraryStore.MAX_BYTES / size;
            for (int i = 0; i < count; i++) {
                String prefix = "1. e4 {" + i + " ";
                String tail = "} *\n";
                assertEquals(1, db.add(prefix + padding.substring(prefix.length() + tail.length()) + tail));
            }
            assertEquals(LibraryStore.MAX_BYTES, db.index().bytes);
            assertThrows(LibraryStore.Full.class, () -> db.add(A));
            db.delete(db.index().entries.get(0).id);
            assertEquals(1, db.add("1. d4 d5 1-0"));
        }
        try (LibraryStore db = store()) {
            LibraryStore.Entry entry = db.index().entries.get(0);
            assertTrue(entry.label, entry.label.contains("1-0"));
            assertTrue(entry.label, entry.label.contains("d4 d5"));
            assertThrows(IOException.class, () -> db.add(A + "garbage"));
            assertThrows(IOException.class, () -> db.add("1. e4 e5 (1... e4) *"));
        }
    }

    @Test public void failedCheckpointRefusesLibraryOpen() throws Exception {
        try (LibraryStore db = store()) {
            db.add(A);
        }
        File blocked = tmp.newFile();
        main(() -> {
            activity.history = new GameHistory(activity, blocked);
            activity.ctrl.makeHumanMove(TextIO.UCIstringToMove("d2d4"), false);
        });
        String original = activity.ctrl.getFEN();
        assertNotEquals(TextIO.startPosFEN, original);
        open();
        choose("Anna");
        tap(android.R.id.button1);
        drain(GameHistory.worker);
        assertEquals(original, activity.ctrl.getFEN());
        assertEquals(GameMode.TWO_PLAYERS, activity.ctrl.getGameMode().getModeNr());
    }

    private void picker(String action, File file) {
        Uri uri = FileProvider.getUriForFile(activity, activity.getPackageName() + ".fileprovider", file);
        Intents.intending(hasAction(action)).respondWith(new Instrumentation.ActivityResult(
                Activity.RESULT_OK, new Intent().setData(uri)));
    }

    @Test public void importAndExportSelectedGameThroughDocuments() throws Exception {
        File dir = new File(activity.getFilesDir(), "shared");
        assertTrue(dir.isDirectory() || dir.mkdir());
        File source = File.createTempFile("games", ".pgn", dir);
        File dest = File.createTempFile("game", ".pgn", dir);
        Intents.init();
        try {
            TestFiles.write(source, ("\ufeff" + A + "\n" + B).getBytes(UTF_8));
            picker(Intent.ACTION_OPEN_DOCUMENT, source);
            picker(Intent.ACTION_CREATE_DOCUMENT, dest);
            open();
            tap(R.id.library_import);
            choose("Anna");
            tap(android.R.id.button3);
            drain(GameLibrary.worker);
            Intents.intended(hasAction(Intent.ACTION_OPEN_DOCUMENT));
            Intents.intended(hasAction(Intent.ACTION_CREATE_DOCUMENT));
            assertEquals(A, new String(TestFiles.read(dest), UTF_8));
            try (LibraryStore db = store()) {
                assertEquals(2, db.index().entries.size());
                assertEquals(B, db.read(db.index().entries.get(0).id));
            }
        } finally {
            Intents.release();
            assertTrue(source.delete());
            assertTrue(dest.delete());
        }
    }
}

package org.petero.droidfish;

import android.graphics.Rect;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ListView;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.petero.droidfish.gamelogic.LibraryPgn;
import org.petero.droidfish.gamelogic.Piece;
import org.petero.droidfish.gamelogic.TextIO;

import java.io.File;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static androidx.test.espresso.Espresso.onData;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.pressBack;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.replaceText;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.anything;
import static org.hamcrest.Matchers.not;
import static org.junit.Assert.*;

public class LibraryStatsTest extends BoardTestFixture {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();
    private static final String A = "[White \"Anna\"]\n[Black \"Léo\"]\n[Event \"Club\"]\n"
            + "[ECO \"B20\"]\n[Opening \"Sicilian\"]\n[Variation \"Test\"]\n\n1. e4 c5 1-0\n";
    private static final String B = "[White \"Léo\"]\n[Black \"Anna\"]\n[Event \"Club\"]\n\n1. d4 d5 0-1\n";
    private static final String C = "[White \"Anna\"]\n[Black \"Kim\"]\n[Event \"Club\"]\n\n1. c4 *\n";
    private static final String D = "[White \"Anna\"]\n[Black \"Kim\"]\n[Event \"Open\"]\n\n1. Nf3 0-1\n";

    private File file() { return new File(tmp.getRoot(), "stats.db"); }
    private LibraryStore store() { return new LibraryStore(activity, file()); }

    @Test public void declaredOpeningOverridesBookAndFallbackUsesMainLineOnly() throws Exception {
        LibraryPgn declared = new LibraryPgn(A.replace("B20", "A01"));
        assertEquals("A01 Sicilian", declared.openingGroup());
        assertEquals("Anna", declared.white());
        assertEquals("Léo", declared.black());
        LibraryPgn inferred = new LibraryPgn("1. e4 c5 (1... e5) *");
        byte[] original = inferred.snapshot();
        assertEquals("B20 Sicilian defence", inferred.openingGroup());
        assertArrayEquals(original, inferred.snapshot());
        assertEquals("", new LibraryPgn("[FEN \"7k/8/8/8/8/8/P7/K7 w - - 0 1\"]\n1. a3 *").openingGroup());
    }

    // Espresso can see the underlying dialog before the outgoing one has
    // stopped intercepting input. Wait for window events, never repeat the tap.
    private void awaitWindow() {
        try {
            automation.waitForIdle(250, 5000);
        } catch (TimeoutException e) {
            throw new AssertionError("Dialog did not settle", e);
        }
    }

    private void returnFromDialog() {
        onView(isRoot()).inRoot(TestWindows.focusedDialog()).perform(pressBack());
        awaitWindow();
    }

    // The PGN review stays open underneath Replay. A Back consumed by an input
    // method or sent to the wrong window must not be mistaken for a return.
    private void backToReview(String game) throws InterruptedException {
        LibraryInput input = new LibraryInput(instrumentation, automation);
        View[] replay = new View[1];
        onView(withId(R.id.replay_surface)).inRoot(TestWindows.focusedDialog())
                .check((view, error) -> {
                    input.traceFocus("before Back", isDisplayed()).check(view, error);
                    replay[0] = view.getRootView();
                });
        CountDownLatch dismissed = new CountDownLatch(1);
        View.OnAttachStateChangeListener listener = new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) {}
            @Override public void onViewDetachedFromWindow(View v) { dismissed.countDown(); }
        };
        View dialogRoot = replay[0];
        main(() -> dialogRoot.addOnAttachStateChangeListener(listener));
        long start = SystemClock.uptimeMillis();
        try {
            onView(allOf(isRoot(), hasDescendant(withId(R.id.replay_surface))))
                    .inRoot(TestWindows.focusedDialog()).perform(pressBack());
            assertTrue("Replay remained attached after Back", dismissed.await(5, TimeUnit.SECONDS));
        } finally {
            main(() -> {
                dialogRoot.removeOnAttachStateChangeListener(listener);
                input.record("after Back elapsedMs=" + (SystemClock.uptimeMillis() - start), dialogRoot);
            });
        }
        awaitWindow();
        TestWindows.retry(() -> onView(withText(game)).inRoot(TestWindows.focusedDialog())
                .check(input.traceFocus("returned to review", isDisplayed())));
    }

    private void tap(int id) {
        TestWindows.retry(() -> onView(allOf(withId(id), isDisplayed())).inRoot(isDialog())
                .check(matches(isEnabled())));
        onView(withId(id)).inRoot(isDialog()).perform(click());
        if (id == android.R.id.button1 || id == android.R.id.button2) awaitWindow();
    }

    private void choose(int spinner, String text) {
        tap(spinner);
        visible(text);
        onView(withText(text)).inRoot(isDialog()).perform(click());
        awaitWindow();
    }

    private void visible(String text) {
        TestWindows.retry(() -> onView(withText(text)).inRoot(isDialog()).check(matches(isDisplayed())));
    }

    private void overall(int id, String text) {
        TestWindows.retry(() -> onView(allOf(withId(id), isDescendantOfA(withId(R.id.stats_overall))))
                .inRoot(isDialog()).check(matches(withText(text))));
    }

    private void show() {
        main(() -> {
            activity.library = new GameLibrary(activity, file());
            activity.library.show();
        });
        TestWindows.retry(() -> onView(withId(R.id.library_search)).inRoot(TestWindows.focusedDialog())
                .check(matches(isDisplayed())));
    }

    private void filterAndOpenStats() {
        awaitWindow();
        int[] before = new int[2];
        onView(withId(R.id.library_stats)).inRoot(isDialog()).check((v, error) -> {
            if (error != null) throw error;
            v.getLocationOnScreen(before);
        });
        onView(withId(R.id.library_search)).inRoot(isDialog()).perform(replaceText("Club"));
        // No wait for a window transition here. Removing a row must not move
        // Stats down to the former position of Undo (issue #79).
        onView(withId(R.id.library_stats)).inRoot(isDialog()).check((v, error) -> {
            if (error != null) throw error;
            int[] after = new int[2];
            v.getLocationOnScreen(after);
            assertArrayEquals("Filtering moved Stats", before, after);
        }).perform(click());
    }

    private void checkFilteredActions() throws InterruptedException, TimeoutException {
        tap(R.id.library_undo);
        visible("Undo last batch edit (2)");
        tap(android.R.id.button2);
        LibraryInput input = new LibraryInput(instrumentation, automation);
        input.tapSearch();
        TestWindows.hideKeyboard();
        awaitWindow();
        for (int id : new int[]{R.id.library_favorites, R.id.library_select,
                R.id.library_filters, R.id.library_stats, R.id.library_undo}) {
            input.tabTo(id, false);
            if (id == R.id.library_stats) {
                instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_ENTER);
                overall(R.id.stats_total, "2 finished · 1 unfinished");
                returnFromDialog();
                onView(withId(id)).inRoot(TestWindows.focusedDialog())
                        .check(input.traceFocus("after Stats", hasFocus()));
            }
        }
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_ENTER);
        visible("Undo last batch edit (2)");
        returnFromDialog();
        onView(withId(R.id.library_search)).inRoot(isDialog()).check(matches(withText("Club")));
    }

    @Test public void switchPlayerAndBreakdownWithinSearchPreservingBoardAndUndo() throws Exception {
        String board = activity.ctrl.libraryPgn();
        long token;
        try (LibraryStore db = store()) {
            db.add(A + "\n" + B + "\n" + C + "\n" + D);
            db.organizeSelected(new long[]{1, 2}, new LibraryGroups("Study", "Tactics"), false);
            token = db.index().undoToken;
        }
        show();
        filterAndOpenStats();
        overall(R.id.stats_total, "2 finished · 1 unfinished");
        overall(R.id.stats_first, "White wins\n1 · 50%");
        overall(R.id.stats_last, "Black wins\n1 · 50%");
        visible("B20 Sicilian");
        choose(R.id.stats_player, "Anna");
        overall(R.id.stats_first, "Wins\n2 · 100%");
        choose(R.id.stats_breakdown, "By opponent");
        visible("Léo");
        choose(R.id.stats_breakdown, "By color");
        visible("White");
        visible("Black");
        choose(R.id.stats_player, "Léo");
        overall(R.id.stats_last, "Losses\n2 · 100%");
        choose(R.id.stats_player, "All matching games");
        overall(R.id.stats_total, "2 finished · 1 unfinished");
        tap(android.R.id.button1);
        onView(withId(R.id.library_search)).inRoot(isDialog()).check(matches(withText("Club")));
        checkFilteredActions();
        tap(android.R.id.button2);
        assertEquals(board, activity.ctrl.libraryPgn());
        try (LibraryStore db = store()) {
            assertEquals(token, db.index().undoToken);
            assertEquals(A, db.read(1));
            assertTrue(db.index().tags.contains("Tactics"));
        }
    }

    @Test public void respectFavoritesCollectionTagAndResultTogether() throws Exception {
        try (LibraryStore db = store()) {
            db.add(A + "\n" + B + "\n" + C + "\n" + D);
            db.organizeSelected(new long[]{1, 2, 3}, new LibraryGroups("Study", "Tactics"), false);
            db.favorite(2, true);
            db.favorite(3, true);
            db.favorite(4, true);
        }
        show();
        tap(R.id.library_favorites);
        tap(R.id.library_filters);
        choose(R.id.filter_collection, "Study");
        choose(R.id.filter_tag, "Tactics");
        choose(R.id.filter_result, "0-1");
        tap(android.R.id.button1);
        tap(R.id.library_stats);
        overall(R.id.stats_total, "1 finished · 0 unfinished");
        choose(R.id.stats_player, "Anna");
        overall(R.id.stats_first, "Wins\n1 · 100%");
        tapOverall(R.id.stats_first);
        games("Wins (1)", 2);
        returnFromDialog();
        tap(android.R.id.button1);
        onView(withId(R.id.library_favorites)).inRoot(isDialog()).check(matches(isChecked()));
        tap(android.R.id.button2);
    }

    @Test public void unfinishedOnlyAndNoMatchesDoNotClaimZeroPercent() throws Exception {
        show();
        onView(withId(R.id.library_stats)).inRoot(isDialog()).check(matches(not(isEnabled())));
        tap(android.R.id.button2);
        try (LibraryStore db = store()) { db.add("1. d4 *"); }
        show();
        tap(R.id.library_stats);
        overall(R.id.stats_first, "White wins\n0 · —");
        onView(allOf(withId(R.id.stats_first), isDescendantOfA(withId(R.id.stats_overall))))
                .inRoot(isDialog()).check(matches(not(isClickable())));
        tapOverall(R.id.stats_total);
        games("All results (1)", 1);
        choose(R.id.stats_outcome, "Unfinished (1)");
        games("Unfinished (1)", 1);
        returnFromDialog();
        onView(withId(R.id.stats_player)).inRoot(isDialog()).check(matches(not(isEnabled())));
        tap(android.R.id.button1);
        onView(withId(R.id.library_search)).inRoot(isDialog()).perform(replaceText("absent"));
        onView(withId(R.id.library_stats)).inRoot(isDialog()).check(matches(not(isEnabled())));
        tap(android.R.id.button2);
    }

    private void tapOverall(int id) {
        TestWindows.retry(() -> onView(allOf(withId(id), isDescendantOfA(withId(R.id.stats_overall))))
                .inRoot(isDialog()).perform(click()));
    }

    private void games(String selection, long... ids) {
        visible(selection);
        onView(isAssignableFrom(ListView.class)).inRoot(isDialog()).check((view, error) -> {
            if (error != null) throw error;
            ListView list = (ListView) view;
            assertEquals(ids.length, list.getCount() - list.getHeaderViewsCount());
            for (int i = 0; i < ids.length; i++)
                assertEquals(ids[i], ((LibraryStore.Entry) list.getItemAtPosition(
                        list.getHeaderViewsCount() + i)).id);
        });
    }

    @Test public void drillIntoOverviewOpeningAndBlackWins() throws Exception {
        try (LibraryStore db = store()) { db.add(A + "\n" + B + "\n" + C); }
        show();
        tap(R.id.library_stats);
        overall(R.id.stats_total, "2 finished · 1 unfinished");
        tapOverall(R.id.stats_last);
        games("Black wins (1)", 2);
        choose(R.id.stats_outcome, "All results (3)");
        games("All results (3)", 3, 2, 1);
        returnFromDialog();
        onView(withText("B20 Sicilian")).inRoot(isDialog()).perform(click());
        games("All results (1)", 1);
        returnFromDialog();
        tap(android.R.id.button1);
        tap(android.R.id.button2);
    }

    @Test public void reviewAnnotatedGameAndReturnThroughOpponentAndColor() throws Exception {
        String board = activity.ctrl.libraryPgn();
        // The regular library preview truncates at 4096 characters.
        StringBuilder comment = new StringBuilder();
        while (comment.length() < 4096) comment.append("Review the center. ");
        String annotated = B.replace("d5", "d5 {" + comment + "Main line} (1... Nf6)");
        long token;
        String label;
        try (LibraryStore db = store()) {
            db.add(A + "\n" + annotated + "\n" + C + "\n" + D);
            db.organizeSelected(new long[]{1, 2}, new LibraryGroups("Study", "Tactics"), false);
            token = db.index().undoToken;
            label = db.index().entries.get(2).toString();
        }
        show();
        filterAndOpenStats();
        choose(R.id.stats_player, "Anna");
        choose(R.id.stats_breakdown, "By opponent");
        onView(withText("Léo")).inRoot(isDialog()).perform(click());
        games("All results (2)", 2, 1);
        choose(R.id.stats_outcome, "Wins (2)");
        onView(withText(label)).inRoot(isDialog()).perform(click());
        visible(annotated);
        returnFromDialog();
        games("Wins (2)", 2, 1);
        returnFromDialog();
        visible("Anna");
        visible("By opponent");
        choose(R.id.stats_breakdown, "By color");
        onView(withText("White")).inRoot(isDialog()).perform(click());
        games("All results (2)", 3, 1);
        choose(R.id.stats_outcome, "Unfinished (1)");
        games("Unfinished (1)", 3);
        returnFromDialog();
        visible("By color");
        returnFromDialog();
        onView(withId(R.id.library_search)).inRoot(isDialog()).check(matches(withText("Club")));
        tap(android.R.id.button2);
        assertEquals(board, activity.ctrl.libraryPgn());
        try (LibraryStore db = store()) {
            assertEquals(token, db.index().undoToken);
            assertEquals(annotated, db.read(2));
        }
    }

    private void openReplay() {
        tap(android.R.id.button3);
        visible("Starting position");
        onView(withId(R.id.replay_previous)).inRoot(isDialog()).check(matches(not(isEnabled())));
        onView(withId(R.id.replay_start)).inRoot(isDialog()).check(matches(not(isEnabled())));
    }

    private void checkBoard(String square, int piece, boolean flipped) {
        onView(withId(R.id.replay_surface)).inRoot(isDialog()).check((view, error) -> {
            if (error != null) throw error;
            ChessBoardPlay replay = (ChessBoardPlay) ((android.view.ViewGroup) view).getChildAt(0);
            assertNotSame(board, replay);
            assertTrue(replay.getWidth() > 0 && replay.getHeight() > 0);
            assertEquals(piece, replay.pos.getPiece(TextIO.getSquare(square)));
            assertEquals(flipped, replay.flipped);
        });
    }

    private void replayGame(String pgn) throws Exception {
        String label;
        try (LibraryStore db = store()) {
            db.add(pgn);
            label = db.index().entries.get(0).toString();
        }
        show();
        tap(R.id.library_stats);
        tapOverall(R.id.stats_total);
        games("All results (1)", 1);
        onView(withText(label)).inRoot(isDialog()).perform(click());
        openReplay();
    }

    private void selectedMove(int index, int count) {
        onView(withId(R.id.replay_history)).inRoot(isDialog()).check((view, error) -> {
            if (error != null) throw error;
            ListView list = (ListView) view;
            assertTrue("Replay must leave room for a move",
                    list.getHeight() >= Math.round(48 * list.getResources().getDisplayMetrics().density));
            assertEquals(count, list.getCount());
            assertEquals(index, list.getCheckedItemPosition());
            int child = index - list.getFirstVisiblePosition();
            assertTrue(child >= 0 && child < list.getChildCount());
            View row = list.getChildAt(child);
            assertTrue(row.isActivated());
            View line = row.findViewById(R.id.replay_line);
            Rect visible = new Rect();
            assertTrue("Selected move is outside history", line.getGlobalVisibleRect(visible));
            assertEquals("Selected move or variation clipped", line.getHeight(), visible.height());
        });
    }

    private void historyHeight(int dp) {
        onView(withId(R.id.replay_history)).inRoot(isDialog()).check((view, error) -> {
            if (error != null) throw error;
            LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) view.getLayoutParams();
            params.weight = dp == 0 ? 1 : 0;
            params.height = Math.round(dp * view.getResources().getDisplayMetrics().density);
            view.setLayoutParams(params);
        });
        instrumentation.waitForIdleSync();
    }

    private void jumpTo(int index) {
        onData(anything()).inAdapterView(withId(R.id.replay_history)).atPosition(index)
                .inRoot(isDialog()).perform(click());
    }

    @Test public void replayPanesReflowOnRepeatedResize() {
        main(() -> {
            View dialog = activity.getLayoutInflater().inflate(R.layout.library_replay, null);
            View surface = dialog.findViewById(R.id.replay_surface);
            View history = dialog.findViewById(R.id.replay_history);
            float density = dialog.getResources().getDisplayMetrics().density;
            // The same dialog stays open through rotation and split-screen changes.
            for (boolean wide : new boolean[]{false, true, false, true}) {
                int width = Math.round((wide ? 536 : 296) * density);
                int height = Math.round((wide ? 240 : 512) * density);
                dialog.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
                dialog.layout(0, 0, width, height);
                assertTrue("Keep room for a full move", history.getHeight() >= Math.round(48 * density));
                if (wide) {
                    assertEquals(height - dialog.getPaddingTop() - dialog.getPaddingBottom(),
                            surface.getHeight());
                    assertTrue(surface.getWidth() < width / 2);
                } else {
                    assertEquals(width - dialog.getPaddingLeft() - dialog.getPaddingRight(),
                            surface.getWidth());
                    assertTrue(surface.getHeight() < height / 2);
                }
            }
        });
    }

    @Test public void jumpThroughNotesAndNestedAlternatives() throws Exception {
        String original = activity.ctrl.libraryPgn();
        String game = "1. e4 $1 c5 (1... e5 {Open game} 2. Nf3 (2. Bc4 $5 {Attack})) "
                + "2. Nf3 {Main line} 1/2-1/2\n";
        replayGame(game);
        selectedMove(0, 7);
        visible("Notes (4)");
        tap(R.id.replay_notes);
        visible("Annotated moves");
        returnFromDialog();
        selectedMove(0, 7);
        choose(R.id.replay_notes, "2. Bc4!? · Variation 1.1 · Comment");
        selectedMove(5, 7);
        onView(withId(R.id.replay_heading)).inRoot(isDialog()).check((view, error) -> {
            if (error != null) throw error;
            assertEquals(1, ((android.widget.TextView) view).getLineCount());
            assertEquals(android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE, view.getAccessibilityLiveRegion());
            assertEquals("Replay · 2. Bc4!? · Variation 1.1 · Comment · End of variation",
                    view.getContentDescription());
        });
        visible("Variation 1.1");
        visible("Attack");
        visible("End of variation");
        checkBoard("c4", Piece.WBISHOP, false);
        tap(R.id.replay_previous);
        selectedMove(3, 7);
        visible("Open game");
        jumpTo(6);
        selectedMove(6, 7);
        visible("Main line");
        visible("Result · 1/2-1/2");
        checkBoard("c5", Piece.BPAWN, false);
        jumpTo(4);
        selectedMove(4, 7);
        checkBoard("e5", Piece.BPAWN, false);
        tap(R.id.replay_start);
        selectedMove(0, 7);
        tap(R.id.replay_done);
        visible(game);
        assertEquals(original, activity.ctrl.libraryPgn());
        try (LibraryStore db = store()) { assertEquals(game, db.read(1)); }
    }

    @Test public void scrollWithoutMovingThenJumpToLateGameAndBack() throws Exception {
        StringBuilder line = new StringBuilder();
        for (int i = 0; i < 20; i++) line.append("Nf3 Nf6 Ng1 Ng8 ");
        replayGame(line + "e4 {Late note} *");
        selectedMove(0, 82);
        onData(anything()).inAdapterView(withId(R.id.replay_history)).atPosition(81)
                .inRoot(isDialog()).check(matches(isDisplayed()));
        checkBoard("e2", Piece.WPAWN, false);
        onView(withId(R.id.replay_previous)).inRoot(isDialog()).check(matches(not(isEnabled())));
        jumpTo(81);
        selectedMove(81, 82);
        visible("41. e4");
        visible("Late note");
        checkBoard("e4", Piece.WPAWN, false);
        tap(R.id.replay_previous);
        selectedMove(80, 82);
        visible("40... Ng8");
        jumpTo(1);
        selectedMove(1, 82);
        checkBoard("f3", Piece.WKNIGHT, false);
        choose(R.id.replay_notes, "41. e4 · Comment");
        selectedMove(81, 82);
        visible("Late note");
        tap(R.id.replay_start);
        selectedMove(0, 82);
        visible("Starting position");
        tap(R.id.replay_done);
    }

    @Test public void replayBranchesCommentsAndReturnToFilteredReport() throws Exception {
        String original = activity.ctrl.libraryPgn();
        String game = A.replace("e4 c5", "e4 $1 {Center} c5 (1... e5 {Open game} 2. Nf3)");
        long token;
        String label;
        try (LibraryStore db = store()) {
            db.add(game + "\n" + D);
            db.organizeSelected(new long[]{1}, new LibraryGroups("Study", "Tactics"), false);
            token = db.index().undoToken;
            label = db.index().entries.get(1).toString();
        }
        show();
        filterAndOpenStats();
        choose(R.id.stats_player, "Anna");
        choose(R.id.stats_breakdown, "By opponent");
        onView(withText("Léo")).inRoot(isDialog()).perform(click());
        games("All results (1)", 1);
        onView(withText(label)).inRoot(isDialog()).perform(click());
        visible(game);
        openReplay();
        checkBoard("e2", Piece.WPAWN, false);
        tap(R.id.replay_next);
        visible("1. e4!");
        visible("Center");
        tap(R.id.replay_surface);
        visible("1. e4!");
        checkBoard("e4", Piece.WPAWN, false);
        tap(R.id.replay_flip);
        checkBoard("e4", Piece.WPAWN, true);
        tap(R.id.replay_next);
        visible("Main line · 1... c5");
        returnFromDialog();
        visible("1. e4!");
        // 198 px at 320 dpi, the short landscape pane from issue #80.
        historyHeight(99);
        choose(R.id.replay_next, "Variation 1 · 1... e5");
        selectedMove(3, 5);
        visible("1... e5");
        // The following Nf3 belongs to the same variation.
        onView(allOf(withId(R.id.replay_marker), hasSibling(withText("1... e5"))))
                .inRoot(isDialog()).check(matches(allOf(withText("Variation 1"), isDisplayed())));
        historyHeight(0);
        selectedMove(3, 5);
        historyHeight(99);
        selectedMove(3, 5);
        historyHeight(0);
        visible("Open game");
        checkBoard("e5", Piece.BPAWN, true);
        tap(R.id.replay_next);
        visible("End of variation");
        onView(withId(R.id.replay_next)).inRoot(isDialog()).check(matches(not(isEnabled())));
        tap(R.id.replay_previous);
        tap(R.id.replay_previous);
        checkBoard("e5", Piece.EMPTY, true);
        choose(R.id.replay_next, "Main line · 1... c5");
        visible("Result · 1-0");
        checkBoard("c5", Piece.BPAWN, true);
        assertEquals(original, activity.ctrl.libraryPgn());
        tap(R.id.replay_start);
        visible("Starting position");
        checkBoard("e2", Piece.WPAWN, true);
        tap(R.id.replay_next);
        backToReview(game);
        openReplay();
        checkBoard("e2", Piece.WPAWN, false);
        tap(R.id.replay_done);
        visible(game);
        returnFromDialog();
        games("All results (1)", 1);
        returnFromDialog();
        visible("Anna");
        visible("By opponent");
        returnFromDialog();
        onView(withId(R.id.library_search)).inRoot(isDialog()).check(matches(withText("Club")));
        tap(android.R.id.button2);
        assertFalse(board.flipped);
        assertEquals(original, activity.ctrl.libraryPgn());
        try (LibraryStore db = store()) {
            assertEquals(token, db.index().undoToken);
            assertEquals(game, db.read(1));
        }
    }

    @Test public void replayNoMovesAndBlackToMoveFromCustomStart() throws Exception {
        String empty = "[Event \"Study\"]\n*\n";
        String fen = "[FEN \"7k/8/8/8/8/8/P7/K7 b - - 0 37\"]\n37... Kg7 *";
        String first, second;
        try (LibraryStore db = store()) {
            db.add(empty);
            db.add(fen);
            first = db.index().entries.get(0).toString();
            second = db.index().entries.get(1).toString();
        }
        show();
        tap(R.id.library_stats);
        tapOverall(R.id.stats_total);
        games("All results (2)", 2, 1);
        onView(withText(first)).inRoot(isDialog()).perform(click());
        openReplay();
        checkBoard("h8", Piece.BKING, false);
        tap(R.id.replay_next);
        selectedMove(1, 2);
        visible("37... Kg7");
        checkBoard("g7", Piece.BKING, false);
        tap(R.id.replay_previous);
        checkBoard("h8", Piece.BKING, false);
        returnFromDialog();
        returnFromDialog();
        onView(withText(second)).inRoot(isDialog()).perform(click());
        openReplay();
        selectedMove(0, 1);
        visible("Unfinished game");
        onView(withId(R.id.replay_next)).inRoot(isDialog()).check(matches(not(isEnabled())));
        tap(R.id.replay_done);
        visible(empty);
        returnFromDialog();
        returnFromDialog();
        returnFromDialog();
        tap(android.R.id.button2);
    }

    @Test public void unavailableGameLeavesReportAndBoardIntact() throws Exception {
        String board = activity.ctrl.libraryPgn();
        String label;
        try (LibraryStore db = store()) {
            db.add(A);
            label = db.index().entries.get(0).toString();
        }
        show();
        tap(R.id.library_stats);
        tapOverall(R.id.stats_first);
        games("White wins (1)", 1);
        try (LibraryStore db = store()) { db.delete(1); }
        onView(withText(label)).inRoot(isDialog()).perform(click());
        visible(activity.getString(R.string.stats_missing));
        tap(android.R.id.button1);
        games("White wins (1)", 1);
        returnFromDialog();
        overall(R.id.stats_total, "1 finished · 0 unfinished");
        returnFromDialog();
        tap(android.R.id.button2);
        assertEquals(board, activity.ctrl.libraryPgn());
    }

    @Test public void cancelWhileQueuedKeepsLibraryOpen() throws Exception {
        try (LibraryStore db = store()) { db.add(A); }
        show();
        CountDownLatch release = new CountDownLatch(1);
        GameLibrary.worker.execute(() -> {
            try { release.await(15, TimeUnit.SECONDS); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        });
        try {
            tap(R.id.library_stats);
            tap(android.R.id.button2);
        } finally {
            release.countDown();
        }
        CountDownLatch done = new CountDownLatch(1);
        GameLibrary.worker.execute(done::countDown);
        assertTrue(done.await(10, TimeUnit.SECONDS));
        instrumentation.waitForIdleSync();
        onView(withId(R.id.library_stats)).inRoot(isDialog()).check(matches(isDisplayed()));
        tap(android.R.id.button2);
    }
}

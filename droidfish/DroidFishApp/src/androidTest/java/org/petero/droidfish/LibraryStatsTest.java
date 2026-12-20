package org.petero.droidfish;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.petero.droidfish.gamelogic.LibraryPgn;

import java.io.File;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.replaceText;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static org.hamcrest.Matchers.allOf;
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

    private void tap(int id) {
        TestWindows.retry(() -> onView(withId(id)).inRoot(isDialog()).perform(click()));
    }

    private void choose(int spinner, String text) {
        tap(spinner);
        TestWindows.retry(() -> onView(withText(text)).inRoot(isDialog()).perform(click()));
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
        TestWindows.retry(() -> onView(withId(R.id.library_search)).inRoot(isDialog())
                .check(matches(isDisplayed())));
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
        onView(withId(R.id.library_search)).inRoot(isDialog()).perform(replaceText("Club"));
        tap(R.id.library_stats);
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
        onView(withId(R.id.stats_player)).inRoot(isDialog()).check(matches(not(isEnabled())));
        tap(android.R.id.button1);
        onView(withId(R.id.library_search)).inRoot(isDialog()).perform(replaceText("absent"));
        onView(withId(R.id.library_stats)).inRoot(isDialog()).check(matches(not(isEnabled())));
        tap(android.R.id.button2);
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

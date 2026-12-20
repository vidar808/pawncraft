package org.petero.droidfish;

import android.widget.ListView;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.petero.droidfish.gamelogic.LibraryPgn;

import java.io.File;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.Espresso.pressBack;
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
        tapOverall(R.id.stats_first);
        games("Wins (1)", 2);
        pressBack();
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
        pressBack();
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
        pressBack();
        onView(withText("B20 Sicilian")).inRoot(isDialog()).perform(click());
        games("All results (1)", 1);
        pressBack();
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
        onView(withId(R.id.library_search)).inRoot(isDialog()).perform(replaceText("Club"));
        tap(R.id.library_stats);
        choose(R.id.stats_player, "Anna");
        choose(R.id.stats_breakdown, "By opponent");
        onView(withText("Léo")).inRoot(isDialog()).perform(click());
        games("All results (2)", 2, 1);
        choose(R.id.stats_outcome, "Wins (2)");
        onView(withText(label)).inRoot(isDialog()).perform(click());
        visible(annotated);
        pressBack();
        games("Wins (2)", 2, 1);
        pressBack();
        visible("Anna");
        visible("By opponent");
        choose(R.id.stats_breakdown, "By color");
        onView(withText("White")).inRoot(isDialog()).perform(click());
        games("All results (2)", 3, 1);
        choose(R.id.stats_outcome, "Unfinished (1)");
        games("Unfinished (1)", 3);
        pressBack();
        visible("By color");
        pressBack();
        onView(withId(R.id.library_search)).inRoot(isDialog()).check(matches(withText("Club")));
        tap(android.R.id.button2);
        assertEquals(board, activity.ctrl.libraryPgn());
        try (LibraryStore db = store()) {
            assertEquals(token, db.index().undoToken);
            assertEquals(annotated, db.read(2));
        }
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
        pressBack();
        overall(R.id.stats_total, "1 finished · 0 unfinished");
        pressBack();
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

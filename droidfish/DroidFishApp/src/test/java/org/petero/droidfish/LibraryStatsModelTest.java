package org.petero.droidfish;

import org.junit.Test;

import java.util.Arrays;

import static org.junit.Assert.*;
import static org.petero.droidfish.LibraryStats.Outcome.*;

public class LibraryStatsModelTest {
    private static void check(LibraryStats.Record r, int wins, int draws, int losses, int unfinished) {
        assertEquals(wins, r.count(WIN));
        assertEquals(draws, r.count(DRAW));
        assertEquals(losses, r.count(LOSS));
        assertEquals(wins + draws + losses, r.completed());
        assertEquals(unfinished, r.count(UNFINISHED));
        assertEquals(r.completed() + unfinished, r.total());
    }

    @Test public void switchPerspectiveIncludingDrawsAndUnfinishedGames() {
        LibraryStats stats = new LibraryStats();
        stats.add("Mae", "Leo", "B20", "1-0");
        stats.add("Leo", "Mae", "B20", "0-1");
        stats.add("Mae", "Leo", "A00", "1/2-1/2");
        stats.add("Leo", "Mae", "", "*");
        stats.add("Other", "Another", "", "0-1");
        check(stats.all.overall, 1, 1, 2, 1);
        LibraryStats.Summary mae = stats.players.get("Mae");
        check(mae.overall, 2, 1, 0, 1);
        check(mae.white, 1, 1, 0, 0);
        check(mae.black, 1, 0, 0, 1);
        check(mae.openings.get("b20"), 2, 0, 0, 0);
        check(mae.openings.get(""), 0, 0, 0, 1);
        check(stats.players.get("Leo").opponents.get("Mae"), 0, 1, 2, 1);
    }

    @Test public void keepExactPositionsAcrossResultsGroupsAndBothSides() {
        LibraryStats stats = new LibraryStats();
        stats.add("Mae", "Leo", "B20", "1-0");
        stats.add("Mae", "mae", "B20", "1-0");
        stats.add("Leo", "Mae", "b20", "0-1");
        stats.add("Mae", "?", "", "1/2-1/2");
        stats.add("Leo", "Mae", "", "*");
        LibraryStats.Summary mae = stats.players.get("Mae");
        assertEquals(Arrays.asList(0, 1, 2), stats.all.openings.get("B20").positions(ALL));
        assertEquals(Arrays.asList(0, 1), stats.all.overall.positions(WIN));
        assertEquals(Arrays.asList(0, 2, 3, 4), mae.overall.positions(ALL));
        assertEquals(Arrays.asList(0, 2), mae.openings.get("B20").positions(WIN));
        assertEquals(Arrays.asList(2), mae.black.positions(WIN));
        assertEquals(Arrays.asList(0, 3), mae.white.positions(ALL));
        assertEquals(Arrays.asList(3), mae.opponents.get("").positions(DRAW));
        assertEquals(Arrays.asList(4), mae.opponents.get("Leo").positions(UNFINISHED));
        assertEquals(Arrays.asList(0, 2), stats.players.get("Leo").overall.positions(LOSS));
        assertTrue(mae.overall.positions(LOSS).isEmpty());
    }

    @Test public void missingNamesDoNotBecomeOnePlayerOrInventResults() {
        LibraryStats stats = new LibraryStats();
        check(stats.all.overall, 0, 0, 0, 0);
        stats.add("?", "", "", "*");
        stats.add("-", "Bo", "", "0-1");
        stats.add("Bo", "?", "", "unknown");
        stats.add(new String(new char[257]).replace('\0', 'X'), "?", "", "*");
        assertEquals(1, stats.players.size());
        check(stats.all.overall, 0, 0, 1, 3);
        check(stats.players.get("bo").opponents.get(""), 1, 0, 0, 1);
    }

    @Test public void equivalentNamesGroupWithoutDoubleCountingSameNamePairings() {
        LibraryStats stats = new LibraryStats();
        stats.add(" Léo ", "A", "Open", "1-0");
        stats.add("B", "LE\u0301O", "open", "1-0");
        stats.add("Léo", "léo", "Open", "0-1");
        check(stats.all.openings.get("Open"), 2, 0, 1, 0);
        assertEquals(3, stats.players.size());
        LibraryStats.Summary leo = stats.players.get("Léo");
        assertEquals(1, leo.ambiguous);
        check(leo.overall, 1, 0, 1, 0);
        assertEquals(2, leo.opponents.size());
    }

    @Test public void fullLibraryCountsEachGameExactlyOncePerBreakdown() {
        LibraryStats stats = new LibraryStats();
        for (int i = 0; i < 500; i++)
            stats.add("Alex", "Guest " + i, "Group " + (i % 10), i % 2 == 0 ? "1-0" : "0-1");
        LibraryStats.Summary alex = stats.players.get("Alex");
        check(alex.overall, 250, 0, 250, 0);
        assertEquals(500, alex.opponents.size());
        assertEquals(10, alex.openings.size());
        check(alex.openings.get("Group 1"), 0, 0, 50, 0);
    }
}

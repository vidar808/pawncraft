package org.petero.droidfish;

import org.junit.Test;

import static org.junit.Assert.*;

public class LibraryQueryTest {
    private static final String GAME = LibraryQuery.fold(
            "Judit Polgár - Player  1-0\nB90 Sicilian Defense\nClub games\nEndgame, tactics");

    @Test public void everyTermMustMatchThisGame() {
        LibraryQuery query = new LibraryQuery("siCILian polgar");
        assertTrue(query.matches(GAME));
        assertFalse(query.matches(LibraryQuery.fold("Polgár\nFrench Defense")));
        assertFalse(query.matches(LibraryQuery.fold("Player\nSicilian Defense")));
        assertTrue(new LibraryQuery("Tact B90 jud CLUB 1-0").matches(GAME));
        assertFalse(new LibraryQuery("B90 club 0-1").matches(GAME));
    }

    @Test public void whitespaceAndClearingSearch() {
        assertTrue(new LibraryQuery("\tclub  \n  end\u00a0games\u3000B90 ").matches(GAME));
        assertTrue(new LibraryQuery("").matches(GAME));
        assertTrue(new LibraryQuery("  \t\u2003 ").matches(GAME));
        assertFalse(new LibraryQuery("missing").matches(""));
    }

    @Test public void accentsWorkInEitherDirection() {
        assertTrue(new LibraryQuery("POLGA\u0301R").matches(GAME));
        assertTrue(new LibraryQuery("café").matches(LibraryQuery.fold("Cafe")));
        assertTrue(new LibraryQuery("cafe").matches(LibraryQuery.fold("Cafe\u0301")));
        assertTrue(new LibraryQuery("muller").matches(LibraryQuery.fold("Müller")));
    }

    @Test public void preserveNonLatinLettersAndSymbols() {
        String row = LibraryQuery.fold("戦術 ガ Зайцев ♞ 1/2-1/2");
        assertTrue(new LibraryQuery("カ\u3099 術 ♞ зайцев").matches(row));
        assertFalse(new LibraryQuery("カ").matches(row));
        assertFalse(new LibraryQuery("заицев").matches(row));
        assertTrue(new LibraryQuery("1/2-1/2").matches(row));
        assertFalse(new LibraryQuery(".*").matches(row));
    }
}

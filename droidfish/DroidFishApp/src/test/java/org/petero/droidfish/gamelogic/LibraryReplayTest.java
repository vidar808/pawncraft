package org.petero.droidfish.gamelogic;

import org.junit.Test;

import java.io.IOException;

import static org.junit.Assert.*;

public class LibraryReplayTest {
    @Test public void followNestedLinesAndReturnToTheSameFork() throws Exception {
        LibraryReplay r = LibraryPgn.replay("1. e4 $1 c5 (1... e5 2. Nf3 (2. Bc4 $5)) 2. d4 1-0");
        Position initial = r.position();
        assertTrue(r.atStart());
        assertEquals(TextIO.startPosFEN, TextIO.toFEN(initial));
        r.previous();
        r.next(-1);
        r.next(1);
        assertTrue(r.atStart());
        r.next(0);
        assertEquals("1. e4!", r.lastMove());
        Position fork = r.position();
        assertArrayEquals(new String[]{"1... c5", "1... e5"}, r.choices());
        r.next(1);
        assertTrue(r.inVariation());
        r.next(1);
        assertEquals("2. Bc4!?", r.lastMove());
        assertEquals("", r.result());
        assertEquals(0, r.choices().length);
        r.previous();
        r.previous();
        assertEquals(fork, r.position());
        assertFalse(r.inVariation());
        r.next(0);
        r.next(0);
        assertEquals("2. d4", r.lastMove());
        assertEquals("1-0", r.result());
        r.restart();
        assertEquals(initial, r.position());
        assertEquals("", r.lastMove());
        assertEquals(-1, r.lastSquare());
    }

    @Test public void honorBlackToMoveAndMoveNumberFromFen() throws Exception {
        LibraryReplay r = LibraryPgn.replay("[FEN \"7k/8/8/8/8/8/P7/K7 b - - 0 37\"]\n37... Kg7 38. a3 *");
        assertArrayEquals(new String[]{"37... Kg7"}, r.choices());
        r.next(0);
        assertEquals("37... Kg7", r.lastMove());
        assertEquals(Piece.BKING, r.position().getPiece(TextIO.getSquare("g7")));
        r.next(0);
        assertEquals("38. a3", r.lastMove());
        assertEquals("*", r.result());
        r.restart();
        assertFalse(r.position().whiteMove);
    }

    @Test public void stopBeforeSyntheticResignAndDrawActions() throws Exception {
        for (String result : new String[]{"1-0", "1/2-1/2", "0-1", "*"}) {
            LibraryReplay r = LibraryPgn.replay("1. e4 e5 " + result);
            r.next(0);
            r.next(0);
            assertEquals(0, r.choices().length);
            assertEquals(result, r.result());
            r.next(0);
            assertEquals("1... e5", r.lastMove());
        }
    }

    @Test public void retainExplicitNullMoveAndUnmappedAnnotation() throws Exception {
        LibraryReplay r = LibraryPgn.replay("1. e4 -- $146 *");
        r.next(0);
        r.next(0);
        assertEquals("1... -- $146", r.lastMove());
        assertEquals(-1, r.lastSquare());
    }

    @Test public void preserveAnnotatedNullActionAndSiblingIndices() {
        GameTree tree = new GameTree(null);
        tree.addMove("--", "resign", 1, "", "Analysis");
        tree.addMove("e4", "", 0, "", "");
        LibraryReplay r = new LibraryReplay(tree, "0-1");
        assertArrayEquals(new String[]{"1. --!", "1. e4"}, r.choices());
        r.next(0);
        assertEquals("Analysis", r.comment());
        assertEquals("0-1", r.result());
        r.previous();
        r.next(1);
        assertEquals("1. e4", r.lastMove());
        assertTrue(r.inVariation());
    }

    @Test public void emptyGameAndPositionCopyAreSafe() throws Exception {
        LibraryReplay r = LibraryPgn.replay("[Event \"Study\"]\n*");
        r.position().setPiece(TextIO.getSquare("a1"), Piece.EMPTY);
        r.next(0);
        assertTrue(r.atStart());
        assertEquals(TextIO.startPosFEN, TextIO.toFEN(r.position()));
        assertEquals(0, r.choices().length);
        assertThrows(IOException.class, () -> LibraryPgn.replay("1. e5 *"));
    }
}

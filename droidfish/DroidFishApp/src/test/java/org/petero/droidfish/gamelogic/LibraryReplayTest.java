package org.petero.droidfish.gamelogic;

import org.junit.Test;

import java.io.IOException;

import static org.junit.Assert.*;

public class LibraryReplayTest {
    @Test public void jumpByNodeAcrossRepeatedMovesAndNestedLines() throws Exception {
        LibraryReplay r = LibraryPgn.replay("1. e4 c5 (1... e5 2. Nf3 (2. Bc4 $5) Nc6)"
                + " (1... c6) 2. Nf3 d6 1/2-1/2");
        String[] order = {"", "1. e4", "1... c5", "1... e5", "2. Nf3", "2. Bc4!?",
                "2... Nc6", "1... c6", "2. Nf3", "2... d6"};
        String[] branches = {"", "", "", "1", "1", "1.1", "1", "2", "", ""};
        assertEquals(order.length, r.size());
        for (int i = 0; i < order.length; i++) {
            assertEquals(order[i], r.entry(i).notation);
            assertEquals(branches[i], r.entry(i).variation);
            assertEquals(i == 5, r.entry(i).annotated);
        }
        assertTrue(r.atStart());
        r.jump(8);
        assertEquals(Piece.BPAWN, r.position().getPiece(TextIO.getSquare("c5")));
        r.jump(4);
        assertEquals(Piece.BPAWN, r.position().getPiece(TextIO.getSquare("e5")));
        assertTrue(r.inVariation());
        r.next(0);
        assertEquals(6, r.currentIndex());
        r.jump(5);
        assertEquals("2. Bc4!?", r.lastMove());
        assertEquals("", r.result());
        r.previous();
        assertEquals(3, r.currentIndex());
        r.jump(9);
        assertEquals("1/2-1/2", r.result());
        r.jump(0);
        assertTrue(r.atStart());
        r.next(0);
        assertArrayEquals(new String[]{"1... c5", "1... e5", "1... c6"}, r.choices());
    }

    @Test public void jumpIntoLongGameWithoutStoringPositionsPerMove() throws Exception {
        StringBuilder game = new StringBuilder();
        for (int i = 0; i < 400; i++) game.append("Nf3 Nf6 Ng1 Ng8 ");
        LibraryReplay r = LibraryPgn.replay(game.append('*').toString());
        assertEquals(1601, r.size());
        r.jump(1600);
        assertEquals("800... Ng8", r.lastMove());
        r.jump(1);
        assertEquals("1. Nf3", r.lastMove());
        r.jump(-1);
        r.jump(r.size());
        assertEquals(1, r.currentIndex());
        r.restart();
        assertEquals(TextIO.startPosFEN, TextIO.toFEN(r.position()));
    }

    @Test public void annotatedPositionsKeepBeforeAndAfterComments() {
        GameTree tree = new GameTree(null);
        tree.addMove("e4", "", 0, "Plan", "Center");
        tree.addMove("d4", "", 146, "", "");
        LibraryReplay r = new LibraryReplay(tree, "*");
        assertTrue(r.entry(1).annotated);
        assertTrue(r.entry(1).hasComment);
        assertTrue(r.entry(2).annotated);
        assertFalse(r.entry(2).hasComment);
        r.jump(1);
        assertEquals("Plan\nCenter", r.comment());
        r.jump(2);
        assertEquals("1. d4 $146", r.lastMove());
        assertEquals("", r.comment());
    }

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
        r.jump(2);
        assertEquals("38. a3", r.lastMove());
        r.jump(0);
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
        assertEquals(1, r.size());
        r.jump(1);
        r.position().setPiece(TextIO.getSquare("a1"), Piece.EMPTY);
        r.next(0);
        assertTrue(r.atStart());
        assertEquals(TextIO.startPosFEN, TextIO.toFEN(r.position()));
        assertEquals(0, r.choices().length);
        assertThrows(IOException.class, () -> LibraryPgn.replay("1. e5 *"));
    }
}

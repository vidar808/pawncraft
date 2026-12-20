package org.petero.droidfish.gamelogic;

import org.petero.droidfish.gamelogic.GameTree.Node;

import java.util.List;

/** A cursor over a single saved game. Only recorded continuations are playable. */
public final class LibraryReplay {
    private final GameTree tree;
    private final String result;

    LibraryReplay(GameTree tree, String result) {
        this.tree = tree;
        this.result = result;
    }

    public Position position() { return new Position(tree.currentPos); }
    public boolean atStart() { return tree.currentNode == tree.rootNode; }
    public int lastSquare() {
        Move move = tree.currentNode.move;
        return move == null || move.from == move.to ? -1 : move.to;
    }

    public boolean inVariation() {
        for (Node n = tree.currentNode; n.getParent() != null; n = n.getParent())
            if (n.getParent().getFirstChild() != n) return true;
        return false;
    }

    /** A variation ending has no claim on the game's main-line result. */
    public String result() {
        return tree.currentNode.continuations().isEmpty() && !inVariation() ? result : "";
    }

    public String comment() {
        Node n = tree.currentNode;
        return (n.preComment.trim() + "\n" + n.postComment.trim()).trim();
    }

    private static String notation(Node node, int number, boolean white) {
        String glyph = Node.nagStr(node.nag);
        if (glyph.isEmpty() && node.nag != 0) glyph = " $" + node.nag;
        return number + (white ? ". " : "... ") + node.moveStr + glyph;
    }

    public String lastMove() {
        if (atStart()) return "";
        Position p = tree.currentPos;
        return notation(tree.currentNode, p.fullMoveCounter - (p.whiteMove ? 1 : 0), !p.whiteMove);
    }

    public String[] choices() {
        List<Node> moves = tree.currentNode.continuations();
        String[] labels = new String[moves.size()];
        Position p = tree.currentPos;
        for (int i = 0; i < moves.size(); i++)
            labels[i] = notation(moves.get(i), p.fullMoveCounter, p.whiteMove);
        return labels;
    }

    public void next(int index) {
        if (index >= 0 && index < tree.currentNode.continuations().size())
            tree.goForward(index, false);
    }

    public void previous() { tree.goBack(); }

    public void restart() {
        while (!atStart()) previous();
    }
}

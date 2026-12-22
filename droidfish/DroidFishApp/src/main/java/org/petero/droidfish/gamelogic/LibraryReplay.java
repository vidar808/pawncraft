package org.petero.droidfish.gamelogic;

import org.petero.droidfish.gamelogic.GameTree.Node;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/** A cursor over a single saved game. Only recorded continuations are playable. */
public final class LibraryReplay {
    /** Index by node identity. Two lines can contain the very same move and number. */
    public static final class Entry {
        private final Node node;
        public final String notation, variation;
        public final boolean hasComment, annotated;

        private Entry(Node node, String notation, String variation) {
            this.node = node;
            this.notation = notation;
            this.variation = variation;
            hasComment = !node.preComment.trim().isEmpty() || !node.postComment.trim().isEmpty();
            annotated = hasComment || node.nag != 0;
        }
    }

    private final List<Entry> history = new ArrayList<>();
    private final Map<Node, Integer> indices = new IdentityHashMap<>();
    private final GameTree tree;
    private final String result;

    LibraryReplay(GameTree tree, String result) {
        this.tree = tree;
        this.result = result;
        add(new Entry(tree.rootNode, "", ""));
        appendLine(tree.rootNode, tree.startPos.fullMoveCounter, tree.startPos.whiteMove, "");
    }

    private void add(Entry entry) {
        indices.put(entry.node, history.size());
        history.add(entry);
    }

    // PGN order puts alternatives immediately after the move they replace.
    // Iterate long lines and recurse only for the bounded variation nesting.
    private void appendLine(Node parent, int number, boolean white, String branch) {
        while (true) {
            List<Node> moves = parent.continuations();
            if (moves.isEmpty()) return;
            int nextNumber = white ? number : number + 1;
            Node main = moves.get(0);
            add(new Entry(main, notation(main, number, white), branch));
            for (int i = 1; i < moves.size(); i++) {
                Node alternative = moves.get(i);
                String path = branch.isEmpty() ? Integer.toString(i) : branch + "." + i;
                add(new Entry(alternative, notation(alternative, number, white), path));
                appendLine(alternative, nextNumber, !white, path);
            }
            parent = main;
            white = !white;
            number = nextNumber;
        }
    }

    public int size() { return history.size(); }
    public Entry entry(int index) { return history.get(index); }
    public int currentIndex() { return indices.get(tree.currentNode); }

    public void jump(int index) {
        if (index < 0 || index >= size() || index == currentIndex()) return;
        List<Integer> path = history.get(index).node.getPathFromRoot();
        restart();
        for (int child : path) tree.goForward(child, false);
    }

    public Position position() { return new Position(tree.currentPos); }
    public boolean atStart() { return tree.currentNode == tree.rootNode; }
    public int lastSquare() {
        Move move = tree.currentNode.move;
        return move == null || move.from == move.to ? -1 : move.to;
    }

    public boolean inVariation() {
        return !entry(currentIndex()).variation.isEmpty();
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

    public String lastMove() { return entry(currentIndex()).notation; }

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

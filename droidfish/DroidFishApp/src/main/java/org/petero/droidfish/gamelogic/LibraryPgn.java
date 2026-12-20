package org.petero.droidfish.gamelogic;

import org.petero.droidfish.PGNOptions;
import org.petero.droidfish.book.EcoDb;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/** Parse away from the live board, independently of display and exchange preferences. */
public final class LibraryPgn {
    static PGNOptions options() {
        PGNOptions p = new PGNOptions();
        p.imp.comments = p.imp.nag = p.imp.variations = p.imp.rejectIllegalMoves = true;
        p.exp.comments = p.exp.nag = p.exp.variations = true;
        p.exp.clockInfo = p.exp.playerAction = true;
        return p;
    }

    private final Game game = new Game(null, new TimeControlData());

    public LibraryPgn(String text) throws IOException {
        game.setGamePaused(true);
        try {
            if (!game.readPGN(checked(text), options()))
                throw new IOException("Invalid or incomplete PGN");
            game.tree.getHeaders(tags);
        } catch (ChessParseError | RuntimeException e) {
            throw new IOException("Invalid game", e);
        }
    }

    // Bound work and recursive variation parsing before entering the tolerant PGN reader.
    private static String checked(String text) throws IOException {
        GameTree.PgnScanner scanner = new GameTree.PgnScanner(text);
        int nesting = 0, symbols = 0;
        boolean moves = false, headers = false;
        String result = null, end = null;
        for (;;) {
            PgnToken t = scanner.nextToken();
            if (t.type == PgnToken.EOF) break;
            if (t.type == PgnToken.COMMENT) continue;
            if (end != null) throw new IOException("Trailing PGN data");
            if (t.type == PgnToken.LEFT_BRACKET) {
                PgnToken name = scanner.nextToken(), value = scanner.nextToken();
                if (moves || name.type != PgnToken.SYMBOL || value.type != PgnToken.STRING ||
                        scanner.nextToken().type != PgnToken.RIGHT_BRACKET)
                    throw new IOException("Invalid tag");
                if ("Result".equals(name.token)) result = value.token;
                headers = true;
            } else if (t.type == PgnToken.LEFT_PAREN) {
                if (!moves || ++nesting > 32) throw new IOException("Invalid variation");
            } else if (t.type == PgnToken.RIGHT_PAREN) {
                if (--nesting < 0) throw new IOException("Unexpected variation end");
            } else if (t.type == PgnToken.ASTERISK) {
                end = "*";
            } else if (t.type == PgnToken.SYMBOL) {
                if (++symbols > 2048) throw new IOException("Game too long");
                if ("1-0".equals(t.token) || "0-1".equals(t.token) || "1/2-1/2".equals(t.token))
                    end = t.token;
                else
                    moves = true;
            } else if (t.type == PgnToken.RIGHT_BRACKET || t.type == PgnToken.STRING) {
                throw new IOException("Unexpected tag");
            }
        }
        if (end == null || nesting != 0 || !(moves || headers) || (result != null && !result.equals(end)))
            throw new IOException("Invalid game result");
        // The board reader takes the result from the tag and defaults the date to today.
        // Supply defaults before the original headers, whose values take precedence.
        return "[Date \"????.??.??\"]\n" + (result == null ? "[Result \"" + end + "\"]\n" : "") + text;
    }

    private final Map<String,String> tags = new HashMap<>();

    /** Build a private, validated tree. Navigating it cannot move a saved or live game. */
    public static LibraryReplay replay(String text) throws IOException {
        LibraryPgn parsed = new LibraryPgn(text);
        return new LibraryReplay(parsed.game.tree, parsed.result());
    }

    public String result() { return field(tags, "Result"); }

    public String white() { return game.tree.white; }
    public String black() { return game.tree.black; }

    /** Group variations together. Prefer the saved classification to a fresh lookup. */
    public String openingGroup() {
        String eco = field(tags, "ECO"), name = field(tags, "Opening");
        if ("?".equals(eco) || "-".equals(eco)) eco = "";
        if ("?".equals(name) || "-".equals(name)) name = "";
        if (eco.isEmpty() && name.isEmpty() && TextIO.startPosFEN.equals(TextIO.toFEN(game.tree.startPos))) {
            EcoDb.Result match = game.tree.getGameECO();
            eco = match.eco;
            name = match.opn;
        }
        return (eco + " " + name).trim();
    }

    public String opening() {
        return (field(tags, "ECO") + " " + field(tags, "Opening") + " " + field(tags, "Variation")).trim();
    }

    public String label() {
        String event = field(tags, "Event");
        StringBuilder label = new StringBuilder(field(tags, "White")).append(" – ")
                .append(field(tags, "Black")).append("   ").append(field(tags, "Result"));
        if (!event.isEmpty() && !event.equals("?")) label.append("\n").append(event).append(" · ");
        else label.append("\n");
        label.append(field(tags, "Date"));
        int ply = 0;
        for (GameTree.Node node : game.tree.getMoveList().first) {
            if (ply == 8) {
                label.append(" …");
                break;
            }
            label.append(ply++ == 0 ? "\n" : " ").append(node.moveStr);
        }
        return label.toString();
    }

    private String field(Map<String,String> tags, String name) {
        if (!tags.containsKey(name)) return "";
        String value = tags.get(name).trim().replace('\n', ' ').replace('\r', ' ');
        return value.length() <= 100 ? value : value.substring(0, 99) + "…";
    }

    public byte[] snapshot() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(bytes)) {
            game.writeToStream(out);
        }
        return bytes.toByteArray();
    }
}

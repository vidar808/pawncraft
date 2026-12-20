package org.petero.droidfish;

import java.text.Normalizer;
import java.util.Map;
import java.util.TreeMap;

/** Accumulate one game at a time. No PGNs or game trees are retained. */
final class LibraryStats {
    static final class Record {
        int wins, draws, losses, unfinished;

        int completed() { return wins + draws + losses; }
        int total() { return completed() + unfinished; }

        private void add(String result, boolean asBlack) {
            switch (result) {
            case "1-0":
                if (asBlack) losses++; else wins++;
                break;
            case "0-1":
                if (asBlack) wins++; else losses++;
                break;
            case "1/2-1/2":
                draws++;
                break;
            default:
                unfinished++;
            }
        }
    }

    static final class Summary {
        final Record overall = new Record();
        final Record white = new Record(), black = new Record();
        final Map<String, Record> openings = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        final Map<String, Record> opponents = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        int ambiguous;

        private static Record group(Map<String, Record> groups, String name) {
            Record record = groups.get(name);
            if (record == null) {
                record = new Record();
                groups.put(name, record);
            }
            return record;
        }

        private void add(String result, String opening, String opponent, boolean asBlack) {
            overall.add(result, asBlack);
            group(openings, opening).add(result, asBlack);
            if (opponent != null) {
                (asBlack ? black : white).add(result, asBlack);
                group(opponents, opponent).add(result, asBlack);
            }
        }
    }

    // In the overview the first and third outcomes mean White and Black wins.
    final Summary all = new Summary();
    final Map<String, Summary> players = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);

    private Summary player(String name) {
        Summary summary = players.get(name);
        if (summary == null) {
            summary = new Summary();
            players.put(name, summary);
        }
        return summary;
    }

    private static String name(String value) {
        String trimmed = value.trim();
        if (trimmed.equals("?") || trimmed.equals("-")) return "";
        String normalized = Normalizer.normalize(trimmed.replace('\n', ' ').replace('\r', ' '), Normalizer.Form.NFC);
        // Bound retained metadata without merging players who share a truncated prefix.
        return normalized.codePointCount(0, normalized.length()) <= 256 ? normalized : "";
    }
    }

    void add(String white, String black, String opening, String result) {
        white = name(white);
        black = name(black);
        all.add(result, opening, null, false);
        if (!white.isEmpty() && white.equalsIgnoreCase(black)) {
            player(white).ambiguous++;
            return;
        }
        if (!white.isEmpty()) player(white).add(result, opening, black, false);
        if (!black.isEmpty()) player(black).add(result, opening, white, true);
    }
}

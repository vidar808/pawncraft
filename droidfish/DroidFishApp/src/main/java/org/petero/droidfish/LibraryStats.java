package org.petero.droidfish;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Accumulate one game at a time. No PGNs or game trees are retained. */
final class LibraryStats {
    enum Outcome {
        ALL, WIN, DRAW, LOSS, UNFINISHED;

        static Outcome from(String result, boolean asBlack) {
            switch (result) {
            case "1-0": return asBlack ? LOSS : WIN;
            case "0-1": return asBlack ? WIN : LOSS;
            case "1/2-1/2": return DRAW;
            default: return UNFINISHED;
            }
        }
    }

    static final class Record {
        // Positions refer to the filtered snapshot in library order. Counts come from
        // these same lists so that every number opens exactly the games it counted.
        private final Map<Outcome, List<Integer>> games = new EnumMap<>(Outcome.class);

        List<Integer> positions(Outcome outcome) {
            List<Integer> group = games.get(outcome);
            return group == null ? Collections.emptyList() : Collections.unmodifiableList(group);
        }

        int count(Outcome outcome) {
            List<Integer> group = games.get(outcome);
            return group == null ? 0 : group.size();
        }

        int completed() { return total() - count(Outcome.UNFINISHED); }
        int total() { return count(Outcome.ALL); }

        private void add(int position, Outcome outcome) {
            append(position, Outcome.ALL);
            append(position, outcome);
        }

        private void append(int position, Outcome outcome) {
            List<Integer> group = games.get(outcome);
            if (group == null) {
                group = new ArrayList<>();
                games.put(outcome, group);
            }
            group.add(position);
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

        private void add(int position, Outcome outcome, String opening, String opponent, boolean asBlack) {
            overall.add(position, outcome);
            group(openings, opening).add(position, outcome);
            if (opponent != null) {
                (asBlack ? black : white).add(position, outcome);
                group(opponents, opponent).add(position, outcome);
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

    void add(String white, String black, String opening, String result) {
        white = name(white);
        black = name(black);
        int position = all.overall.total();
        Outcome resultForWhite = Outcome.from(result, false);
        all.add(position, resultForWhite, opening, null, false);
        if (!white.isEmpty() && white.equalsIgnoreCase(black)) {
            player(white).ambiguous++;
            return;
        }
        if (!white.isEmpty()) player(white).add(position, resultForWhite, opening, black, false);
        if (!black.isEmpty()) player(black).add(position, Outcome.from(result, true), opening, white, true);
    }
}

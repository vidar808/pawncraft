package org.petero.droidfish;

import android.app.AlertDialog;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.BaseAdapter;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.Spinner;
import android.widget.TextView;

import org.petero.droidfish.LibraryStats.Outcome;

import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** Recycle the breakdown rows and scroll the controls with the report on short screens. */
final class LibraryStatsDialog extends BaseAdapter implements AdapterView.OnItemSelectedListener {
    interface Reviewer { void review(LibraryStore.Entry entry); }

    private final List<LibraryStore.Entry> entries;
    private final Reviewer reviewer;
    private final DroidFish board;
    private final LibraryStats stats;
    private final View header;
    private final Spinner player, breakdown;
    private final List<Row> rows = new ArrayList<>();
    private final NumberFormat percent = NumberFormat.getPercentInstance();
    private boolean personal;

    private static final class Row {
        final String title;
        final LibraryStats.Record record;

        Row(String title, LibraryStats.Record record) {
            this.title = title;
            this.record = record;
        }
    }

    LibraryStatsDialog(DroidFish board, LibraryStats stats,
                       List<LibraryStore.Entry> entries, Reviewer reviewer) {
        this.entries = entries;
        this.reviewer = reviewer;
        this.board = board;
        this.stats = stats;
        percent.setMaximumFractionDigits(1);
        header = board.getLayoutInflater().inflate(R.layout.library_stats, null);
        player = header.findViewById(R.id.stats_player);
        breakdown = header.findViewById(R.id.stats_breakdown);
    }

    void show() {
        ListView list = new ListView(board);
        list.setItemsCanFocus(true);
        list.addHeaderView(header, null, false);
        list.setAdapter(this);
        TextView scope = header.findViewById(R.id.stats_scope);
        scope.setText(board.getString(stats.players.isEmpty() ? R.string.stats_scope_anon
                : R.string.stats_scope, stats.all.overall.total()));
        List<String> names = new ArrayList<>();
        names.add(board.getString(R.string.stats_all));
        names.addAll(stats.players.keySet());
        choices(player, names, this);
        player.setEnabled(!stats.players.isEmpty());
        List<String> groups = new ArrayList<>();
        groups.add(board.getString(R.string.stats_openings));
        groups.add(board.getString(R.string.stats_opponents));
        groups.add(board.getString(R.string.stats_colors));
        choices(breakdown, groups, this);
        refresh();
        new AlertDialog.Builder(board).setTitle(R.string.stats_title).setView(list)
                .setPositiveButton(android.R.string.ok, null).show();
    }

    private void choices(Spinner spinner, List<String> values,
                         AdapterView.OnItemSelectedListener listener) {
        ArrayAdapter<String> adapter = new ArrayAdapter<>(board, android.R.layout.simple_spinner_item, values);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        spinner.setOnItemSelectedListener(listener);
    }

    @Override public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) { refresh(); }
    @Override public void onNothingSelected(AdapterView<?> parent) { }

    private void refresh() {
        personal = player.getSelectedItemPosition() > 0;
        LibraryStats.Summary summary = personal
                ? stats.players.get((String) player.getSelectedItem()) : stats.all;
        bind(header.findViewById(R.id.stats_overall), new Row(null, summary.overall));
        String note = board.getString(summary.overall.completed() == 0
                ? R.string.stats_none : R.string.stats_finished);
        if (summary.ambiguous > 0)
            note += "\n" + board.getString(R.string.stats_same, summary.ambiguous);
        ((TextView) header.findViewById(R.id.stats_note)).setText(note);
        header.findViewById(R.id.stats_openings).setVisibility(personal ? View.GONE : View.VISIBLE);
        breakdown.setVisibility(personal ? View.VISIBLE : View.GONE);
        rows.clear();
        int group = personal ? breakdown.getSelectedItemPosition() : 0;
        if (group == 2) {
            rows.add(new Row(board.getString(R.string.white), summary.white));
            rows.add(new Row(board.getString(R.string.black), summary.black));
        } else {
            Map<String, LibraryStats.Record> values = group == 1 ? summary.opponents : summary.openings;
            String unknown = board.getString(group == 1 ? R.string.stats_unnamed : R.string.stats_unknown);
            for (Map.Entry<String, LibraryStats.Record> entry : values.entrySet()) {
                String name = entry.getKey();
                rows.add(new Row(name.isEmpty() ? unknown : name, entry.getValue()));
            }
            // Stable sort leaves equal sample sizes in name order.
            Collections.sort(rows, (a, b) -> Integer.compare(b.record.total(), a.record.total()));
        }
        notifyDataSetChanged();
    }

    @Override public int getCount() { return rows.size(); }
    @Override public String getItem(int position) { return rows.get(position).title; }
    @Override public long getItemId(int position) { return position; }
    @Override public boolean areAllItemsEnabled() { return false; }
    @Override public boolean isEnabled(int position) { return false; }

    @Override public View getView(int position, View view, ViewGroup parent) {
        if (view == null) view = board.getLayoutInflater().inflate(R.layout.library_record, parent, false);
        bind(view, rows.get(position));
        return view;
    }

    private void bind(View view, Row row) {
        TextView name = view.findViewById(R.id.stats_name);
        name.setVisibility(row.title == null ? View.GONE : View.VISIBLE);
        name.setText(row.title);
        LibraryStats.Record r = row.record;
        TextView total = view.findViewById(R.id.stats_total);
        total.setText(board.getString(R.string.stats_total, r.completed(), r.count(Outcome.UNFINISHED)));
        link(view.findViewById(R.id.stats_group), row, Outcome.ALL);
        LinearLayout bar = view.findViewById(R.id.stats_bar);
        bar.setVisibility(r.completed() == 0 ? View.GONE : View.VISIBLE);
        outcome(view, R.id.stats_first, bar.getChildAt(0), row, Outcome.WIN);
        outcome(view, R.id.stats_draws, bar.getChildAt(1), row, Outcome.DRAW);
        outcome(view, R.id.stats_last, bar.getChildAt(2), row, Outcome.LOSS);
    }

    private int label(Outcome outcome) {
        switch (outcome) {
        case ALL: return R.string.stats_results;
        case WIN: return personal ? R.string.stats_wins : R.string.stats_first;
        case DRAW: return R.string.stats_draws;
        case LOSS: return personal ? R.string.stats_losses : R.string.stats_last;
        default: return R.string.stats_unfinished;
        }
    }

    private void outcome(View view, int id, View segment, Row row, Outcome outcome) {
        int count = row.record.count(outcome);
        int finished = row.record.completed();
        LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) segment.getLayoutParams();
        params.weight = count;
        segment.setLayoutParams(params);
        TextView value = view.findViewById(id);
        value.setText(board.getString(R.string.stats_value, board.getString(label(outcome)), count,
                finished == 0 ? "—" : percent.format((double) count / finished)));
        link(value, row, outcome);
    }

    private void link(View view, Row row, Outcome outcome) {
        boolean active = row.record.count(outcome) > 0;
        view.setOnClickListener(active ? v -> games(row, outcome) : null);
        view.setClickable(active);
        view.setFocusable(active);
        view.setEnabled(active);
    }

    private void games(Row row, Outcome selected) {
        ListView list = new ListView(board);
        View controls = board.getLayoutInflater().inflate(R.layout.library_stats_games, list, false);
        TextView context = controls.findViewById(R.id.stats_context);
        String scope = player.getSelectedItem().toString();
        context.setText(row.title == null ? scope : scope + " · " + row.title);
        list.addHeaderView(controls, null, false);
        list.setItemsCanFocus(true);
        ArrayAdapter<LibraryStore.Entry> matches = new ArrayAdapter<>(board, android.R.layout.simple_list_item_1);
        list.setAdapter(matches);
        list.setOnItemClickListener((parent, view, position, id) -> {
            LibraryStore.Entry entry = (LibraryStore.Entry) parent.getItemAtPosition(position);
            if (entry != null) reviewer.review(entry);
        });

        Spinner filter = controls.findViewById(R.id.stats_outcome);
        List<Outcome> outcomes = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        for (Outcome outcome : Outcome.values()) {
            int count = row.record.count(outcome);
            if (count == 0) continue;
            outcomes.add(outcome);
            labels.add(board.getString(R.string.stats_count, board.getString(label(outcome)), count));
        }
        choices(filter, labels, new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int pos, long id) {
                List<LibraryStore.Entry> games = new ArrayList<>();
                for (int index : row.record.positions(outcomes.get(pos))) games.add(entries.get(index));
                matches.setNotifyOnChange(false);
                matches.clear();
                matches.addAll(games);
                matches.notifyDataSetChanged();
                list.setSelection(0);
            }
            @Override public void onNothingSelected(AdapterView<?> parent) { }
        });
        filter.setSelection(outcomes.indexOf(selected));
        new AlertDialog.Builder(board).setTitle(R.string.stats_games).setView(list)
                .setPositiveButton(android.R.string.ok, null).show();
    }
}

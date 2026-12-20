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

import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** Recycle the breakdown rows and scroll the controls with the report on short screens. */
final class LibraryStatsDialog extends BaseAdapter implements AdapterView.OnItemSelectedListener {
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

    LibraryStatsDialog(DroidFish board, LibraryStats stats) {
        this.board = board;
        this.stats = stats;
        percent.setMaximumFractionDigits(1);
        header = board.getLayoutInflater().inflate(R.layout.library_stats, null);
        player = header.findViewById(R.id.stats_player);
        breakdown = header.findViewById(R.id.stats_breakdown);
    }

    void show() {
        ListView list = new ListView(board);
        list.addHeaderView(header, null, false);
        list.setAdapter(this);
        TextView scope = header.findViewById(R.id.stats_scope);
        scope.setText(board.getString(stats.players.isEmpty() ? R.string.stats_scope_anon
                : R.string.stats_scope, stats.all.overall.total()));
        List<String> names = new ArrayList<>();
        names.add(board.getString(R.string.stats_all));
        names.addAll(stats.players.keySet());
        choices(player, names);
        player.setEnabled(!stats.players.isEmpty());
        List<String> groups = new ArrayList<>();
        groups.add(board.getString(R.string.stats_openings));
        groups.add(board.getString(R.string.stats_opponents));
        groups.add(board.getString(R.string.stats_colors));
        choices(breakdown, groups);
        refresh();
        new AlertDialog.Builder(board).setTitle(R.string.stats_title).setView(list)
                .setPositiveButton(android.R.string.ok, null).show();
    }

    private void choices(Spinner spinner, List<String> values) {
        ArrayAdapter<String> adapter = new ArrayAdapter<>(board, android.R.layout.simple_spinner_item, values);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        spinner.setOnItemSelectedListener(this);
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
        total.setText(board.getString(R.string.stats_total, r.completed(), r.unfinished));
        LinearLayout bar = view.findViewById(R.id.stats_bar);
        bar.setVisibility(r.completed() == 0 ? View.GONE : View.VISIBLE);
        outcome(view, R.id.stats_first, personal ? R.string.stats_wins : R.string.stats_first,
                bar.getChildAt(0), r.wins, r.completed());
        outcome(view, R.id.stats_draws, R.string.stats_draws, bar.getChildAt(1), r.draws, r.completed());
        outcome(view, R.id.stats_last, personal ? R.string.stats_losses : R.string.stats_last,
                bar.getChildAt(2), r.losses, r.completed());
    }

    private void outcome(View view, int id, int label, View segment, int count, int finished) {
        LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) segment.getLayoutParams();
        params.weight = count;
        segment.setLayoutParams(params);
        TextView value = view.findViewById(id);
        value.setText(board.getString(R.string.stats_value, board.getString(label), count,
                finished == 0 ? "—" : percent.format((double) count / finished)));
    }
}

package org.petero.droidfish;

import android.app.AlertDialog;
import android.app.Dialog;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import org.petero.droidfish.gamelogic.LibraryReplay;
import org.petero.droidfish.gamelogic.Position;

import java.util.ArrayList;
import java.util.List;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;

/** A separate board with no move listener, controller, engine or clock. */
final class LibraryReplayDialog {
    private final DroidFish activity;
    private final LibraryReplay replay;
    private final ChessBoardPlay board;
    private final LinearLayout view;
    private final ListView history;
    private final Moves movesAdapter = new Moves();
    private final List<Integer> annotated = new ArrayList<>();
    private String status;

    LibraryReplayDialog(DroidFish activity, LibraryReplay replay) {
        this.activity = activity;
        this.replay = replay;
        view = (LinearLayout) activity.getLayoutInflater().inflate(R.layout.library_replay, null);
        if (activity.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE) {
            view.setOrientation(LinearLayout.HORIZONTAL);
            for (int i = 0; i < view.getChildCount(); i++)
                view.getChildAt(i).setLayoutParams(new LinearLayout.LayoutParams(0, MATCH_PARENT, 1));
        }
        history = view.findViewById(R.id.replay_history);
        history.setAdapter(movesAdapter);
        history.setOnItemClickListener((parent, row, index, id) -> jump(index));
        for (int i = 0; i < replay.size(); i++)
            if (replay.entry(i).annotated) annotated.add(i);
        Button notes = view.findViewById(R.id.replay_notes);
        notes.setVisibility(annotated.isEmpty() ? View.GONE : View.VISIBLE);
        notes.setText(activity.getString(R.string.replay_notes, annotated.size()));
        notes.setOnClickListener(v -> showNotes());
        FrameLayout surface = view.findViewById(R.id.replay_surface);
        board = new ChessBoardPlay(activity, null) {
            // The parent has already reserved space for the navigation panel.
            @Override protected int getMaxWidthPercentage() { return 100; }
            @Override protected int getMaxHeightPercentage() { return 100; }
        };
        board.setDrawSquareLabels(true);
        surface.addView(board, new FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT, Gravity.CENTER));
    }

    void show() {
        Dialog dialog = new Dialog(activity, android.R.style.Theme_Material_Dialog_NoActionBar);
        dialog.setContentView(view);
        dialog.getWindow().setLayout(MATCH_PARENT, MATCH_PARENT);
        view.findViewById(R.id.replay_done).setOnClickListener(v -> dialog.dismiss());
        view.findViewById(R.id.replay_flip).setOnClickListener(v -> board.setFlipped(!board.flipped));
        view.findViewById(R.id.replay_previous).setOnClickListener(v -> {
            replay.previous();
            update();
        });
        view.findViewById(R.id.replay_start).setOnClickListener(v -> {
            replay.restart();
            update();
        });
        replay.restart();
        update();
        dialog.show();
    }

    private void jump(int index) {
        replay.jump(index);
        update();
    }

    private String title(int index) {
        return index == 0 ? activity.getString(R.string.replay_initial) : replay.entry(index).notation;
    }

    private String marker(LibraryReplay.Entry entry) {
        String label = entry.variation.isEmpty() ? ""
                : activity.getString(R.string.replay_variation, entry.variation);
        if (entry.hasComment)
            label += (label.isEmpty() ? "" : " · ") + activity.getString(R.string.replay_has_comment);
        return label;
    }

    private String description(int index) {
        String marker = marker(replay.entry(index));
        return title(index) + (marker.isEmpty() ? "" : " · " + marker);
    }

    private void showNotes() {
        String[] labels = new String[annotated.size()];
        for (int i = 0; i < labels.length; i++)
            labels[i] = description(annotated.get(i));
        new AlertDialog.Builder(activity).setTitle(R.string.replay_annotated)
                .setItems(labels, (dialog, index) -> jump(annotated.get(index)))
                .setNegativeButton(R.string.cancel, null).show();
    }

    private final class Moves extends BaseAdapter {
        @Override public int getCount() { return replay.size(); }
        @Override public LibraryReplay.Entry getItem(int index) { return replay.entry(index); }
        @Override public long getItemId(int index) { return index; }

        @Override public View getView(int index, View row, ViewGroup parent) {
            if (row == null)
                row = activity.getLayoutInflater().inflate(R.layout.library_replay_move, parent, false);
            LibraryReplay.Entry entry = getItem(index);
            boolean current = index == replay.currentIndex();
            int inset = entry.variation.isEmpty() ? 12 : 28;
            row.setPaddingRelative(Math.round(inset * row.getResources().getDisplayMetrics().density),
                    row.getPaddingTop(), row.getPaddingEnd(), row.getPaddingBottom());
            TextView move = row.findViewById(R.id.replay_move);
            move.setText(title(index));
            move.setTypeface(null, current ? Typeface.BOLD : Typeface.NORMAL);
            show(row, R.id.replay_marker, marker(entry));
            show(row, R.id.replay_status, current ? status : "");
            show(row, R.id.replay_comment, current ? replay.comment() : "");
            return row;
        }

        private void show(View row, int id, String text) {
            TextView label = row.findViewById(id);
            label.setVisibility(text.isEmpty() ? View.GONE : View.VISIBLE);
            label.setText(text);
        }
    }

    private void advance(int index) {
        replay.next(index);
        update();
    }

    private void choose(String[] moves) {
        if (moves.length == 1) {
            advance(0);
            return;
        }
        String[] labels = new String[moves.length];
        labels[0] = activity.getString(R.string.replay_main, moves[0]);
        for (int i = 1; i < moves.length; i++)
            labels[i] = activity.getString(R.string.replay_alternative, i, moves[i]);
        new AlertDialog.Builder(activity).setTitle(activity.getString(R.string.replay_choose, moves.length))
                .setItems(labels, (dialog, index) -> advance(index))
                .setNegativeButton(R.string.cancel, null).show();
    }

    private void update() {
        Position position = replay.position();
        board.setPosition(position);
        board.setSelection(replay.lastSquare());
        String[] moves = replay.choices();
        status = activity.getString(position.whiteMove ? R.string.whites_move : R.string.blacks_move);
        if (moves.length == 0) {
            if (replay.inVariation()) status = activity.getString(R.string.replay_branch_end);
            else if ("*".equals(replay.result())) status = activity.getString(R.string.replay_unfinished);
            else status = activity.getString(R.string.replay_result, replay.result());
        } else if (replay.inVariation()) {
            status = activity.getString(R.string.replay_branch, status);
        }
        int index = replay.currentIndex();
        // Announce navigation from a fixed view so scrolling recycled rows stays quiet.
        view.findViewById(R.id.replay_heading).setContentDescription(
                activity.getString(R.string.replay_title) + " · " + description(index) + " · " + status);
        movesAdapter.notifyDataSetChanged();
        history.setItemChecked(index, true);
        history.setSelectionFromTop(index, 0);
        view.findViewById(R.id.replay_start).setEnabled(!replay.atStart());
        View previous = view.findViewById(R.id.replay_previous);
        previous.setEnabled(!replay.atStart());
        previous.setAlpha(replay.atStart() ? 0.35f : 1f);
        Button next = view.findViewById(R.id.replay_next);
        next.setEnabled(moves.length > 0);
        if (moves.length == 0) next.setText(R.string.replay_end);
        else if (moves.length == 1) next.setText(activity.getString(R.string.replay_next, moves[0]));
        else next.setText(activity.getString(R.string.replay_choose, moves.length));
        next.setOnClickListener(v -> choose(moves));
    }
}

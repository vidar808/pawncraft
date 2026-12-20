package org.petero.droidfish;

import android.app.AlertDialog;
import android.app.Dialog;
import android.content.res.Configuration;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.petero.droidfish.gamelogic.LibraryReplay;
import org.petero.droidfish.gamelogic.Position;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;

/** A separate board with no move listener, controller, engine or clock. */
final class LibraryReplayDialog {
    private final DroidFish activity;
    private final LibraryReplay replay;
    private final ChessBoardPlay board;
    private final LinearLayout view;

    LibraryReplayDialog(DroidFish activity, LibraryReplay replay) {
        this.activity = activity;
        this.replay = replay;
        view = (LinearLayout) activity.getLayoutInflater().inflate(R.layout.library_replay, null);
        if (activity.getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE) {
            view.setOrientation(LinearLayout.HORIZONTAL);
            for (int i = 0; i < view.getChildCount(); i++)
                view.getChildAt(i).setLayoutParams(new LinearLayout.LayoutParams(0, MATCH_PARENT, 1));
        }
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
        TextView move = view.findViewById(R.id.replay_move);
        move.setText(replay.atStart() ? activity.getString(R.string.replay_initial) : replay.lastMove());
        String[] moves = replay.choices();
        String status = activity.getString(position.whiteMove ? R.string.whites_move : R.string.blacks_move);
        if (moves.length == 0) {
            if (replay.inVariation()) status = activity.getString(R.string.replay_branch_end);
            else if ("*".equals(replay.result())) status = activity.getString(R.string.replay_unfinished);
            else status = activity.getString(R.string.replay_result, replay.result());
        } else if (replay.inVariation()) {
            status = activity.getString(R.string.replay_branch, status);
        }
        ((TextView) view.findViewById(R.id.replay_status)).setText(status);
        ((TextView) view.findViewById(R.id.replay_comment)).setText(replay.comment());
        ((ScrollView) view.findViewById(R.id.replay_notes)).scrollTo(0, 0);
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

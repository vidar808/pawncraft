package org.petero.droidfish;

import android.app.AlertDialog;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.ListView;
import android.widget.MultiAutoCompleteTextView;
import android.widget.RadioButton;
import android.widget.TextView;
import android.widget.Spinner;

import java.util.Arrays;
import java.util.Collection;
import java.util.Set;

/** Keep filter and membership drafts separate from the active list until confirmed. */
final class LibraryOrganization {
    private final DroidFish board;
    private String collection, tag, result;

    LibraryOrganization(DroidFish board) {
        this.board = board;
    }

    void clear() { collection = tag = result = null; }

    boolean matches(LibraryStore.Entry entry, LibraryQuery query, boolean favorites) {
        return entry.matches(query, favorites, collection, tag, result);
    }

    String summary() {
        StringBuilder text = new StringBuilder();
        if (collection != null) text.append("▸ ").append(collection);
        if (tag != null) text.append("  #").append(tag);
        if (result != null) text.append("  ").append(result);
        return text.toString().trim();
    }

    private Spinner choice(View form, int id, int all, Collection<String> options, String selected) {
        Spinner spinner = form.findViewById(id);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(board, android.R.layout.simple_spinner_item);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        adapter.add(board.getString(all));
        int position = 0;
        for (String option : options) {
            adapter.add(option);
            if (option.equalsIgnoreCase(selected)) position = adapter.getCount() - 1;
        }
        spinner.setAdapter(adapter);
        spinner.setSelection(position);
        return spinner;
    }

    private String value(Spinner spinner) {
        return spinner.getSelectedItemPosition() == 0 ? null : (String) spinner.getSelectedItem();
    }

    void filters(LibraryStore.Index index, Runnable apply, Runnable reset) {
        View view = board.getLayoutInflater().inflate(R.layout.library_filters, null);
        Spinner collections = choice(view, R.id.filter_collection, R.string.library_any_collection,
                index.collections, collection);
        Spinner tags = choice(view, R.id.filter_tag, R.string.library_any_tag, index.tags, tag);
        Spinner results = choice(view, R.id.filter_result, R.string.library_any_result,
                Arrays.asList("1-0", "0-1", "1/2-1/2", "*"), result);
        new AlertDialog.Builder(board).setTitle(R.string.library_filters).setView(view)
                .setNegativeButton(R.string.cancel, null)
                .setNeutralButton(R.string.reset, (d, i) -> reset.run())
                .setPositiveButton(R.string.library_apply, (d, i) -> {
                    collection = value(collections);
                    tag = value(tags);
                    result = value(results);
                    apply.run();
                }).show();
    }

    interface Selection {
        void organize(long[] ids, LibraryGroups names, boolean remove);
        void export(long[] ids);
    }

    // Freeze the filtered list while selecting so a position never maps to a hidden game.
    void select(LibraryStore.Index index, ArrayAdapter<LibraryStore.Entry> matches,
                Selection action, Runnable cancel) {
        View view = board.getLayoutInflater().inflate(R.layout.library_selection, null);
        CheckBox all = view.findViewById(R.id.library_all);
        ListView list = view.findViewById(R.id.library_selection);
        ArrayAdapter<LibraryStore.Entry> rows = new ArrayAdapter<>(board, R.layout.library_choice);
        for (int i = 0; i < matches.getCount(); i++) rows.add(matches.getItem(i));
        list.setAdapter(rows);
        AlertDialog dialog = new AlertDialog.Builder(board).setTitle(R.string.library_select).setView(view)
                .setNegativeButton(R.string.cancel, (d, i) -> cancel.run())
                .setOnCancelListener(d -> cancel.run())
                .setPositiveButton(R.string.library_organize_selected, null)
                .setNeutralButton(R.string.library_export, (d, i) -> action.export(selectedIds(list)))
                .show();
        View edit = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        View export = dialog.getButton(AlertDialog.BUTTON_NEUTRAL);
        Runnable update = () -> {
            int count = list.getCheckedItemCount();
            dialog.setTitle(board.getString(R.string.library_selected, count, rows.getCount()));
            all.setChecked(count == rows.getCount());
            edit.setEnabled(count > 0);
            export.setEnabled(count > 0);
        };
        all.setOnClickListener(v -> {
            for (int i = 0; i < rows.getCount(); i++) list.setItemChecked(i, all.isChecked());
            update.run();
        });
        list.setOnItemClickListener((parent, row, position, id) -> update.run());
        edit.setOnClickListener(v -> {
            long[] ids = selectedIds(list);
            edit(index, LibraryGroups.EMPTY, ids.length, (groups, remove) -> {
                dialog.dismiss();
                action.organize(ids, groups, remove);
            });
        });
        update.run();
    }

    private static long[] selectedIds(ListView list) {
        long[] ids = new long[list.getCheckedItemCount()];
        int next = 0;
        for (int i = 0; i < list.getCount(); i++)
            if (list.isItemChecked(i)) ids[next++] = ((LibraryStore.Entry) list.getItemAtPosition(i)).id;
        return ids;
    }

    interface Save { void accept(LibraryGroups groups, boolean remove); }

    private MultiAutoCompleteTextView field(View form, int id, Set<String> options, String current) {
        MultiAutoCompleteTextView field = form.findViewById(id);
        ArrayAdapter<String> names = new ArrayAdapter<>(board, android.R.layout.simple_dropdown_item_1line);
        names.addAll(options);
        field.setTokenizer(new MultiAutoCompleteTextView.CommaTokenizer());
        field.setThreshold(1);
        field.setAdapter(names);
        field.setText(current, false);
        return field;
    }

    void edit(LibraryStore.Index index, LibraryGroups current, int selected, Save save) {
        View view = board.getLayoutInflater().inflate(R.layout.library_organize, null);
        MultiAutoCompleteTextView collections = field(view, R.id.library_collections,
                index.collections, current.collectionsText());
        MultiAutoCompleteTextView tags = field(view, R.id.library_tags, index.tags, current.tagsText());
        String title = board.getString(R.string.library_organize);
        if (selected > 0) {
            title = board.getString(R.string.library_batch_title, selected);
            view.findViewById(R.id.library_action).setVisibility(View.VISIBLE);
            ((TextView) view.findViewById(R.id.library_help)).setText(R.string.library_batch_hint);
        }
        TextView error = view.findViewById(R.id.library_names_error);
        RadioButton remove = view.findViewById(R.id.library_remove_names);
        AlertDialog dialog = new AlertDialog.Builder(board).setTitle(title).setView(view)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.library_save_names, null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            try {
                LibraryGroups groups = new LibraryGroups(collections.getText().toString(), tags.getText().toString());
                if (selected > 0 && groups.isEmpty()) {
                    error.setText(R.string.library_batch_empty);
                    error.setVisibility(View.VISIBLE);
                    return;
                }
                dialog.dismiss();
                save.accept(groups, remove.isChecked());
            } catch (LibraryGroups.Invalid e) {
                error.setText(R.string.library_names_invalid);
                error.setVisibility(View.VISIBLE);
            }
        });
    }
}

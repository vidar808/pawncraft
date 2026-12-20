package org.petero.droidfish;

import android.app.AlertDialog;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.MultiAutoCompleteTextView;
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

    boolean matches(LibraryStore.Entry entry, String key, boolean favorites) {
        return entry.matches(key, favorites, collection, tag, result);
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

    interface Save { void accept(LibraryGroups groups); }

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

    void edit(LibraryStore.Index index, LibraryGroups current, Save save) {
        View view = board.getLayoutInflater().inflate(R.layout.library_organize, null);
        MultiAutoCompleteTextView collections = field(view, R.id.library_collections,
                index.collections, current.collectionsText());
        MultiAutoCompleteTextView tags = field(view, R.id.library_tags, index.tags, current.tagsText());
        AlertDialog dialog = new AlertDialog.Builder(board).setTitle(R.string.library_organize).setView(view)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.library_save_names, null).show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            try {
                LibraryGroups groups = new LibraryGroups(collections.getText().toString(), tags.getText().toString());
                dialog.dismiss();
                save.accept(groups);
            } catch (LibraryGroups.Invalid e) {
                view.findViewById(R.id.library_names_error).setVisibility(View.VISIBLE);
            }
        });
    }
}

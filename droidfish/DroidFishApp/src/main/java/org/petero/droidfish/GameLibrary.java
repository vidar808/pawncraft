package org.petero.droidfish;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.database.sqlite.SQLiteException;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import org.petero.droidfish.gamelogic.LibraryPgn;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.Locale;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

final class GameLibrary {
    static final int IMPORT = 17, EXPORT = 18;
    private static final String EXPORT_ID = "libraryExport";
    static final Executor worker = Executors.newSingleThreadExecutor();
    private final DroidFish board;
    private final File file;
    private long exportId;
    private String search = "";
    private boolean favorites;

    GameLibrary(DroidFish board, Bundle state) {
        this(board, new File(board.getNoBackupFilesDir(), "game-library.db"));
        if (state != null) exportId = state.getLong(EXPORT_ID);
    }

    GameLibrary(DroidFish board, File file) {
        this.board = board;
        this.file = file;
    }

    void saveState(Bundle state) {
        state.putLong(EXPORT_ID, exportId);
    }

    interface Work { Runnable run(LibraryStore store) throws IOException; }

    private void submit(int error, Work work) {
        worker.execute(() -> {
            Runnable done;
            try (LibraryStore store = new LibraryStore(board.getApplicationContext(), file)) {
                done = work.run(store);
            } catch (LibraryStore.Full e) {
                done = failure(R.string.library_full);
            } catch (LibraryStore.TooLarge e) {
                done = failure(R.string.library_large);
            } catch (StorageImport.ExistingDocument e) {
                done = failure(R.string.pgn_existing_document);
            } catch (SQLiteException e) {
                done = failure(R.string.library_unavailable);
            } catch (IOException | SecurityException | IllegalArgumentException e) {
                done = failure(error);
            }
            Runnable action = done;
            board.runOnUiThread(() -> {
                if (!board.isDestroyed() && !board.isFinishing()) action.run();
            });
        });
    }

    private Runnable failure(int message) {
        return () -> new AlertDialog.Builder(board).setTitle(R.string.game_library)
                .setMessage(message).setPositiveButton(android.R.string.ok, null).show();
    }

    void show() {
        submit(R.string.library_unavailable, store -> {
            LibraryStore.Index index = store.index();
            return () -> showList(index);
        });
    }

    private Runnable added(int count) {
        return () -> {
            DroidFishApp.toast(count == 0 ? board.getString(R.string.library_duplicate)
                    : board.getString(R.string.library_added, count), Toast.LENGTH_SHORT);
            favorites = false;
            search = "";
            show();
        };
    }

    private void showList(LibraryStore.Index index) {
        View view = board.getLayoutInflater().inflate(R.layout.game_library, null);
        TextView usage = view.findViewById(R.id.library_usage);
        usage.setText(board.getString(R.string.library_usage, index.entries.size(),
                LibraryStore.MAX_GAMES, (index.bytes + 1023) / 1024, LibraryStore.MAX_BYTES >> 20));
        EditText query = view.findViewById(R.id.library_search);
        CheckBox stars = view.findViewById(R.id.library_favorites);
        query.setText(search);
        stars.setChecked(favorites);
        ListView list = view.findViewById(R.id.library_games);
        TextView empty = view.findViewById(R.id.library_empty);
        empty.setText(index.entries.isEmpty() ? R.string.library_empty : R.string.library_no_matches);
        list.setEmptyView(empty);
        ArrayAdapter<LibraryStore.Entry> items = new ArrayAdapter<>(board, android.R.layout.simple_list_item_1);
        list.setAdapter(items);
        Runnable filter = () -> {
            favorites = stars.isChecked();
            search = query.getText().toString();
            String key = search.trim().toLowerCase(Locale.ROOT);
            items.setNotifyOnChange(false);
            items.clear();
            for (LibraryStore.Entry entry : index.entries)
                if ((!favorites || entry.favorite) && entry.label.toLowerCase(Locale.ROOT).contains(key))
                    items.add(entry);
            items.notifyDataSetChanged();
        };
        stars.setOnCheckedChangeListener((v, checked) -> filter.run());
        query.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable s) { filter.run(); }
        });
        filter.run();
        AlertDialog dialog = new AlertDialog.Builder(board).setTitle(R.string.game_library)
                .setView(view).setNegativeButton(R.string.cancel, null)
                .setNeutralButton(R.string.library_import, (d, i) -> pick(0))
                .setPositiveButton(R.string.library_save, (d, i) -> {
                    String pgn = board.ctrl.libraryPgn();
                    submit(R.string.library_invalid, store -> added(store.add(pgn)));
                }).show();
        list.setOnItemClickListener((parent, row, position, id) -> {
            LibraryStore.Entry entry = items.getItem(position);
            dialog.dismiss();
            submit(R.string.library_unavailable, store -> {
                String text = store.read(entry.id);
                byte[] snapshot = new LibraryPgn(text).snapshot();
                return () -> preview(entry, text, snapshot);
            });
        });
    }

    private void preview(LibraryStore.Entry entry, String text, byte[] snapshot) {
        View view = board.getLayoutInflater().inflate(R.layout.library_preview, null);
        TextView pgn = view.findViewById(R.id.library_pgn);
        pgn.setText(text.length() <= 4096 ? text : text.substring(0, 4096) + "…");
        CheckBox star = view.findViewById(R.id.library_star);
        star.setChecked(entry.favorite);
        star.setOnCheckedChangeListener((v, checked) -> submit(R.string.library_unavailable, store -> {
            store.favorite(entry.id, checked);
            return () -> {};
        }));
        AlertDialog dialog = new AlertDialog.Builder(board).setTitle(entry.label).setView(view)
                .setNeutralButton(R.string.library_export, (d, i) -> pick(entry.id))
                .setPositiveButton(R.string.library_open, (d, i) -> board.history.openLibraryGame(snapshot))
                .setNegativeButton(R.string.cancel, (d, i) -> show())
                .setOnCancelListener(d -> show()).show();
        view.findViewById(R.id.library_delete).setOnClickListener(v ->
                new AlertDialog.Builder(board).setTitle(R.string.library_delete)
                        .setMessage(board.getString(R.string.library_question, entry.label))
                        .setNegativeButton(R.string.cancel, null)
                        .setPositiveButton(R.string.delete, (d, i) -> {
                            dialog.dismiss();
                            submit(R.string.library_unavailable, store -> {
                                store.delete(entry.id);
                                return this::show;
                            });
                        }).show());
    }

    private void pick(long id) {
        exportId = id;
        Intent intent = new Intent(id == 0 ? Intent.ACTION_OPEN_DOCUMENT : Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE);
        if (id == 0) intent.setType("*/*");
        else intent.setType("application/x-chess-pgn").putExtra(Intent.EXTRA_TITLE, "game-" + id + ".pgn");
        try {
            board.startActivityForResult(intent, id == 0 ? IMPORT : EXPORT);
        } catch (ActivityNotFoundException | SecurityException e) {
            exportId = 0;
            DroidFishApp.toast(R.string.no_file_picker, Toast.LENGTH_LONG);
        }
    }

    void result(int request, int result, Intent data) {
        long id = exportId;
        exportId = 0;
        if (result != Activity.RESULT_OK) {
            show();
            return;
        }
        Uri uri = data == null ? null : data.getData();
        submit(request == IMPORT ? R.string.library_invalid : R.string.pgn_export_recovery, store -> {
            if (uri == null || !"content".equals(uri.getScheme())) throw new IOException("Missing URI");
            if (request == IMPORT) {
                try (InputStream input = board.getContentResolver().openInputStream(uri)) {
                    return added(store.importFile(input));
                }
            }
            StorageImport.writeText(board, uri, store.read(id));
            return () -> DroidFishApp.toast(R.string.game_exported, Toast.LENGTH_SHORT);
        });
    }
}

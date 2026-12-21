package org.petero.droidfish;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Rect;
import android.database.sqlite.SQLiteException;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.view.OneShotPreDrawListener;
import androidx.core.view.ViewCompat;

import org.petero.droidfish.gamelogic.LibraryPgn;
import org.petero.droidfish.gamelogic.LibraryReplay;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Locale;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

final class GameLibrary {
    static final int IMPORT = 17, EXPORT = 18, BACKUP = 19, RESTORE = 20;
    private static final String EXPORT_IDS = "libraryExportIds";
    static final Executor worker = Executors.newSingleThreadExecutor();
    private final DroidFish board;
    private final File file;
    private final LibraryOrganization organization;
    private long[] exportIds;
    private String search = "";
    private boolean favorites;

    GameLibrary(DroidFish board, Bundle state) {
        this(board, new File(board.getNoBackupFilesDir(), "game-library.db"));
        if (state != null) {
            exportIds = state.getLongArray(EXPORT_IDS);
            // A picker started before upgrade stored only the single game ID.
            long legacy = state.getLong("libraryExport");
            if (exportIds == null && legacy > 0) exportIds = new long[]{legacy};
        }
    }

    GameLibrary(DroidFish board, File file) {
        this.board = board;
        organization = new LibraryOrganization(board);
        this.file = file;
    }

    void saveState(Bundle state) {
        state.putLongArray(EXPORT_IDS, exportIds);
    }

    interface Work { Runnable run(LibraryStore store) throws IOException; }

    private void submit(int error, Work work) {
        submit(error, null, work);
    }

    private void submit(int error, AlertDialog loading, Work work) {
        worker.execute(() -> {
            Runnable done;
            try (LibraryStore store = new LibraryStore(board.getApplicationContext(), file)) {
                done = work.run(store);
            } catch (LibraryGroups.Invalid e) {
                done = failure(error == R.string.library_restore_failed
                        ? R.string.library_names_conflict : error);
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
                if (board.isDestroyed() || board.isFinishing()) return;
                if (loading != null) {
                    if (!loading.isShowing()) return;
                    loading.dismiss();
                }
                action.run();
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
            clearFilters();
            show();
        };
    }

    private void clearFilters() {
        favorites = false;
        search = "";
        organization.clear();
    }

    private void showList(LibraryStore.Index index) {
        View view = board.getLayoutInflater().inflate(R.layout.game_library, null);
        // Keep search and Cancel accessible while controls and games share one scroll range.
        // A separate empty view would hide the actions when the last match disappears.
        ListView list = view.findViewById(R.id.library_games);
        View actions = board.getLayoutInflater().inflate(R.layout.library_actions, list, false);
        list.addHeaderView(actions);
        list.setItemsCanFocus(true);
        boolean emptyLibrary = index.entries.isEmpty();
        actions.findViewById(R.id.library_tools).setVisibility(emptyLibrary ? View.GONE : View.VISIBLE);
        actions.findViewById(R.id.library_import).setVisibility(emptyLibrary ? View.VISIBLE : View.GONE);
        String usage = board.getString(R.string.library_usage, index.entries.size(),
                LibraryStore.MAX_GAMES, (index.bytes + 1023) / 1024, LibraryStore.MAX_BYTES >> 20);
        if (index.entries.size() >= LibraryStore.MAX_GAMES || index.bytes >= LibraryStore.MAX_BYTES) {
            TextView warning = actions.findViewById(R.id.library_capacity);
            warning.setText(board.getString(R.string.library_capacity, usage));
            warning.setVisibility(View.VISIBLE);
        }
        LibrarySearch query = view.findViewById(R.id.library_search);
        CheckBox stars = view.findViewById(R.id.library_favorites);
        query.setText(search);
        stars.setChecked(favorites);
        TextView empty = actions.findViewById(R.id.library_empty);
        empty.setText(emptyLibrary ? R.string.library_empty : R.string.library_no_matches);
        ArrayAdapter<LibraryStore.Entry> items = new ArrayAdapter<>(board, android.R.layout.simple_list_item_1);
        list.setAdapter(items);
        TextView active = actions.findViewById(R.id.library_active);
        View select = actions.findViewById(R.id.library_select);
        View stats = actions.findViewById(R.id.library_stats);
        stats.setOnClickListener(v -> statistics(items));
        Runnable filter = () -> {
            favorites = stars.isChecked();
            search = query.getText().toString();
            String key = search.trim().toLowerCase(Locale.ROOT);
            // A shorter result list would recenter the window during a tap.
            // Keep the space already on screen, still bounded by the available
            // height when the keyboard opens or the display changes.
            view.setMinimumHeight(view.getHeight());
            items.setNotifyOnChange(false);
            items.clear();
            for (LibraryStore.Entry entry : index.entries)
                if (organization.matches(entry, key, favorites))
                    items.add(entry);
            items.notifyDataSetChanged();
            empty.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
            select.setEnabled(!items.isEmpty());
            stats.setEnabled(!items.isEmpty());
            String summary = organization.summary();
            active.setVisibility(summary.isEmpty() ? View.GONE : View.VISIBLE);
            active.setText(board.getString(R.string.library_matches, items.getCount(), summary));
        };
        actions.findViewById(R.id.library_filters).setOnClickListener(v -> organization.filters(index, filter, () -> {
            clearFilters();
            query.setText("");
            stars.setChecked(false);
            filter.run();
        }));
        stars.setOnCheckedChangeListener((v, checked) -> filter.run());
        query.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable s) { filter.run(); }
        });
        filter.run();
        ViewCompat.setAccessibilityPaneTitle(view, board.getString(R.string.game_library));
        ViewCompat.setAccessibilityHeading(view.findViewById(R.id.library_title), true);
        // Share the title row with search on wide, short displays to leave room for games.
        Configuration config = board.getResources().getConfiguration();
        boolean wide = config.orientation == Configuration.ORIENTATION_LANDSCAPE && config.screenWidthDp >= 540;
        if (wide) {
            LinearLayout header = view.findViewById(R.id.library_header);
            header.setOrientation(LinearLayout.HORIZONTAL);
            for (int i = 0; i < header.getChildCount(); i++)
                header.getChildAt(i).setLayoutParams(new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        }
        AlertDialog dialog = new AlertDialog.Builder(board).setView(view)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.library_save, (d, i) -> {
                    String pgn = board.ctrl.libraryPgn();
                    submit(R.string.library_invalid, store -> added(store.add(pgn)));
                }).show();
        if (wide) dialog.getWindow().setLayout(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        tabOrder(dialog, query, stars, actions, list, items);
        view.findViewById(R.id.library_files).setOnClickListener(v -> files(dialog, emptyLibrary, usage));
        actions.findViewById(R.id.library_import).setOnClickListener(v -> {
            dialog.dismiss();
            pick(IMPORT);
        });
        select.setOnClickListener(v -> {
            dialog.dismiss();
            organization.select(index, items, new LibraryOrganization.Selection() {
                @Override public void organize(long[] ids, LibraryGroups names, boolean remove) {
                    submit(R.string.library_unavailable, store -> {
                        int count;
                        try {
                            count = store.organizeSelected(ids, names, remove);
                        } catch (LibraryGroups.Invalid limit) {
                            return failure(R.string.library_batch_limit);
                        }
                        return () -> {
                            DroidFishApp.toast(count == 0 ? board.getString(R.string.library_no_changes)
                                    : board.getString(R.string.library_changed, count), Toast.LENGTH_SHORT);
                            show();
                        };
                    });
                }

                @Override public void export(long[] ids) { pick(EXPORT, ids); }
            }, this::show);
        });
        if (index.undoCount > 0) {
            TextView undo = actions.findViewById(R.id.library_undo);
            undo.setVisibility(View.VISIBLE);
            undo.setText(board.getString(R.string.library_undo, index.undoCount));
            undo.setOnClickListener(v -> new AlertDialog.Builder(board).setTitle(undo.getText())
                    .setMessage(board.getString(R.string.library_undo_confirm, index.undoCount))
                    .setNegativeButton(R.string.cancel, null)
                    .setPositiveButton(R.string.library_undo_action, (d, i) -> {
                        dialog.dismiss();
                        submit(R.string.library_undo_failed, store -> {
                            store.undo(index.undoToken);
                            return this::show;
                        });
                    }).show());
        }
        list.setOnItemClickListener((parent, row, position, id) -> {
            LibraryStore.Entry entry = (LibraryStore.Entry) parent.getItemAtPosition(position);
            if (entry == null) return; // The action header has no game.
            dialog.dismiss();
            submit(R.string.library_unavailable, store -> {
                String text = store.read(entry.id);
                byte[] snapshot = new LibraryPgn(text).snapshot();
                return () -> preview(index, entry, text, snapshot);
            });
        });
    }

    private void files(AlertDialog library, boolean emptyLibrary, String usage) {
        View view = board.getLayoutInflater().inflate(R.layout.library_files, null);
        AlertDialog menu = new AlertDialog.Builder(board).setTitle(R.string.library_files)
                .setView(view).setNegativeButton(R.string.cancel, null).show();
        view.findViewById(R.id.library_import_file).setOnClickListener(v -> {
            menu.dismiss();
            library.dismiss();
            pick(IMPORT);
        });
        View backup = view.findViewById(R.id.library_backup);
        backup.setEnabled(!emptyLibrary);
        backup.setOnClickListener(v -> {
            menu.dismiss();
            new AlertDialog.Builder(board).setTitle(R.string.library_backup)
                    .setMessage(R.string.library_backup_explain)
                    .setNegativeButton(R.string.cancel, null)
                    .setPositiveButton(R.string.library_backup, (d, i) -> {
                        library.dismiss();
                        pick(BACKUP);
                    }).show();
        });
        view.findViewById(R.id.library_restore).setOnClickListener(v -> {
            menu.dismiss();
            library.dismiss();
            pick(RESTORE);
        });
        TextView storage = view.findViewById(R.id.library_storage);
        TextView details = view.findViewById(R.id.library_usage);
        details.setText(usage);
        storage.setOnClickListener(v -> {
            boolean expand = details.getVisibility() != View.VISIBLE;
            details.setVisibility(expand ? View.VISIBLE : View.GONE);
            storage.setText(expand ? R.string.library_hide_storage : R.string.library_storage);
            if (expand) OneShotPreDrawListener.add(details, () -> details.requestRectangleOnScreen(
                    new Rect(0, 0, details.getWidth(), details.getHeight())));
        });
    }

    // Tab moves between controls. Arrow keys navigate games inside the list.
    // ListView otherwise consumes Tab and skips the actions in the header.
    private static void tabOrder(AlertDialog dialog, LibrarySearch search, View stars, View actions,
                                 ListView list, ArrayAdapter<LibraryStore.Entry> games) {
        View.OnKeyListener navigate = (focus, key, event) -> {
            if (key != KeyEvent.KEYCODE_TAB ||
                    !(event.hasNoModifiers() || event.hasModifiers(KeyEvent.META_SHIFT_ON)))
                return false;
            if (event.getAction() != KeyEvent.ACTION_DOWN) return true;
            ArrayList<View> order = new ArrayList<>();
            order.add(dialog.findViewById(R.id.library_files));
            order.add(search);
            order.add(stars);
            int firstAction = order.size();
            actions.addFocusables(order, View.FOCUS_FORWARD, View.FOCUSABLES_ALL);
            int firstAfterActions = order.size();
            if (!games.isEmpty()) order.add(list);
            order.add(dialog.getButton(AlertDialog.BUTTON_NEGATIVE));
            order.add(dialog.getButton(AlertDialog.BUTTON_POSITIVE));
            int i = order.indexOf(focus);
            if (i < 0) i = event.isShiftPressed() ? 0 : -1;
            int step = event.isShiftPressed() ? -1 : 1;
            do {
                i = (i + step + order.size()) % order.size();
            } while (!order.get(i).isEnabled());
            View next = order.get(i);
            boolean header = i >= firstAction && i < firstAfterActions;
            if (next == list || (header && (list.isFocused() || !actions.isShown()))) {
                // ListView restores focus to its selected row during layout. Select the
                // right row first, then focus the list or the specific header button.
                list.setSelection(header ? 0 : list.getHeaderViewsCount());
                OneShotPreDrawListener.add(list, next::requestFocus);
                return true;
            }
            // A tap in Search leaves the window in touch mode. Pre-IME Tab runs
            // before Android normally exits it, so buttons still reject ordinary focus.
            return next.isInTouchMode() ? next.requestFocusFromTouch() : next.requestFocus();
        };
        search.tabListener = navigate;
        dialog.setOnKeyListener((d, key, event) -> navigate.onKey(dialog.getCurrentFocus(), key, event));
    }

    private void statistics(ArrayAdapter<LibraryStore.Entry> items) {
        // Keep the filtered order and lightweight labels, never a collection of PGNs.
        ArrayList<LibraryStore.Entry> entries = new ArrayList<>(items.getCount());
        for (int i = 0; i < items.getCount(); i++) entries.add(items.getItem(i));
        AtomicBoolean canceled = new AtomicBoolean();
        AlertDialog loading = new AlertDialog.Builder(board).setTitle(R.string.stats_title)
                .setMessage(R.string.stats_loading)
                .setNegativeButton(R.string.cancel, (d, i) -> canceled.set(true))
                .setOnCancelListener(d -> canceled.set(true)).show();
        submit(R.string.stats_error, loading, store -> {
            LibraryStats report = new LibraryStats();
            for (LibraryStore.Entry entry : entries) {
                if (canceled.get()) return () -> {};
                LibraryPgn game = new LibraryPgn(store.read(entry.id));
                report.add(game.white(), game.black(), game.openingGroup(), game.result());
            }
            return () -> new LibraryStatsDialog(board, report, entries, this::review).show();
        });
    }

    private void review(LibraryStore.Entry entry) {
        AlertDialog loading = new AlertDialog.Builder(board).setMessage(R.string.stats_reading)
                .setNegativeButton(R.string.cancel, null).show();
        submit(R.string.stats_missing, loading, store -> {
            String pgn = store.read(entry.id);
            try {
                LibraryReplay replay = LibraryPgn.replay(pgn);
                return () -> showReview(pgn, replay);
            } catch (IOException invalid) {
                // A readable PGN must remain available even if it can no longer be parsed.
                return () -> showReview(pgn, null);
            }
        });
    }

    private void showReview(String pgn, LibraryReplay replay) {
        AlertDialog.Builder builder = new AlertDialog.Builder(board).setTitle(R.string.stats_review)
                .setMessage(pgn).setPositiveButton(android.R.string.ok, null);
        if (replay == null) {
            builder.show();
            return;
        }
        AlertDialog review = builder.setNeutralButton(R.string.replay_title, null).show();
        // Keep the PGN and its scroll position underneath the replay.
        review.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(
                v -> new LibraryReplayDialog(board, replay).show());
    }

    private void preview(LibraryStore.Index index, LibraryStore.Entry entry, String text, byte[] snapshot) {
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
                .setNeutralButton(R.string.library_export, (d, i) -> pick(EXPORT, entry.id))
                .setPositiveButton(R.string.library_open, (d, i) -> board.history.openLibraryGame(snapshot))
                .setNegativeButton(R.string.cancel, (d, i) -> show())
                .setOnCancelListener(d -> show()).show();
        view.findViewById(R.id.library_organize).setOnClickListener(v ->
                organization.edit(index, entry.groups, 0, (groups, remove) -> {
                    dialog.dismiss();
                    submit(R.string.library_unavailable, store -> {
                        store.organize(entry.id, groups);
                        return this::show;
                    });
                }));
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

    private void pick(int request, long... ids) {
        exportIds = ids;
        boolean create = request == EXPORT || request == BACKUP;
        Intent intent = new Intent(create ? Intent.ACTION_CREATE_DOCUMENT : Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE);
        if (request == BACKUP)
            intent.setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE, "Pawncraft.pcgames");
        else if (request == EXPORT)
            intent.setType("application/x-chess-pgn").putExtra(Intent.EXTRA_TITLE,
                    ids.length == 1 ? "game-" + ids[0] + ".pgn" : "selected-games.pgn");
        else
            intent.setType("*/*");
        try {
            board.startActivityForResult(intent, request);
        } catch (ActivityNotFoundException | SecurityException e) {
            exportIds = null;
            DroidFishApp.toast(R.string.no_file_picker, Toast.LENGTH_LONG);
        }
    }

    void result(int request, int result, Intent data) {
        long[] ids = exportIds;
        exportIds = null;
        if (result != Activity.RESULT_OK) {
            show();
            return;
        }
        Uri uri = data == null ? null : data.getData();
        if (request == BACKUP) {
            submit(R.string.library_backup_failed, store -> {
                StorageImport.writeDocument(board, uri, out -> LibraryBackup.write(store, out));
                return () -> DroidFishApp.toast(R.string.library_backed_up, Toast.LENGTH_LONG);
            });
            return;
        }
        if (request == RESTORE) {
            if (uri == null || !"content".equals(uri.getScheme())) {
                failure(R.string.library_restore_failed).run();
                return;
            }
            new AlertDialog.Builder(board).setTitle(R.string.library_restore)
                    .setMessage(R.string.library_restore_explain)
                    .setNegativeButton(R.string.cancel, (d, i) -> show())
                    .setOnCancelListener(d -> show())
                    .setPositiveButton(R.string.library_merge, (d, i) -> restore(uri)).show();
            return;
        }
        submit(request == IMPORT ? R.string.library_invalid : R.string.pgn_export_recovery, store -> {
            if (uri == null || !"content".equals(uri.getScheme())) throw new IOException("Missing URI");
            if (request == IMPORT) {
                try (InputStream input = board.getContentResolver().openInputStream(uri)) {
                    return added(store.importFile(input));
                }
            }
            if (ids == null || ids.length == 0) throw new IOException("Missing selection");
            StorageImport.writeDocument(board, uri, out -> store.exportPgn(ids, out));
            return () -> DroidFishApp.toast(ids.length == 1 ? board.getString(R.string.game_exported)
                    : board.getString(R.string.library_export_count, ids.length), Toast.LENGTH_SHORT);
        });
    }

    private void restore(Uri uri) {
        submit(R.string.library_restore_failed, store -> {
            LibraryStore.Summary result = store.restore(() -> board.getContentResolver().openInputStream(uri));
            return () -> {
                clearFilters();
                DroidFishApp.toast(board.getString(R.string.library_restored, result.added, result.starred),
                        Toast.LENGTH_LONG);
                show();
            };
        });
    }
}

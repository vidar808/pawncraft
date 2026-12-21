package org.petero.droidfish;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.text.InputType;
import android.util.AtomicFile;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.Toast;

import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.concurrent.TimeUnit;

/** Optional Play services. Never infer eligibility from old credentials or restored settings. */
public enum OnlineAccess {
    OPENINGS(1, R.string.online_openings, R.string.online_openings_details),
    SERVERS(2, R.string.online_servers, R.string.online_servers_details);

    private final int bit, title, details;
    private static final int ALL = OPENINGS.bit | SERVERS.bit;
    private static final int RECORD_MAGIC = 0x50434131;
    // Positive values are permissions. A negative value is the next eligibility check time.
    private static volatile long state;

    OnlineAccess(int bit, int title, int details) {
        this.bit = bit;
        this.title = title;
        this.details = details;
    }

    public static boolean applies() {
        return BuildConfig.BUILD_TYPE.equals("play");
    }

    private static AtomicFile record(Context context) {
        return new AtomicFile(new File(context.getNoBackupFilesDir(), "online-access"));
    }

    static long decode(byte[] data) {
        if (data.length != 12)
            return 0;
        ByteBuffer bytes = ByteBuffer.wrap(data);
        if (bytes.getInt() != RECORD_MAGIC)
            return 0;
        long value = bytes.getLong();
        return value != Long.MIN_VALUE && value <= ALL ? value : 0;
    }

    static void load(Context context) {
        if (!applies())
            return;
        try {
            state = decode(record(context).readFully());
        } catch (IOException e) {
            state = 0;
        }
    }

    private static boolean save(Activity activity, long value) {
        AtomicFile file = record(activity);
        FileOutputStream out = null;
        try {
            out = file.startWrite();
            DataOutputStream data = new DataOutputStream(out);
            data.writeInt(RECORD_MAGIC);
            data.writeLong(value);
            data.flush();
            file.finishWrite(out);
            out = null;
            if (decode(file.readFully()) == value) {
                state = value;
                return true;
            }
        } catch (IOException ex) {
            if (out != null)
                file.failWrite(out);
        }
        Toast.makeText(activity, R.string.online_save_failed, Toast.LENGTH_LONG).show();
        return false;
    }

    boolean granted(long value) {
        return value > 0 && value <= ALL && (value & bit) != 0;
    }

    public boolean allowed() {
        return !applies() || granted(state);
    }

    public static boolean hasPermission() {
        return applies() && state > 0;
    }

    public static boolean turnOff(Activity activity) {
        return hasPermission() && save(activity, 0);
    }

    static int parseAge(String text) {
        if (text.isEmpty() || text.length() > 3)
            return -1;
        int age = 0;
        for (int i = 0; i < text.length(); i++) {
            int digit = Character.digit(text.charAt(i), 10);
            if (digit < 0)
                return -1;
            age = age * 10 + digit;
        }
        return age <= 120 ? age : -1;
    }

    static boolean adult(int age) {
        return age >= 18 && age <= 120;
    }

    static boolean restricted(long value, long now) {
        return value < 0 && -value > now;
    }

    /** Called only from a deliberate request, never on launch or automatic reconnect. */
    public void request(Activity activity, Runnable action) {
        if (allowed()) {
            action.run();
        } else if (hasPermission()) {
            explain(activity, action);
        } else if (restricted(state, System.currentTimeMillis())) {
            offline(activity);
        } else {
            askAge(activity, action);
        }
    }

    private void askAge(Activity activity, Runnable action) {
        EditText input = new EditText(activity);
        input.setHint(R.string.online_age);
        input.setInputType(InputType.TYPE_CLASS_NUMBER);
        input.setSaveEnabled(false);
        if (android.os.Build.VERSION.SDK_INT >= 26)
            input.setImportantForAutofill(android.view.View.IMPORTANT_FOR_AUTOFILL_NO);
        int inset = Math.round(22 * activity.getResources().getDisplayMetrics().density);
        android.widget.FrameLayout field = new android.widget.FrameLayout(activity);
        field.setPadding(inset, 0, inset, 0);
        field.addView(input);
        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(R.string.online_age_title)
                .setMessage(R.string.online_age_details)
                .setView(field)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.online_continue, null).create();
        dialog.setOnShowListener(d -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    int age = parseAge(input.getText().toString());
                    if (age < 0) {
                        input.setError(activity.getString(R.string.online_age_error));
                        return;
                    }
                    dialog.dismiss();
                    if (!adult(age)) {
                        state = -(System.currentTimeMillis() + TimeUnit.DAYS.toMillis(365));
                        save(activity, state);
                        offline(activity);
                    } else {
                        explain(activity, action);
                    }
                }));
        dialog.setOnDismissListener(d -> input.getText().clear());
        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        dialog.show();
    }

    private static void offline(Activity activity) {
        new AlertDialog.Builder(activity).setMessage(R.string.online_offline)
                .setPositiveButton(android.R.string.ok, null).show();
    }

    private void explain(Activity activity, Runnable action) {
        new AlertDialog.Builder(activity).setTitle(title).setMessage(details)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.online_enable, (d, which) -> {
                    if (!restricted(state, System.currentTimeMillis())
                            && save(activity, Math.max(0, state) | bit))
                        action.run();
                }).show();
    }
}

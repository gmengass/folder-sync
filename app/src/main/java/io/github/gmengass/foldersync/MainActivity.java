package io.github.gmengass.foldersync;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.text.format.DateUtils;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

public final class MainActivity extends Activity {
    private static final int PICK_FOLDER = 1;
    private static final int ASK_NOTIFICATIONS = 2;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private LinearLayout page;
    private TextView status;
    private boolean shownRunning;
    private int shownFinished;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        page = Ui.page(this);
    }

    @Override
    protected void onResume() {
        super.onResume();
        build();
        tick();
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacksAndMessages(null);
    }

    /** Follows a running sync twice a second while the screen is visible. */
    private void tick() {
        if (SyncService.running != shownRunning || SyncService.finished != shownFinished) build();
        if (shownRunning) status.setText(SyncService.status);
        handler.postDelayed(this::tick, 500);
    }

    private void build() {
        page.removeAllViews();
        shownRunning = SyncService.running;
        shownFinished = SyncService.finished;
        boolean ready = Config.isSetUp(this);
        List<Folder> folders = Config.folders(this);

        LinearLayout top = Ui.card(this, page);
        Ui.title(this, top, !ready ? "Connect your server" : shownRunning ? "Syncing" : "Ready");
        status = Ui.body(this, top, shownRunning ? SyncService.status
                : !ready ? "Add your Immich address and API key to get started."
                : folders.isEmpty() ? "Add a folder to upload." : Config.url(this), 4);
        if (shownRunning) {
            Ui.button(this, top, "Stop", v -> SyncService.stop());
        } else if (ready && !folders.isEmpty()) {
            Ui.button(this, top, "Sync now", v -> syncNow());
        }
        Button server = Ui.button(this, top, ready ? "Server settings" : "Set up server",
                v -> startActivity(new Intent(this, SettingsActivity.class)));
        server.setEnabled(!shownRunning);

        if (!ready && folders.isEmpty()) return;
        for (Folder f : folders) {
            LinearLayout card = Ui.card(this, page);
            Ui.title(this, card, f.name);
            Ui.body(this, card, (f.subfolders ? "Including subfolders" : "This folder only") + "\n"
                    + (f.lastRun == 0 ? "Not synced yet"
                    : ago(f.lastRun) + ": " + f.lastResult), 4);
            if (!shownRunning) card.setOnClickListener(v -> edit(f));
        }
        Ui.button(this, page, "Add folder", v -> pickFolder()).setEnabled(!shownRunning);
        if (!folders.isEmpty()) Ui.body(this, page, "Tap a folder to change or remove it.", 8);
    }

    private static CharSequence ago(long time) {
        long now = System.currentTimeMillis();
        return now - time < DateUtils.MINUTE_IN_MILLIS ? "Just now"
                : DateUtils.getRelativeTimeSpanString(time, now, DateUtils.MINUTE_IN_MILLIS);
    }

    private void syncNow() {
        ConnectivityManager cm = getSystemService(ConnectivityManager.class);
        NetworkCapabilities n = cm.getNetworkCapabilities(cm.getActiveNetwork());
        if (n == null) {
            Toast.makeText(this, "No network connection", Toast.LENGTH_LONG).show();
        } else if (n.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                || n.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) {
            startSync();
        } else {
            new AlertDialog.Builder(this).setTitle("You're not on Wi-Fi")
                    .setMessage("Uploading may use a lot of mobile data.")
                    .setPositiveButton("Sync anyway", (d, w) -> startSync())
                    .setNegativeButton("Cancel", null).show();
        }
    }

    private void startSync() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            // Syncing works without it. Android stops asking by itself after two refusals.
            requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS}, ASK_NOTIFICATIONS);
        }
        SyncService.start(this);
    }

    private void pickFolder() {
        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                .putExtra(DocumentsContract.EXTRA_INITIAL_URI, DocumentsContract.buildDocumentUri(
                        "com.android.externalstorage.documents", "primary:DCIM"));
        try {
            startActivityForResult(pick, PICK_FOLDER);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "This phone has no folder picker", Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != PICK_FOLDER || result != RESULT_OK || data == null || data.getData() == null) return;
        Uri tree = data.getData();
        // Read access only, kept after a restart.
        getContentResolver().takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        Folder folder = new Folder(tree, nameOf(tree));
        if (Config.addFolder(this, folder)) edit(folder);
        else Toast.makeText(this, "That folder is already in the list", Toast.LENGTH_LONG).show();
    }

    private String nameOf(Uri tree) {
        String id = DocumentsContract.getTreeDocumentId(tree);
        try (Cursor c = getContentResolver().query(DocumentsContract.buildDocumentUriUsingTree(tree, id),
                new String[] {DocumentsContract.Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst() && c.getString(0) != null) return c.getString(0);
        } catch (RuntimeException e) {
            // fall back to the id below
        }
        return id;
    }

    private void edit(Folder folder) {
        LinearLayout box = new LinearLayout(this);
        int p = Ui.dp(this, 20);
        box.setPadding(p, p / 2, p, 0);
        CheckBox subfolders = new CheckBox(this);
        subfolders.setText("Include subfolders");
        subfolders.setChecked(folder.subfolders);
        box.addView(subfolders);
        new AlertDialog.Builder(this).setTitle(folder.name).setView(box)
                .setPositiveButton("Save", (d, w) -> {
                    Config.editFolder(this, folder.tree, f -> f.subfolders = subfolders.isChecked());
                    build();
                })
                .setNegativeButton("Cancel", null)
                .setNeutralButton("Remove", (d, w) -> remove(folder)).show();
    }

    /** Takes the folder off the list. Nothing is deleted from the phone or the server. */
    private void remove(Folder folder) {
        Config.removeFolder(this, folder.tree);
        HistoryDb.get(this).forget(folder.tree);
        try {
            getContentResolver().releasePersistableUriPermission(
                    folder.tree, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (SecurityException e) {
            // Android had already removed the access
        }
        build();
    }
}

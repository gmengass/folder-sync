package io.github.gmengass.foldersync;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.BufferedWriter;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import io.github.gmengass.foldersync.core.ApiException;
import io.github.gmengass.foldersync.core.ImmichClient;
import io.github.gmengass.foldersync.core.ListFile;

/** The "Upload list" part of Settings: export and import. */
final class ListScreen {
    private static final int EXPORT = 11;
    private static final int IMPORT = 12;
    private static final int CHECK_BATCH = 500;

    private final Activity activity;
    private final Button exportButton;
    private final Button importButton;
    private final TextView message;

    private interface Work { String run() throws IOException, ApiException; }

    ListScreen(Activity activity, LinearLayout page) {
        this.activity = activity;
        LinearLayout box = Ui.card(activity, page);
        Ui.title(activity, box, "Upload list");
        Ui.body(activity, box, "The app remembers what it has uploaded. Export the list before you reinstall the "
                + "app or change phones, and photos you deleted from Immich won't be uploaded again. The file "
                + "holds file names and folders, but no photos and no API key.", 4);
        exportButton = Ui.button(activity, box, "Export list", v -> pick(new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .setType("application/octet-stream")
                .putExtra(Intent.EXTRA_TITLE, "folder-sync-list-" + LocalDate.now() + ".jsonl"), EXPORT));
        importButton = Ui.button(activity, box, "Import list", v -> {
            if (!Config.isSetUp(activity)) say("Test and save your server first, so the list can be checked against it.");
            else pick(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*"), IMPORT);
        });
        message = Ui.body(activity, box, "", 8);
    }

    private void pick(Intent intent, int request) {
        if (SyncService.running) {
            say("Wait for the current sync to finish first.");
            return;
        }
        intent.addCategory(Intent.CATEGORY_OPENABLE).putExtra(DocumentsContract.EXTRA_INITIAL_URI,
                DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Download"));
        try {
            activity.startActivityForResult(intent, request);
        } catch (ActivityNotFoundException e) {
            say("This phone has no file picker.");
        }
    }

    void onPicked(int request, Uri file) {
        if (request == EXPORT) work("Exporting…", () -> export(file));
        if (request == IMPORT) work("Checking the list against your server…", () -> check(file));
    }

    private String export(Uri file) throws IOException {
        List<ListFile.SavedFolder> folders = new ArrayList<>();
        for (Folder f : Config.folders(activity)) {
            folders.add(new ListFile.SavedFolder(f.tree.toString(), f.name, f.subfolders));
        }
        // "wt" empties an existing file first, so no old lines are left at the end.
        try (OutputStream out = activity.getContentResolver().openOutputStream(file, "wt")) {
            if (out == null) throw new FileNotFoundException();
            Writer writer = new BufferedWriter(new OutputStreamWriter(out, StandardCharsets.UTF_8));
            ListFile.Export export = new ListFile.Export(writer, folders);
            HistoryDb.get(activity).exportTo(export);
            return "Exported " + files(export.finish()) + ".";
        }
    }

    /**
     * Files on the list that this server lacks were either deleted on purpose, or this is another or
     * restored server that still needs them. Only the user knows which, so ask.
     */
    private String check(Uri file) throws IOException, ApiException {
        Set<String> all = new HashSet<>();
        read(file, e -> all.add(e.sha1));

        ImmichClient client = new ImmichClient(Config.url(activity), Config.apiKey(activity));
        Set<String> missing = new HashSet<>();
        Map<String, String> batch = new HashMap<>();
        int seen = 0;
        for (String sha1 : all) {
            batch.put(sha1, sha1);
            if (++seen < all.size() && batch.size() < CHECK_BATCH) continue;
            Map<String, String> existing = client.findExisting(batch);
            for (String s : batch.keySet()) if (!existing.containsKey(s)) missing.add(s);
            batch.clear();
        }
        if (missing.isEmpty()) return finishImport(file, missing);

        boolean none = missing.size() == all.size();
        activity.runOnUiThread(() -> {
            if (activity.isDestroyed() || activity.isFinishing()) return;
            AlertDialog.Builder ask = new AlertDialog.Builder(activity)
                    .setTitle(none ? "Is this the same server?" : files(missing.size()) + " not on the server")
                    .setMessage(none
                            ? "Your server has none of the " + files(all.size()) + " on this list. It looks like "
                                    + "a new server or another account, so everything will be uploaded."
                            : "Your server has " + (all.size() - missing.size()) + " of the " + files(all.size())
                                    + " on this list.\n\nIf you deleted the others from Immich, keep them deleted. "
                                    + "If you're not sure, or you restored the server from a backup, upload them "
                                    + "again.")
                    .setPositiveButton(none ? "Continue" : "Upload again",
                            (d, w) -> work("Importing…", () -> finishImport(file, missing)))
                    .setNeutralButton("Cancel", null);
            if (!none) {
                ask.setNegativeButton("Keep deleted",
                        (d, w) -> work("Importing…", () -> finishImport(file, new HashSet<>())));
            }
            ask.show();
        });
        return "";
    }

    /** Imports everything except the fingerprints in leaveOut, which will be uploaded if found. */
    private String finishImport(Uri file, Set<String> leaveOut) throws IOException {
        if (SyncService.running) throw new IOException("Wait for the current sync to finish first.");
        int[] count = {0};
        List<ListFile.SavedFolder> folders = new ArrayList<>();
        HistoryDb.get(activity).importAll(sink -> folders.addAll(read(file, e -> {
            if (leaveOut.contains(e.sha1)) return;
            sink.add(e);
            count[0]++;
        })));
        for (ListFile.SavedFolder f : folders) {
            Uri tree = Uri.parse(f.tree);
            if (!DocumentsContract.isTreeUri(tree)) continue; // edited by hand
            Folder folder = new Folder(tree, f.name);
            folder.subfolders = f.subfolders;
            Config.addFolder(activity, folder); // skips folders already in the list
        }
        return "Imported " + files(count[0]) + " and " + folders.size()
                + (folders.size() == 1 ? " folder." : " folders.")
                + " Go back and tap any folder that needs choosing again.";
    }

    private List<ListFile.SavedFolder> read(Uri file, ListFile.Sink sink) throws IOException {
        try (InputStream in = activity.getContentResolver().openInputStream(file)) {
            if (in == null) throw new FileNotFoundException();
            return ListFile.read(new InputStreamReader(in, StandardCharsets.UTF_8), sink);
        }
    }

    private static String files(int n) {
        return n + (n == 1 ? " file" : " files");
    }

    private void work(String doing, Work work) {
        setBusy(true);
        say(doing);
        new Thread(() -> {
            String result;
            try {
                result = work.run();
            } catch (FileNotFoundException | SecurityException e) {
                result = "Couldn't open that file.";
            } catch (SocketException | SocketTimeoutException | UnknownHostException e) {
                result = "Couldn't reach your server. Are you on home Wi-Fi or your VPN?";
            } catch (IOException | ApiException e) {
                result = e.getMessage();
            }
            String text = result;
            activity.runOnUiThread(() -> {
                say(text);
                setBusy(false);
            });
        }).start();
    }

    private void setBusy(boolean busy) {
        exportButton.setEnabled(!busy);
        importButton.setEnabled(!busy);
    }

    private void say(String text) {
        message.setText(text);
    }
}

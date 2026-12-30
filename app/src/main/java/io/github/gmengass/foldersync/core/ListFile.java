package io.github.gmengass.foldersync.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.util.ArrayList;
import java.util.List;

/**
 * The exported upload list. One JSON object per line, so a long list never has to fit in memory:
 * a header with the folders, a line for each file, and a last line that proves nothing is missing.
 * It never holds the server address or the API key.
 */
public final class ListFile {
    private static final String FORMAT = "folder-sync-list";
    private static final int VERSION = 1;

    public static final class SavedFolder {
        public final String tree;
        public final String name;
        public final boolean subfolders;

        public SavedFolder(String tree, String name, boolean subfolders) {
            this.tree = tree;
            this.name = name;
            this.subfolders = subfolders;
        }
    }

    /** A file that was uploaded, and the folder it was in. */
    public static final class Entry {
        public final String tree;
        public final String id;
        public final long size;
        public final long modified;
        public final String sha1;
        public final String asset;

        public Entry(String tree, String id, long size, long modified, String sha1, String asset) {
            this.tree = tree;
            this.id = id;
            this.size = size;
            this.modified = modified;
            this.sha1 = sha1;
            this.asset = asset;
        }
    }

    public interface Sink { void add(Entry entry) throws IOException; }

    public static final class Export implements Sink {
        private final Writer out;
        private int count;

        public Export(Writer out, List<SavedFolder> folders) throws IOException {
            this.out = out;
            try {
                JSONArray saved = new JSONArray();
                for (SavedFolder f : folders) {
                    saved.put(new JSONObject().put("tree", f.tree).put("name", f.name)
                            .put("subfolders", f.subfolders));
                }
                line(new JSONObject().put("format", FORMAT).put("version", VERSION).put("folders", saved));
            } catch (JSONException e) {
                throw new IOException(e);
            }
        }

        @Override
        public void add(Entry e) throws IOException {
            try {
                line(new JSONObject().put("tree", e.tree).put("id", e.id).put("size", e.size)
                        .put("modified", e.modified).put("sha1", e.sha1).put("asset", e.asset));
                count++;
            } catch (JSONException x) {
                throw new IOException(x);
            }
        }

        /** Writes the last line. Returns how many files were listed. */
        public int finish() throws IOException {
            try {
                line(new JSONObject().put("end", true).put("count", count));
            } catch (JSONException e) {
                throw new IOException(e);
            }
            out.flush();
            return count;
        }

        private void line(JSONObject o) throws IOException {
            out.write(o.toString());
            out.write('\n');
        }
    }

    private ListFile() {}

    /** Reads a list, passing each file to the sink. Throws with a readable reason if anything is off. */
    public static List<SavedFolder> read(Reader reader, Sink sink) throws IOException {
        BufferedReader in = new BufferedReader(reader);
        List<SavedFolder> folders = new ArrayList<>();
        try {
            // Someone may pick a huge video by mistake: look at its start before reading a "line".
            in.mark(16);
            if (in.read() != '{') throw new IOException("That isn't a Folder Sync list.");
            in.reset();
            JSONObject header = new JSONObject(in.readLine());
            if (!FORMAT.equals(header.optString("format"))) {
                throw new IOException("That isn't a Folder Sync list.");
            }
            if (header.getInt("version") > VERSION) {
                throw new IOException("That list is from a newer version of the app. Update the app first.");
            }
            JSONArray saved = header.getJSONArray("folders");
            for (int i = 0; i < saved.length(); i++) {
                JSONObject f = saved.getJSONObject(i);
                folders.add(new SavedFolder(tree(f), f.getString("name"), f.getBoolean("subfolders")));
            }
        } catch (JSONException e) {
            throw new IOException("That isn't a Folder Sync list.");
        }
        int count = 0;
        try {
            String line;
            while ((line = in.readLine()) != null) {
                JSONObject o = new JSONObject(line);
                if (o.has("end")) {
                    if (o.getInt("count") != count) break;
                    return folders;
                }
                String sha1 = o.getString("sha1");
                if (!sha1.matches("[0-9a-f]{40}")) throw new JSONException("bad sha1");
                sink.add(new Entry(tree(o), o.getString("id"), o.getLong("size"), o.getLong("modified"),
                        sha1, o.getString("asset")));
                count++;
            }
        } catch (JSONException e) {
            throw new IOException("The list is damaged after " + count + " files. Nothing was imported.");
        }
        throw new IOException("The list is incomplete. Nothing was imported.");
    }

    private static String tree(JSONObject o) throws JSONException {
        String tree = o.getString("tree");
        if (!tree.startsWith("content://")) throw new JSONException("bad folder");
        return tree;
    }
}

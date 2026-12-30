package io.github.gmengass.foldersync;

import android.net.Uri;

import org.json.JSONException;
import org.json.JSONObject;

/** A folder the user picked. */
final class Folder {
    final Uri tree;
    String name;
    boolean subfolders;
    long lastRun;
    String lastResult = "";

    Folder(Uri tree, String name) {
        this.tree = tree;
        this.name = name;
    }

    JSONObject toJson() throws JSONException {
        return new JSONObject().put("tree", tree.toString()).put("name", name).put("subfolders", subfolders)
                .put("lastRun", lastRun).put("lastResult", lastResult);
    }

    static Folder fromJson(JSONObject o) throws JSONException {
        Folder f = new Folder(Uri.parse(o.getString("tree")), o.getString("name"));
        f.subfolders = o.optBoolean("subfolders");
        f.lastRun = o.optLong("lastRun");
        f.lastResult = o.optString("lastResult");
        return f;
    }
}

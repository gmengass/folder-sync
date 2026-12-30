package io.github.gmengass.foldersync;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.net.Uri;

import io.github.gmengass.foldersync.core.Item;
import io.github.gmengass.foldersync.core.SyncEngine;

/** Remembers which files are safely on the server. Losing it only costs time, never duplicates. */
final class HistoryDb extends SQLiteOpenHelper {
    private static HistoryDb instance;

    static synchronized HistoryDb get(Context c) {
        if (instance == null) instance = new HistoryDb(c.getApplicationContext());
        return instance;
    }

    private HistoryDb(Context c) {
        super(c, "history.db", null, 1);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE done (tree TEXT NOT NULL, id TEXT NOT NULL, size INTEGER NOT NULL, "
                + "modified INTEGER NOT NULL, asset TEXT NOT NULL, PRIMARY KEY (tree, id))");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int from, int to) {
        // version 1 is the first
    }

    SyncEngine.History forFolder(Uri tree) {
        String key = tree.toString();
        return new SyncEngine.History() {
            @Override
            public boolean isDone(Item item) {
                try (Cursor c = getReadableDatabase().rawQuery(
                        "SELECT size, modified FROM done WHERE tree = ? AND id = ?", new String[] {key, item.id})) {
                    return c.moveToFirst() && c.getLong(0) == item.size && c.getLong(1) == item.modified;
                }
            }

            @Override
            public void markDone(Item item, String assetId) {
                ContentValues v = new ContentValues();
                v.put("tree", key);
                v.put("id", item.id);
                v.put("size", item.size);
                v.put("modified", item.modified);
                v.put("asset", assetId);
                getWritableDatabase().insertWithOnConflict("done", null, v, SQLiteDatabase.CONFLICT_REPLACE);
            }
        };
    }

    void forget(Uri tree) {
        getWritableDatabase().delete("done", "tree = ?", new String[] {tree.toString()});
    }

    void forgetAll() {
        getWritableDatabase().delete("done", null, null);
    }
}

package io.github.gmengass.foldersync;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.net.Uri;

import java.io.IOException;

import io.github.gmengass.foldersync.core.Item;
import io.github.gmengass.foldersync.core.ListFile;
import io.github.gmengass.foldersync.core.SyncEngine;

/** Remembers which files were uploaded. Without it, Immich still recognises what it has by content. */
final class HistoryDb extends SQLiteOpenHelper {
    private static HistoryDb instance;

    static synchronized HistoryDb get(Context c) {
        if (instance == null) instance = new HistoryDb(c.getApplicationContext());
        return instance;
    }

    private HistoryDb(Context c) {
        super(c, "history.db", null, 2);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE done (tree TEXT NOT NULL, id TEXT NOT NULL, size INTEGER NOT NULL, "
                + "modified INTEGER NOT NULL, asset TEXT NOT NULL, sha1 TEXT NOT NULL DEFAULT '', "
                + "PRIMARY KEY (tree, id))");
        db.execSQL("CREATE INDEX done_sha1 ON done (sha1)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int from, int to) {
        // Version 1 (v0.1.0) didn't keep fingerprints. Its files stay done, but can't be exported.
        db.execSQL("ALTER TABLE done ADD COLUMN sha1 TEXT NOT NULL DEFAULT ''");
        db.execSQL("CREATE INDEX done_sha1 ON done (sha1)");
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
            public String assetWithHash(String sha1) {
                try (Cursor c = getReadableDatabase().rawQuery(
                        "SELECT asset FROM done WHERE sha1 = ? LIMIT 1", new String[] {sha1})) {
                    return c.moveToFirst() ? c.getString(0) : null;
                }
            }

            @Override
            public void markDone(Item item, String sha1, String assetId) {
                insert(new ListFile.Entry(key, item.id, item.size, item.modified, sha1, assetId),
                        SQLiteDatabase.CONFLICT_REPLACE);
            }
        };
    }

    private void insert(ListFile.Entry e, int onConflict) {
        ContentValues v = new ContentValues();
        v.put("tree", e.tree);
        v.put("id", e.id);
        v.put("size", e.size);
        v.put("modified", e.modified);
        v.put("asset", e.asset);
        v.put("sha1", e.sha1);
        getWritableDatabase().insertWithOnConflict("done", null, v, onConflict);
    }

    void exportTo(ListFile.Sink sink) throws IOException {
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT tree, id, size, modified, sha1, asset FROM done WHERE sha1 <> '' ORDER BY tree, id", null)) {
            while (c.moveToNext()) {
                sink.add(new ListFile.Entry(c.getString(0), c.getString(1), c.getLong(2), c.getLong(3),
                        c.getString(4), c.getString(5)));
            }
        }
    }

    interface Import { void run(ListFile.Sink sink) throws IOException; }

    /** Adds entries all or nothing. What this phone already knows is newer, so it wins. */
    void importAll(Import source) throws IOException {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            source.run(e -> insert(e, SQLiteDatabase.CONFLICT_IGNORE));
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    /** Keeps what was uploaded from a folder when it's now found somewhere else. */
    void move(Uri from, Uri to) {
        getWritableDatabase().execSQL("UPDATE OR REPLACE done SET tree = ? WHERE tree = ?",
                new Object[] {to.toString(), from.toString()});
    }

    void forget(Uri tree) {
        getWritableDatabase().delete("done", "tree = ?", new String[] {tree.toString()});
    }

    void forgetAll() {
        getWritableDatabase().delete("done", null, null);
    }
}

package io.github.gmengass.foldersync;

import android.content.ContentResolver;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

import io.github.gmengass.foldersync.core.Item;
import io.github.gmengass.foldersync.core.SyncEngine;

/** Reads a folder through the access Android's folder picker granted. */
final class FolderSource implements SyncEngine.Source {
    private static final String[] COLUMNS = {Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED};
    private final ContentResolver resolver;
    private final Uri tree;
    private final boolean subfolders;

    FolderSource(ContentResolver resolver, Folder folder) {
        this.resolver = resolver;
        this.tree = folder.tree;
        this.subfolders = folder.subfolders;
    }

    /** Newest first. Names starting with a dot (thumbnails, Android's trash) are skipped. */
    @Override
    public List<Item> list() throws IOException {
        List<Item> items = new ArrayList<>();
        ArrayDeque<String> folders = new ArrayDeque<>();
        folders.add(DocumentsContract.getTreeDocumentId(tree));
        while (!folders.isEmpty()) {
            Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, folders.remove());
            try (Cursor c = resolver.query(children, COLUMNS, null, null, null)) {
                if (c == null) throw new IOException("it isn't available");
                while (c.moveToNext()) {
                    String name = c.getString(1);
                    if (name == null || name.startsWith(".")) continue;
                    if (Document.MIME_TYPE_DIR.equals(c.getString(2))) {
                        if (subfolders) folders.add(c.getString(0));
                    } else {
                        items.add(new Item(c.getString(0), name, c.getLong(3), c.getLong(4)));
                    }
                }
            } catch (SecurityException e) {
                throw new IOException("access was removed. Remove the folder here and add it again.", e);
            } catch (IllegalArgumentException | IllegalStateException e) {
                throw new IOException("it may have been moved or deleted", e);
            }
        }
        items.sort((a, b) -> Long.compare(b.modified, a.modified));
        return items;
    }

    @Override
    public InputStream open(Item item) throws IOException {
        try {
            InputStream in = resolver.openInputStream(DocumentsContract.buildDocumentUriUsingTree(tree, item.id));
            if (in == null) throw new FileNotFoundException(item.name);
            return in;
        } catch (SecurityException | IllegalArgumentException | IllegalStateException e) {
            throw new IOException(e);
        }
    }
}

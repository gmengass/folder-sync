package io.github.gmengass.foldersync.core;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;

/** What the sync needs from Immich. */
public interface Api {
    interface Opener { InputStream open() throws IOException; }

    interface Cancel { boolean isCancelled(); }

    /** Maps item id to Immich asset id for files that are already on the server (or in its trash). */
    Map<String, String> findExisting(Map<String, String> sha1ByItemId) throws IOException, ApiException;

    /** Uploads one file and returns its asset id. */
    String upload(Item item, Opener opener, Cancel cancel) throws IOException, ApiException;
}

package io.github.gmengass.foldersync.core;

import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Uploads what's new in one folder. It only ever reads from the phone and adds to the server:
 * there is no code here that deletes or changes anything on either side.
 */
public final class SyncEngine {
    static final int BATCH = 20;
    static final int MAX_FAILURES_IN_A_ROW = 5;
    /** Files younger than this may still be being written, so they wait for the next sync. */
    static final long SETTLE_MS = 5_000;

    public interface Source {
        List<Item> list() throws IOException;

        InputStream open(Item item) throws IOException;
    }

    /** Remembers finished files, so they aren't read again. */
    public interface History {
        boolean isDone(Item item);

        /** The asset id of an uploaded file with this fingerprint, or null if there's none. */
        String assetWithHash(String sha1);

        void markDone(Item item, String sha1, String assetId);
    }

    public interface Progress extends Api.Cancel {
        void update(int done, int total, String fileName);
    }

    public static final class Result {
        public int uploaded;
        public int alreadyOnServer;
        /** Uploaded earlier under another name or date. It may have been deleted from Immich since. */
        public int uploadedBefore;
        public int failed;
        public int waiting;
        public boolean stopped;
        /** Why the sync ended early, or the last file error. Null when all went well. */
        public String problem;

        public String summary() {
            StringBuilder b = new StringBuilder();
            if (stopped) b.append("Stopped. ");
            b.append(uploaded).append(" uploaded");
            if (alreadyOnServer > 0) b.append(", ").append(alreadyOnServer).append(" already on server");
            if (uploadedBefore > 0) b.append(", ").append(uploadedBefore).append(" uploaded before");
            if (waiting > 0) b.append(", ").append(waiting).append(" still being saved");
            if (failed > 0) b.append(", ").append(failed).append(" failed");
            if (problem != null) b.append("\n").append(problem);
            return b.toString();
        }
    }

    private final Api api;

    public SyncEngine(Api api) {
        this.api = api;
    }

    public Result sync(Source source, History history, Progress progress, long now) {
        Result result = new Result();
        List<Item> todo = new ArrayList<>();
        try {
            for (Item item : source.list()) {
                if (!MediaTypes.isSupported(item.name) || history.isDone(item)) continue;
                long age = now - item.modified;
                if (age >= 0 && age < SETTLE_MS) result.waiting++;
                else todo.add(item);
            }
        } catch (IOException e) {
            result.problem = "Couldn't read the folder: " + e.getMessage();
            return result;
        }

        int done = 0;
        int failuresInARow = 0;
        for (int from = 0; from < todo.size(); from += BATCH) {
            // 1. Fingerprint a batch, so files Immich already has aren't sent again.
            Map<String, Item> items = new LinkedHashMap<>(); // with the size actually read
            Map<String, Item> listed = new LinkedHashMap<>(); // as listed, which is what history compares
            Map<String, String> hashes = new LinkedHashMap<>();
            for (Item item : todo.subList(from, Math.min(from + BATCH, todo.size()))) {
                if (progress.isCancelled()) return stop(result);
                progress.update(done, todo.size(), item.name);
                try {
                    Item actual = hash(source, item, hashes, progress);
                    if (actual == null) return stop(result);
                    String sha1 = hashes.get(item.id);
                    String before = history.assetWithHash(sha1);
                    if (before != null) {
                        history.markDone(item, sha1, before);
                        hashes.remove(item.id);
                        result.uploadedBefore++;
                        done++;
                        continue;
                    }
                    items.put(item.id, actual);
                    listed.put(item.id, item);
                } catch (IOException e) {
                    result.failed++;
                    done++;
                    result.problem = "Couldn't read " + item.name;
                }
            }
            if (items.isEmpty()) continue;

            Map<String, String> existing;
            try {
                existing = api.findExisting(hashes);
            } catch (ApiException e) {
                return end(result, e.getMessage());
            } catch (IOException e) {
                return end(result, unreachable(e));
            }

            // 2. Upload the rest one at a time, remembering each as soon as it's safe.
            for (Map.Entry<String, Item> entry : items.entrySet()) {
                if (progress.isCancelled()) return stop(result);
                Item item = entry.getValue();
                progress.update(done, todo.size(), item.name);
                String assetId = existing.get(entry.getKey());
                if (assetId != null) {
                    history.markDone(listed.get(item.id), hashes.get(item.id), assetId);
                    result.alreadyOnServer++;
                    done++;
                    continue;
                }
                try {
                    history.markDone(listed.get(item.id), hashes.get(item.id),
                            uploadWithRetry(source, item, progress));
                    result.uploaded++;
                    failuresInARow = 0;
                } catch (LocalFileException e) {
                    if (progress.isCancelled()) return stop(result);
                    result.failed++;
                    result.problem = e.getMessage();
                } catch (ApiException e) {
                    if (e.isAccessProblem()) return end(result, e.getMessage());
                    result.failed++;
                    result.problem = item.name + ": " + e.getMessage();
                    if (++failuresInARow >= MAX_FAILURES_IN_A_ROW) return end(result, result.problem);
                } catch (IOException e) {
                    if (progress.isCancelled()) return stop(result);
                    return end(result, unreachable(e));
                }
                done++;
            }
        }
        progress.update(done, todo.size(), "");
        return result;
    }

    private String uploadWithRetry(Source source, Item item, Progress progress) throws IOException, ApiException {
        Api.Opener opener = () -> {
            try {
                return source.open(item);
            } catch (IOException e) {
                throw new LocalFileException("Couldn't open " + item.name, e);
            }
        };
        try {
            return api.upload(item, opener, progress);
        } catch (LocalFileException e) {
            throw e;
        } catch (IOException e) {
            if (progress.isCancelled()) throw e;
            return api.upload(item, opener, progress); // one retry covers a brief network drop
        }
    }

    /** Hashes a file and returns it with its true size, or null if cancelled. */
    private static Item hash(Source source, Item item, Map<String, String> hashes, Progress progress)
            throws IOException {
        MessageDigest sha1;
        try {
            sha1 = MessageDigest.getInstance("SHA-1"); // what Immich uses to recognise duplicates
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        long size = 0;
        try (InputStream in = source.open(item)) {
            byte[] buffer = new byte[64 * 1024];
            int n;
            while ((n = in.read(buffer)) >= 0) {
                if (progress.isCancelled()) return null;
                sha1.update(buffer, 0, n);
                size += n;
            }
        }
        if (size == 0) throw new IOException("empty file");
        StringBuilder hex = new StringBuilder();
        for (byte b : sha1.digest()) hex.append(String.format("%02x", b));
        hashes.put(item.id, hex.toString());
        return new Item(item.id, item.name, size, item.modified);
    }

    private static Result stop(Result result) {
        result.stopped = true;
        return result;
    }

    private static Result end(Result result, String problem) {
        result.stopped = true;
        result.problem = problem;
        return result;
    }

    private static String unreachable(IOException e) {
        return "Couldn't reach the server. Are you on home Wi-Fi or your VPN? ("
                + e.getClass().getSimpleName() + ")";
    }
}

package io.github.gmengass.foldersync.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.ConnectException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class SyncEngineTest {
    private static final long NOW = 1_000_000_000L;

    private static final class Phone implements SyncEngine.Source {
        final List<Item> items = new ArrayList<>();
        final List<String> unreadable = new ArrayList<>();
        final Map<String, String> contents = new HashMap<>();
        int opened;

        void add(String name) {
            items.add(new Item(name, name, name.length(), 1000));
        }

        @Override public List<Item> list() { return items; }

        @Override public InputStream open(Item item) throws IOException {
            opened++;
            if (unreadable.contains(item.name)) throw new IOException("nope");
            return new ByteArrayInputStream(contents.getOrDefault(item.id, item.id).getBytes());
        }
    }

    private static final class Server implements Api {
        final Map<String, String> existing = new HashMap<>();
        final List<String> uploads = new ArrayList<>();
        final Map<String, Exception> errors = new HashMap<>();
        boolean dropOnce;

        @Override public Map<String, String> findExisting(Map<String, String> hashes) { return existing; }

        @Override public String upload(Item item, Opener o, Cancel c) throws IOException, ApiException {
            if (dropOnce) {
                dropOnce = false;
                throw new IOException("reset");
            }
            Exception e = errors.getOrDefault(item.name, errors.get("*"));
            if (e instanceof IOException) throw (IOException) e;
            if (e != null) throw (ApiException) e;
            uploads.add(item.name);
            return "asset-" + item.name;
        }
    }

    private static final class Memory implements SyncEngine.History {
        final Map<String, String> done = new HashMap<>();
        final Map<String, String> assets = new HashMap<>();

        @Override public boolean isDone(Item i) { return (i.size + "/" + i.modified).equals(done.get(i.id)); }

        @Override public String assetWithHash(String sha1) { return assets.get(sha1); }

        @Override public void markDone(Item i, String sha1, String asset) {
            assertEquals(40, sha1.length());
            done.put(i.id, i.size + "/" + i.modified);
            assets.put(sha1, asset);
        }
    }

    private final Phone phone = new Phone();
    private final Server server = new Server();
    private final Memory memory = new Memory();
    private boolean cancelled;

    private SyncEngine.Result sync() {
        return new SyncEngine(server).sync(phone, memory, new SyncEngine.Progress() {
            @Override public void update(int done, int total, String name) {}

            @Override public boolean isCancelled() { return cancelled; }
        }, NOW);
    }

    @Test public void uploadsOnlyPhotosAndVideos() {
        phone.add("a.JPG");
        phone.add("b.mp4");
        phone.add("notes.txt");
        phone.add("noextension");
        assertEquals("2 uploaded", sync().summary());
        assertEquals(List.of("a.JPG", "b.mp4"), server.uploads);
    }

    @Test public void secondSyncDoesNotEvenReadFinishedFiles() {
        phone.add("a.jpg");
        sync();
        phone.opened = 0;
        assertEquals("0 uploaded", sync().summary());
        assertEquals(0, phone.opened);
    }

    @Test public void editedFileIsUploadedAgain() {
        phone.add("a.jpg");
        sync();
        phone.items.set(0, new Item("a.jpg", "a.jpg", 7, 2000));
        phone.contents.put("a.jpg", "cropped");
        assertEquals(1, sync().uploaded);
    }

    @Test public void skipsWhatTheServerAlreadyHas() {
        phone.add("a.jpg");
        phone.add("b.jpg");
        server.existing.put("a.jpg", "old");
        SyncEngine.Result r = sync();
        assertEquals(1, r.alreadyOnServer);
        assertEquals(List.of("b.jpg"), server.uploads);
        assertEquals(2, memory.done.size());
    }

    @Test public void knownContentIsNotUploadedAgainEvenIfGoneFromTheServer() {
        phone.add("a.jpg");
        sync();
        server.uploads.clear();
        // As on a new phone: same content, another date. The server no longer has it.
        phone.items.set(0, new Item("a.jpg", "a.jpg", 5, 7777));
        SyncEngine.Result r = sync();
        assertEquals("0 uploaded, 1 uploaded before", r.summary());
        assertTrue(server.uploads.isEmpty());
        phone.opened = 0;
        sync();
        assertEquals(0, phone.opened);
    }

    @Test public void unlistedSizeStillCountsAsDone() {
        phone.items.add(new Item("a.jpg", "a.jpg", 0, 1000)); // some folders don't report sizes
        assertEquals(1, sync().uploaded);
        assertEquals(0, sync().uploaded);
        assertEquals(1, server.uploads.size());
    }

    @Test public void fileStillBeingWrittenWaits() {
        phone.items.add(new Item("a.jpg", "a.jpg", 5, NOW - 1000));
        assertEquals(1, sync().waiting);
        assertTrue(server.uploads.isEmpty());
        assertTrue(memory.done.isEmpty());
    }

    @Test public void fileDatedInTheFutureIsNotStuck() {
        phone.items.add(new Item("a.jpg", "a.jpg", 5, NOW + 99_999));
        assertEquals(1, sync().uploaded);
    }

    @Test public void briefNetworkDropIsRetried() {
        phone.add("a.jpg");
        server.dropOnce = true;
        assertEquals(1, sync().uploaded);
    }

    @Test public void lostNetworkStopsAndNextSyncCarriesOn() {
        phone.add("a.jpg");
        phone.add("b.jpg");
        phone.add("c.jpg");
        server.errors.put("b.jpg", new ConnectException());
        SyncEngine.Result r = sync();
        assertTrue(r.stopped);
        assertTrue(r.problem.startsWith("Couldn't reach the server"));
        server.errors.clear();
        sync();
        assertEquals(List.of("a.jpg", "b.jpg", "c.jpg"), server.uploads);
    }

    @Test public void oneBadFileDoesNotStopTheRest() {
        phone.add("a.jpg");
        phone.add("bad.jpg");
        phone.add("gone.jpg");
        phone.add("d.jpg");
        phone.unreadable.add("gone.jpg");
        server.errors.put("bad.jpg", new ApiException(400, "no"));
        SyncEngine.Result r = sync();
        assertEquals(2, r.uploaded);
        assertEquals(2, r.failed);
        assertFalse(r.stopped);
        assertNull(memory.done.get("bad.jpg"));
    }

    @Test public void badKeyStopsStraightAway() {
        for (int i = 0; i < 10; i++) phone.add(i + ".jpg");
        server.errors.put("*", new ApiException(401, "The server rejected the API key."));
        SyncEngine.Result r = sync();
        assertTrue(r.stopped);
        assertEquals(0, r.failed);
        assertEquals("The server rejected the API key.", r.problem);
    }

    @Test public void brokenServerIsNotHammered() {
        for (int i = 0; i < 50; i++) phone.add(i + ".jpg");
        server.errors.put("*", new ApiException(500, "x"));
        assertEquals(SyncEngine.MAX_FAILURES_IN_A_ROW, sync().failed);
    }

    @Test public void handlesMoreThanOneBatch() {
        for (int i = 0; i < SyncEngine.BATCH * 2 + 3; i++) phone.add(i + ".jpg");
        assertEquals(SyncEngine.BATCH * 2 + 3, sync().uploaded);
    }

    @Test public void stopButtonStops() {
        phone.add("a.jpg");
        cancelled = true;
        SyncEngine.Result r = sync();
        assertTrue(r.stopped);
        assertTrue(server.uploads.isEmpty());
    }
}

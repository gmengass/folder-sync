package io.github.gmengass.foldersync.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.security.MessageDigest;
import java.util.Map;
import java.util.Random;

public class ImmichClientTest {
    @Test public void tidiesAddresses() {
        assertEquals("http://192.168.1.20:2283", ImmichClient.normaliseUrl(" 192.168.1.20:2283/ "));
        assertEquals("http://immich.local:2283", ImmichClient.normaliseUrl("immich.local:2283"));
        assertEquals("https://photos.example.com", ImmichClient.normaliseUrl("photos.example.com/api/"));
        assertEquals("https://example.com/immich", ImmichClient.normaliseUrl("https://example.com/immich"));
        assertThrows(IllegalArgumentException.class, () -> ImmichClient.normaliseUrl("  "));
        assertThrows(IllegalArgumentException.class, () -> ImmichClient.normaliseUrl("ftp://nas"));
        assertThrows(IllegalArgumentException.class, () -> ImmichClient.normaliseUrl("my server"));
    }

    @Test public void warnsOnlyAboutPublicHttp() {
        assertTrue(ImmichClient.isPublicHttp("http://photos.example.com"));
        assertTrue(ImmichClient.isPublicHttp("http://172.32.0.1"));
        assertFalse(ImmichClient.isPublicHttp("https://photos.example.com"));
        assertFalse(ImmichClient.isPublicHttp("http://10.0.0.5:2283"));
        assertFalse(ImmichClient.isPublicHttp("http://172.16.0.1"));
    }

    // ---- Against tools/mock-immich (set MOCK_IMMICH_URL to run) ----

    private static ImmichClient mock(String key) {
        String url = System.getenv("MOCK_IMMICH_URL");
        assumeTrue("MOCK_IMMICH_URL not set", url != null);
        return new ImmichClient(url, key);
    }

    @Test public void checksConnection() throws Exception {
        assertEquals("2.7.5", mock("good-key").check());
        ApiException bad = assertThrows(ApiException.class, () -> mock("wrong").check());
        assertEquals("The server rejected the API key.", bad.getMessage());
        ApiException limited = assertThrows(ApiException.class, () -> mock("read-only-key").check());
        assertTrue(limited.getMessage().contains("asset.upload"));
    }

    @Test public void uploadsAndThenFindsTheDuplicate() throws Exception {
        ImmichClient client = mock("good-key");
        byte[] data = new byte[300_000];
        new Random().nextBytes(data);
        StringBuilder sha1 = new StringBuilder();
        for (byte b : MessageDigest.getInstance("SHA-1").digest(data)) sha1.append(String.format("%02x", b));
        Map<String, String> hashes = Map.of("x", sha1.toString());

        assertTrue(client.findExisting(hashes).isEmpty());
        Item item = new Item("x", "Città \"at\" 100% 📷.jpg", data.length, 1_700_000_000_000L);
        String id = client.upload(item, () -> new ByteArrayInputStream(data), () -> false);
        assertEquals(Map.of("x", id), client.findExisting(hashes));
        assertEquals(id, client.upload(item, () -> new ByteArrayInputStream(data), () -> false));
    }

    @Test public void fileThatShrinksIsNotStored() {
        ImmichClient client = mock("good-key");
        Item item = new Item("y", "y.jpg", 5000, 0);
        assertThrows(LocalFileException.class,
                () -> client.upload(item, () -> new ByteArrayInputStream(new byte[100]), () -> false));
    }

    @Test public void reportsTheServersReason() {
        Item item = new Item("z", "z.txt", 3, 0);
        ApiException e = assertThrows(ApiException.class,
                () -> mock("good-key").upload(item, () -> new ByteArrayInputStream(new byte[3]), () -> false));
        assertEquals(400, e.status);
        assertTrue(e.getMessage(), e.getMessage().contains("Unsupported file type"));
    }
}

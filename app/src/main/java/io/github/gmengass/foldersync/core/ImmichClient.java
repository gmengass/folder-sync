package io.github.gmengass.foldersync.core;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Talks to the Immich API (checked against v2.7.5). */
public final class ImmichClient implements Api {
    private static final String DEVICE_ID = "folder-sync-android";
    private final String base;
    private final String apiKey;

    public ImmichClient(String base, String apiKey) {
        this.base = base;
        this.apiKey = apiKey;
    }

    /** Tidies what the user typed: adds a scheme, drops a trailing slash or /api. */
    public static String normaliseUrl(String typed) {
        String url = typed.trim();
        if (url.isEmpty()) throw new IllegalArgumentException("Enter your server address.");
        if (!url.contains("://")) url = (isPrivateHost(hostOf("http://" + url)) ? "http://" : "https://") + url;
        String lower = url.toLowerCase(Locale.ROOT);
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            throw new IllegalArgumentException("The address must start with http:// or https://");
        }
        while (url.endsWith("/")) url = url.substring(0, url.length() - 1);
        if (url.endsWith("/api")) url = url.substring(0, url.length() - 4);
        if (hostOf(url).isEmpty()) throw new IllegalArgumentException("That address doesn't look right.");
        return url;
    }

    /** True when the API key would cross the internet unencrypted (unless a VPN is used). */
    public static boolean isPublicHttp(String url) {
        return url.toLowerCase(Locale.ROOT).startsWith("http://") && !isPrivateHost(hostOf(url));
    }

    private static String hostOf(String url) {
        try {
            String host = URI.create(url).getHost();
            return host == null ? "" : host;
        } catch (IllegalArgumentException e) {
            return "";
        }
    }

    private static boolean isPrivateHost(String host) {
        String h = host.toLowerCase(Locale.ROOT);
        return h.startsWith("10.") || h.startsWith("192.168.") || h.startsWith("127.")
                || h.matches("172\\.(1[6-9]|2\\d|3[01])\\..*")
                || h.startsWith("[f") || h.equals("[::1]")
                || (!h.isEmpty() && !h.contains(".") && !h.contains(":"))
                || h.endsWith(".local") || h.endsWith(".lan") || h.endsWith(".home.arpa")
                || h.endsWith(".internal");
    }

    /** Checks the address and the key. Returns the server version, or throws with a readable reason. */
    public String check() throws IOException, ApiException {
        JSONObject version;
        String text;
        try {
            text = request("GET", "/server/version", null);
            version = new JSONObject(text);
            text = version.getInt("major") + "." + version.getInt("minor") + "." + version.getInt("patch");
        } catch (JSONException e) {
            throw new ApiException(0, "Something answered at that address, but it isn't Immich.");
        }
        try {
            JSONArray permissions = new JSONObject(request("GET", "/api-keys/me", null)).getJSONArray("permissions");
            for (int i = 0; i < permissions.length(); i++) {
                String p = permissions.getString(i);
                if (p.equals("all") || p.equals("asset.upload")) return text;
            }
        } catch (JSONException e) {
            throw new ApiException(0, "Unexpected reply from the server when checking the API key.");
        }
        throw new ApiException(403, "The API key works, but it needs the asset.upload permission.");
    }

    @Override
    public Map<String, String> findExisting(Map<String, String> sha1ByItemId) throws IOException, ApiException {
        try {
            JSONArray assets = new JSONArray();
            for (Map.Entry<String, String> e : sha1ByItemId.entrySet()) {
                assets.put(new JSONObject().put("id", e.getKey()).put("checksum", e.getValue()));
            }
            String body = new JSONObject().put("assets", assets).toString();
            JSONArray results = new JSONObject(request("POST", "/assets/bulk-upload-check", body))
                    .getJSONArray("results");
            Map<String, String> existing = new HashMap<>();
            for (int i = 0; i < results.length(); i++) {
                JSONObject r = results.getJSONObject(i);
                if ("reject".equals(r.getString("action")) && r.has("assetId")) {
                    existing.put(r.getString("id"), r.getString("assetId"));
                }
            }
            return existing;
        } catch (JSONException e) {
            throw new ApiException(0, "Unexpected reply from the server when checking for duplicates.");
        }
    }

    @Override
    public String upload(Item item, Opener opener, Cancel cancel) throws IOException, ApiException {
        String boundary = "FolderSync" + UUID.randomUUID().toString().replace("-", "");
        String modified = Instant.ofEpochMilli(item.modified).toString();
        StringBuilder head = new StringBuilder();
        // The server reads "filename" while the file arrives, so fields must come before the file.
        field(head, boundary, "deviceAssetId", item.name + "-" + item.size + "-" + item.modified);
        field(head, boundary, "deviceId", DEVICE_ID);
        field(head, boundary, "fileCreatedAt", modified);
        field(head, boundary, "fileModifiedAt", modified);
        field(head, boundary, "filename", item.name);
        String quoted = item.name.replace("\r", "").replace("\n", "").replace("\"", "%22");
        head.append("--").append(boundary).append("\r\n")
                .append("Content-Disposition: form-data; name=\"assetData\"; filename=\"").append(quoted)
                .append("\"\r\nContent-Type: application/octet-stream\r\n\r\n");
        byte[] start = head.toString().getBytes(StandardCharsets.UTF_8);
        byte[] end = ("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8);

        try (InputStream in = opener.open()) {
            HttpURLConnection c = open("POST", "/assets");
            try {
                c.setReadTimeout(180_000); // the server hashes and stores big videos before replying
                c.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
                c.setFixedLengthStreamingMode(start.length + item.size + end.length);
                c.setDoOutput(true);
                try {
                    OutputStream out = c.getOutputStream();
                    out.write(start);
                    copyExactly(in, out, item, cancel);
                    out.write(end);
                    out.close();
                } catch (LocalFileException e) {
                    throw e;
                } catch (IOException e) {
                    // A server that refuses early closes the connection: prefer its reason, if any.
                    String reason = null;
                    int status = 0;
                    try {
                        status = c.getResponseCode();
                        reason = read(c, status);
                    } catch (IOException ignored) {
                        // no reply to read
                    }
                    if (status >= 400) throw new ApiException(status, explain(status, reason));
                    throw e;
                }
                return new JSONObject(finish(c)).getString("id");
            } catch (JSONException e) {
                throw new ApiException(0, "Unexpected reply from the server after an upload.");
            } finally {
                c.disconnect();
            }
        }
    }

    private static void copyExactly(InputStream in, OutputStream out, Item item, Cancel cancel) throws IOException {
        byte[] buffer = new byte[64 * 1024];
        long left = item.size;
        while (true) {
            if (cancel.isCancelled()) throw new LocalFileException("Stopped", null);
            int n;
            try {
                n = in.read(buffer);
            } catch (IOException e) {
                throw new LocalFileException("Couldn't read " + item.name, e);
            }
            if (n < 0) break;
            left -= n;
            if (left < 0) break;
            out.write(buffer, 0, n);
        }
        if (left != 0) throw new LocalFileException(item.name + " changed while uploading", null);
    }

    private static void field(StringBuilder b, String boundary, String name, String value) {
        b.append("--").append(boundary).append("\r\nContent-Disposition: form-data; name=\"").append(name)
                .append("\"\r\n\r\n").append(value).append("\r\n");
    }

    private HttpURLConnection open(String method, String path) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(base + "/api" + path).openConnection();
        c.setRequestMethod(method);
        c.setConnectTimeout(15_000);
        c.setReadTimeout(60_000);
        c.setInstanceFollowRedirects(false); // never hand the API key to another address
        c.setRequestProperty("x-api-key", apiKey);
        c.setRequestProperty("Accept", "application/json");
        return c;
    }

    private String request(String method, String path, String body) throws IOException, ApiException {
        HttpURLConnection c = open(method, path);
        try {
            if (body != null) {
                byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
                c.setRequestProperty("Content-Type", "application/json");
                c.setFixedLengthStreamingMode(bytes.length);
                c.setDoOutput(true);
                try (OutputStream out = c.getOutputStream()) {
                    out.write(bytes);
                }
            }
            return finish(c);
        } finally {
            c.disconnect();
        }
    }

    private static String finish(HttpURLConnection c) throws IOException, ApiException {
        int status = c.getResponseCode();
        if (status >= 300 && status < 400) {
            throw new ApiException(status, "The server redirects to " + c.getHeaderField("Location")
                    + ". Use that address in Settings.");
        }
        String text = read(c, status);
        if (status < 200 || status >= 300) throw new ApiException(status, explain(status, text));
        return text;
    }

    private static String explain(int status, String body) {
        if (status == 401) return "The server rejected the API key.";
        String detail = "";
        try {
            detail = new JSONObject(body == null ? "" : body).get("message").toString();
        } catch (JSONException ignored) {
            // not JSON: the status code will have to do
        }
        if (status == 403) return "The API key lacks a permission. " + detail;
        if (status == 413) return "The file is too big for the server or its reverse proxy (413).";
        return "Server error " + status + (detail.isEmpty() ? "" : ": " + detail);
    }

    private static String read(HttpURLConnection c, int status) throws IOException {
        try (InputStream in = status >= 400 ? c.getErrorStream() : c.getInputStream()) {
            if (in == null) return "";
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int n;
            while ((n = in.read(buffer)) > 0) out.write(buffer, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}

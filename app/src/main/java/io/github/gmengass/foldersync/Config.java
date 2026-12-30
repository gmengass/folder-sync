package io.github.gmengass.foldersync;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONException;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.List;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Saved settings and folders. The API key is encrypted with a key held by Android's Keystore. */
final class Config {
    private static final String KEY_ALIAS = "api-key";
    private static final String CIPHER = "AES/GCM/NoPadding";

    interface Edit { void apply(Folder folder); }

    private Config() {}

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("config", Context.MODE_PRIVATE);
    }

    static String url(Context c) {
        return prefs(c).getString("url", "");
    }

    static boolean isSetUp(Context c) {
        return !url(c).isEmpty() && !apiKey(c).isEmpty();
    }

    static String apiKey(Context c) {
        String saved = prefs(c).getString("key", "");
        String[] parts = saved.split(":");
        if (parts.length != 2) return "";
        try {
            Cipher cipher = Cipher.getInstance(CIPHER);
            cipher.init(Cipher.DECRYPT_MODE, secret(), new GCMParameterSpec(128, decode(parts[0])));
            return new String(cipher.doFinal(decode(parts[1])), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | java.io.IOException | IllegalArgumentException e) {
            return ""; // unreadable, so the app asks for it again
        }
    }

    static void saveServer(Context c, String url, String apiKey) throws GeneralSecurityException, java.io.IOException {
        Cipher cipher = Cipher.getInstance(CIPHER);
        cipher.init(Cipher.ENCRYPT_MODE, secret());
        byte[] sealed = cipher.doFinal(apiKey.getBytes(StandardCharsets.UTF_8));
        prefs(c).edit().putString("url", url)
                .putString("key", encode(cipher.getIV()) + ":" + encode(sealed)).apply();
    }

    private static SecretKey secret() throws GeneralSecurityException, java.io.IOException {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        SecretKey existing = (SecretKey) store.getKey(KEY_ALIAS, null);
        if (existing != null) return existing;
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return generator.generateKey();
    }

    private static String encode(byte[] b) {
        return Base64.encodeToString(b, Base64.NO_WRAP);
    }

    private static byte[] decode(String s) {
        return Base64.decode(s, Base64.NO_WRAP);
    }

    static synchronized List<Folder> folders(Context c) {
        List<Folder> list = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(prefs(c).getString("folders", "[]"));
            for (int i = 0; i < a.length(); i++) list.add(Folder.fromJson(a.getJSONObject(i)));
        } catch (JSONException e) {
            throw new IllegalStateException("Saved folders are unreadable", e);
        }
        return list;
    }

    /** False if the folder is already in the list. */
    static synchronized boolean addFolder(Context c, Folder folder) {
        List<Folder> list = folders(c);
        for (Folder f : list) if (f.tree.equals(folder.tree)) return false;
        list.add(folder);
        save(c, list);
        return true;
    }

    static synchronized void editFolder(Context c, Uri tree, Edit edit) {
        List<Folder> list = folders(c);
        for (Folder f : list) if (f.tree.equals(tree)) edit.apply(f);
        save(c, list);
    }

    /** Points a listed folder at a new place. False if that place is already in the list. */
    static synchronized boolean replaceFolder(Context c, Uri from, Uri to, String name) {
        List<Folder> list = folders(c);
        for (Folder f : list) if (f.tree.equals(to)) return false;
        for (Folder f : list) {
            if (!f.tree.equals(from)) continue;
            f.tree = to;
            f.name = name;
        }
        save(c, list);
        return true;
    }

    static synchronized void removeFolder(Context c, Uri tree) {
        List<Folder> list = folders(c);
        list.removeIf(f -> f.tree.equals(tree));
        save(c, list);
    }

    private static void save(Context c, List<Folder> list) {
        JSONArray a = new JSONArray();
        try {
            for (Folder f : list) a.put(f.toJson());
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        prefs(c).edit().putString("folders", a.toString()).apply();
    }
}

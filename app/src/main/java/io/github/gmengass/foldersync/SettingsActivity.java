package io.github.gmengass.foldersync;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.IOException;
import java.security.GeneralSecurityException;

import io.github.gmengass.foldersync.core.ApiException;
import io.github.gmengass.foldersync.core.ImmichClient;

public final class SettingsActivity extends Activity {
    private EditText url;
    private EditText key;
    private Button save;
    private TextView message;
    private ListScreen list;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout page = Ui.page(this);

        Ui.title(this, page, "Server address");
        url = field(page, "Server address", "192.168.1.20:2283",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        Ui.body(this, page, "The same address you use in the Immich app.", 0);

        LinearLayout gap = new LinearLayout(this);
        gap.setOrientation(LinearLayout.VERTICAL);
        Ui.add(this, page, gap, 20);
        Ui.title(this, gap, "API key");
        key = field(gap, "API key", Config.isSetUp(this) ? "Saved. Leave empty to keep it" : "Paste your key",
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        Ui.body(this, gap, "In Immich on the web: Account Settings > API Keys > New API Key. "
                + "It only needs the asset.upload permission.", 0);

        save = Ui.button(this, page, "Test and save", v -> test());
        message = Ui.body(this, page, "", 12);

        list = new ListScreen(this, page);

        if (state == null) url.setText(Config.url(this));
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result == RESULT_OK && data != null && data.getData() != null) list.onPicked(request, data.getData());
    }

    private EditText field(LinearLayout parent, String label, String hint, int type) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setInputType(type | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        e.setSingleLine(true);
        e.setId(label.equals("API key") ? 1002 : 1001); // fixed, so typing survives a rotation
        e.setTag(label);
        Ui.add(this, parent, e, 4);
        return e;
    }

    private void test() {
        if (SyncService.running) {
            message.setText("Wait for the current sync to finish first.");
            return;
        }
        String address;
        try {
            address = ImmichClient.normaliseUrl(url.getText().toString());
        } catch (IllegalArgumentException e) {
            message.setText(e.getMessage());
            return;
        }
        String oldKey = Config.apiKey(this);
        String typed = key.getText().toString().trim();
        String apiKey = typed.isEmpty() ? oldKey : typed;
        if (apiKey.isEmpty()) {
            message.setText("Paste your API key.");
            return;
        }
        save.setEnabled(false);
        message.setText("Connecting…");
        new Thread(() -> {
            String result;
            try {
                String version = new ImmichClient(address, apiKey).check();
                boolean changed = !address.equals(Config.url(this)) || !apiKey.equals(oldKey);
                Config.saveServer(this, address, apiKey);
                // It may be another server or account, so check every file against it again.
                if (changed) HistoryDb.get(this).forgetAll();
                result = "Connected to Immich " + version + ". Saved.";
                if (ImmichClient.isPublicHttp(address)) {
                    result += "\n\nWarning: this is a public address without https, so your key and photos "
                            + "can be read on the way unless you use a VPN.";
                }
            } catch (ApiException e) {
                result = e.getMessage();
            } catch (IOException e) {
                result = "Couldn't reach " + address + ". Check the address, and that you're on home Wi-Fi "
                        + "or your VPN.\n(" + e.getMessage() + ")";
            } catch (GeneralSecurityException e) {
                result = "Connected, but this phone couldn't store the key safely: " + e.getMessage();
            }
            String text = result;
            runOnUiThread(() -> {
                message.setText(text);
                save.setEnabled(true);
            });
        }).start();
    }
}

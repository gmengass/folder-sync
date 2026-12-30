package io.github.gmengass.foldersync;

import static org.junit.Assert.assertNotNull;

import android.content.Context;
import android.content.Intent;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.By;
import androidx.test.uiautomator.BySelector;
import androidx.test.uiautomator.UiDevice;
import androidx.test.uiautomator.UiObject2;
import androidx.test.uiautomator.Until;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Uses the app like a person would, on a virtual phone, against tools/mock-immich.
 * Run by tools/e2e/run.sh, which prepares the files and checks what reached the server.
 */
@RunWith(AndroidJUnit4.class)
public class EndToEndTest {
    private static final long WAIT = 30_000;
    private final UiDevice device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation());
    private int shots;

    @Test
    public void setUpPickFolderAndSync() throws Exception {
        Context app = InstrumentationRegistry.getInstrumentation().getTargetContext();
        app.startActivity(new Intent(app, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        find(text("Set up server"));
        shot("start");

        tap("Set up server");
        find(By.clazz("android.widget.EditText"));
        type("wrong-key");
        tap("Test and save");
        find(By.textContains("rejected the API key"));
        type("good-key");
        tap("Test and save");
        find(By.textContains("Connected to Immich 2.7.5"));
        shot("server");
        device.pressBack();
        if (!device.wait(Until.hasObject(text("Add folder")), 3000)) device.pressBack(); // keyboard first

        tap("Add folder");
        tap("FolderSyncTest");
        // Wait to be inside it: "Use this folder" is there for DCIM too.
        find(By.text(Pattern.compile("sub|photo1.*")));
        shot("picker");
        tap("Use this folder");
        tap("Allow");
        find(text("Include subfolders"));
        tap("Save");
        find(By.textContains("This folder only"));
        shot("folder");

        sync();
        find(By.textContains("2 uploaded"));
        shot("synced");

        // Same again, now with subfolders: only the new file goes up.
        tap("FolderSyncTest");
        tap("Include subfolders");
        tap("Save");
        find(By.textContains("Including subfolders"));
        sync();
        find(By.textContains("1 uploaded"));
        shot("subfolders");

        sync();
        find(By.textContains("0 uploaded"));
    }

    private void sync() throws Exception {
        tap("Sync now");
        // Mobile data and notification questions appear only sometimes.
        BySelector question = By.text(Pattern.compile("Sync anyway|Allow", Pattern.CASE_INSENSITIVE));
        for (int i = 0; i < 2; i++) {
            UiObject2 o = device.wait(Until.findObject(question), 3000);
            if (o != null) o.click();
        }
    }

    private void type(String key) {
        List<UiObject2> fields = device.findObjects(By.clazz("android.widget.EditText"));
        fields.get(0).setText("10.0.2.2:2283");
        fields.get(1).setText(key);
    }

    private static BySelector text(String s) {
        return By.text(Pattern.compile(Pattern.quote(s), Pattern.CASE_INSENSITIVE));
    }

    private void tap(String s) throws Exception {
        find(text(s)).click();
    }

    private UiObject2 find(BySelector what) throws Exception {
        UiObject2 o = device.wait(Until.findObject(what), WAIT);
        if (o == null) shot("missing");
        assertNotNull("Not on screen: " + what, o);
        return o;
    }

    private void shot(String name) throws Exception {
        device.waitForIdle();
        device.executeShellCommand("screencap -p /sdcard/e2e-shots/" + (++shots) + "-" + name + ".png");
    }
}

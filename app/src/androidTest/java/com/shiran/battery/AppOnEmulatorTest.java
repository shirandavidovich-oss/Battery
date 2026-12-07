package com.shiran.battery;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * The real app on an Android emulator, against tests/FakeSunsynk.java running on the host (10.0.2.2:8765).
 * It types the email and password, presses the buttons like a person would, and checks the screen and
 * the pretend inverter after each step. Screenshots go to the app's files/shots folder.
 */
@RunWith(AndroidJUnit4.class)
public class AppOnEmulatorTest {
    static final String FAKE = "http://10.0.2.2:8765";
    static final long WAIT_MS = 30_000;

    private final Instrumentation inst = InstrumentationRegistry.getInstrumentation();
    private int shot = 0;
    private volatile Activity current;

    @Test
    public void wholeButtonOnAPhone() throws Exception {
        Context ctx = inst.getTargetContext();
        ctx.getSharedPreferences("battery", Context.MODE_PRIVATE).edit().clear().commit();
        http("/__reset");
        JSONObject original = new JSONObject(http("/__state"));

        Intent start = new Intent(ctx, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        Activity a = inst.startActivitySync(start);
        current = a;
        inst.waitForIdleSync();
        screenshot("1-login");

        // ---- a wrong password first: the error shows and we stay on the login screen
        login(a, "owner@example.com", "wrong-password");
        waitForText(a, t -> t.contains("Sunsynk סירב להתחברות"));
        screenshot("2-wrong-password");

        // ---- the right one
        login(a, "owner@example.com", "Pa55-סיסמה!");
        waitForText(a, t -> t.equals("טעינת הסוללה עכשיו"));
        waitForText(a, t -> t.equals("25%"));
        waitForText(a, t -> t.startsWith("מצב רגיל: הסוללה יכולה לרדת עד 25%"));
        Button big = waitForButton(a, t -> t.equals("⚡ טען ל-90%"));
        screenshot("3-main-normal");

        // ---- the big button
        click(big);
        waitForText(a, t -> t.startsWith("⚡ גיבוי פעיל: הסוללה נשמרת על 90%"));
        waitForText(a, t -> t.startsWith("✓ נשלח"));
        JSONObject on = new JSONObject(http("/__state"));
        for (int i = 1; i <= 6; i++) {
            assertEquals("cap" + i, 90, on.getInt("cap" + i));
            assertTrue("time" + i + "on", on.getBoolean("time" + i + "on"));
        }
        assertEquals("battery settings untouched", original.getString("batteryShutdownCap"), on.getString("batteryShutdownCap"));
        assertEquals("work mode untouched", original.getString("sysWorkMode"), on.getString("sysWorkMode"));
        screenshot("4-backup-on");

        // ---- back to normal
        click(waitForButton(a, t -> t.equals("חזור לרגיל")));
        waitForText(a, t -> t.startsWith("✓ חזר בדיוק להגדרות שהיו לפני הגיבוי"));
        waitForText(a, t -> t.startsWith("מצב רגיל"));
        JSONObject off = new JSONObject(http("/__state"));
        for (String k : keys(original)) {
            assertEquals("field " + k + " back as it was", String.valueOf(original.get(k)), String.valueOf(off.get(k)));
        }
        screenshot("5-back-to-normal");

        // ---- the home-screen shortcut ("טען לגיבוי"), as Android sends it
        Intent sc = new Intent("com.shiran.battery.BACKUP_ON").setClassName(ctx, MainActivity.class.getName())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        ctx.startActivity(sc);
        waitForCondition(() -> {
            try { return new JSONObject(http("/__state")).getInt("cap1") == 90; } catch (Exception e) { return false; }
        }, "shortcut set every slot to 90%");
        waitForText(a, t -> t.startsWith("⚡ גיבוי פעיל"));
        screenshot("6-after-shortcut");

        Intent sc2 = new Intent("com.shiran.battery.BACKUP_OFF").setClassName(ctx, MainActivity.class.getName())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        ctx.startActivity(sc2);
        waitForCondition(() -> {
            try { return new JSONObject(http("/__state")).getString("cap1").equals("25"); } catch (Exception e) { return false; }
        }, "shortcut back to normal");
        waitForText(a, t -> t.startsWith("מצב רגיל"));

        // ---- token dies while the app is open: refresh logs in again by itself
        http("/__expire");
        click(waitForButton(a, t -> t.equals("רענון")));
        waitForText(a, t -> t.startsWith("עודכן ב-"));

        // ---- the screen turns (Fold opened / rotated): the app must not crash or repeat an action
        inst.runOnMainSync(a::recreate);
        inst.waitForIdleSync();
        Thread.sleep(3000);
        assertEquals("no extra writes on recreate", "25", new JSONObject(http("/__state")).getString("cap1"));
        screenshot("7-after-recreate");
    }

    // ------------------------------------------------------------------ helpers

    private void login(Activity a, String email, String pw) {
        inst.runOnMainSync(() -> {
            List<View> edits = all(a, v -> v instanceof EditText);
            assertEquals("email and password fields", 2, edits.size());
            ((EditText) edits.get(0)).setText(email);
            ((EditText) edits.get(1)).setText(pw);
        });
        Button go = waitForButton(a, t -> t.equals("התחברות"));
        click(go);
    }

    private void click(Button b) {
        waitForCondition(b::isEnabled, "button enabled: " + b.getText());
        inst.runOnMainSync(b::performClick);
    }

    /** The current window of the app may change (login -> main screen), so always search from the activity. */
    private List<View> all(Activity a, Predicate<View> p) {
        List<View> out = new ArrayList<>();
        walk(a.getWindow().getDecorView(), p, out);
        return out;
    }

    private void walk(View v, Predicate<View> p, List<View> out) {
        if (v.getVisibility() == View.VISIBLE && p.test(v)) out.add(v);
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) walk(g.getChildAt(i), p, out);
        }
    }

    private TextView waitForText(Activity a, Predicate<String> p) {
        AtomicReference<TextView> found = new AtomicReference<>();
        waitForCondition(() -> {
            inst.runOnMainSync(() -> {
                List<View> vs = all(a, v -> v instanceof TextView && !(v instanceof Button) && !(v instanceof EditText)
                        && p.test(((TextView) v).getText().toString()));
                found.set(vs.isEmpty() ? null : (TextView) vs.get(0));
            });
            return found.get() != null;
        }, "text on screen");
        return found.get();
    }

    private Button waitForButton(Activity a, Predicate<String> p) {
        AtomicReference<Button> found = new AtomicReference<>();
        waitForCondition(() -> {
            inst.runOnMainSync(() -> {
                List<View> vs = all(a, v -> v instanceof Button && p.test(((Button) v).getText().toString()));
                found.set(vs.isEmpty() ? null : (Button) vs.get(0));
            });
            return found.get() != null;
        }, "button on screen");
        assertNotNull(found.get());
        return found.get();
    }

    interface Cond { boolean ok() throws Exception; }

    private void waitForCondition(Cond c, String what) {
        long end = System.currentTimeMillis() + WAIT_MS;
        while (System.currentTimeMillis() < end) {
            try { if (c.ok()) return; } catch (Exception ignored) {}
            try { Thread.sleep(250); } catch (InterruptedException ignored) {}
        }
        screenshot("FAILED-" + what.replaceAll("[^a-zA-Z0-9]+", "_"));
        fail("timed out waiting for: " + what + "\nscreen now:\n" + screenText());
    }

    private String screenText() {
        StringBuilder sb = new StringBuilder();
        Activity a = current;
        if (a == null) return "(no activity)";
        try {
            inst.runOnMainSync(() -> {
                for (View v : all(a, x -> x instanceof TextView)) sb.append("  [").append(((TextView) v).getText()).append("]\n");
            });
        } catch (Exception ignored) {}
        return sb.toString();
    }

    private void screenshot(String name) {
        try {
            inst.waitForIdleSync();
            Thread.sleep(400);
            Bitmap b = inst.getUiAutomation().takeScreenshot();
            if (b == null) return;
            File dir = new File(inst.getTargetContext().getExternalFilesDir(null), "shots");
            dir.mkdirs();
            shot++;
            try (FileOutputStream out = new FileOutputStream(new File(dir, String.format("%02d-%s.png", shot, name)))) {
                b.compress(Bitmap.CompressFormat.PNG, 100, out);
            }
        } catch (Exception ignored) {}
    }

    private static List<String> keys(JSONObject o) {
        List<String> k = new ArrayList<>();
        java.util.Iterator<String> it = o.keys();
        while (it.hasNext()) k.add(it.next());
        return k;
    }

    private static String http(String path) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(FAKE + path).openConnection();
        c.setConnectTimeout(10_000);
        c.setReadTimeout(10_000);
        try (InputStream in = c.getInputStream()) {
            return SunsynkApi.readAll(in);
        } finally {
            c.disconnect();
        }
    }
}

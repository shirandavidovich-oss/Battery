package com.shiran.battery;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * One screen with one big button: keep the battery charged as backup for a power cut, or go back to normal.
 * The first time, it asks for the Sunsynk Connect email and password.
 * Long-pressing the app icon gives the same two actions as shortcuts (they can be dragged to the home screen).
 */
public class MainActivity extends Activity {
    static final String ACTION_ON = "com.shiran.battery.BACKUP_ON";
    static final String ACTION_OFF = "com.shiran.battery.BACKUP_OFF";
    static final int REFRESH_MS = 60_000;
    /** every slot at least this full, with grid charging on, counts as "backup on" */
    static final int BACKUP_MIN = 50;

    // colours
    static final int BG = 0xFF0F1418, CARD = 0xFF18222A, TEXT = 0xFFECEFF1, DIM = 0xFF9AA5AE,
            GREEN = 0xFF3DDC84, AMBER = 0xFFFFD54F, RED = 0xFFFF6B6B, GREY_BTN = 0xFF37474F;

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private Vault vault;

    // main screen views
    private TextView socText, modeText, statusText, targetText, inverterText;
    private Button bigButton;
    private ProgressBar spinner;

    private boolean busy = false;
    private Boolean backupOn = null;      // null = not known yet
    private int target;

    private final Runnable autoRefresh = new Runnable() {
        @Override public void run() {
            if (!busy && socText != null) refresh(false);
            ui.postDelayed(this, REFRESH_MS);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        vault = new Vault(this);
        target = vault.getInt("target", 90);
        if (hasAccount()) showMain(); else showLogin();
        handleShortcut(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleShortcut(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        ui.removeCallbacks(autoRefresh);
        ui.postDelayed(autoRefresh, REFRESH_MS);
    }

    @Override
    protected void onPause() {
        super.onPause();
        ui.removeCallbacks(autoRefresh);
    }

    private boolean hasAccount() {
        return vault.get("email") != null && vault.get("password") != null && vault.get("sn") != null;
    }

    private void handleShortcut(Intent intent) {
        if (intent == null || intent.getAction() == null) return;
        String a = intent.getAction();
        if (!ACTION_ON.equals(a) && !ACTION_OFF.equals(a)) return;
        intent.setAction(Intent.ACTION_MAIN);   // don't repeat it when the screen turns
        if (!hasAccount()) {
            Toast.makeText(this, "קודם צריך להתחבר לחשבון Sunsynk", Toast.LENGTH_LONG).show();
            return;
        }
        if (ACTION_ON.equals(a)) turnBackupOn(); else turnBackupOff();
    }

    // ================================================================== login screen

    private void showLogin() {
        socText = null;
        LinearLayout col = column();
        col.addView(title("סוללת גיבוי"));
        col.addView(text("התחברו עם האימייל והסיסמה של אפליקציית Sunsynk Connect. "
                + "הסיסמה נשמרת מוצפנת רק בטלפון הזה.", 15, DIM));

        EditText email = input("אימייל", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        EditText pass = input("סיסמה", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        String saved = vault.get("email");
        if (saved != null) email.setText(saved);
        col.addView(email);
        col.addView(pass);

        TextView err = text("", 15, RED);
        ProgressBar pb = new ProgressBar(this);
        pb.setVisibility(View.GONE);
        Button go = button("התחברות", GREEN, Color.BLACK);
        go.setOnClickListener(v -> {
            String e = email.getText().toString().trim();
            String p = pass.getText().toString();
            go.setEnabled(false);
            pb.setVisibility(View.VISIBLE);
            err.setText("");
            worker.execute(() -> {
                try {
                    SunsynkApi.Token t = SunsynkApi.login(e, p);
                    JSONArray invs = SunsynkApi.inverters(t.accessToken);
                    ui.post(() -> {
                        pb.setVisibility(View.GONE);
                        go.setEnabled(true);
                        if (invs.length() == 0) {
                            err.setText("ההתחברות הצליחה, אבל לא נמצא ממיר בחשבון.");
                            return;
                        }
                        vault.put("email", e);
                        vault.putSecret("password", p);
                        saveToken(t);
                        pickInverter(invs);
                    });
                } catch (SunsynkApi.ApiException ex) {
                    ui.post(() -> {
                        pb.setVisibility(View.GONE);
                        go.setEnabled(true);
                        err.setText(ex.getMessage());
                    });
                }
            });
        });
        col.addView(go);
        col.addView(pb);
        col.addView(err);
        col.addView(text("אם לחשבון יש אימות דו-שלבי, ההתחברות מכאן לא תעבוד.", 13, DIM));
        setScreen(col);
    }

    private void pickInverter(JSONArray invs) {
        if (invs.length() == 1) {
            useInverter(invs.optJSONObject(0));
            return;
        }
        String[] names = new String[invs.length()];
        for (int i = 0; i < invs.length(); i++) names[i] = invs.optJSONObject(i).optString("name");
        new AlertDialog.Builder(this)
                .setTitle("איזה ממיר?")
                .setItems(names, (d, which) -> useInverter(invs.optJSONObject(which)))
                .setCancelable(false)
                .show();
    }

    private void useInverter(JSONObject inv) {
        vault.put("sn", inv.optString("sn"));
        vault.put("inverterName", inv.optString("name"));
        showMain();
    }

    // ================================================================== main screen

    private void showMain() {
        LinearLayout col = column();
        col.addView(title("סוללת גיבוי"));
        inverterText = text(vault.get("inverterName"), 13, DIM);
        col.addView(inverterText);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(dp(16), dp(20), dp(16), dp(20));
        card.setBackground(round(CARD, 24));
        socText = text("–%", 64, TEXT);
        socText.setTypeface(Typeface.DEFAULT_BOLD);
        socText.setGravity(Gravity.CENTER);
        card.addView(socText);
        TextView socLabel = text("טעינת הסוללה עכשיו", 14, DIM);
        socLabel.setGravity(Gravity.CENTER);
        card.addView(socLabel);
        modeText = text("בודק מצב…", 17, TEXT);
        modeText.setGravity(Gravity.CENTER);
        modeText.setPadding(0, dp(14), 0, 0);
        card.addView(modeText);
        col.addView(card, matchWrap(dp(12)));

        bigButton = button("…", GREY_BTN, TEXT);
        bigButton.setTextSize(24);
        bigButton.setMinHeight(dp(110));
        bigButton.setEnabled(false);
        bigButton.setOnClickListener(v -> {
            if (Boolean.TRUE.equals(backupOn)) turnBackupOff(); else turnBackupOn();
        });
        col.addView(bigButton, matchWrap(dp(20)));

        // target: how full the battery is kept in backup mode
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        Button minus = small("−");
        Button plus = small("+");
        targetText = text("", 18, TEXT);
        targetText.setGravity(Gravity.CENTER);
        targetText.setPadding(dp(16), 0, dp(16), 0);
        minus.setOnClickListener(v -> setTarget(target - 5));
        plus.setOnClickListener(v -> setTarget(target + 5));
        row.addView(plus);
        row.addView(targetText);
        row.addView(minus);
        col.addView(row, matchWrap(dp(16)));

        spinner = new ProgressBar(this);
        spinner.setVisibility(View.GONE);
        col.addView(spinner, matchWrap(dp(8)));
        statusText = text("", 14, DIM);
        statusText.setGravity(Gravity.CENTER);
        col.addView(statusText);

        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.HORIZONTAL);
        bottom.setGravity(Gravity.CENTER);
        Button refreshBtn = small("רענון");
        refreshBtn.setOnClickListener(v -> refresh(true));
        Button logout = small("התנתקות");
        logout.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setMessage("להתנתק מהחשבון? ההגדרות של הסוללה לא ישתנו.")
                .setPositiveButton("התנתקות", (d, w) -> {
                    vault.remove("password", "token", "tokenExp", "sn", "inverterName");
                    showLogin();
                })
                .setNegativeButton("ביטול", null)
                .show());
        bottom.addView(refreshBtn);
        bottom.addView(logout);
        col.addView(bottom, matchWrap(dp(28)));

        col.addView(text("טיפ: לחיצה ארוכה על אייקון האפליקציה נותנת את \"טען לגיבוי\" ו\"חזור לרגיל\". "
                + "אפשר לגרור כל אחד מהם למסך הבית ככפתור.", 13, DIM));

        setScreen(col);
        showTarget();
        refresh(true);
    }

    private void setTarget(int t) {
        target = Math.max(BACKUP_MIN, Math.min(100, t));
        vault.putInt("target", target);
        showTarget();
        if (backupOn != null) showMode(backupOn, -1);
    }

    private void showTarget() {
        if (targetText != null) targetText.setText("יעד הגיבוי: " + target + "%");
    }

    /** lowest = the lowest slot target read from the inverter, or -1 to keep the current text */
    private void showMode(boolean on, int lowest) {
        backupOn = on;
        if (bigButton == null) return;
        bigButton.setEnabled(!busy);
        if (on) {
            modeText.setText("⚡ גיבוי פעיל: הסוללה נשמרת על " + (lowest > 0 ? lowest : target) + "%");
            modeText.setTextColor(GREEN);
            bigButton.setText("חזור לרגיל");
            bigButton.setBackground(round(GREY_BTN, 28));
            bigButton.setTextColor(TEXT);
        } else {
            modeText.setText(lowest >= 0 ? "מצב רגיל: הסוללה יכולה לרדת עד " + lowest + "%" : "מצב רגיל");
            modeText.setTextColor(TEXT);
            bigButton.setText("⚡ טען ל-" + target + "%");
            bigButton.setBackground(round(GREEN, 28));
            bigButton.setTextColor(Color.BLACK);
        }
    }

    private void setBusy(boolean b, String status) {
        busy = b;
        if (spinner != null) spinner.setVisibility(b ? View.VISIBLE : View.GONE);
        if (bigButton != null) bigButton.setEnabled(!b && backupOn != null);
        if (statusText != null && status != null) statusText.setText(status);
    }

    // ================================================================== actions

    private void refresh(boolean showSpinner) {
        if (showSpinner) setBusy(true, "מעדכן…");
        worker.execute(() -> {
            try {
                String sn = vault.get("sn");
                double soc = withToken(t -> SunsynkApi.batterySoc(t, sn));
                JSONObject s = withToken(t -> SunsynkApi.readSettings(t, sn));
                boolean on = SettingsBody.isBackup(s, BACKUP_MIN);
                int low = SettingsBody.lowestCap(s);
                ui.post(() -> {
                    showSoc(soc);
                    setBusy(false, "עודכן ב-" + now());
                    showMode(on, low);
                });
            } catch (SunsynkApi.ApiException e) {
                ui.post(() -> failed(e));
            }
        });
    }

    private void turnBackupOn() {
        final int tgt = target;
        setBusy(true, "שולח ל-Sunsynk: טעינה ל-" + tgt + "%…");
        worker.execute(() -> {
            try {
                String sn = vault.get("sn");
                JSONObject s = withToken(t -> SunsynkApi.readSettings(t, sn));
                // remember the normal settings, unless backup is already on (then they are already remembered)
                if (!SettingsBody.isBackup(s, BACKUP_MIN)) vault.put("snapshot", SettingsBody.snapshot(s).toString());
                JSONObject want = SettingsBody.backup(s, tgt);
                withToken(t -> { SunsynkApi.writeSettings(t, sn, want); return null; });
                JSONObject check = withToken(t -> SunsynkApi.readSettings(t, sn));
                boolean ok = SettingsBody.isBackup(check, tgt);
                double soc = withToken(t -> SunsynkApi.batterySoc(t, sn));
                ui.post(() -> {
                    showSoc(soc);
                    showMode(ok, SettingsBody.lowestCap(check));
                    setBusy(false, ok ? "✓ נשלח. הסוללה תיטען מהרשת עד " + tgt + "% ותישאר שם עד \"חזור לרגיל\"."
                            : "Sunsynk קיבל את הבקשה, אבל ההגדרה עוד לא התעדכנה. נסו רענון בעוד דקה.");
                    toast(ok ? "גיבוי הופעל: טעינה ל-" + tgt + "%" : "ההגדרה עוד לא התעדכנה");
                });
            } catch (SunsynkApi.ApiException e) {
                ui.post(() -> failed(e));
            }
        });
    }

    private void turnBackupOff() {
        setBusy(true, "מחזיר להגדרות הרגילות…");
        worker.execute(() -> {
            try {
                String sn = vault.get("sn");
                JSONObject s = withToken(t -> SunsynkApi.readSettings(t, sn));
                String snapText = vault.get("snapshot");
                JSONObject snap = null;
                try { if (snapText != null) snap = new JSONObject(snapText); } catch (Exception ignored) {}
                final boolean usedFallback = snap == null;
                JSONObject want = usedFallback ? SettingsBody.fallbackNormal(s) : SettingsBody.restore(s, snap);
                withToken(t -> { SunsynkApi.writeSettings(t, sn, want); return null; });
                JSONObject check = withToken(t -> SunsynkApi.readSettings(t, sn));
                boolean ok = !SettingsBody.isBackup(check, BACKUP_MIN);
                if (ok) vault.remove("snapshot");
                double soc = withToken(t -> SunsynkApi.batterySoc(t, sn));
                ui.post(() -> {
                    showSoc(soc);
                    showMode(!ok, SettingsBody.lowestCap(check));
                    setBusy(false, !ok ? "Sunsynk קיבל את הבקשה, אבל ההגדרה עוד לא התעדכנה. נסו רענון בעוד דקה."
                            : usedFallback ? "✓ חזר לרגיל (25% בכל השעות, כי ההגדרות הקודמות לא נשמרו בטלפון הזה)."
                            : "✓ חזר בדיוק להגדרות שהיו לפני הגיבוי.");
                    toast(ok ? "חזר למצב רגיל" : "ההגדרה עוד לא התעדכנה");
                });
            } catch (SunsynkApi.ApiException e) {
                ui.post(() -> failed(e));
            }
        });
    }

    private void failed(SunsynkApi.ApiException e) {
        setBusy(false, e.getMessage());
        if (statusText != null) statusText.setTextColor(RED);
        ui.postDelayed(() -> { if (statusText != null) statusText.setTextColor(DIM); }, 8000);
        toast(e.getMessage());
        if (e.kind == SunsynkApi.ApiException.AUTH) {
            // the password no longer works: ask again rather than retrying (repeated bad logins can lock the account)
            vault.remove("password", "token", "tokenExp");
            showLogin();
        }
    }

    // ================================================================== token

    interface Call<T> { T run(String token) throws SunsynkApi.ApiException; }

    /** Runs a call with a valid token, logging in again once if the token has died. Worker thread only. */
    private <T> T withToken(Call<T> call) throws SunsynkApi.ApiException {
        String t = vault.get("token");
        if (t == null || vault.getLong("tokenExp") < System.currentTimeMillis()) t = freshToken();
        try {
            return call.run(t);
        } catch (SunsynkApi.ApiException e) {
            if (e.kind != SunsynkApi.ApiException.EXPIRED) throw e;
            return call.run(freshToken());
        }
    }

    private String freshToken() throws SunsynkApi.ApiException {
        String pw = vault.getSecret("password");
        if (pw == null) throw new SunsynkApi.ApiException("צריך להתחבר מחדש", SunsynkApi.ApiException.AUTH);
        SunsynkApi.Token t = SunsynkApi.login(vault.get("email"), pw);
        saveToken(t);
        return t.accessToken;
    }

    private void saveToken(SunsynkApi.Token t) {
        vault.put("token", t.accessToken);
        vault.putLong("tokenExp", t.expiresAt);
    }

    // ================================================================== small helpers

    private void showSoc(double soc) {
        if (socText == null) return;
        if (soc < 0) { socText.setText("–%"); return; }
        socText.setText(Math.round(soc) + "%");
        socText.setTextColor(soc >= 80 ? GREEN : soc >= 40 ? AMBER : RED);
    }

    private static String now() {
        return new SimpleDateFormat("HH:mm", Locale.getDefault()).format(new Date());
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private void setScreen(View content) {
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(BG);
        sv.setFillViewport(true);
        sv.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        sv.addView(content);
        setContentView(sv);
    }

    private LinearLayout column() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(24), dp(40), dp(24), dp(32));
        col.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        // keep it a comfortable width on the open Fold
        col.setLayoutParams(new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return col;
    }

    private LinearLayout.LayoutParams matchWrap(int topMargin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = topMargin;
        return lp;
    }

    private TextView title(String s) {
        TextView t = text(s, 28, TEXT);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    private TextView text(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s == null ? "" : s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setTextDirection(View.TEXT_DIRECTION_RTL);
        t.setPadding(0, dp(6), 0, dp(6));
        return t;
    }

    private EditText input(String hint, int type) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setHintTextColor(DIM);
        e.setTextColor(TEXT);
        e.setInputType(type);
        e.setTextDirection(View.TEXT_DIRECTION_LTR);   // emails and passwords are typed left to right
        e.setSingleLine(true);
        e.setLayoutParams(matchWrap(dp(12)));
        return e;
    }

    private Button button(String s, int bg, int fg) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextSize(18);
        b.setTextColor(fg);
        b.setBackground(round(bg, 28));
        b.setPadding(dp(16), dp(14), dp(16), dp(14));
        b.setLayoutParams(matchWrap(dp(16)));
        return b;
    }

    private Button small(String s) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextSize(16);
        b.setTextColor(TEXT);
        b.setBackground(round(CARD, 18));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(8), 0, dp(8), 0);
        b.setLayoutParams(lp);
        b.setMinWidth(dp(64));
        return b;
    }

    private GradientDrawable round(int color, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }
}

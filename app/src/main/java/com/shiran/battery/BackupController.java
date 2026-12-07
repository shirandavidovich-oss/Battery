package com.shiran.battery;

import org.json.JSONObject;

/**
 * What the button does, step by step, with no screen attached:
 * read the inverter, remember the normal settings, write backup / write them back, read again to confirm.
 * Plain Java, so tests/FlowTest.java runs it for real against tests/FakeSunsynk.java on a computer.
 * Every method does network work: call it off the main thread.
 */
public class BackupController {
    /** every slot at least this full, with grid charging on, counts as "backup on" */
    public static final int BACKUP_MIN = 50;

    /** Where the app keeps things (on the phone: Vault). */
    public interface Store {
        String get(String key);
        void put(String key, String value);
        void remove(String key);
    }

    /** The account; password() returns null when it has to be asked for again. */
    public interface Account {
        String email();
        String password();
    }

    public static class Result {
        public double soc = -1;        // battery %, -1 = unknown
        public boolean backupOn;
        public int lowest = -1;        // lowest slot target now on the inverter
        public boolean confirmed = true;
        public boolean usedFallback;   // "back to normal" had no remembered settings
    }

    interface Call<T> { T run(String token) throws SunsynkApi.ApiException; }

    private final Store store;
    private final Account account;
    private final String sn;

    public BackupController(Store store, Account account, String sn) {
        this.store = store;
        this.account = account;
        this.sn = sn;
    }

    public Result status() throws SunsynkApi.ApiException {
        Result r = new Result();
        r.soc = withToken(t -> SunsynkApi.batterySoc(t, sn));
        JSONObject s = withToken(t -> SunsynkApi.readSettings(t, sn));
        r.backupOn = SettingsBody.isBackup(s, BACKUP_MIN);
        r.lowest = SettingsBody.lowestCap(s);
        return r;
    }

    public Result turnOn(int target) throws SunsynkApi.ApiException {
        JSONObject s = withToken(t -> SunsynkApi.readSettings(t, sn));
        // remember the normal settings (not when backup is already on: then they are already remembered)
        if (!SettingsBody.isBackup(s, BACKUP_MIN)) store.put("snapshot", SettingsBody.snapshot(s).toString());
        JSONObject want = SettingsBody.backup(s, target);
        withToken(t -> { SunsynkApi.writeSettings(t, sn, want); return null; });
        JSONObject check = withToken(t -> SunsynkApi.readSettings(t, sn));
        Result r = new Result();
        r.confirmed = SettingsBody.isBackup(check, target);
        r.backupOn = SettingsBody.isBackup(check, BACKUP_MIN);
        r.lowest = SettingsBody.lowestCap(check);
        r.soc = withToken(t -> SunsynkApi.batterySoc(t, sn));
        return r;
    }

    public Result turnOff() throws SunsynkApi.ApiException {
        JSONObject s = withToken(t -> SunsynkApi.readSettings(t, sn));
        JSONObject snap = null;
        String snapText = store.get("snapshot");
        try { if (snapText != null) snap = new JSONObject(snapText); } catch (Exception ignored) {}
        Result r = new Result();
        r.usedFallback = snap == null;
        JSONObject want = snap == null ? SettingsBody.fallbackNormal(s) : SettingsBody.restore(s, snap);
        withToken(t -> { SunsynkApi.writeSettings(t, sn, want); return null; });
        JSONObject check = withToken(t -> SunsynkApi.readSettings(t, sn));
        r.backupOn = SettingsBody.isBackup(check, BACKUP_MIN);
        r.confirmed = !r.backupOn;
        if (r.confirmed) store.remove("snapshot");
        r.lowest = SettingsBody.lowestCap(check);
        r.soc = withToken(t -> SunsynkApi.batterySoc(t, sn));
        return r;
    }

    // ------------------------------------------------------------------ token

    /** Runs a call with a valid token, logging in again once if the token has died. */
    <T> T withToken(Call<T> call) throws SunsynkApi.ApiException {
        String t = store.get("token");
        long exp = 0;
        try { exp = Long.parseLong(store.get("tokenExp")); } catch (Exception ignored) {}
        if (t == null || exp < System.currentTimeMillis()) t = freshToken();
        try {
            return call.run(t);
        } catch (SunsynkApi.ApiException e) {
            if (e.kind != SunsynkApi.ApiException.EXPIRED) throw e;
            return call.run(freshToken());
        }
    }

    private String freshToken() throws SunsynkApi.ApiException {
        String pw = account.password();
        if (pw == null) throw new SunsynkApi.ApiException("צריך להתחבר מחדש", SunsynkApi.ApiException.AUTH);
        SunsynkApi.Token t = SunsynkApi.login(account.email(), pw);
        saveToken(store, t);
        return t.accessToken;
    }

    public static void saveToken(Store store, SunsynkApi.Token t) {
        store.put("token", t.accessToken);
        store.put("tokenExp", String.valueOf(t.expiresAt));
    }
}

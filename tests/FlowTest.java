import com.shiran.battery.BackupController;
import com.shiran.battery.SettingsBody;
import com.shiran.battery.SunsynkApi;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * The whole button, end to end, against tests/FakeSunsynk.java: the same code the phone runs,
 * talking HTTP to a pretend Sunsynk that checks the login crypto and keeps a pretend inverter.
 */
public class FlowTest {
    static int fails = 0;

    static void check(String name, boolean ok) {
        System.out.println((ok ? "  ok   " : "  FAIL ") + name);
        if (!ok) fails++;
    }

    /** the phone's storage, in memory */
    static class MemStore implements BackupController.Store {
        final Map<String, String> m = new HashMap<>();
        public String get(String k) { return m.get(k); }
        public void put(String k, String v) { m.put(k, v); }
        public void remove(String k) { m.remove(k); }
    }

    static BackupController.Account account(String email, String pw) {
        return new BackupController.Account() {
            public String email() { return email; }
            public String password() { return pw; }
        };
    }

    /** keys whose values differ between a and b (type-sensitive: "25" is not 25) */
    static Set<String> differences(JSONObject a, JSONObject b) {
        Set<String> keys = new HashSet<>(a.keySet());
        keys.addAll(b.keySet());
        Set<String> diff = new HashSet<>();
        for (String k : keys) {
            Object x = a.opt(k), y = b.opt(k);
            if (x == null || y == null || !x.getClass().equals(y.getClass()) || !x.toString().equals(y.toString())) diff.add(k);
        }
        return diff;
    }

    static int errKind(Runnable0 r) {
        try { r.run(); return 0; } catch (SunsynkApi.ApiException e) { return e.kind; } catch (Exception e) { return -99; }
    }
    interface Runnable0 { void run() throws Exception; }

    public static void main(String[] args) throws Exception {
        FakeSunsynk fake = new FakeSunsynk(0).start();
        SunsynkApi.base = "http://127.0.0.1:" + fake.port();
        final JSONObject original = FakeSunsynk.initialSettings();
        final Set<String> changeable = new HashSet<>(Arrays.asList(SettingsBody.CHANGED));
        final Set<String> sendable = new HashSet<>(Arrays.asList(SettingsBody.FIELDS));
        sendable.add("sn");

        try {
            System.out.println("Login");
            check("wrong password is refused as AUTH (no retry loop)",
                    errKind(() -> SunsynkApi.login(FakeSunsynk.EMAIL, "wrong")) == SunsynkApi.ApiException.AUTH);
            check("wrong email is refused as AUTH",
                    errKind(() -> SunsynkApi.login("someone@else.com", FakeSunsynk.PASSWORD)) == SunsynkApi.ApiException.AUTH);
            SunsynkApi.Token t = SunsynkApi.login(FakeSunsynk.EMAIL, FakeSunsynk.PASSWORD);
            check("right password: the fake server accepted the signs and decrypted the password", t.accessToken.length() > 10);
            JSONArray inv = SunsynkApi.inverters(t.accessToken);
            check("finds the one inverter", inv.length() == 1 && FakeSunsynk.SN.equals(inv.optJSONObject(0).optString("sn")));
            check("names it after the plant", "הבית".equals(inv.optJSONObject(0).optString("name")));

            MemStore store = new MemStore();
            BackupController.saveToken(store, t);
            BackupController c = new BackupController(store, account(FakeSunsynk.EMAIL, FakeSunsynk.PASSWORD), FakeSunsynk.SN);

            System.out.println("Status");
            BackupController.Result r = c.status();
            check("battery 25%", Math.round(r.soc) == 25);
            check("normal mode recognised (lowest slot 25%)", !r.backupOn && r.lowest == 25);

            System.out.println("Charge to 90%");
            r = c.turnOn(90);
            JSONObject on = fake.settings;
            check("confirmed by reading back", r.confirmed && r.backupOn && r.lowest == 90);
            boolean allSlots = true;
            for (int i = 1; i <= 6; i++) allSlots &= on.optInt("cap" + i, 0) == 90 && SettingsBody.isTrue(on.opt("time" + i + "on"));
            check("all 6 slots: SOC 90 with Grid Charge ticked", allSlots);
            Set<String> changed = differences(original, on);
            check("only SOC / Grid Charge fields changed (changed: " + changed + ")", changeable.containsAll(changed));
            check("battery, grid and other screens untouched",
                    on.optString("batteryShutdownCap").equals("20") && on.optString("batteryMaxCurrentCharge").equals("240")
                    && on.optString("gridPeakPower").equals("8000") && on.optString("sysWorkMode").equals("2")
                    && on.optString("sellTime4").equals("15:00") && on.optString("pvMaxLimit").equals("27500"));
            JSONObject sent = fake.writes.get(fake.writes.size() - 1);
            check("sent nothing outside System Mode (" + sent.keySet().size() + " fields)", sendable.containsAll(sent.keySet()));
            check("sent nothing from Battery/Grid screens", !sent.has("batteryShutdownCap") && !sent.has("gridPeakPower") && !sent.has("beep"));

            System.out.println("Press again while on");
            c.turnOn(90);
            check("second press keeps the remembered normal settings", new JSONObject(store.get("snapshot")).optString("cap4").equals("90")
                    && new JSONObject(store.get("snapshot")).optString("cap1").equals("25"));

            System.out.println("Token dies (like after a week)");
            fake.expireTokens();
            int before = fake.logins;
            r = c.status();
            check("logs in again by itself and carries on", fake.logins == before + 1 && r.backupOn);

            System.out.println("Back to normal");
            r = c.turnOff();
            Set<String> diff = differences(original, fake.settings);
            check("inverter settings identical to before, every field and type (diff: " + diff + ")", diff.isEmpty());
            check("normal mode recognised again", r.confirmed && !r.backupOn && r.lowest == 25 && !r.usedFallback);
            check("remembered settings cleared", store.get("snapshot") == null);

            System.out.println("Different target (70%)");
            r = c.turnOn(70);
            check("every slot 70%", r.confirmed && r.lowest == 70);
            c.turnOff();
            check("back to the exact original again", differences(original, fake.settings).isEmpty());

            System.out.println("Phone lost its memory while backup was on");
            c.turnOn(90);
            store.remove("snapshot");
            r = c.turnOff();
            check("falls back to 25% everywhere and says so", r.usedFallback && r.confirmed && r.lowest == 25 && fake.settings.optInt("cap4", 0) == 25);
            fake.settings = FakeSunsynk.initialSettings();

            System.out.println("Account without permission to change settings");
            fake.denyWrites = true;
            int kind = errKind(() -> c.turnOn(90));
            check("refusal reported as an error, not as success", kind == SunsynkApi.ApiException.SERVER);
            check("inverter unchanged", differences(original, fake.settings).isEmpty());
            fake.denyWrites = false;
            store.remove("snapshot");

            System.out.println("Password changed on the Sunsynk side");
            fake.expireTokens();
            BackupController stale = new BackupController(store, account(FakeSunsynk.EMAIL, "old-password"), FakeSunsynk.SN);
            check("reported as AUTH so the app asks for the password again",
                    errKind(stale::status) == SunsynkApi.ApiException.AUTH);

            System.out.println("No internet");
            fake.stop();
            check("reported as a network problem", errKind(c::status) == SunsynkApi.ApiException.NETWORK);
        } finally {
            try { fake.stop(); } catch (Exception ignored) {}
        }
        System.out.println(fails == 0 ? "\nall passed" : "\n" + fails + " FAILED");
        System.exit(fails == 0 ? 0 : 1);
    }
}

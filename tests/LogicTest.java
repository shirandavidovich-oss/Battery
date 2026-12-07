import com.shiran.battery.Crypto;
import com.shiran.battery.SettingsBody;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Base64;

import javax.crypto.Cipher;

/**
 * Runs on a computer (no phone needed): tests/run.sh.
 * Checks the login arithmetic and what the button sends to the inverter.
 */
public class LogicTest {
    static int fails = 0;

    static void check(String name, boolean ok) {
        System.out.println((ok ? "  ok   " : "  FAIL ") + name);
        if (!ok) fails++;
    }

    public static void main(String[] a) throws Exception {
        // ---- login signs: the same strings the Sunsynk app and the open-source clients sign
        long nonce = 1759730000123L;
        check("md5 known value", Crypto.md5("abc").equals("900150983cd24fb0d6963f7d28e17f72"));
        check("public-key sign", Crypto.publicKeySign(nonce).equals(Crypto.md5("nonce=1759730000123&source=sunsynkPOWER_VIEW")));
        check("token sign uses the key's first 10 characters",
                Crypto.tokenSign(nonce, "MIIBIjANBgkqhkiG9w0B").equals(Crypto.md5("nonce=1759730000123&source=sunsynkMIIBIjANBg")));

        // ---- the password: RSA PKCS#1 v1.5, readable only with the server's private key
        KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
        g.initialize(2048);
        KeyPair kp = g.generateKeyPair();
        String pub = Base64.getEncoder().encodeToString(kp.getPublic().getEncoded());
        String enc = Crypto.encryptPassword("סיסמה-Secret1!", pub);
        Cipher c = Cipher.getInstance("RSA/ECB/PKCS1Padding");
        c.init(Cipher.DECRYPT_MODE, kp.getPrivate());
        String back = new String(c.doFinal(Base64.getDecoder().decode(enc)), StandardCharsets.UTF_8);
        check("password decrypts back with the private key", back.equals("סיסמה-Secret1!"));
        String pem = "-----BEGIN PUBLIC KEY-----\n" + pub.substring(0, 64) + "\n" + pub.substring(64) + "\n-----END PUBLIC KEY-----";
        check("PEM-wrapped key works too", Crypto.encryptPassword("x", pem).length() > 300);

        // ---- the settings as the screenshots showed them (Sunsynk mixes strings, numbers and booleans)
        JSONObject s = new JSONObject("{\"sn\":\"2211\",\"sysWorkMode\":\"1\",\"peakAndVallery\":\"1\",\"energyMode\":\"1\","
                + "\"sellTime1\":\"01:00\",\"sellTime2\":\"05:00\",\"sellTime3\":\"09:00\",\"sellTime4\":\"15:00\",\"sellTime5\":\"16:00\",\"sellTime6\":\"23:00\","
                + "\"sellTime1Pac\":\"25000\",\"cap1\":\"25\",\"cap2\":\"25\",\"cap3\":\"25\",\"cap4\":\"90\",\"cap5\":\"25\",\"cap6\":\"25\","
                + "\"time1on\":true,\"time2on\":\"true\",\"time3on\":true,\"time4on\":true,\"time5on\":true,\"time6on\":true,"
                + "\"genTime1on\":false,\"batteryShutdownCap\":\"20\",\"somethingElse\":\"keep out\"}");

        check("normal settings are not 'backup'", !SettingsBody.isBackup(s, 50));
        check("lowest slot is 25", SettingsBody.lowestCap(s) == 25);

        JSONObject snap = SettingsBody.snapshot(s);
        JSONObject on = SettingsBody.backup(s, 90);
        check("backup: every slot 90%", SettingsBody.lowestCap(on) == 90);
        check("backup is recognised", SettingsBody.isBackup(on, 90) && SettingsBody.isBackup(on, 50));
        check("backup keeps the slot times", on.optString("sellTime4").equals("15:00"));
        check("backup leaves the original untouched", s.optInt("cap1", 0) == 25);

        JSONObject body = SettingsBody.build("2211", on);
        check("body carries the serial", body.optString("sn").equals("2211"));
        check("body has cap6 = 90", body.optInt("cap6", 0) == 90);
        check("body has grid charge on", Boolean.TRUE.equals(body.opt("time1on")));
        check("body keeps work mode", body.optString("sysWorkMode").equals("1"));
        check("body leaves out unrelated settings", !body.has("somethingElse") && !body.has("batteryShutdownCap"));

        JSONObject off = SettingsBody.restore(on, snap);
        check("restore: Time 4 back to 90", off.optInt("cap4", 0) == 90);
        check("restore: other slots back to 25", off.optInt("cap1", 0) == 25 && off.optInt("cap6", 0) == 25);
        check("restore: original value types kept", "25".equals(off.opt("cap1")) && "true".equals(off.opt("time2on")));
        check("restore is not 'backup'", !SettingsBody.isBackup(off, 50));

        JSONObject fb = SettingsBody.fallbackNormal(on);
        check("fallback: 25% everywhere", SettingsBody.lowestCap(fb) == 25 && fb.optInt("cap4", 0) == 25);

        // grid charging off in one slot means it is not really backup
        JSONObject half = SettingsBody.backup(s, 90);
        half.put("time3on", "false");
        check("one slot without grid charge is not 'backup'", !SettingsBody.isBackup(half, 50));

        // the Time of Use switch is only touched when the inverter reports it
        JSONObject noTou = new JSONObject("{\"cap1\":25,\"cap2\":25,\"cap3\":25,\"cap4\":25,\"cap5\":25,\"cap6\":25}");
        check("no Time of Use field: none added", !SettingsBody.backup(noTou, 90).has("peakAndVallery"));
        JSONObject touOff = new JSONObject("{\"peakAndVallery\":0,\"cap1\":25}");
        check("Time of Use switched on for backup", SettingsBody.backup(touOff, 90).optInt("peakAndVallery", 0) == 1);
        check("...and switched back off on restore",
                SettingsBody.restore(SettingsBody.backup(touOff, 90), SettingsBody.snapshot(touOff)).optInt("peakAndVallery", 9) == 0);

        System.out.println(fails == 0 ? "\nall passed" : "\n" + fails + " FAILED");
        System.exit(fails == 0 ? 0 : 1);
    }
}

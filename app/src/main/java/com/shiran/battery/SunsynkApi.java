package com.shiran.battery;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * The Sunsynk Connect cloud (api.sunsynk.net): the same calls its own app makes.
 * Unofficial: Sunsynk can change them without notice.
 * Every method here does network work, so call it off the main thread.
 */
public class SunsynkApi {
    /** The real server. Tests (and the emulator build) point this at a fake one. */
    public static volatile String base = "https://api.sunsynk.net";
    static final int TIMEOUT_MS = 20000;

    /** kind lets the screen choose its words: a refused login is never retried by itself. */
    public static class ApiException extends Exception {
        public static final int AUTH = 1, EXPIRED = 2, NETWORK = 3, SERVER = 4;
        public final int kind;
        public ApiException(String msg, int kind) { super(msg); this.kind = kind; }
    }

    public static class Token {
        public final String accessToken;
        public final long expiresAt;
        Token(String a, long e) { accessToken = a; expiresAt = e; }
    }

    // ------------------------------------------------------------------ login

    public static Token login(String email, String password) throws ApiException {
        if (email == null || email.isEmpty() || password == null || password.isEmpty())
            throw new ApiException("חסרים אימייל או סיסמה", ApiException.AUTH);

        long n1 = System.currentTimeMillis();
        JSONObject pk = request("GET", base + "/anonymous/publicKey?source=" + Crypto.SOURCE
                + "&nonce=" + n1 + "&sign=" + Crypto.publicKeySign(n1), null, null);
        String key = null;
        if (pk.optInt("code", -1) == 0) {
            Object d = pk.opt("data");
            if (d instanceof String) key = (String) d;
            else if (d instanceof JSONObject) key = ((JSONObject) d).optString("publicKey", null);
        }
        if (key == null || Crypto.cleanKey(key).length() < 10)
            throw new ApiException("השרת של Sunsynk לא נתן מפתח התחברות (" + pk.optString("msg", "") + ")", ApiException.SERVER);

        long n2 = System.currentTimeMillis();
        JSONObject body = new JSONObject();
        try {
            body.put("client_id", "csp-web");
            body.put("grant_type", "password");
            body.put("password", Crypto.encryptPassword(password, key));
            body.put("source", Crypto.SOURCE);
            body.put("username", email.trim());
            body.put("nonce", String.valueOf(n2));
            body.put("sign", Crypto.tokenSign(n2, key));
        } catch (Exception e) {
            throw new ApiException("הצפנת הסיסמה נכשלה: " + e.getMessage(), ApiException.SERVER);
        }
        JSONObject tok = request("POST", base + "/oauth/token/new", body.toString(), null);
        JSONObject data = tok.optJSONObject("data");
        if (tok.optInt("code", -1) != 0 || data == null || data.optString("access_token", "").isEmpty()) {
            String msg = tok.optString("msg", "");
            throw new ApiException("Sunsynk סירב להתחברות" + (msg.isEmpty() ? "" : " (" + msg + ")")
                    + ". בדקו אימייל וסיסמה.", ApiException.AUTH);
        }
        long life = data.optLong("expires_in", 3600) * 1000L;
        // log in again a little before it runs out
        return new Token(data.optString("access_token"), System.currentTimeMillis() + Math.max(life - 5 * 60_000L, 60_000L));
    }

    // ------------------------------------------------------------------ reading

    /** The inverters on the account: [{sn, name}] */
    public static JSONArray inverters(String token) throws ApiException {
        JSONObject data = get(token, "/api/v1/inverters?page=1&limit=10&total=0&status=-1&sn=&plantId=&type=-2"
                + "&softVer=&hmiVer=&agentCompanyId=-1&gsn=");
        JSONArray infos = data.optJSONArray("infos");
        JSONArray out = new JSONArray();
        if (infos != null) {
            for (int i = 0; i < infos.length(); i++) {
                JSONObject inv = infos.optJSONObject(i);
                if (inv == null || inv.optString("sn", "").isEmpty()) continue;
                JSONObject o = new JSONObject();
                try {
                    o.put("sn", inv.optString("sn"));
                    String name = inv.optString("alias", "");
                    JSONObject plant = inv.optJSONObject("plant");
                    if (name.isEmpty() && plant != null) name = plant.optString("name", "");
                    o.put("name", name.isEmpty() ? inv.optString("sn") : name);
                } catch (Exception ignored) {}
                out.put(o);
            }
        }
        return out;
    }

    /** Battery state of charge in %, or -1 when Sunsynk does not say. */
    public static double batterySoc(String token, String sn) throws ApiException {
        String s = enc(sn);
        JSONObject data = get(token, "/api/v1/inverter/battery/" + s + "/realtime?sn=" + s + "&lan=en");
        return data.optDouble("soc", -1);
    }

    /** The inverter's settings, the same ones the System Mode screen shows (cap1..6, time1on..6, ...). */
    public static JSONObject readSettings(String token, String sn) throws ApiException {
        return get(token, "/api/v1/common/setting/" + enc(sn) + "/read");
    }

    // ------------------------------------------------------------------ writing

    /**
     * Sends settings back. Only the System Mode fields go (the list openHAB's binding sends),
     * each copied from what was read, so nothing else on the inverter is touched.
     */
    public static void writeSettings(String token, String sn, JSONObject settings) throws ApiException {
        JSONObject body = SettingsBody.build(sn, settings);
        JSONObject r = request("POST", base + "/api/v1/common/setting/" + enc(sn) + "/set", body.toString(), token);
        if (r.optInt("code", -1) != 0) {
            String msg = r.optString("msg", "");
            throw new ApiException("Sunsynk לא קיבל את השינוי" + (msg.isEmpty() ? "" : " (" + msg + ")")
                    + ". ייתכן שלחשבון אין הרשאה לשנות הגדרות.", ApiException.SERVER);
        }
    }

    // ------------------------------------------------------------------ plumbing

    static JSONObject get(String token, String path) throws ApiException {
        JSONObject j = request("GET", base + path, null, token);
        if (j.optInt("code", -1) != 0) {
            String msg = j.optString("msg", "");
            throw new ApiException("Sunsynk סירב לבקשה" + (msg.isEmpty() ? "" : " (" + msg + ")"), ApiException.SERVER);
        }
        JSONObject data = j.optJSONObject("data");
        return data != null ? data : new JSONObject();
    }

    static String enc(String s) {
        try { return URLEncoder.encode(s, "UTF-8"); } catch (Exception e) { return s; }
    }

    static JSONObject request(String method, String url, String body, String token) throws ApiException {
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection();
            c.setRequestMethod(method);
            c.setConnectTimeout(TIMEOUT_MS);
            c.setReadTimeout(TIMEOUT_MS);
            c.setRequestProperty("Accept", "application/json");
            if (token != null) c.setRequestProperty("Authorization", "Bearer " + token);
            if (body != null) {
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json");
                try (OutputStream os = c.getOutputStream()) {
                    os.write(body.getBytes(StandardCharsets.UTF_8));
                }
            }
            int status = c.getResponseCode();
            if (status == 401) throw new ApiException("החיבור ל-Sunsynk פג", ApiException.EXPIRED);
            InputStream in = status >= 400 ? c.getErrorStream() : c.getInputStream();
            String text = in == null ? "" : readAll(in);
            if (status >= 400 && text.isEmpty())
                throw new ApiException("Sunsynk החזיר שגיאה " + status, ApiException.NETWORK);
            try {
                return new JSONObject(text);
            } catch (Exception e) {
                throw new ApiException("Sunsynk החזיר תשובה לא מובנת (" + status + ")", ApiException.NETWORK);
            }
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw new ApiException("אין חיבור לשרת של Sunsynk. בדקו אינטרנט.", ApiException.NETWORK);
        } finally {
            if (c != null) c.disconnect();
        }
    }

    static String readAll(InputStream in) throws java.io.IOException {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        return bo.toString("UTF-8");
    }
}

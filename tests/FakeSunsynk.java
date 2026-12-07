import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import javax.crypto.Cipher;

/**
 * A pretend Sunsynk Connect cloud with one pretend inverter, for testing on a computer or an emulator.
 * It is strict where the real one is: the login signs and the RSA-encrypted password must be right,
 * every data call needs a live token (401 otherwise), and the inverter starts with the settings from
 * the owner's screenshots plus battery / grid settings that the button must never touch.
 *
 * Run alone (for the emulator test):  java FakeSunsynk 8765
 * Test-only extras: GET /__state (the inverter's settings now), /__expire (kill all tokens),
 * /__reset, /__denyWrites (answer the next writes like an account without permission).
 */
public class FakeSunsynk {
    public static final String EMAIL = "owner@example.com";
    public static final String PASSWORD = "Pa55-סיסמה!";
    public static final String SN = "2405040195";

    private final HttpServer server;
    private final KeyPair keys;
    private final String publicKey;
    private final Set<String> tokens = new HashSet<>();
    public volatile JSONObject settings = initialSettings();
    public final List<JSONObject> writes = new ArrayList<>();   // every body sent to /set
    public volatile boolean denyWrites = false;
    public volatile int logins = 0;
    public volatile double soc = 25;

    public FakeSunsynk(int port) throws Exception {
        KeyPairGenerator g = KeyPairGenerator.getInstance("RSA");
        g.initialize(2048);
        keys = g.generateKeyPair();
        publicKey = Base64.getEncoder().encodeToString(keys.getPublic().getEncoded());
        server = HttpServer.create(new InetSocketAddress("0.0.0.0", port), 0);
        server.createContext("/", this::handle);
    }

    public FakeSunsynk start() { server.start(); return this; }
    public void stop() { server.stop(0); }
    public int port() { return server.getAddress().getPort(); }
    public void expireTokens() { synchronized (tokens) { tokens.clear(); } }

    /** The owner's System Mode (from the screenshots) plus settings from other screens. */
    public static JSONObject initialSettings() {
        try {
            return new JSONObject("{"
                + "\"sn\":\"" + SN + "\",\"safetyType\":\"2\",\"battMode\":\"0\",\"solarSell\":\"0\",\"pvMaxLimit\":\"27500\","
                + "\"energyMode\":\"1\",\"peakAndVallery\":\"1\",\"sysWorkMode\":\"2\","
                + "\"sellTime1\":\"01:00\",\"sellTime2\":\"05:00\",\"sellTime3\":\"09:00\",\"sellTime4\":\"15:00\",\"sellTime5\":\"16:00\",\"sellTime6\":\"23:00\","
                + "\"sellTime1Pac\":\"25000\",\"sellTime2Pac\":\"25000\",\"sellTime3Pac\":\"25000\",\"sellTime4Pac\":\"25000\",\"sellTime5Pac\":\"25000\",\"sellTime6Pac\":\"25000\","
                + "\"cap1\":\"25\",\"cap2\":\"25\",\"cap3\":\"25\",\"cap4\":\"90\",\"cap5\":\"25\",\"cap6\":\"25\","
                + "\"sellTime1Volt\":\"49\",\"sellTime2Volt\":\"49\",\"sellTime3Volt\":\"49\",\"sellTime4Volt\":\"49\",\"sellTime5Volt\":\"49\",\"sellTime6Volt\":\"49\","
                + "\"zeroExportPower\":\"0\",\"solarMaxSellPower\":\"25000\","
                + "\"mondayOn\":true,\"tuesdayOn\":true,\"wednesdayOn\":true,\"thursdayOn\":true,\"fridayOn\":true,\"saturdayOn\":true,\"sundayOn\":true,"
                + "\"time1on\":true,\"time2on\":true,\"time3on\":true,\"time4on\":\"true\",\"time5on\":true,\"time6on\":true,"
                + "\"genTime1on\":false,\"genTime2on\":false,\"genTime3on\":false,\"genTime4on\":false,\"genTime5on\":false,\"genTime6on\":false,"
                // other screens: Battery Settings, Grid Settings, Auxiliary Load, Basic / Advanced
                + "\"batteryCap\":\"500\",\"batteryShutdownCap\":\"20\",\"batteryRestartCap\":\"40\",\"batteryLowCap\":\"25\","
                + "\"batteryMaxCurrentCharge\":\"240\",\"batteryMaxCurrentDischarge\":\"240\",\"batteryEfficiency\":\"98\","
                + "\"gridMaxCurrentCharge\":\"100\",\"gridPeakShaving\":\"0\",\"gridPeakPower\":\"8000\",\"gridFreq\":\"0\","
                + "\"genPeakShaving\":\"0\",\"genPeakPower\":\"8000\",\"genConnectGrid\":\"0\","
                + "\"beep\":\"1\",\"timeSync\":\"1\",\"lithiumMode\":\"0\",\"absorptionVolt\":\"57.6\",\"floatVolt\":\"55.2\""
                + "}");
        } catch (Exception e) { throw new RuntimeException(e); }
    }

    // ------------------------------------------------------------------ requests

    private void handle(HttpExchange ex) {
        try {
            URI uri = ex.getRequestURI();
            String path = uri.getPath();
            String q = uri.getRawQuery() == null ? "" : uri.getRawQuery();
            String body = readAll(ex.getRequestBody());

            switch (path) {
                case "/__state": send(ex, 200, settings.toString()); return;
                case "/__expire": expireTokens(); send(ex, 200, "{\"ok\":true}"); return;
                case "/__reset": settings = initialSettings(); writes.clear(); denyWrites = false; expireTokens(); soc = 25;
                    send(ex, 200, "{\"ok\":true}"); return;
                case "/__denyWrites": denyWrites = true; send(ex, 200, "{\"ok\":true}"); return;
                case "/__writes": send(ex, 200, "{\"count\":" + writes.size() + "}"); return;
            }

            if (path.equals("/anonymous/publicKey")) {
                String nonce = param(q, "nonce");
                if (!"sunsynk".equals(param(q, "source"))
                        || !md5("nonce=" + nonce + "&source=sunsynkPOWER_VIEW").equals(param(q, "sign"))) {
                    send(ex, 200, "{\"code\":1,\"msg\":\"sign error\",\"success\":false}");
                    return;
                }
                send(ex, 200, "{\"code\":0,\"msg\":\"Success\",\"data\":\"" + publicKey + "\",\"success\":true}");
                return;
            }

            if (path.equals("/oauth/token/new") && ex.getRequestMethod().equals("POST")) {
                JSONObject b = new JSONObject(body);
                String nonce = b.optString("nonce");
                boolean signOk = md5("nonce=" + nonce + "&source=sunsynk" + publicKey.substring(0, 10)).equals(b.optString("sign"));
                boolean fieldsOk = "password".equals(b.optString("grant_type")) && "csp-web".equals(b.optString("client_id"))
                        && "sunsynk".equals(b.optString("source"));
                if (!signOk || !fieldsOk) {
                    send(ex, 200, "{\"code\":1,\"msg\":\"sign error\",\"success\":false}");
                    return;
                }
                String pw;
                try {
                    Cipher c = Cipher.getInstance("RSA/ECB/PKCS1Padding");
                    c.init(Cipher.DECRYPT_MODE, keys.getPrivate());
                    pw = new String(c.doFinal(Base64.getDecoder().decode(b.optString("password"))), StandardCharsets.UTF_8);
                } catch (Exception e) {
                    pw = null;   // not encrypted with our key
                }
                if (!EMAIL.equals(b.optString("username")) || !PASSWORD.equals(pw)) {
                    send(ex, 200, "{\"code\":102,\"msg\":\"Incorrect username or password\",\"success\":false}");
                    return;
                }
                String t = UUID.randomUUID().toString();
                synchronized (tokens) { tokens.add(t); }
                logins++;
                send(ex, 200, "{\"code\":0,\"msg\":\"Success\",\"data\":{\"access_token\":\"" + t
                        + "\",\"token_type\":\"bearer\",\"expires_in\":604799,\"scope\":\"all\"},\"success\":true}");
                return;
            }

            // everything below needs a live token
            String auth = ex.getRequestHeaders().getFirst("Authorization");
            String tok = auth != null && auth.startsWith("Bearer ") ? auth.substring(7) : "";
            boolean live;
            synchronized (tokens) { live = tokens.contains(tok); }
            if (!live) {
                send(ex, 401, "{\"error\":\"invalid_token\",\"error_description\":\"Invalid access token\"}");
                return;
            }

            if (path.equals("/api/v1/inverters")) {
                send(ex, 200, "{\"code\":0,\"msg\":\"Success\",\"data\":{\"pageSize\":10,\"pageNumber\":1,\"total\":1,\"infos\":["
                        + "{\"id\":1,\"sn\":\"" + SN + "\",\"alias\":\"\",\"gsn\":\"E123\",\"status\":1,"
                        + "\"plant\":{\"id\":7,\"name\":\"הבית\"}}]},\"success\":true}");
                return;
            }
            if (path.equals("/api/v1/inverter/battery/" + SN + "/realtime")) {
                send(ex, 200, "{\"code\":0,\"msg\":\"Success\",\"data\":{\"soc\":\"" + soc + "\",\"power\":100,\"voltage\":\"52.1\"},\"success\":true}");
                return;
            }
            if (path.equals("/api/v1/common/setting/" + SN + "/read")) {
                send(ex, 200, "{\"code\":0,\"msg\":\"Success\",\"data\":" + settings + ",\"success\":true}");
                return;
            }
            if (path.equals("/api/v1/common/setting/" + SN + "/set") && ex.getRequestMethod().equals("POST")) {
                JSONObject b = new JSONObject(body);
                synchronized (writes) { writes.add(b); }
                if (denyWrites) {
                    send(ex, 200, "{\"code\":1,\"msg\":\"No permission\",\"success\":false}");
                    return;
                }
                JSONObject next = new JSONObject(settings.toString());
                for (String k : b.keySet()) {
                    if (k.equals("sn")) continue;
                    if (!next.has(k)) { send(ex, 200, "{\"code\":1,\"msg\":\"unknown field " + k + "\",\"success\":false}"); return; }
                    next.put(k, b.get(k));
                }
                settings = next;
                send(ex, 200, "{\"code\":0,\"msg\":\"Success\",\"success\":true}");
                return;
            }
            send(ex, 404, "{\"status\":404,\"error\":\"Not Found\",\"path\":\"" + path + "\"}");
        } catch (Exception e) {
            try { send(ex, 500, "{\"status\":500,\"error\":\"" + e + "\"}"); } catch (Exception ignored) {}
        }
    }

    // ------------------------------------------------------------------ helpers

    static String param(String q, String name) {
        for (String part : q.split("&")) {
            int i = part.indexOf('=');
            if (i > 0 && part.substring(0, i).equals(name)) return part.substring(i + 1);
        }
        return "";
    }

    static String md5(String s) throws Exception {
        byte[] d = MessageDigest.getInstance("MD5").digest(s.getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        for (byte x : d) sb.append(String.format("%02x", x));
        return sb.toString();
    }

    static String readAll(InputStream in) throws Exception {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
        return bo.toString("UTF-8");
    }

    static void send(HttpExchange ex, int status, String body) throws Exception {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json;charset=UTF-8");
        ex.sendResponseHeaders(status, b.length);
        try (OutputStream os = ex.getResponseBody()) { os.write(b); }
    }

    public static void main(String[] a) throws Exception {
        int port = a.length > 0 ? Integer.parseInt(a[0]) : 8765;
        new FakeSunsynk(port).start();
        System.out.println("Fake Sunsynk listening on " + port);
    }
}

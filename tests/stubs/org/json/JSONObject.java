package org.json;
import java.util.*;
/** Minimal stand-in for Android's org.json, only so the tests can run on a computer. */
public class JSONObject {
    public static final Object NULL = new Object() { public String toString() { return "null"; } };
    final LinkedHashMap<String, Object> m = new LinkedHashMap<>();
    public JSONObject() {}
    public JSONObject(String s) throws JSONException { Parser p = new Parser(s); Object o = p.value(); if (!(o instanceof JSONObject)) throw new JSONException("not an object"); m.putAll(((JSONObject) o).m); }
    public JSONObject put(String k, Object v) throws JSONException { m.put(k, v == null ? NULL : v); return this; }
    public JSONObject put(String k, int v) throws JSONException { m.put(k, v); return this; }
    public JSONObject put(String k, long v) throws JSONException { m.put(k, v); return this; }
    public JSONObject put(String k, boolean v) throws JSONException { m.put(k, v); return this; }
    public Object get(String k) throws JSONException { if (!m.containsKey(k)) throw new JSONException("no " + k); return m.get(k); }
    public Object opt(String k) { return m.get(k); }
    public Set<String> keySet() { return m.keySet(); }
    public Iterator<String> keys() { return m.keySet().iterator(); }
    public JSONObject remove(String k) { m.remove(k); return this; }
    public boolean has(String k) { return m.containsKey(k); }
    public boolean isNull(String k) { Object v = m.get(k); return v == null || v == NULL; }
    public int optInt(String k, int d) { Object v = m.get(k); if (v instanceof Number) return ((Number) v).intValue(); if (v instanceof String) try { return (int) Double.parseDouble((String) v); } catch (Exception e) {} return d; }
    public long optLong(String k, long d) { Object v = m.get(k); if (v instanceof Number) return ((Number) v).longValue(); if (v instanceof String) try { return (long) Double.parseDouble((String) v); } catch (Exception e) {} return d; }
    public double optDouble(String k, double d) { Object v = m.get(k); if (v instanceof Number) return ((Number) v).doubleValue(); if (v instanceof String) try { return Double.parseDouble((String) v); } catch (Exception e) {} return d; }
    public String optString(String k) { return optString(k, ""); }
    public String optString(String k, String d) { Object v = m.get(k); return v == null || v == NULL ? d : v.toString(); }
    public JSONObject optJSONObject(String k) { Object v = m.get(k); return v instanceof JSONObject ? (JSONObject) v : null; }
    public JSONArray optJSONArray(String k) { Object v = m.get(k); return v instanceof JSONArray ? (JSONArray) v : null; }
    static String q(Object v) {
        if (v instanceof String) { String s = (String) v; return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\""; }
        return String.valueOf(v);
    }
    public String toString() { StringBuilder b = new StringBuilder("{"); boolean f = true; for (Map.Entry<String, Object> e : m.entrySet()) { if (!f) b.append(','); f = false; b.append(q(e.getKey())).append(':').append(q(e.getValue())); } return b.append('}').toString(); }

    static class Parser {
        final String s; int i;
        Parser(String s) { this.s = s; }
        void ws() { while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++; }
        Object value() throws JSONException {
            ws(); char c = s.charAt(i);
            if (c == '{') { i++; JSONObject o = new JSONObject(); ws(); if (s.charAt(i) == '}') { i++; return o; }
                while (true) { ws(); String k = (String) value(); ws(); i++; o.m.put(k, value()); ws(); char d = s.charAt(i++); if (d == '}') return o; } }
            if (c == '[') { i++; JSONArray a = new JSONArray(); ws(); if (s.charAt(i) == ']') { i++; return a; }
                while (true) { a.put(value()); ws(); char d = s.charAt(i++); if (d == ']') return a; } }
            if (c == '"') { i++; StringBuilder b = new StringBuilder(); while (s.charAt(i) != '"') { char x = s.charAt(i++); if (x == '\\') { x = s.charAt(i++); if (x == 'n') x = '\n'; else if (x == 'u') { x = (char) Integer.parseInt(s.substring(i, i + 4), 16); i += 4; } } b.append(x); } i++; return b.toString(); }
            int st = i; while (i < s.length() && ",}] \n\t\r".indexOf(s.charAt(i)) < 0) i++;
            String t = s.substring(st, i);
            if (t.equals("true")) return true; if (t.equals("false")) return false; if (t.equals("null")) return NULL;
            if (t.contains(".")) return Double.parseDouble(t);
            long l = Long.parseLong(t); return l == (int) l ? (Object) (int) l : (Object) l;
        }
    }
}

package org.json;
import java.util.*;
public class JSONArray {
    final ArrayList<Object> l = new ArrayList<>();
    public int length() { return l.size(); }
    public JSONArray put(Object o) { l.add(o); return this; }
    public JSONObject optJSONObject(int i) { Object o = i < l.size() ? l.get(i) : null; return o instanceof JSONObject ? (JSONObject) o : null; }
    public String toString() { StringBuilder b = new StringBuilder("["); for (int i = 0; i < l.size(); i++) { if (i > 0) b.append(','); b.append(JSONObject.q(l.get(i))); } return b.append(']').toString(); }
}

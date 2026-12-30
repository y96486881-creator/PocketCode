package dev.spike.codex;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class J {
    private J() {}
    static JSONObject obj(Object... pairs) {
        JSONObject o = new JSONObject();
        for (int i = 0; i < pairs.length; i += 2) put(o, (String) pairs[i], pairs[i + 1]);
        return o;
    }
    static JSONObject put(JSONObject o, String k, Object v) {
        try { return o.put(k, v == null ? JSONObject.NULL : v); }
        catch (JSONException e) { throw new IllegalArgumentException("Invalid JSON value", e); }
    }
    static JSONArray arr(Object... values) {
        JSONArray a = new JSONArray();
        for (Object v : values) a.put(v);
        return a;
    }
    static JSONObject object(JSONObject o, String k) {
        JSONObject v = o == null ? null : o.optJSONObject(k);
        return v == null ? new JSONObject() : v;
    }
    static JSONArray array(JSONObject o, String k) {
        JSONArray a = o == null ? null : o.optJSONArray(k);
        return a == null ? new JSONArray() : a;
    }
    static String s(JSONObject o, String k) {
        return o == null || o.isNull(k) ? "" : o.optString(k, "");
    }
    static String clean(String text) {
        StringBuilder cleaned=new StringBuilder(text.length());
        for (int i=0;i<text.length();i++) {
            char c=text.charAt(i);
            if ((Character.isISOControl(c) && c!='\n' && c!='\t') || c=='\u061c' || c=='\u200e' || c=='\u200f'
                || (c>='\u202a' && c<='\u202e') || (c>='\u2066' && c<='\u2069')) continue;
            cleaned.append(c);
        }
        return cleaned.toString();
    }
    static String tail(String text, int max) {
        if (text.length() <= max) return text;
        int from = text.length() - max;
        if (Character.isLowSurrogate(text.charAt(from))) from++;
        return "[前文已截断]\n" + text.substring(from);
    }
    static String safeCode(String s) {
        return s.matches("[A-Za-z0-9_./:-]{1,90}") ? s : "unreported";
    }
}

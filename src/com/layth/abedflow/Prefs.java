package com.layth.abedflow;

import android.content.Context;
import android.content.SharedPreferences;

/** All settings live only on the phone (private SharedPreferences). */
public class Prefs {
    private static final String NAME = "abedflow";
    public static final String DEFAULT_BASE_URL = "https://api.deepseek.com";
    public static final String DEFAULT_MODEL = "deepseek-chat";

    private final SharedPreferences sp;

    public Prefs(Context c) {
        sp = c.getSharedPreferences(NAME, Context.MODE_PRIVATE);
    }

    public String apiKey() { return sp.getString("api_key", ""); }
    public void setApiKey(String v) { sp.edit().putString("api_key", v.trim()).apply(); }

    public String baseUrl() {
        String v = sp.getString("base_url", DEFAULT_BASE_URL);
        return (v == null || v.trim().isEmpty()) ? DEFAULT_BASE_URL : v.trim();
    }
    public void setBaseUrl(String v) { sp.edit().putString("base_url", v.trim()).apply(); }

    public String model() {
        String v = sp.getString("model", DEFAULT_MODEL);
        return (v == null || v.trim().isEmpty()) ? DEFAULT_MODEL : v.trim();
    }
    public void setModel(String v) { sp.edit().putString("model", v.trim()).apply(); }

    /** "auto", "ar", or "en" */
    public String language() { return sp.getString("language", "ar-iq"); }
    public void setLanguage(String v) { sp.edit().putString("language", v).apply(); }

    /**
     * Auto-insert (default ON): after dictation, type the cleaned text
     * straight into the focused field of the front app (needs the
     * accessibility insert service). Off = always show the preview card.
     */
    public boolean autoInsert() { return sp.getBoolean("auto_insert", true); }
    public void setAutoInsert(boolean v) {
        sp.edit().putBoolean("auto_insert", v).apply();
    }

    /** One-time hint on the preview card when direct insert is off. */
    public boolean insertHintShown() { return sp.getBoolean("insert_hint_shown", false); }
    public void setInsertHintShown() {
        sp.edit().putBoolean("insert_hint_shown", true).apply();
    }

    public int bubbleX() { return sp.getInt("bubble_x", 24); }
    public int bubbleY() { return sp.getInt("bubble_y", 420); }
    public void setBubblePos(int x, int y) {
        sp.edit().putInt("bubble_x", x).putInt("bubble_y", y).apply();
    }
}

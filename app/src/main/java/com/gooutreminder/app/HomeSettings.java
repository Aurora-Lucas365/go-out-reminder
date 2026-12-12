package com.gooutreminder.app;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;

import java.util.ArrayList;
import java.util.List;

final class HomeSettings {
    private static final String PREFERENCES = "home_settings";
    private static final String HOME_SSID = "home_ssid";
    private static final String ITEMS = "items";

    private HomeSettings() {}

    static String getHomeSsid(Context context) {
        return preferences(context).getString(HOME_SSID, "");
    }

    static void setHomeSsid(Context context, String ssid) {
        preferences(context).edit().putString(HOME_SSID, ssid).apply();
    }

    static List<String> getItems(Context context) {
        List<String> items = new ArrayList<>();
        String saved = preferences(context).getString(ITEMS, "[]");
        try {
            JSONArray entries = new JSONArray(saved);
            for (int index = 0; index < entries.length(); index++) {
                String item = entries.optString(index, "");
                if (!item.trim().isEmpty()) {
                    items.add(item);
                }
            }
        } catch (JSONException ignored) {
            // A corrupted list leaves editing available so the user can recreate it.
        }
        return items;
    }

    static void setItems(Context context, List<String> items) {
        JSONArray entries = new JSONArray();
        for (String item : items) {
            entries.put(item);
        }
        preferences(context).edit().putString(ITEMS, entries.toString()).apply();
    }

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE);
    }
}

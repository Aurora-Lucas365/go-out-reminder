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

    static final String DEFAULT = "家里";

    static List<String> places(Context context) {
        List<String> names = new ArrayList<>(preferences(context)
                .getStringSet("places", java.util.Collections.emptySet()));
        names.sort(String::compareTo);
        names.add(0, DEFAULT);
        return names;
    }

    static boolean addPlace(Context context, String name) {
        if (name.isEmpty() || places(context).contains(name)) return false;
        java.util.Set<String> names = new java.util.HashSet<>(places(context));
        names.remove(DEFAULT);
        names.add(name);
        preferences(context).edit().putStringSet("places", names).apply();
        return true;
    }

    static void removePlace(Context context, String name) {
        if (DEFAULT.equals(name)) return;
        java.util.Set<String> names = new java.util.HashSet<>(places(context));
        names.remove(DEFAULT);
        names.remove(name);
        preferences(context).edit().putStringSet("places", names)
                .remove("items:" + name).remove("wifi:" + name).apply();
    }

    static java.util.Set<String> networks(Context context, String place) {
        SharedPreferences prefs = preferences(context);
        java.util.Set<String> result = new java.util.TreeSet<>(
                prefs.getStringSet("wifi:" + place, java.util.Collections.emptySet()));
        if (DEFAULT.equals(place) && !prefs.contains("wifi:" + place)) {
            String legacy = prefs.getString(HOME_SSID, "");
            if (!legacy.isEmpty()) result.add(legacy);
        }
        return result;
    }

    static void setNetworks(Context context, String place, java.util.Set<String> networks) {
        SharedPreferences.Editor editor = preferences(context).edit()
                .putStringSet("wifi:" + place, networks);
        if (DEFAULT.equals(place)) editor.remove(HOME_SSID);
        editor.apply();
    }

    static String lookup(Context context, String ssid) {
        for (String place : places(context)) {
            if (networks(context, place).contains(ssid)) return place;
        }
        return "";
    }

    static boolean configured(Context context) {
        for (String place : places(context)) {
            if (!networks(context, place).isEmpty()) return true;
        }
        return false;
    }

    static String itemKey(String place) {
        return DEFAULT.equals(place) ? ITEMS : "items:" + place;
    }

    static List<String> getItems(Context context, String place) {
        List<String> items = new ArrayList<>();
        String saved = preferences(context).getString(itemKey(place), "[]");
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

    static void setItems(Context context, String place, List<String> items) {
        JSONArray entries = new JSONArray();
        for (String item : items) {
            entries.put(item);
        }
        preferences(context).edit().putString(itemKey(place), entries.toString()).apply();
    }

    static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE);
    }
}

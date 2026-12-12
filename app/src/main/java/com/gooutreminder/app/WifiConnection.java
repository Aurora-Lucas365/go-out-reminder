package com.gooutreminder.app;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.LocationManager;
import android.net.NetworkCapabilities;
import android.net.wifi.SupplicantState;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;

final class WifiConnection {
    private WifiConnection() {}

    static boolean hasRequiredPermissions(Context context) {
        return context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)
                == PackageManager.PERMISSION_GRANTED
                && context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
                == PackageManager.PERMISSION_GRANTED;
    }

    static boolean isLocationEnabled(Context context) {
        LocationManager location = context.getSystemService(LocationManager.class);
        return location != null && location.isLocationEnabled();
    }

    // The app binds the current primary Wi-Fi via an explicit user action in the foreground.
    @SuppressWarnings("deprecation")
    static String readConnectedSsid(Context context) {
        if (!hasRequiredPermissions(context) || !isLocationEnabled(context)) {
            return "";
        }
        WifiManager wifi = context.getApplicationContext().getSystemService(WifiManager.class);
        if (wifi == null || !wifi.isWifiEnabled()) {
            return "";
        }
        try {
            WifiInfo info = wifi.getConnectionInfo();
            if (info != null && info.getSupplicantState() == SupplicantState.COMPLETED) {
                return readSsid(info);
            }
        } catch (SecurityException denied) {
            // Permission can change between the initial check and the system call.
            return "";
        }
        return "";
    }

    static String readSsid(NetworkCapabilities capabilities) {
        if (capabilities.getTransportInfo() instanceof WifiInfo) {
            return readSsid((WifiInfo) capabilities.getTransportInfo());
        }
        return "";
    }

    private static String readSsid(WifiInfo info) {
        String ssid = info.getSSID();
        if (ssid == null || WifiManager.UNKNOWN_SSID.equals(ssid)) {
            return "";
        }
        if (ssid.length() >= 2 && ssid.startsWith("\"") && ssid.endsWith("\"")) {
            return ssid.substring(1, ssid.length() - 1);
        }
        return ssid;
    }
}

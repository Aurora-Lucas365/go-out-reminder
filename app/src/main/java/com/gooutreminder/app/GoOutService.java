package com.gooutreminder.app;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.location.LocationManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class GoOutService extends Service {
    static final String ACTION_STATUS_CHANGED = "com.gooutreminder.app.MONITOR_STATUS_CHANGED";
    static final String EXTRA_SHOW_CHECKLIST = "open_checklist";
    static final String EXTRA_DEPARTURE_ID = "departure_id";
    private static final String ACTION_STOP = "com.gooutreminder.app.STOP_MONITORING";
    private static final String MONITOR_CHANNEL = "monitoring";
    private static final String DEPARTURE_CHANNEL = "departure_alerts";
    private static final String TAG = "GoOutReminder";
    private static final int ONGOING_NOTIFICATION = 1;
    private static final int DEPARTURE_NOTIFICATION = 2;
    private static final long CONFIRMATION_DELAY_MS = 10_000;
    private static final long SWITCH_WINDOW_MS = 120_000;

    private static volatile boolean running;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Map<Network, String> wifiSsids = new HashMap<>();
    private final Runnable confirmDeparture = this::confirmDeparture;
    private final BroadcastReceiver locationReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (!WifiConnection.isLocationEnabled(context)) {
                stopSelf();
            }
        }
    };

    private ConnectivityManager connectivity;
    private ConnectivityManager.NetworkCallback wifiCallback;
    private ConnectivityManager.NetworkCallback routeCallback;
    private PowerManager.WakeLock confirmationWakeLock;
    private String homeSsid;
    private Network defaultNetwork;
    private NetworkCapabilities defaultCapabilities;
    private long departureStartedAt;
    private boolean departurePending;
    private boolean confirmationScheduled;
    private boolean locationReceiverRegistered;

    static boolean start(Context context) {
        if (!canMonitor(context)) {
            return false;
        }
        try {
            context.startForegroundService(new Intent(context, GoOutService.class));
            return true;
        } catch (SecurityException | IllegalStateException unavailable) {
            Log.w(TAG, "Foreground monitoring could not be started", unavailable);
            return false;
        }
    }

    static void stop(Context context) {
        context.stopService(new Intent(context, GoOutService.class));
    }

    static boolean isRunning() {
        return running;
    }

    static boolean notificationsAvailable(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            return false;
        }
        NotificationManager notifications = context.getSystemService(NotificationManager.class);
        if (notifications == null || !notifications.areNotificationsEnabled()) {
            return false;
        }
        return channelEnabled(notifications, MONITOR_CHANNEL)
                && channelEnabled(notifications, DEPARTURE_CHANNEL);
    }

    private static boolean channelEnabled(NotificationManager manager, String id) {
        NotificationChannel channel = manager.getNotificationChannel(id);
        return channel == null || channel.getImportance() != NotificationManager.IMPORTANCE_NONE;
    }

    private static boolean canMonitor(Context context) {
        return !HomeSettings.getHomeSsid(context).isEmpty()
                && WifiConnection.hasRequiredPermissions(context)
                && WifiConnection.isLocationEnabled(context)
                && notificationsAvailable(context);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        if (running) {
            return START_NOT_STICKY;
        }
        homeSsid = HomeSettings.getHomeSsid(this);
        try {
            createNotificationChannels();
            startForeground(ONGOING_NOTIFICATION, makeOngoingNotification(),
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
            if (!canMonitor(this)) {
                publishStatus(false);
                stopSelf(startId);
                return START_NOT_STICKY;
            }
            PowerManager power = getSystemService(PowerManager.class);
            if (power != null && checkSelfPermission(Manifest.permission.WAKE_LOCK)
                    == PackageManager.PERMISSION_GRANTED) {
                confirmationWakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK,
                        "GoOutReminder:network-confirmation");
                confirmationWakeLock.setReferenceCounted(false);
            }
            registerNetworkCallbacks();
            IntentFilter locationFilter = new IntentFilter(LocationManager.MODE_CHANGED_ACTION);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(locationReceiver, locationFilter, Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(locationReceiver, locationFilter);
            }
            locationReceiverRegistered = true;
            publishStatus(true);
        } catch (SecurityException | IllegalStateException unavailable) {
            Log.w(TAG, "Network monitoring is unavailable", unavailable);
            publishStatus(false);
            stopSelf(startId);
        }
        return START_NOT_STICKY;
    }

    private void registerNetworkCallbacks() {
        connectivity = getSystemService(ConnectivityManager.class);
        if (connectivity == null) {
            throw new IllegalStateException("Missing Android connectivity service");
        }
        NetworkRequest wifiNetworks = new NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .build();
        ConnectivityManager.NetworkCallback wifi = newWifiCallback();
        connectivity.registerNetworkCallback(wifiNetworks, wifi, handler);
        wifiCallback = wifi;

        ConnectivityManager.NetworkCallback route = new ConnectivityManager.NetworkCallback() {
            @Override
            public void onAvailable(Network network) {
                defaultNetwork = network;
                defaultCapabilities = null;
                updateConfirmation();
            }

            @Override
            public void onCapabilitiesChanged(Network network, NetworkCapabilities capabilities) {
                if (network.equals(defaultNetwork)) {
                    defaultCapabilities = capabilities;
                    updateConfirmation();
                }
            }

            @Override
            public void onLost(Network network) {
                if (network.equals(defaultNetwork)) {
                    defaultNetwork = null;
                    defaultCapabilities = null;
                    updateConfirmation();
                }
            }
        };
        connectivity.registerDefaultNetworkCallback(route, handler);
        routeCallback = route;
    }

    private ConnectivityManager.NetworkCallback newWifiCallback() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return new WifiCallback(ConnectivityManager.NetworkCallback.FLAG_INCLUDE_LOCATION_INFO);
        }
        return new WifiCallback();
    }

    private final class WifiCallback extends ConnectivityManager.NetworkCallback {
        WifiCallback() {}

        WifiCallback(int flags) {
            super(flags);
        }

        @Override
        public void onCapabilitiesChanged(Network network, NetworkCapabilities capabilities) {
            String ssid = WifiConnection.readSsid(capabilities);
            if (ssid.isEmpty() && Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                ssid = WifiConnection.readConnectedSsid(GoOutService.this);
            }
            if (ssid.isEmpty()) {
                return;
            }
            String previous = wifiSsids.put(network, ssid);
            if (homeSsid.equals(ssid)) {
                departurePending = false;
            } else {
                recordHomeLoss(previous);
            }
            updateConfirmation();
        }

        @Override
        public void onLost(Network network) {
            recordHomeLoss(wifiSsids.remove(network));
            updateConfirmation();
        }
    }

    private void recordHomeLoss(String previousSsid) {
        if (homeSsid.equals(previousSsid) && !wifiSsids.containsValue(homeSsid)) {
            departurePending = true;
            departureStartedAt = SystemClock.elapsedRealtime();
        }
    }

    private void updateConfirmation() {
        if (departurePending && (switchWindowExpired() || anotherNetworkBecameDefault())) {
            departurePending = false;
        }
        if (!canConfirmDeparture()) {
            cancelConfirmation();
            return;
        }
        if (!confirmationScheduled) {
            confirmationScheduled = true;
            if (confirmationWakeLock != null) {
                confirmationWakeLock.acquire(CONFIRMATION_DELAY_MS + 2_000);
            }
            handler.postDelayed(confirmDeparture, CONFIRMATION_DELAY_MS);
        }
    }

    private boolean anotherNetworkBecameDefault() {
        if (defaultCapabilities == null) {
            return false;
        }
        if (defaultCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) {
            return true;
        }
        if (!defaultCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
            return false;
        }
        // The old Wi-Fi route may still be reported while the two network callbacks catch up.
        String ssid = wifiSsids.get(defaultNetwork);
        if (ssid != null && !homeSsid.equals(ssid)) {
            return true;
        }
        return defaultCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                && !wifiSsids.isEmpty() && !wifiSsids.containsValue(homeSsid);
    }

    private boolean switchWindowExpired() {
        return SystemClock.elapsedRealtime() - departureStartedAt > SWITCH_WINDOW_MS;
    }

    private boolean canConfirmDeparture() {
        return running && departurePending && !switchWindowExpired()
                && defaultCapabilities != null
                && defaultCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
                && !defaultCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                && !defaultCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET);
    }

    private void confirmDeparture() {
        confirmationScheduled = false;
        try {
            if (!canConfirmDeparture()) {
                return;
            }
            departurePending = false;
            if (!canMonitor(this)) {
                stopSelf();
                return;
            }
            if (!homeSsid.equals(WifiConnection.readConnectedSsid(this))) {
                notifyDeparture();
            }
        } finally {
            releaseWakeLock();
        }
    }

    private void cancelConfirmation() {
        if (confirmationScheduled) {
            handler.removeCallbacks(confirmDeparture);
            confirmationScheduled = false;
        }
        releaseWakeLock();
    }

    private void releaseWakeLock() {
        if (confirmationWakeLock != null && confirmationWakeLock.isHeld()) {
            confirmationWakeLock.release();
        }
    }

    private void createNotificationChannels() {
        NotificationManager notifications = getSystemService(NotificationManager.class);
        NotificationChannel monitor = new NotificationChannel(
                MONITOR_CHANNEL, "出门监测状态", NotificationManager.IMPORTANCE_LOW);
        monitor.setDescription("自动出门提醒开启期间的常驻通知");
        monitor.setShowBadge(false);
        NotificationChannel departure = new NotificationChannel(
                DEPARTURE_CHANNEL, "出门物品提醒", NotificationManager.IMPORTANCE_DEFAULT);
        departure.setDescription("离开家中 Wi-Fi 并切换到移动数据时提醒");
        notifications.createNotificationChannel(monitor);
        notifications.createNotificationChannel(departure);
    }

    private Notification makeOngoingNotification() {
        Intent stop = new Intent(this, GoOutService.class).setAction(ACTION_STOP);
        PendingIntent stopMonitoring = PendingIntent.getService(this, 0, stop,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Builder(this, MONITOR_CHANNEL)
                .setSmallIcon(R.drawable.ic_reminder)
                .setContentTitle("出门提醒运行中")
                .setContentText("断开家中 Wi-Fi 并切到移动数据时提醒")
                .setContentIntent(openApp(false))
                .setDeleteIntent(stopMonitoring)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setCategory(Notification.CATEGORY_SERVICE)
                .addAction(new Notification.Action.Builder(
                        null, "停止监测", stopMonitoring).build())
                .build();
    }

    private void notifyDeparture() {
        List<String> items = HomeSettings.getItems(this);
        String message = items.isEmpty()
                ? "点开通知，设置你的随身物品清单"
                : String.join("、", items);
        Notification reminder = new Notification.Builder(this, DEPARTURE_CHANNEL)
                .setSmallIcon(R.drawable.ic_reminder)
                .setContentTitle("出门带齐随身物品")
                .setContentText(message)
                .setStyle(new Notification.BigTextStyle().bigText(message))
                .setContentIntent(openApp(true))
                .setCategory(Notification.CATEGORY_REMINDER)
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setAutoCancel(true)
                .build();
        getSystemService(NotificationManager.class).notify(DEPARTURE_NOTIFICATION, reminder);
    }

    private PendingIntent openApp(boolean checklist) {
        Intent launch = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if (checklist) {
            launch.putExtra(EXTRA_SHOW_CHECKLIST, true);
            launch.putExtra(EXTRA_DEPARTURE_ID, UUID.randomUUID().toString());
        }
        return PendingIntent.getActivity(this, checklist ? 2 : 1, launch,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private void publishStatus(boolean active) {
        running = active;
        sendBroadcast(new Intent(ACTION_STATUS_CHANGED).setPackage(getPackageName()));
    }

    @Override
    public void onDestroy() {
        publishStatus(false);
        cancelConfirmation();
        if (wifiCallback != null) {
            connectivity.unregisterNetworkCallback(wifiCallback);
        }
        if (routeCallback != null) {
            connectivity.unregisterNetworkCallback(routeCallback);
        }
        if (locationReceiverRegistered) {
            unregisterReceiver(locationReceiver);
        }
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}

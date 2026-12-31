package dev.mockloc.helper;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.location.Criteria;
import android.location.Location;
import android.location.LocationManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

/**
 * Injects mocked locations into the system LocationManagerService via test
 * providers for both "gps" and "network". Controlled either by MainActivity or
 * by adb:
 *
 *   adb shell am start-foreground-service -n dev.mockloc.helper/.MockLocationService \
 *       --es lng 116.4074 --es lat 39.9042 --es accuracy 5 --es speed 0 --es bearing 0
 *   adb shell am stopservice -n dev.mockloc.helper/.MockLocationService
 */
public class MockLocationService extends Service {
    private static final String TAG = "MockLocHelper";
    private static final String CHANNEL_ID = "mockloc_helper";
    private static final int NOTIFICATION_ID = 1;
    private static final long UPDATE_INTERVAL_MS = 1000L;

    private static final String[] PROVIDERS = {
            LocationManager.GPS_PROVIDER,
            LocationManager.NETWORK_PROVIDER
    };

    /** Shared with MainActivity (same process) for start/stop button state. */
    public static volatile boolean isRunning = false;
    public static volatile double currentLat = 39.9042;
    public static volatile double currentLng = 116.4074;
    public static volatile float currentAccuracy = 5f;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private LocationManager locationManager;
    private boolean providersReady = false;
    private int ticks = 0;

    private double lat = 39.9042;
    private double lng = 116.4074;
    private float accuracy = 5f;
    private float altitude = 10f;
    private float speed = 0f;
    private float bearing = 0f;

    private final Runnable updateTask = new Runnable() {
        @Override
        public void run() {
            try {
                pushLocation();
            } catch (SecurityException e) {
                Log.e(TAG, "Mock location permission denied", e);
                updateNotification("模拟位置失败：未授权 mock_location");
                stopSelf();
                return;
            } catch (Exception e) {
                Log.e(TAG, "Failed to push mock location", e);
            }
            handler.postDelayed(this, UPDATE_INTERVAL_MS);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        createChannel();
        startForeground(NOTIFICATION_ID, buildNotification("模拟位置已启动"));
        locationManager = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        try {
            installTestProviders();
            providersReady = true;
            isRunning = true;
        } catch (SecurityException e) {
            Log.e(TAG, "addTestProvider denied; grant mock_location first", e);
            updateNotification("失败：请在开发者选项选择本应用为模拟位置应用");
            stopSelf();
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null) {
            lat = readDouble(intent, "lat", lat);
            lng = readDouble(intent, "lng", lng);
            accuracy = (float) readDouble(intent, "accuracy", accuracy);
            altitude = (float) readDouble(intent, "altitude", altitude);
            speed = (float) readDouble(intent, "speed", speed);
            bearing = (float) readDouble(intent, "bearing", bearing);
        }
        currentLat = lat;
        currentLng = lng;
        currentAccuracy = accuracy;
        handler.removeCallbacks(updateTask);
        if (providersReady) {
            handler.post(updateTask);
            updateNotification(String.format("模拟位置（经度,纬度）：%.6f, %.6f", lng, lat));
        }
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        isRunning = false;
        handler.removeCallbacks(updateTask);
        removeTestProviders();
        super.onDestroy();
    }

    /**
     * Installs both "gps" and "network" test providers and forces them enabled
     * regardless of the system location switches. Each provider is handled
     * independently so a ROM-specific failure on one does not kill the other.
     */
    private void installTestProviders() {
        int installed = 0;
        for (String provider : PROVIDERS) {
            try {
                installOneTestProvider(provider);
                installed++;
            } catch (SecurityException e) {
                throw e;
            } catch (Exception e) {
                Log.w(TAG, "Retrying test provider " + provider, e);
                try {
                    installOneTestProvider(provider);
                    installed++;
                } catch (Exception retry) {
                    Log.e(TAG, "Cannot install test provider " + provider, retry);
                }
            }
        }
        if (installed == 0) {
            throw new IllegalStateException("No test provider could be installed");
        }
        Log.i(TAG, "Test providers installed: " + installed + "/" + PROVIDERS.length);
    }

    private void installOneTestProvider(String provider) {
        try {
            locationManager.removeTestProvider(provider);
        } catch (Exception ignored) {
            // Not installed yet.
        }
        locationManager.addTestProvider(
                provider,
                false,   // requiresNetwork
                LocationManager.GPS_PROVIDER.equals(provider), // requiresSatellite
                false,   // requiresCell
                false,   // hasMonetaryCost
                true,    // supportsAltitude
                true,    // supportsSpeed
                true,    // supportsBearing
                Criteria.POWER_HIGH,
                Criteria.ACCURACY_FINE);
        locationManager.setTestProviderEnabled(provider, true);
    }

    private void removeTestProviders() {
        if (locationManager == null) return;
        for (String provider : PROVIDERS) {
            try {
                locationManager.setTestProviderEnabled(provider, false);
                locationManager.removeTestProvider(provider);
            } catch (Exception ignored) {
                // Best effort cleanup.
            }
        }
    }

    private void pushLocation() {
        // Re-assert enabled state periodically in case the ROM turns a provider off.
        if (++ticks % 10 == 0) {
            for (String provider : PROVIDERS) {
                try {
                    locationManager.setTestProviderEnabled(provider, true);
                } catch (Exception ignored) {
                    // Retried on the next tick.
                }
            }
        }
        for (String provider : PROVIDERS) {
            Location loc = new Location(provider);
            loc.setLatitude(lat);
            loc.setLongitude(lng);
            loc.setAccuracy(accuracy);
            loc.setAltitude(altitude);
            loc.setSpeed(speed);
            loc.setBearing(bearing);
            loc.setTime(System.currentTimeMillis());
            loc.setElapsedRealtimeNanos(SystemClock.elapsedRealtimeNanos());
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                loc.setVerticalAccuracyMeters(accuracy);
                loc.setSpeedAccuracyMetersPerSecond(1f);
                loc.setBearingAccuracyDegrees(1f);
            }
            locationManager.setTestProviderLocation(provider, loc);
        }
    }

    private static double readDouble(Intent intent, String key, double defValue) {
        if (!intent.hasExtra(key)) return defValue;
        Object value = intent.getExtras().get(key);
        if (value instanceof Number) return ((Number) value).doubleValue();
        try {
            return Double.parseDouble(String.valueOf(value));
        } catch (NumberFormatException e) {
            return defValue;
        }
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "Mock Location Helper", NotificationManager.IMPORTANCE_LOW);
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) nm.createNotificationChannel(channel);
        }
    }

    private Notification buildNotification(String text) {
        Notification.Builder builder;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            builder = new Notification.Builder(this, CHANNEL_ID);
        } else {
            builder = new Notification.Builder(this);
        }
        return builder
                .setSmallIcon(android.R.drawable.ic_menu_mylocation)
                .setContentTitle("MockLoc Helper")
                .setContentText(text)
                .setOngoing(true)
                .build();
    }

    private void updateNotification(String text) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) nm.notify(NOTIFICATION_ID, buildNotification(text));
    }
}

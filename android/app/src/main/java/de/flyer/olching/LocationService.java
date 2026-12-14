package de.flyer.olching;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

import java.util.ArrayList;

/** Keeps GPS running with the screen off and buffers every fix until the page has read it. */
public class LocationService extends Service implements LocationListener {

    public interface FixListener { void onFix(long seq, double lat, double lon, float acc); }

    static final ArrayList<double[]> BUFFER = new ArrayList<>();
    static volatile FixListener listener;
    static volatile boolean running;
    private static final int MAX_BUFFER = 8000;
    private static final String CHANNEL = "tracking";

    private LocationManager lm;
    private PowerManager.WakeLock wakeLock;
    private long lastSeq;

    static String drain(long after) {
        StringBuilder sb = new StringBuilder("[");
        synchronized (BUFFER) {
            boolean firstItem = true;
            for (double[] f : BUFFER) {
                if ((long) f[0] <= after) continue;
                if (!firstItem) sb.append(',');
                firstItem = false;
                sb.append('[').append((long) f[0]).append(',').append(f[1]).append(',').append(f[2]).append(',').append(f[3]).append(']');
            }
        }
        return sb.append(']').toString();
    }

    @Override
    public void onCreate() {
        super.onCreate();
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "Laufweg-Aufzeichnung", NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, CHANNEL)
                .setContentTitle("Flyer Olching")
                .setContentText("Die Runde läuft, der Standort wird aufgezeichnet.")
                .setSmallIcon(R.drawable.ic_stat)
                .setOngoing(true)
                .setContentIntent(open)
                .build();
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
        } else {
            startForeground(1, n);
        }
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "flyer:tracking");
        wakeLock.acquire(5 * 60 * 60 * 1000L);
        lm = (LocationManager) getSystemService(LOCATION_SERVICE);
        try {
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 2000L, 2f, this, Looper.getMainLooper());
            running = true;
        } catch (SecurityException | IllegalArgumentException e) {
            stopSelf();
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public void onLocationChanged(Location l) {
        long seq = Math.max(System.currentTimeMillis(), lastSeq + 1);
        lastSeq = seq;
        float acc = l.hasAccuracy() ? l.getAccuracy() : 50f;
        synchronized (BUFFER) {
            BUFFER.add(new double[]{seq, l.getLatitude(), l.getLongitude(), acc});
            if (BUFFER.size() > MAX_BUFFER) BUFFER.subList(0, BUFFER.size() - MAX_BUFFER).clear();
        }
        FixListener fl = listener;
        if (fl != null) fl.onFix(seq, l.getLatitude(), l.getLongitude(), acc);
    }

    @Override public void onStatusChanged(String provider, int status, Bundle extras) { }
    @Override public void onProviderEnabled(String provider) { }
    @Override public void onProviderDisabled(String provider) { }

    @Override
    public void onDestroy() {
        running = false;
        try { lm.removeUpdates(this); } catch (Exception ignored) { }
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}

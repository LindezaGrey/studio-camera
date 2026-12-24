package de.studio.camera;

import android.Manifest;
import android.app.*;
import android.content.Intent;
import android.content.pm.*;
import android.net.*;
import android.os.*;
import android.util.Log;
import java.net.*;
import java.security.SecureRandom;
import java.util.*;

public final class StreamService extends Service {
    static volatile boolean active;
    static volatile String url, pin, failure;
    private HandlerThread worker;
    private Handler handler;
    private Studio studio;
    private WebServer server;
    private PowerManager.WakeLock lock;
    private volatile boolean stopped;

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (worker != null) return START_NOT_STICKY;
        failure = null;
        active = true;
        boolean audio = checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED;
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel("live","Stream",NotificationManager.IMPORTANCE_LOW));
        PendingIntent open = PendingIntent.getActivity(this,0,new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification notification = new Notification.Builder(this,"live").setSmallIcon(R.drawable.icon)
                .setContentTitle("Studio Camera").setContentText("Stream aktiv · Zum Stoppen App öffnen")
                .setOngoing(true).setContentIntent(open).build();
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                startForeground(1,notification,ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA |
                        (audio ? ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE : 0));
            } else {
                startForeground(1,notification);
            }
        } catch (RuntimeException e) {
            fail("Öffne die App und erlaube den Kamerazugriff.");
            return START_NOT_STICKY;
        }
        worker = new HandlerThread("StudioCamera");
        worker.start();
        handler = new Handler(worker.getLooper());
        lock = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "StudioCamera:stream");
        lock.acquire();
        handler.post(() -> {
            try {
                String address = lanAddress();
                if (address == null) {
                    fail("Verbinde das Smartphone mit dem WLAN und starte den Stream erneut.");
                    return;
                }
                pin = String.format(Locale.ROOT,"%06d",new SecureRandom().nextInt(1000000));
                studio = new Studio(this, handler, audio, this::fail);
                server = new WebServer(this,studio,address,pin);
                studio.start();
                server.start();
                if (!stopped) url = "http://" + address + ":8080";
                checkNetwork(address);
            } catch (Exception e) {
                Log.e("Studio","Start",e);
                fail("Start fehlgeschlagen. Prüfe Kamera, WLAN und Port 8080.");
            }
        });
        return START_NOT_STICKY;
    }

    private String lanAddress() {
        ConnectivityManager manager = getSystemService(ConnectivityManager.class);
        for (Network network : manager.getAllNetworks()) {
            NetworkCapabilities c = manager.getNetworkCapabilities(network);
            LinkProperties props = manager.getLinkProperties(network);
            if (c == null || props == null || !(c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                    || c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET))) continue;
            for (LinkAddress link : props.getLinkAddresses()) {
                InetAddress a = link.getAddress();
                if (a instanceof Inet4Address && a.isSiteLocalAddress()) return a.getHostAddress();
            }
        }
        return null;
    }
    private void checkNetwork(String address) {
        handler.postDelayed(() -> {
            if (stopped) return;
            if (address.equals(lanAddress())) checkNetwork(address);
            else fail("Die Netzwerkadresse hat sich geändert. Starte den Stream erneut.");
        },3000);
    }
    private void fail(String message) {
        if (stopped) return;
        failure = message;
        stopSelf();
    }
    @Override public void onDestroy() {
        stopped = true;
        url = null;
        active = false;
        if (handler != null) handler.post(() -> {
            try {
                if (server != null) server.close();
                if (studio != null) studio.close();
            } finally {
                worker.quitSafely();
                if (lock.isHeld()) lock.release();
            }
        });
        super.onDestroy();
    }
}

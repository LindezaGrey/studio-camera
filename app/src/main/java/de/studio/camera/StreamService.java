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
    static volatile StreamService instance;
    static volatile String failure;
    static volatile boolean closing;
    volatile String url, pin;
    volatile boolean ready;
    Recordings recordings;
    private HandlerThread worker;
    private Handler handler;
    private Studio studio;
    private volatile WebServer server;
    private PowerManager.WakeLock lock;
    private volatile boolean stopped;
    private String previousState;
    private PendingIntent open;

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (worker != null) return START_NOT_STICKY;
        if (closing || intent == null) { stopSelf(); return START_NOT_STICKY; }
        failure = null;
        boolean audio = checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED;
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel("live","Stream",NotificationManager.IMPORTANCE_LOW));
        open = PendingIntent.getActivity(this,0,new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        try {
            Notification n = notification("Startet …");
            if (Build.VERSION.SDK_INT >= 30) {
                int type = ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA | (audio ? ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE : 0);
                startForeground(1,n,type);
            } else startForeground(1,n);
        } catch (RuntimeException e) {
            fail("Öffne die App und prüfe die Berechtigungen.");
            return START_NOT_STICKY;
        }
        worker = new HandlerThread("StudioCamera");
        worker.start();
        handler = new Handler(worker.getLooper());
        recordings = new Recordings(this, () -> handler.post(this::changed));
        instance = this;
        lock = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "StudioCamera:stream");
        lock.acquire();
        handler.post(() -> {
            try {
                if (stopped) return;
                String address = lanAddress();
                pin = String.format(Locale.ROOT,"%06d",new SecureRandom().nextInt(1000000));
                studio = new Studio(this, handler, audio, recordings, this::fail);
                studio.start();
                server = new WebServer(this,studio,recordings,address,pin);
                server.start();
                url = address == null ? null : "http://" + address + ":8080";
                tick();
            } catch (Exception e) {
                Log.e("Studio","Start",e);
                fail("Start fehlgeschlagen. Prüfe Kamera und Port 8080.");
            }
        });
        return START_NOT_STICKY;
    }

    private Notification notification(String text) {
        return new Notification.Builder(this,"live").setSmallIcon(R.drawable.icon)
                .setContentTitle("Studio Camera").setContentText(text)
                .setOnlyAlertOnce(true).setOngoing(true).setContentIntent(open).build();
    }

    String localUrl() {
        WebServer current = server;
        return current == null ? null : current.localUrl();
    }

    void record(boolean start) {
        handler.post(() -> {
            if (!stopped && studio != null && (!start || studio.ready())) studio.record(start);
        });
    }

    private long nextNetworkCheck;
    private void tick() {
        if (stopped) return;
        ready = studio.ready();
        if (SystemClock.elapsedRealtime() >= nextNetworkCheck) {
            nextNetworkCheck = SystemClock.elapsedRealtime()+2500;
            String address = lanAddress();
            String next = address == null ? null : "http://" + address + ":8080";
            if (!Objects.equals(next,url)) {
                server.network(address);
                url = next;
            }
        }
        recordings.check();
        changed();
        handler.postDelayed(this::tick, ready ? 1000 : 150);
    }

    String label() {
        if (recordings.stopping()) return "Aufnahme wird gespeichert …";
        if (recordings.busy()) return "Aufnahme";
        return ready ? "Streaming" : "Kamera startet …";
    }

    private void changed() {
        if (stopped) return;
        String text = label() + (url == null ? " · Nur auf diesem Gerät" : " · " + url);
        if (!text.equals(previousState)) {
            previousState = text;
            getSystemService(NotificationManager.class).notify(1,notification(text));
            StudioWidget.refresh(this);
        }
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
    private void fail(String message) {
        if (stopped) return;
        failure = message;
        stopSelf();
    }

    @Override public void onDestroy() {
        stopped = true;
        if (handler != null) {
            closing = true;
            instance = null;
            handler.post(() -> {
                try {
                    if (server != null) server.close();
                    if (studio != null) studio.close();
                } finally {
                    recordings.close();
                    if (!recordings.error().isEmpty()) failure = recordings.error();
                    worker.quitSafely();
                    if (lock.isHeld()) lock.release();
                    closing = false;
                    StudioWidget.refresh(this);
                }
            });
        }
        super.onDestroy();
    }
}

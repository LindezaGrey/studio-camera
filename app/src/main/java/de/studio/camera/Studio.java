package de.studio.camera;

import android.content.*;
import android.hardware.camera2.*;
import android.hardware.camera2.params.OutputConfiguration;
import android.media.*;
import android.os.*;
import android.util.Log;
import org.json.*;
import java.util.*;
import java.util.function.Consumer;

// Camera lifecycle and control operations are serialized on the same handler.
final class Studio {
    final Handler handler;
    final Transport mux;
    private final Recordings recordings;
    private final Context context;
    private final CameraManager manager;
    private final AudioManager audio;
    private final boolean allowSound;
    private final SharedPreferences prefs;
    private final Consumer<String> fatal;
    private Controls controls;
    private CameraDevice camera;
    private CameraCaptureSession session;
    private Video video;
    private Sound sound;
    private int generation;
    private String previous, warning = "";
    private boolean ready, closed, recovering;
    private long lastFrames, lastCheck;
    private double fps;
    private Integer iso;
    private Long shutter;
    private Integer batteryPercent;
    private boolean charging, watchingBattery;

    Studio(Context context, Handler handler, boolean allowSound, Recordings recordings, Consumer<String> fatal) {
        this.recordings = recordings;
        mux = new Transport(recordings);
        this.context = context.getApplicationContext();
        this.handler = handler;
        manager = context.getSystemService(CameraManager.class);
        audio = context.getSystemService(AudioManager.class);
        this.allowSound = allowSound;
        prefs = context.getSharedPreferences("studio",0);
        this.fatal = fatal;
    }

    private final BroadcastReceiver battery = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            int level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
            int scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
            boolean present = intent.getBooleanExtra(BatteryManager.EXTRA_PRESENT, true);
            batteryPercent = present && scale > 0 && level >= 0 && level <= scale
                    ? Math.round(100f * level / scale) : null;
            charging = intent.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN)
                    == BatteryManager.BATTERY_STATUS_CHARGING;
        }
    };

    private final AudioDeviceCallback devices = new AudioDeviceCallback() {
        public void onAudioDevicesAdded(AudioDeviceInfo[] added) { refresh(); }
        public void onAudioDevicesRemoved(AudioDeviceInfo[] removed) { refresh(); }
        void refresh() {
            if (closed) return;
            try {
                controls.microphones();
                sound.selected = controls.num("mic");
            } catch (Exception e) { Log.e("Studio","Audio",e); }
        }
    };

    void start() throws Exception {
        JSONObject saved = new JSONObject(prefs.getString("controls","{}"));
        saved.remove("torch");
        controls = new Controls(manager, audio, allowSound, saved);
        sound = new Sound(mux, audio, controls.num("mic"));
        sound.direction = controls.num("direction");
        sound.start();
        audio.registerAudioDeviceCallback(devices,handler);
        context.registerReceiver(battery, new IntentFilter(Intent.ACTION_BATTERY_CHANGED), null, handler);
        watchingBattery = true;
        open();
    }

    private void open() {
        clearVideo();
        int id = generation;
        try {
            video = new Video(mux, message -> handler.post(() -> failed(id, message)));
            video.open(controls.size(), controls.num("rotation")*90, controls.num("mirror")==1,
                    controls.fps(),controls.num("bitrate"),handler);
            manager.openCamera(controls.lens.id(), new CameraDevice.StateCallback() {
                public void onOpened(CameraDevice device) {
                    if (generation != id) { device.close(); return; }
                    camera = device;
                    try {
                        OutputConfiguration output = new OutputConfiguration(video.camera);
                        if (controls.lens.physical()!=null) output.setPhysicalCameraId(controls.lens.physical());
                        device.createCaptureSessionByOutputConfigurations(Collections.singletonList(output),
                                sessionCallback(id),handler);
                    } catch (Exception e) { fail(id,e); }
                }
                public void onDisconnected(CameraDevice device) { device.close(); failed(id,"Kamera getrennt."); }
                public void onError(CameraDevice device, int code) { device.close(); failed(id,"Kamerafehler " + code + "."); }
            },handler);
            handler.postDelayed(() -> {
                if (id == generation && !ready) failed(id,"Die Kamera liefert kein Bild.");
            },10000);
        } catch (Exception e) { fail(id,e); }
    }

    private CameraCaptureSession.StateCallback sessionCallback(int id) {
        return new CameraCaptureSession.StateCallback() {
            public void onConfigured(CameraCaptureSession s) {
                if (generation != id) { s.close(); return; }
                session = s;
                try {
                    repeat();
                    lastCheck = SystemClock.elapsedRealtime();
                    lastFrames = 0;
                    checkFrames(id);
                } catch (Exception e) { fail(id,e); }
            }
            public void onConfigureFailed(CameraCaptureSession s) {
                failed(id,"Die Kamera unterstützt diese Kombination nicht.");
            }
        };
    }

    private void checkFrames(int id) {
        if (generation != id) return;
        long frames = video.frames, now = SystemClock.elapsedRealtime();
        if (frames > 0 && !ready) {
            ready = true;
            previous = null;
            recovering = false;
            save();
        }
        if (now - lastCheck >= 1000) {
            fps = Math.round((frames-lastFrames)*10000.0/(now-lastCheck))/10.;
            lastFrames = frames;
            lastCheck = now;
        }
        handler.postDelayed(() -> checkFrames(id),ready ? 1000 : 150);
    }

    private void repeat() throws Exception {
        CaptureRequest.Builder b = camera.createCaptureRequest(CameraDevice.TEMPLATE_RECORD);
        b.addTarget(video.camera);
        controls.apply(b);
        session.setRepeatingRequest(b.build(),new CameraCaptureSession.CaptureCallback() {
            public void onCaptureCompleted(CameraCaptureSession s, CaptureRequest r, TotalCaptureResult result) {
                if (s != session) return;
                iso = result.get(CaptureResult.SENSOR_SENSITIVITY);
                shutter = result.get(CaptureResult.SENSOR_EXPOSURE_TIME);
            }
        },handler);
        if (controls.num("focus")==1 || controls.num("focus")==2) {
            b.set(CaptureRequest.CONTROL_AF_TRIGGER,CaptureRequest.CONTROL_AF_TRIGGER_START);
            session.capture(b.build(),null,handler);
        }
    }

    JSONObject state() throws Exception {
        android.util.Size outputSize = video == null ? null : video.encodedSize();
        return new JSONObject().put("values",controls.values).put("fields",new JSONArray(controls.fields.values()))
                .put("batteryPercent",batteryPercent).put("charging",charging)
                .put("outputSize",outputSize == null ? null : outputSize.toString())
                .put("ready",ready).put("generation",generation).put("fps",fps).put("iso",iso).put("time",shutter)
                .put("level",sound.level).put("warning", warning.isEmpty() ? (allowSound ? sound.warning :
                        "Für Ton erlaube den Mikrofonzugriff auf dem Smartphone und starte den Stream erneut.") : warning);
    }

    boolean ready() { return ready; }

    void record(boolean start) {
        if (!start) recordings.stop(null);
        else if (ready && video.encodedSize() != null) mux.record(video.encodedSize().toString());
        else throw new IllegalStateException("Start");
    }

    void change(String key,String value) throws Exception {
        if (!ready) throw new IllegalStateException("Start");
        if ("record".equals(key) && ("1".equals(value) || "0".equals(value))) {
            record("1".equals(value));
            return;
        }
        if (!key.equals("reset") && !controls.valid(key,value)) throw new IllegalArgumentException(key);
        if (recordings.busy() && Arrays.asList("reset","camera","size","rate","bitrate","rotation","mirror").contains(key))
            throw new IllegalStateException("Aufnahme läuft");
        warning = "";
        String old = controls.values.toString();
        try {
            switch (key) {
                case "reset", "camera", "size", "rate", "bitrate", "rotation", "mirror" -> {
                    JSONObject next = new JSONObject(old);
                    if (key.equals("reset")) next = new JSONObject().put("mic",controls.str("mic")).put("direction",controls.str("direction"));
                    else {
                        if (key.equals("camera")) {
                            next = new JSONObject();
                            for (String shared : Arrays.asList("mic","direction","size","bitrate","rotation","mirror"))
                                next.put(shared,controls.str(shared));
                        }
                        next.put(key,value);
                    }
                    controls = new Controls(manager,audio,allowSound,next);
                    previous = old;
                    open();
                }
                default -> {
                    controls.values.put(key,value);
                    if (key.equals("eis") && !value.equals("0")) controls.values.put("ois","0");
                    if (key.equals("ois") && !value.equals("0")) controls.values.put("eis","0");
                    if (key.equals("manual") && value.equals("1")) controls.values.put("scene","0");
                    if (key.equals("mic")) sound.selected = controls.num(key);
                    else if (key.equals("direction")) sound.direction = controls.num(key);
                    else repeat();
                    save();
                }
            }
        } catch (Exception e) {
            controls = new Controls(manager,audio,allowSound,new JSONObject(old));
            if (session != null) repeat();
            throw e;
        }
    }

    private void save() { prefs.edit().putString("controls",controls.values.toString()).apply(); }
    private void fail(int id,Exception e) {
        Log.e("Studio","Camera",e);
        failed(id,"Kamera oder Videoformat nicht verfügbar.");
    }
    private void failed(int id,String message) {
        if (id != generation || closed) return;
        recordings.stop("Die Kamera wurde unterbrochen. Prüfe die letzte Aufnahme.");
        if (!recovering) {
            recovering = true;
            try {
                JSONObject fallback = new JSONObject(previous == null ? "{}" : previous);
                fallback.put("mic",controls.str("mic")).put("direction",controls.str("direction"));
                controls = new Controls(manager,audio,allowSound,fallback);
                warning = message + " Die Kamera verwendet wieder sichere Einstellungen.";
                open();
                return;
            } catch (Exception e) { Log.e("Studio","Fallback",e); }
        }
        fatal.accept(message + " Schließe andere Kamera-Apps und starte den Stream erneut.");
    }

    private void clearVideo() {
        generation++;
        ready = false;
        fps = 0;
        iso = null;
        shutter = null;
        if (session != null) session.close();
        if (camera != null) camera.close();
        if (video != null) video.close();
        session = null;
        camera = null;
        video = null;
    }
    void close() {
        closed = true;
        if (watchingBattery) context.unregisterReceiver(battery);
        audio.unregisterAudioDeviceCallback(devices);
        mux.close();
        if (sound != null) sound.stopped = true;
        clearVideo();
    }
}

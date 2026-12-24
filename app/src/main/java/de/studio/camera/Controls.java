package de.studio.camera;

import android.graphics.SurfaceTexture;
import android.hardware.camera2.*;
import android.hardware.camera2.params.*;
import android.media.*;
import android.os.Build;
import android.util.*;
import org.json.*;
import java.util.*;
import static android.hardware.camera2.CameraCharacteristics.*;

final class Controls {
    record Lens(String id, String physical, String label) {}
    final LinkedHashMap<String,Lens> lenses = new LinkedHashMap<>();
    final LinkedHashMap<String,JSONObject> fields = new LinkedHashMap<>();
    final Map<String,CaptureRequest.Key<Integer>> modes = new HashMap<>();
    final CameraManager manager;
    final AudioManager audio;
    final boolean audioAllowed;
    final JSONObject values;
    CameraCharacteristics caps;
    Lens lens;
    Range<Integer>[] rates;
    private String group;

    Controls(CameraManager manager, AudioManager audio, boolean audioAllowed, JSONObject values) throws Exception {
        this.manager = manager;
        this.audio = audio;
        this.audioAllowed = audioAllowed;
        this.values = values;
        for (String id : manager.getCameraIdList()) {
            CameraCharacteristics c = manager.getCameraCharacteristics(id);
            lenses.put(id, new Lens(id, null, label(c,id)));
            for (String physical : new TreeSet<>(c.getPhysicalCameraIds())) {
                try {
                    CameraCharacteristics p = manager.getCameraCharacteristics(physical);
                    lenses.put(id + "/" + physical, new Lens(id, physical, label(p,physical) + " · Objektiv"));
                } catch (Exception ignored) {}
            }
        }
        if (lenses.isEmpty()) throw new IllegalStateException("Kamera fehlt");
        load();
    }

    private String label(CameraCharacteristics c, String id) {
        Integer facing = c.get(LENS_FACING);
        float[] mm = c.get(LENS_INFO_AVAILABLE_FOCAL_LENGTHS);
        return (facing == 1 ? "Rückseite" : facing == 0 ? "Front" : "Extern") +
                (mm == null || mm.length == 0 ? "" : String.format(Locale.GERMAN," · %.1f mm",mm[0])) + " · " + id;
    }

    String str(String key) { return values.optString(key, ""); }
    int num(String key) { return values.optInt(key, 0); }
    float decimal(String key) { return (float)values.optDouble(key, 0); }
    Size size() { return Size.parseSize(str("size")); }
    private int maxFps;
    int fps() { return Math.min(maxFps, rates[num("rate")].getUpper()); }
    JSONObject field(String key, String title) throws JSONException {
        JSONObject field = new JSONObject().put("group", group).put("title", title).put("key", key);
        fields.put(key, field);
        return field;
    }
    void select(String key, String title, Map<String,String> list, String def) throws JSONException {
        if (list.isEmpty()) { values.remove(key); return; }
        if (!list.containsKey(str(key))) values.put(key, list.containsKey(def) ? def : list.keySet().iterator().next());
        field(key, title).put("options", new JSONObject(list));
    }
    void choices(String key, String title, String... labels) throws JSONException {
        Map<String,String> list = new LinkedHashMap<>();
        for (String label : labels) list.put(""+list.size(),label);
        select(key,title,list,"0");
    }
    void slider(String key, String title, double min, double max, double step, double def, String unit) throws JSONException {
        min = Math.round(min * 1000000) / 1000000.;
        max = Math.round(max * 1000000) / 1000000.;
        double current = values.optDouble(key,def);
        values.put(key, Math.max(min, Math.min(max, current)));
        if (max > min) field(key,title).put("min",min).put("max",max).put("step",step).put("unit",unit);
    }

    void mode(String key, String title, CaptureRequest.Key<Integer> setting, int[] items, int def, String... names) throws JSONException {
        if (items == null || items.length < 2 || !supports(setting)) return;
        Map<String,String> list = new LinkedHashMap<>();
        for (int item : items) list.put(""+item, item >= 0 && item < names.length ? names[item] : "Modus " + item);
        select(key,title,list,""+def);
        modes.put(key,setting);
    }

    boolean supports(CaptureRequest.Key<?> key) { return caps.getAvailableCaptureRequestKeys().contains(key); }
    boolean has(int code) {
        for (int c : caps.get(REQUEST_AVAILABLE_CAPABILITIES)) if (c == code) return true;
        return false;
    }

    void load() throws Exception {
        fields.clear();
        modes.clear();
        group = "Quelle";
        Map<String,String> cameras = new LinkedHashMap<>();
        for (String id : lenses.keySet()) cameras.put(id, lenses.get(id).label);
        select("camera","Kamera", cameras, "0");
        lens = lenses.get(str("camera"));
        caps = manager.getCameraCharacteristics(lens.id());
        CameraCharacteristics sensor = lens.physical() == null ? caps : manager.getCameraCharacteristics(lens.physical());
        StreamConfigurationMap map = sensor.get(SCALER_STREAM_CONFIGURATION_MAP);
        Size[] sizes = map.getOutputSizes(SurfaceTexture.class);
        MediaCodecInfo.VideoCapabilities video = null;
        for (MediaCodecInfo codec : new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos()) {
            if (codec.isEncoder() && Arrays.asList(codec.getSupportedTypes()).contains("video/avc")) {
                video = codec.getCapabilitiesForType("video/avc").getVideoCapabilities();
                break;
            }
        }
        Arrays.sort(sizes, Comparator.comparingLong(s -> -(long)s.getWidth()*s.getHeight()));
        Map<String,String> resolutions = new LinkedHashMap<>();
        for (Size s : sizes) {
            if (video != null && !video.isSizeSupported(s.getWidth(), s.getHeight())) continue;
            resolutions.put(s.toString(), s.getWidth()+" × "+s.getHeight());
        }
        if (resolutions.isEmpty()) throw new IllegalArgumentException("Videoformat");
        select("size", "Auflösung", resolutions, resolutions.containsKey("1920x1080") ? "1920x1080" : "1280x720");
        rates = caps.get(CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
        Map<String,String> speeds = new LinkedHashMap<>();
        long duration = map.getOutputMinFrameDuration(SurfaceTexture.class, size());
        maxFps = duration == 0 ? 240 : Math.max(1,Math.round(1e9f / duration));
        String best = null;
        for (int i = 0; i < rates.length; i++) {
            int lo = rates[i].getLower(), hi = rates[i].getUpper();
            if (lo > maxFps) continue;
            hi = Math.min(maxFps,hi);
            String label = (lo == hi ? ""+hi : lo+"–"+hi)+" fps";
            if (speeds.containsValue(label)) continue;
            speeds.put(""+i,label);
            if (hi == 30 && (best == null || lo == 30)) best = ""+i;
        }
        if (speeds.isEmpty()) speeds.put("0","Auto");
        select("rate", "Bildrate", speeds, best);
        int maxBitrate = video == null ? 50 : Math.min(100,video.getBitrateRange().getUpper()/1000000);
        slider("bitrate", "Bitrate", 1, Math.max(1,maxBitrate), 1, 6, "Mbit/s");
        microphones();
        if (audioAllowed && Build.VERSION.SDK_INT >= 29) choices("direction","Mikrofonrichtung","Standard",
                "Stimme vor dem Display","Stimme vor der Rückkamera","Externes Mikrofon");

        group = "Bild";
        choices("rotation", "Drehung", "0°", "90°", "180°", "270°");
        choices("mirror", "Spiegeln", "Aus","Horizontal");
        Range<Float> zoom = Build.VERSION.SDK_INT >= 30 ? caps.get(CONTROL_ZOOM_RATIO_RANGE) : null;
        slider("zoom","Zoom", zoom == null ? 1 : zoom.getLower(),
                zoom == null ? caps.get(SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) : zoom.getUpper(), .01, 1,"×");
        if (Boolean.TRUE.equals(caps.get(FLASH_INFO_AVAILABLE))) choices("torch","Dauerlicht","Aus","An");
        if (Build.VERSION.SDK_INT >= 35 && supports(CaptureRequest.FLASH_STRENGTH_LEVEL)) {
            Integer max = caps.get(FLASH_TORCH_STRENGTH_MAX_LEVEL), def = caps.get(FLASH_TORCH_STRENGTH_DEFAULT_LEVEL);
            if (max != null && def != null && max > 1) slider("torchLevel","Lichtstärke",1,max,1,def,"");
        }
        int[] focus = caps.get(CONTROL_AF_AVAILABLE_MODES);
        mode("focus","Fokus",CaptureRequest.CONTROL_AF_MODE, focus, 3,
                "Manuell","Einzel-AF","Makro","Kontinuierlich · Video","Kontinuierlich · Foto","Erweitert");
        Float distance = caps.get(LENS_INFO_MINIMUM_FOCUS_DISTANCE);
        if (distance != null && distance > 0 && supports(CaptureRequest.LENS_FOCUS_DISTANCE))
            slider("distance","Fokusdistanz",0,distance,.01,0,"dpt");

        group = "Belichtung";
        Range<Integer> iso = caps.get(SENSOR_INFO_SENSITIVITY_RANGE);
        Range<Long> time = caps.get(SENSOR_INFO_EXPOSURE_TIME_RANGE);
        if (has(REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR) && iso != null && time != null) {
            choices("manual","Belichtung","Automatisch","Manuell");
            slider("iso","ISO",iso.getLower(),iso.getUpper(),1,200,"");
            slider("shutter","Verschlusszeit",time.getLower()/1e6,time.getUpper()/1e6,.001,10,"ms");
        }
        Range<Integer> gain = caps.get(CONTROL_POST_RAW_SENSITIVITY_BOOST_RANGE);
        if (gain != null && supports(CaptureRequest.CONTROL_POST_RAW_SENSITIVITY_BOOST))
            slider("gain","Digitale Verstärkung",gain.getLower(),gain.getUpper(),1,100,"%");
        if (Build.VERSION.SDK_INT >= 35 && includes(caps.get(CONTROL_AE_AVAILABLE_MODES),6))
            choices("lowlight","Schwachlichtverstärkung","Aus","Auto");
        Range<Integer> ev = caps.get(CONTROL_AE_COMPENSATION_RANGE);
        if (ev != null && ev.getUpper() > ev.getLower()) {
            slider("ev","Korrektur",ev.getLower(),ev.getUpper(),1,0,"EV");
            fields.get("ev").put("factor",caps.get(CONTROL_AE_COMPENSATION_STEP).doubleValue());
        }
        if (Boolean.TRUE.equals(caps.get(CONTROL_AE_LOCK_AVAILABLE))) choices("aeLock","Belichtung halten","Aus","An");
        mode("flicker","Flimmerreduktion",CaptureRequest.CONTROL_AE_ANTIBANDING_MODE,
                caps.get(CONTROL_AE_AVAILABLE_ANTIBANDING_MODES),3,"Aus","50 Hz","60 Hz","Auto");
        floats("aperture","Blende",caps.get(LENS_INFO_AVAILABLE_APERTURES),"ƒ/");
        floats("filter","ND-Filter",caps.get(LENS_INFO_AVAILABLE_FILTER_DENSITIES),"");
        floats("focal","Brennweite (mm)",caps.get(LENS_INFO_AVAILABLE_FOCAL_LENGTHS),"");

        group = "Farbe";
        mode("wb","Weißabgleich",CaptureRequest.CONTROL_AWB_MODE,caps.get(CONTROL_AWB_AVAILABLE_MODES),1,
                "Manuell","Auto","Glühlampe","Leuchtstofflampe","Warmweiß","Tageslicht","Bewölkt","Dämmerung","Schatten");
        if (Boolean.TRUE.equals(caps.get(CONTROL_AWB_LOCK_AVAILABLE))) choices("wbLock","Weißabgleich halten","Aus","An");
        if (has(REQUEST_AVAILABLE_CAPABILITIES_MANUAL_POST_PROCESSING)) {
            slider("red","Rotverstärkung",1,4,.01,2,"×");
            slider("blue","Blauverstärkung",1,4,.01,1.6,"×");
        }
        mode("effect","Farbeffekt",CaptureRequest.CONTROL_EFFECT_MODE,caps.get(CONTROL_AVAILABLE_EFFECTS),0,
                "Aus","Monochrom","Negativ","Solarisation","Sepia","Posterisation","Weißtafel","Schwarztafel","Aqua");
        int[] tone = caps.get(TONEMAP_AVAILABLE_TONE_MAP_MODES);
        if (tone != null && supports(CaptureRequest.TONEMAP_MODE)) {
            Map<String,String> list = new LinkedHashMap<>();
            list.put("-1","Automatisch");
            String[] names = {"Linear","Schnell","Hohe Qualität","Gamma","Farbprofil"};
            for (int item : tone) if (item >= 0 && item < names.length) list.put(""+item,names[item]);
            select("tone","Tonwertkurve",list,"-1");
            if (includes(tone,3)) slider("gamma","Gamma",1,5,.01,2.2,"");
            if (includes(tone,4)) choices("profile","Farbprofil","sRGB","Rec. 709");
        }
        group = "Verarbeitung";
        int[] scenes = caps.get(CONTROL_AVAILABLE_SCENE_MODES);
        if (includes(caps.get(CONTROL_AVAILABLE_MODES),2) && scenes != null) {
            String[] names = {"Aus","Gesichter","Action","Porträt","Landschaft","Nacht","Nachtporträt","Theater",
                    "Strand","Schnee","Sonnenuntergang","Ruhig","Feuerwerk","Sport","Party","Kerzenlicht","Barcode","Zeitlupe","HDR"};
            Map<String,String> list = new LinkedHashMap<>();
            list.put("0","Aus");
            for (int scene : scenes) if (scene > 0 && scene < names.length && scene != 17) list.put(""+scene,names[scene]);
            if (list.size()>1) select("scene","Szenenautomatik",list,"0");
        }
        mode("eis","Videostabilisierung",CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
                caps.get(CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES),0,"Aus","An","Vorschau");
        mode("ois","Optische Stabilisierung",CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE,
                caps.get(LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION),0,"Aus","An");
        String[] quality = {"Aus","Schnell","Hohe Qualität","Minimal","Ohne Auslöseverzögerung"};
        mode("noise","Rauschfilter",CaptureRequest.NOISE_REDUCTION_MODE,caps.get(NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES),1,quality);
        mode("edge","Schärfung",CaptureRequest.EDGE_MODE,caps.get(EDGE_AVAILABLE_EDGE_MODES),1,
                "Aus","Schnell","Hohe Qualität","Ohne Auslöseverzögerung");
        mode("shading","Vignettierung",CaptureRequest.SHADING_MODE,caps.get(SHADING_AVAILABLE_MODES),1,quality);
        mode("hot","Pixelfehlerkorrektur",CaptureRequest.HOT_PIXEL_MODE,caps.get(HOT_PIXEL_AVAILABLE_HOT_PIXEL_MODES),1,quality);
        mode("aberration","Farbsäume",CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE,caps.get(COLOR_CORRECTION_AVAILABLE_ABERRATION_MODES),1,quality);
        mode("distortion","Verzeichnung",CaptureRequest.DISTORTION_CORRECTION_MODE,caps.get(DISTORTION_CORRECTION_AVAILABLE_MODES),1,quality);
    }

    private static boolean includes(int[] items, int value) {
        if (items != null) for (int item : items) if (item == value) return true;
        return false;
    }

    private void floats(String key, String title, float[] items, String prefix) throws JSONException {
        if (items == null || items.length < 2) return;
        Map<String,String> list = new LinkedHashMap<>();
        for (float item : items) list.put(""+item,prefix+item);
        select(key,title,list,""+items[0]);
    }

    void microphones() throws JSONException {
        group = "Quelle";
        Map<String,String> list = new LinkedHashMap<>();
        list.put("-1","Stumm");
        if (audioAllowed) {
            list.put("0","Automatisch");
            for (AudioDeviceInfo d : audio.getDevices(AudioManager.GET_DEVICES_INPUTS)) {
                String type = switch (d.getType()) {
                    case AudioDeviceInfo.TYPE_BUILTIN_MIC -> "Intern";
                    case AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Headset";
                    case AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET -> "Bluetooth";
                    case AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_ACCESSORY -> "USB";
                    case AudioDeviceInfo.TYPE_LINE_ANALOG, AudioDeviceInfo.TYPE_LINE_DIGITAL -> "Line-in";
                    default -> null;
                };
                if (type != null) list.put(""+d.getId(),type + " · " + d.getProductName() + " · " + d.getId());
            }
        }
        select("mic","Mikrofon",list,values.has("mic") ? "-1" : "0");
    }

    boolean valid(String key,String value) {
        JSONObject f = fields.get(key);
        if (f == null) return false;
        if (f.has("options")) return f.optJSONObject("options").has(value);
        try {
            double n = Double.parseDouble(value);
            return n >= f.optDouble("min") && n <= f.optDouble("max") && (f.optDouble("step") != 1 || n == Math.rint(n));
        } catch (NumberFormatException e) { return false; }
    }

    void apply(CaptureRequest.Builder b) {
        for (String key : modes.keySet()) b.set(modes.get(key),num(key));
        b.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, rates[num("rate")]);
        if (fields.containsKey("manual") && num("manual") == 1) {
            long exposure = Math.round(values.optDouble("shutter") * 1e6);
            b.set(CaptureRequest.CONTROL_AE_MODE,0);
            if (fields.containsKey("gain")) b.set(CaptureRequest.CONTROL_POST_RAW_SENSITIVITY_BOOST,num("gain"));
            b.set(CaptureRequest.SENSOR_SENSITIVITY,num("iso"));
            b.set(CaptureRequest.SENSOR_EXPOSURE_TIME,exposure);
            b.set(CaptureRequest.SENSOR_FRAME_DURATION,Math.max(exposure,1000000000L/fps()));
        } else {
            b.set(CaptureRequest.CONTROL_AE_MODE,fields.containsKey("lowlight") && num("lowlight")==1 ? 6 : 1);
            if (fields.containsKey("scene") && num("scene")!=0) {
                b.set(CaptureRequest.CONTROL_MODE,2);
                b.set(CaptureRequest.CONTROL_SCENE_MODE,num("scene"));
            }
            if (fields.containsKey("ev")) b.set(CaptureRequest.CONTROL_AE_EXPOSURE_COMPENSATION,num("ev"));
            if (fields.containsKey("aeLock")) b.set(CaptureRequest.CONTROL_AE_LOCK,num("aeLock")==1);
        }
        if (fields.containsKey("wbLock")) b.set(CaptureRequest.CONTROL_AWB_LOCK,num("wbLock")==1 && num("wb")!=0);
        if (fields.containsKey("wb") && num("wb")==0 && fields.containsKey("red")) {
            b.set(CaptureRequest.COLOR_CORRECTION_MODE,0);
            b.set(CaptureRequest.COLOR_CORRECTION_GAINS,new RggbChannelVector(decimal("red"),1,1,decimal("blue")));
            b.set(CaptureRequest.COLOR_CORRECTION_TRANSFORM,new ColorSpaceTransform(new int[]{1,1,0,1,0,1,0,1,1,1,0,1,0,1,0,1,1,1}));
        }
        if (fields.containsKey("distance") && num("focus")==0) b.set(CaptureRequest.LENS_FOCUS_DISTANCE,decimal("distance"));
        if (fields.containsKey("aperture")) b.set(CaptureRequest.LENS_APERTURE,decimal("aperture"));
        if (fields.containsKey("filter")) b.set(CaptureRequest.LENS_FILTER_DENSITY,decimal("filter"));
        if (fields.containsKey("focal")) b.set(CaptureRequest.LENS_FOCAL_LENGTH,decimal("focal"));
        if (fields.containsKey("torch")) b.set(CaptureRequest.FLASH_MODE,num("torch")==1 ? 2 : 0);
        if (Build.VERSION.SDK_INT >= 35 && fields.containsKey("torchLevel") && num("torch")==1)
            b.set(CaptureRequest.FLASH_STRENGTH_LEVEL,num("torchLevel"));
        if (fields.containsKey("tone") && num("tone")>=0) {
            b.set(CaptureRequest.TONEMAP_MODE,num("tone"));
            if (num("tone")==0) {
                float[] line = {0,0,1,1};
                b.set(CaptureRequest.TONEMAP_CURVE,new TonemapCurve(line,line,line));
            }
            if (num("tone")==3) b.set(CaptureRequest.TONEMAP_GAMMA,decimal("gamma"));
            if (num("tone")==4) b.set(CaptureRequest.TONEMAP_PRESET_CURVE,num("profile"));
        }
        if (Build.VERSION.SDK_INT >= 30 && supports(CaptureRequest.CONTROL_ZOOM_RATIO))
            b.set(CaptureRequest.CONTROL_ZOOM_RATIO,decimal("zoom"));
        else if (decimal("zoom") > 1) {
            android.graphics.Rect r = new android.graphics.Rect(caps.get(SENSOR_INFO_ACTIVE_ARRAY_SIZE));
            r.inset((int)(r.width()*(1-1/decimal("zoom"))/2),(int)(r.height()*(1-1/decimal("zoom"))/2));
            b.set(CaptureRequest.SCALER_CROP_REGION,r);
        }
    }
}

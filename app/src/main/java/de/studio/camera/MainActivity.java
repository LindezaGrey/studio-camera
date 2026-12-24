package de.studio.camera;

import android.Manifest;
import android.app.Activity;
import android.net.Uri;
import java.util.Locale;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.graphics.drawable.ShapeDrawable;
import android.graphics.drawable.shapes.PathShape;
import android.os.*;
import android.view.*;
import android.widget.*;

public class MainActivity extends Activity {
    private static final int GOLD = 0xfff1ca63, INK = 0xfff5faf7, PAPER = 0xff141519;
    private LinearLayout panel;
    private TextView status, address, code, hint;
    private Button toggle, record;
    private boolean starting;
    private String error;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }

    private TextView line(int size, int color, int margin, Typeface font) {
        TextView view = new TextView(this);
        view.setTextColor(color);
        view.setTypeface(font);
        view.setTextSize(size);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(margin);
        panel.addView(view, lp);
        return view;
    }

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        ScrollView root = new ScrollView(this);
        root.setFillViewport(true);
        root.setBackgroundColor(PAPER);
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            v.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            return insets;
        });
        panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER_VERTICAL);
        int gutter = Math.max(dp(26), (getResources().getDisplayMetrics().widthPixels - dp(440)) / 2);
        panel.setPadding(gutter, dp(18), gutter, dp(18));
        root.addView(panel);
        status = line(14, GOLD, 0, Typeface.DEFAULT_BOLD);
        line(43, INK, 10, Typeface.SERIF).setText("Studio Camera");
        address = line(19, INK, 20, Typeface.MONOSPACE);
        address.setAutoSizeTextTypeUniformWithConfiguration(12, 21, 1, 2);
        address.setMaxLines(1);
        address.setTextColor(GOLD);
        address.setMinHeight(dp(48));
        address.setGravity(Gravity.CENTER_VERTICAL);
        address.setPaintFlags(address.getPaintFlags() | Paint.UNDERLINE_TEXT_FLAG);
        address.setOnClickListener(v -> preview());
        code = line(21, GOLD, 6, Typeface.MONOSPACE);
        hint = line(16, 0xffcbd0cf, 16, Typeface.DEFAULT);
        toggle = button(GOLD,26);
        record = button(0xff303238,12);
        toggle.setOnClickListener(v -> {
            StreamService service = StreamService.instance;
            if (service == null) request();
            else stop(service);
        });
        record.setOnClickListener(v -> {
            StreamService service = StreamService.instance;
            if (service != null) service.record(!service.recordings.busy());
        });
        setContentView(root);
    }

    private Button button(int color,int margin) {
        Button button = new Button(this);
        button.setAllCaps(false);
        button.setTextSize(17);
        button.setTextColor(color == GOLD ? PAPER : INK);
        button.setTypeface(Typeface.DEFAULT_BOLD);
        Path shape = new Path();
        shape.lineTo(284,0); shape.lineTo(300,16); shape.lineTo(300,58);
        shape.lineTo(0,58); shape.close();
        ShapeDrawable bg = new ShapeDrawable(new PathShape(shape, 300, 58));
        bg.getPaint().setColor(color);
        button.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x44000000), bg, null));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(58));
        lp.topMargin = dp(margin);
        panel.addView(button, lp);
        return button;
    }

    void preview() {
        StreamService service = StreamService.instance;
        String link = service == null ? null : service.localUrl();
        if (link == null) return;
        try {
            startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(link)));
        } catch (android.content.ActivityNotFoundException e) {
            Toast.makeText(this,"Installiere einen Browser für die Vorschau.",Toast.LENGTH_LONG).show();
        }
    }

    void stop(StreamService service) {
        if (StreamService.instance == service) stopService(new Intent(this,StreamService.class));
    }

    void request() {
        if (starting || StreamService.instance != null || StreamService.closing) return;
        error = StreamService.failure = null;
        if (!allowed(Manifest.permission.CAMERA) || !allowed(Manifest.permission.RECORD_AUDIO)) {
            requestPermissions(new String[]{Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO}, 1);
        } else start();
    }

    private boolean allowed(String permission) {
        return checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request == 1 && allowed(Manifest.permission.CAMERA)) start();
        else error = "Erlaube den Kamerazugriff in den Android-Einstellungen für Studio Camera.";
    }

    private void start() {
        starting = true;
        toggle.setEnabled(false);
        try {
            startForegroundService(new Intent(this, StreamService.class));
        } catch (RuntimeException e) {
            starting = false;
            error = "Öffne Studio Camera und starte erneut.";
        }
    }

    private final Runnable render = new Runnable() {
        @Override public void run() {
            StreamService service = StreamService.instance;
            boolean on = service != null;
            boolean recording = on && service.recordings.busy();
            String message = error != null ? error : StreamService.failure;
            if (on || message != null) starting = false;
            boolean waiting = starting || StreamService.closing;
            String url = on ? service.url : null;
            String label = on ? service.label() : waiting ? "Bitte warten …" : "Bereit";
            if (recording) {
                long t = service.recordings.elapsed()/1000;
                label += String.format(Locale.ROOT,"  %02d:%02d:%02d",t/3600,t/60%60,t%60);
            }
            status.setText((on ? "●  " : "■  ")+label);
            status.setTextColor(recording ? 0xffff919e : GOLD);
            address.setVisibility(on && service.ready ? View.VISIBLE : View.GONE);
            code.setVisibility(url != null ? View.VISIBLE : View.GONE);
            if (on) {
                address.setText((url == null ? "http://127.0.0.1:8080" : url)+"  ↗");
                code.setText(url == null ? "" : "PIN  " + service.pin);
                if (!service.recordings.error().isEmpty()) message = service.recordings.error();
            }
            hint.setText(message != null ? message : !on ?
                    "Starte den Stream für die Vorschau, lokale Aufnahmen und die Verbindung mit OBS." :
                    url == null ? "Nur lokal erreichbar. Verbinde das Smartphone mit dem WLAN." :
                    "Tippe für die Vorschau auf die Adresse. Am Rechner verbindest du dich mit der PIN.");
            toggle.setEnabled(!waiting);
            toggle.setText(recording ? "Stream und Aufnahme stoppen" : on ? "Stream stoppen" : "Stream starten");
            record.setVisibility(on ? View.VISIBLE : View.GONE);
            record.setEnabled(on && service.ready && !service.recordings.stopping());
            record.setTextColor(recording ? 0xffff919e : INK);
            record.setText(recording ? "■  Nur Aufnahme stoppen" : "●  Lokal aufnehmen");
            ui.postDelayed(this, 350);
        }
    };
    @Override protected void onResume() { super.onResume(); render.run(); }
    @Override protected void onPause() { ui.removeCallbacks(render); super.onPause(); }
}

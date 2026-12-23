package de.studio.camera;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.graphics.drawable.ShapeDrawable;
import android.graphics.drawable.shapes.PathShape;
import android.os.*;
import android.view.*;
import android.widget.*;

public final class MainActivity extends Activity {
    private static final int GOLD = 0xfff1ca63, INK = 0xfff5faf7, PAPER = 0xff141519;
    private LinearLayout panel;
    private TextView status, address, code, hint;
    private Button toggle;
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
        code = line(21, GOLD, 6, Typeface.MONOSPACE);
        hint = line(16, 0xffcbd0cf, 16, Typeface.DEFAULT);
        toggle = new Button(this);
        toggle.setAllCaps(false);
        toggle.setTextSize(17);
        toggle.setTextColor(PAPER);
        toggle.setTypeface(Typeface.DEFAULT_BOLD);
        Path shape = new Path();
        shape.lineTo(284,0); shape.lineTo(300,16); shape.lineTo(300,58);
        shape.lineTo(0,58); shape.close();
        ShapeDrawable bg = new ShapeDrawable(new PathShape(shape, 300, 58));
        bg.getPaint().setColor(GOLD);
        toggle.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x44000000), bg, null));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(58));
        lp.topMargin = dp(26);
        panel.addView(toggle, lp);
        toggle.setOnClickListener(v -> {
            if (StreamService.active) {
                stopService(new Intent(this, StreamService.class));
            } else {
                error = null;
                StreamService.failure = null;
                if (!allowed(Manifest.permission.CAMERA) || !allowed(Manifest.permission.RECORD_AUDIO))
                    requestPermissions(new String[]{Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO}, 1);
                else start();
            }
        });
        setContentView(root);
    }

    private boolean allowed(String permission) {
        return checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (allowed(Manifest.permission.CAMERA)) start();
        else error = "Erlaube den Kamerazugriff in den Android-Einstellungen für Studio Camera.";
    }

    private void start() {
        starting = true;
        toggle.setEnabled(false);
        startForegroundService(new Intent(this, StreamService.class));
    }

    private final Runnable render = new Runnable() {
        @Override public void run() {
            boolean on = StreamService.active;
            String message = error != null ? error : StreamService.failure;
            if (on || message != null) starting = false;
            String url = StreamService.url;
            boolean live = on && url != null;
            status.setText(live ? "●  Streaming" : on || starting ? "■  Stream startet …" : "■  Bereit");
            address.setVisibility(live ? View.VISIBLE : View.GONE);
            code.setVisibility(live ? View.VISIBLE : View.GONE);
            if (live) {
                address.setText(url);
                code.setText("PIN  " + StreamService.pin);
            }
            hint.setText(message != null ? message : live ?
                    "Öffne diese Adresse im Browser am OBS-Rechner. Gib die PIN ein. Dort findest du die Stream-URL und alle Einstellungen." :
                    "Verbinde dein Smartphone und den OBS-Rechner mit demselben WLAN. Starte dann den Stream.");
            toggle.setEnabled(!starting);
            toggle.setText(on ? "Stream stoppen" : "Stream starten");
            ui.postDelayed(this, 350);
        }
    };
    @Override protected void onResume() { super.onResume(); render.run(); }
    @Override protected void onPause() { ui.removeCallbacks(render); super.onPause(); }
}

package de.studio.camera;

import android.os.Bundle;

// Only our immutable widget PendingIntents can launch this private activity.
// The visible activity also handles first-use camera and microphone permissions.
public final class WidgetAction extends MainActivity {
    private boolean handled;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        handled = saved != null;
    }
    @Override protected void onPostResume() {
        super.onPostResume();
        if (handled) return;
        handled = true;
        StreamService service = StreamService.instance;
        switch (getIntent().getAction()) {
            case "start" -> request();
            case "stop" -> {
                if (service != null) stop(service);
            }
            case "preview" -> {
                if (service != null) preview();
                finish();
            }
        }
        StudioWidget.refresh(this);
    }
}

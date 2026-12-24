package de.studio.camera;

import android.app.PendingIntent;
import android.appwidget.*;
import android.content.*;
import android.view.View;
import android.widget.RemoteViews;

public class StudioWidget extends AppWidgetProvider {
    public static final class Wide extends StudioWidget {}

    static void refresh(Context context) {
        AppWidgetManager manager = AppWidgetManager.getInstance(context);
        if (manager == null) return;
        for (Class<?> provider : new Class<?>[]{StudioWidget.class, Wide.class}) {
            int[] ids = manager.getAppWidgetIds(new ComponentName(context,provider));
            if (ids.length > 0) update(context,manager,ids,provider == Wide.class);
        }
    }

    @Override public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
        update(context,manager,ids,this instanceof Wide);
    }

    private static PendingIntent action(Context context, String action) {
        Intent intent = new Intent(context,WidgetAction.class).setAction(action)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        return PendingIntent.getActivity(context,0,intent,PendingIntent.FLAG_IMMUTABLE);
    }

    private static void update(Context context, AppWidgetManager manager, int[] ids, boolean wide) {
        StreamService s = StreamService.instance;
        RemoteViews view = new RemoteViews(context.getPackageName(),R.layout.widget);
        view.setTextViewText(R.id.widget_title,s == null ? "Studio Camera" :
                s.recordings.busy() ? "● Aufnahme" : "● Live");
        view.setTextColor(R.id.widget_title,s != null && s.recordings.busy() ? 0xffff919e : 0xfff1ca63);
        view.setViewVisibility(R.id.widget_detail,wide ? View.VISIBLE : View.GONE);
        view.setTextViewText(R.id.widget_detail,s == null ? "Bereit" :
                s.url == null ? "Nur auf diesem Gerät" : s.url);
        view.setTextViewText(R.id.widget_action,s == null ? "Stream starten" : s.recordings.busy() ? "Beide stoppen" : "Stream stoppen");
        view.setOnClickPendingIntent(R.id.widget_action, action(context,s == null ? "start" : "stop"));
        view.setViewVisibility(R.id.widget_preview,wide && s != null && s.ready ? View.VISIBLE : View.GONE);
        view.setTextViewText(R.id.widget_preview,"Vorschau");
        view.setOnClickPendingIntent(R.id.widget_preview,action(context,"preview"));
        view.setOnClickPendingIntent(R.id.widget_title,action(context,"open"));
        manager.updateAppWidget(ids,view);
    }
}

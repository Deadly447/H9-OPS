package io.github.deadly447.h9ops;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

/**
 * H9 OPS IS: keeps APRS-IS (and the automatic beacon) running with the app closed: a foreground
 * service with its own notification while APRS-IS or the automatic beacon is on, after a restart
 * of the phone too. The work itself is {@link IsLink}; this only keeps the app's process alive.
 */
public class IsService extends Service implements Repo.Listener {
    static final String CHANNEL = "aprs_is";
    static final int NOTIFY_ID = 7302;
    private static final String ACTION_STOP = "io.github.deadly447.h9ops.IS_STOP";
    private Repo repo;
    private String shown;

    /** Starts it (ignored if Android doesn't allow a start from the background right now). */
    static void start(Context c) {
        try {
            Intent i = new Intent(c, IsService.class);
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i);
            else c.startService(i);
        } catch (RuntimeException e) {
            Repo.get(c).dev.log("IS", "background service not started: " + e.getClass().getSimpleName());
        }
    }

    static void stop(Context c) {
        c.stopService(new Intent(c, IsService.class));
    }

    @Override public void onCreate() {
        super.onCreate();
        repo = Repo.get(this);
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (Build.VERSION.SDK_INT >= 26 && nm != null) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, "APRS-IS", NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
        repo.addListener(this);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            IsLink l = IsLink.get();
            if (l != null) {
                l.prefs.edit().putBoolean("on", false).putBoolean("beacon", false).apply();
                l.apply();                                       // stops this service too
            }
            stopSelf();
            return START_NOT_STICKY;
        }
        IsLink l = IsLink.get();
        if (l == null || !l.wantsBackground()) {
            stopSelf();
            return START_NOT_STICKY;
        }
        Notification n = notification();
        try {
            if (Build.VERSION.SDK_INT >= 34) startForeground(NOTIFY_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            else startForeground(NOTIFY_ID, n);
        } catch (RuntimeException e) {
            repo.dev.log("IS", "background service: " + e.getClass().getSimpleName());
            stopSelf();
            return START_NOT_STICKY;
        }
        return START_STICKY;                                     // Android restarts it if it has to stop it
    }

    @Override public void onRepoChanged() {
        String s = text();
        if (s.equals(shown)) return;
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null) nm.notify(NOTIFY_ID, notification());
    }

    private String text() {
        IsLink l = IsLink.get();
        if (l == null) return "Off";
        String s = l.statusLine();
        return s != null ? s.replaceFirst("^APRS-IS: ", "") : "APRS-IS off · automatic beacon over the radio";
    }

    private Notification notification() {
        shown = text();
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class).setFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent off = PendingIntent.getService(this, 1,
                new Intent(this, IsService.class).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26 ? new Notification.Builder(this, CHANNEL)
                : new Notification.Builder(this);
        return b.setSmallIcon(android.R.drawable.stat_notify_sync)
                .setContentTitle("APRS-IS")
                .setContentText(shown)
                .setStyle(new Notification.BigTextStyle().bigText(shown))
                .setContentIntent(open)
                .addAction(new Notification.Action.Builder(null, "Turn off", off).build())
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .build();
    }

    @Override public void onDestroy() {
        repo.removeListener(this);
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    /** After the phone restarts: bring APRS-IS back if it was on. */
    public static class Boot extends BroadcastReceiver {
        @Override public void onReceive(Context c, Intent i) {
            if (!Intent.ACTION_BOOT_COMPLETED.equals(i.getAction())) return;
            Repo.get(c);                                         // starts IsLink, which starts the service
        }
    }
}

package net.sharkpp.android.scootback;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.Icon;
import android.os.Build;

/**
 * After a reboot or an app update the guard service is gone, and unlike
 * the other apps it cannot simply restart itself: it is a camera-type
 * foreground service, and camera is a while-in-use permission, so
 * Android refuses to create it from the background (SecurityException)
 * even from BOOT_COMPLETED. The documented way back in is a visible
 * surface, so this posts a notification; tapping it opens MainActivity,
 * which resumes monitoring while it is visible.
 *
 * Only when monitoring was left on: an explicit stop (settings button
 * or the notification's stop action) clears the desired state and
 * nothing is posted here.
 */
public final class BootReceiver extends BroadcastReceiver {

    public static final String EXTRA_RESUME = "resumeMonitoring";
    private static final String CHANNEL_ID = "scootback-resume";
    private static final int NOTIF_ID = 2;

    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent == null ? null : intent.getAction();
        boolean boot = Intent.ACTION_BOOT_COMPLETED.equals(action);
        boolean updated = Intent.ACTION_MY_PACKAGE_REPLACED.equals(action);
        if (!boot && !updated) return;
        if (!GuardService.monitoringDesired(context)) return;
        DiagLog.init(context);
        DiagLog.log("BootReceiver " + action + ": monitoring was on, posting resume notification");

        NotificationManager nm =
                (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, "監視の再開", NotificationManager.IMPORTANCE_HIGH);
            ch.setDescription("再起動・更新で止まった監視の再開をお知らせします");
            nm.createNotificationChannel(ch);
        }
        Intent open = new Intent(context, MainActivity.class)
                .putExtra(EXTRA_RESUME, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(context, 2, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        String reason = boot ? "端末の再起動" : "アプリの更新";
        Notification n = new Notification.Builder(context, CHANNEL_ID)
                .setContentTitle("ちょこっとさがって！ 監視が止まっています")
                .setContentText(reason + "で監視が止まりました。タップで再開します")
                .setStyle(new Notification.BigTextStyle().bigText(
                        reason + "で監視が止まりました。"
                                + "カメラを使う監視は自動では再開できないため、"
                                + "タップして再開してください"))
                .setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setContentIntent(pi)
                .addAction(new Notification.Action.Builder(
                        Icon.createWithResource(context,
                                android.R.drawable.ic_media_play),
                        "監視を再開", pi).build())
                .setAutoCancel(true)
                .build();
        try {
            nm.notify(NOTIF_ID, n);
        } catch (Exception e) {
            DiagLog.log("resume notification failed: " + e);
        }
    }
}

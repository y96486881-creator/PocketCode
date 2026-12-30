package dev.spike.codex;

import android.app.*;
import android.content.Context;
import android.os.*;

final class TaskNotification {
    static final String PROMOTE = "android.requestPromotedOngoing";

    static final String HUMAN="human";
    static final int HUMAN_IMPORTANCE=NotificationManager.IMPORTANCE_HIGH;

    static String channel(boolean alert){return alert?HUMAN:"task";}

    static boolean progressStyle(int sdk, boolean alert) {
        return sdk >= 36 && !alert;
    }

    static Notification build(
            Context c,
            int sdk,
            String project,
            String phase,
            long started,
            boolean alert,
            boolean live,
            PendingIntent open,
            PendingIntent stop,
            PendingIntent approve) {
        Notification.Builder b = base(c, project, phase, started, alert, open, stop, approve, sdk);
        if (progressStyle(sdk, alert)) {
            try {
                return Api36.build(b, live);
            } catch (LinkageError | RuntimeException unavailable) {
                b = base(c, project, phase, started, alert, open, stop, approve, sdk);
            }
        }
        if (!alert) b.setProgress(0, 0, true);
        return b.build();
    }

    private static Notification.Builder base(
            Context c,
            String project,
            String phase,
            long started,
            boolean alert,
            PendingIntent open,
            PendingIntent stop,
            PendingIntent approve,
            int sdk) {
        Notification.Builder b =
                new Notification.Builder(c, channel(alert))
                        .setSmallIcon(android.R.drawable.stat_notify_sync)
                        .setContentTitle(
                                project
                                        + (alert
                                                ? (phase.startsWith("等待回答") ? " · 等待回答" : " · 等待批准")
                                                : ""))
                        .setContentText(phase)
                        .setContentIntent(open)
                        .setOnlyAlertOnce(!alert)
                        .setVisibility(Notification.VISIBILITY_PRIVATE)
                        .setOngoing(!alert)
                        .setWhen(started)
                        .setShowWhen(true)
                        .setUsesChronometer(true);
        if (stop != null) b.addAction(new Notification.Action.Builder(null, "停止", stop).build());
        if (approve != null) {
            Notification.Action.Builder action =
                    new Notification.Action.Builder(null, "批准一次", approve);
            if (sdk >= 31) Api31.secure(action);
            b.addAction(action.build());
        }
        return b;
    }

    static final class Api31 {
        static void secure(Notification.Action.Builder action) {
            action.setAuthenticationRequired(true);
        }
    }

    static final class Api36 {
        static Notification build(Notification.Builder b, boolean promote) {
            b.setStyle(new Notification.ProgressStyle().setProgressIndeterminate(true));
            if (promote) {
                Bundle extras = new Bundle();
                extras.putBoolean(PROMOTE, true);
                b.addExtras(extras);
            }
            return b.build();
        }
    }

    private TaskNotification() {}
}

package app.maya;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;

/**
 * Makes it obvious when an agent is operating the phone, so the user knows not to touch it:
 * a status-bar chip (an Android 16 "Live Update", like Google Maps navigation; a plain ongoing
 * notification on older Android) and the bubble in its "in control" state with a Stop button.
 * Shown from the first phone action until the task ends.
 *
 * No extra overlay windows on purpose: some phones' security features (e.g. OxygenOS "Block
 * suspicious app activities") treat a full-screen overlay from an accessibility app as an attack.
 */
final class ControlIndicator {
    static final String CHANNEL = "control", ACTION_STOP = "app.maya.STOP_CONTROL", ACTION_TAKE = "app.maya.TAKE_CONTROL";
    private static final int NOTIFICATION_ID = 7;
    /** Idle time before it hides when no Maya chat is running (e.g. a terminal session using the tools). */
    private static final long IDLE_EXTERNAL_MS = 15_000, IDLE_MAYA_MS = 4_000, TICK_MS = 1_000;

    private final MayaService svc;
    private boolean active;
    private long lastActivity;
    private int activitySeq;
    /** The step the agent is on now, shown in the status-bar chip while one of Maya's own screens isn't in front. */
    private String step;

    ControlIndicator(MayaService svc) {
        this.svc = svc;
    }

    boolean active() {
        return active;
    }

    /** A phone tool was used within the last ms (main thread). */
    boolean recent(long ms) {
        return active && SystemClock.elapsedRealtime() - lastActivity < ms;
    }

    /** A phone tool is being used (main thread). */
    void onActivity() {
        lastActivity = SystemClock.elapsedRealtime();
        activitySeq++;
        if (active) return;
        active = true;
        Bubble b = svc.bubble();
        if (b != null) b.setControlling(true);
        notifyChip();
        svc.onControlChanged();
        svc.autoPauser().start(); // the user taking the phone back pauses it
        svc.mainHandler().postDelayed(tick, TICK_MS);
    }

    int seq() {
        return activitySeq;
    }

    void endIfSeq(int expectedSeq) {
        if (active && expectedSeq > 0 && activitySeq == expectedSeq) end();
    }

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!active) return;
            long idle = SystemClock.elapsedRealtime() - lastActivity;
            ChatHub hub = ChatHub.get(svc);
            // A Maya chat keeps it on while it thinks between actions; once the run ends it goes away.
            // Sessions outside Maya (e.g. a terminal) only show their activity, so it times out.
            boolean runEnded = hub.runningCount() == 0 && hub.lastRunEndedAt() >= lastActivity;
            boolean mayaRunning = hub.runningCount() > 0;
            // the agent went on with something else (Linux commands, files): it isn't using the phone any more (#57)
            boolean movedOn = hub.allMovedOn(lastActivity) && !Background.outsideWorkingOnRealScreen(); // a terminal's still may be
            if (((runEnded || movedOn) && idle > IDLE_MAYA_MS) || (!mayaRunning && idle > IDLE_EXTERNAL_MS)) {
                end();
            } else {
                svc.mainHandler().postDelayed(this, TICK_MS);
            }
        }
    };

    void setStep(String text) {
        if (!active || text == null || text.trim().isEmpty() || text.equals(step)) return;
        step = text.trim();
        notifyChip();
    }

    void end() {
        if (!active) return;
        active = false;
        step = null;
        svc.mainHandler().removeCallbacks(tick);
        svc.autoPauser().stop();
        Bubble b = svc.bubble();
        if (b != null) b.setControlling(false);
        svc.getSystemService(NotificationManager.class).cancel(NOTIFICATION_ID);
        svc.onControlChanged();
    }

    // ------------------------------------------------------- notification

    /** The channel for this and other notices about a task (see KeepAwake): quiet, no sound or vibration. */
    static void channel(android.content.Context c) {
        NotificationChannel ch = new NotificationChannel(CHANNEL, c.getString(R.string.control_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT);
        ch.setDescription(c.getString(R.string.control_channel_description));
        ch.setSound(null, null);
        ch.enableVibration(false);
        c.getSystemService(NotificationManager.class).createNotificationChannel(ch);
    }

    private void notifyChip() {
        NotificationManager nm = svc.getSystemService(NotificationManager.class);
        channel(svc);
        PendingIntent stop = PendingIntent.getBroadcast(svc, 2,
                new Intent(svc, HiddenNotice.class).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent take = PendingIntent.getBroadcast(svc, 6,
                new Intent(svc, HiddenNotice.class).setAction(ACTION_TAKE),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Sessions.Session running = ChatHub.get(svc).latestRunning();
        Intent where = running != null ? ChatActivity.openIntent(svc, running.id)
                : new Intent(svc, MayaHomeActivity.class);
        PendingIntent open = PendingIntent.getActivity(svc, 3,
                where.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP
                        | Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Bundle extras = new Bundle();
        // Android 16 Live Update: shows as a chip in the status bar (Notification.EXTRA_REQUEST_PROMOTED_ONGOING)
        extras.putBoolean("android.requestPromotedOngoing", true);
        Notification.Builder b = new Notification.Builder(svc, CHANNEL)
                .setSmallIcon(R.drawable.ic_launcher_monochrome)
                .setContentTitle(svc.getString(R.string.control_title))
                .setContentText(step == null ? svc.getString(R.string.control_text)
                        : svc.getString(R.string.maya_control_step, step))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_PROGRESS)
                .setContentIntent(open)
                .addExtras(extras)
                .addAction(new Notification.Action.Builder(null, svc.getString(R.string.handback_take), take).build())
                .addAction(new Notification.Action.Builder(null, svc.getString(R.string.control_stop), stop).build());
        if (android.os.Build.VERSION.SDK_INT >= 36) b.setShortCriticalText("Maya");
        try {
            nm.notify(NOTIFICATION_ID, b.build());
        } catch (SecurityException ignored) {
            // notifications off: the bubble still shows it
        }
    }
}

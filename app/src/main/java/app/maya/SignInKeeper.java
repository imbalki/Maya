package app.maya;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

/**
 * E6: keeps Maya awake while the browser shows a sign-in page. Without it Android may freeze an app that is behind the
 * browser, and nobody would answer when the page comes back to this phone. A short service (Android ends it after about
 * 3 minutes); it does nothing itself, and a sign-in also works without it when Maya wasn't frozen.
 */
public class SignInKeeper extends Service {
    private static final String CHANNEL = "maya_sign_in";
    private static final int ID = 7306;

    /** Called with Maya on the screen (a sign-in begins with a tap), so a plain start is allowed. */
    static void start(Context c) {
        try {
            c.startService(new Intent(c, SignInKeeper.class));
        } catch (Exception ignored) { // the sign-in goes on without it
        }
    }

    static void stop(Context c) {
        try {
            c.stopService(new Intent(c, SignInKeeper.class));
        } catch (Exception ignored) {
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        try {
            NotificationManager nm = getSystemService(NotificationManager.class);
            nm.createNotificationChannel(new NotificationChannel(CHANNEL, getString(R.string.maya_signing_channel),
                    NotificationManager.IMPORTANCE_LOW));
            Notification n = new Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.maya_ic_user)
                    .setContentTitle(getString(R.string.maya_signing_heading))
                    .setContentText(getString(R.string.maya_signing_notice))
                    .setContentIntent(PendingIntent.getActivity(this, ID, new Intent(this, MayaSigningActivity.class)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE))
                    .build();
            if (Build.VERSION.SDK_INT >= 34) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE);
            else startForeground(ID, n);
        } catch (Exception e) {
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    /** Android's 3 minutes are up: it must stop now. The sign-in itself still waits. */
    @Override
    public void onTimeout(int startId) {
        stopSelf();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}

package app.maya;

import java.util.Locale;

/**
 * Fault 6: Android may close Maya mid-job when a permission granted "only this time" runs out. After such a
 * restart the interrupted job carries on by itself once instead of waiting for Continue.
 */
final class RestartAutoResume {
    private RestartAutoResume() {
    }

    /** How long after one automatic carry-on the same chat waits for Continue instead of looping. */
    static final long ONCE_MS = 10 * 60_000L;
    /** ApplicationExitInfo.REASON_PERMISSION_CHANGE (API 30): killed due to a runtime permission change. */
    static final int REASON_PERMISSION_CHANGE = 8;

    /** Was the previous process killed because a one-time/runtime permission was revoked? */
    static boolean oneTimePermissionRevoked(int reason, String description) {
        if (reason == REASON_PERMISSION_CHANGE) return true;
        String d = description == null ? "" : description.toLowerCase(Locale.ROOT).trim();
        if (d.isEmpty()) return false;
        return d.matches("(?s).*one[ -]?time.*permission.*(?:revok|expir|remov|grant).*")
                || d.matches("(?s).*permission.*revok.*");
    }

    /** May this interrupted chat carry on by itself now? Only once in a while, never in a loop. */
    static boolean canAutoResume(boolean revoked, long lastAutoAt, long now) {
        if (!revoked) return false;
        return lastAutoAt <= 0 || now >= lastAutoAt && now - lastAutoAt >= ONCE_MS || now < lastAutoAt;
    }

    /** The most recent exit of Maya's main process, read from Android's process exit records. */
    static boolean previousExitWasOneTime(android.content.Context c) {
        if (c == null) return false;
        try {
            android.app.ActivityManager am = (android.app.ActivityManager)
                    c.getSystemService(android.content.Context.ACTIVITY_SERVICE);
            if (am == null) return false;
            java.util.List<android.app.ApplicationExitInfo> list =
                    am.getHistoricalProcessExitReasons(c.getPackageName(), 0, 5);
            if (list == null) return false;
            for (android.app.ApplicationExitInfo info : list) {
                if (info == null) continue;
                String proc = info.getProcessName();
                if (proc != null && !proc.isEmpty() && !proc.equals(c.getPackageName())) continue;
                return oneTimePermissionRevoked(info.getReason(), info.getDescription());
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    /** One-line note for the interrupted chat that carried on by itself. */
    static String carriedOnLine() {
        return "Android closed Maya when a one-time permission ran out; carrying on with the job by itself.";
    }
}

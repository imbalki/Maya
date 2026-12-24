package app.maya;

import android.content.Context;
import android.os.Build;
import android.os.StatFs;

import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;

/**
 * Builds the problem report for the Report a problem screen (N4) with CheckActivity's own report
 * builders ({@link CheckActivity#reportLine} and {@link CheckActivity#reportText}) and the same
 * allowlisted check results as {@link CheckActivity}. Nothing here adds chats, pictures, screens,
 * names, numbers, addresses or keys; {@link ReportSanitizer} cleans the header and any raw line.
 *
 * <p>CheckActivity's {@code checks()} and {@code report()} are private, so this class repeats the same
 * state lookups (the same Buddy classes) and feeds them to CheckActivity's package-visible report
 * builders. Call {@link #build(Context)} off the main thread: it runs Linux, network and disk checks.
 */
final class MayaReport {
    private MayaReport() {
    }

    static String build(Context c) {
        List<String> lines = new ArrayList<>();
        MayaService svc = MayaService.get();
        // Same as CheckActivity: if Android dropped the service and Maya may switch it back on, give it a moment.
        if (svc == null && (MayaService.restoreAccess(c) || MayaService.accessRestoring())) {
            for (int i = 0; i < 15 && (svc = MayaService.get()) == null; i++) {
                try {
                    Thread.sleep(200);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        lines.add(CheckActivity.reportLine("accessibility",
                svc != null ? CheckActivity.REPORT_WORKS : CheckActivity.REPORT_FAILED,
                svc != null ? null : "permission", null));

        if (SetupState.rulesWanted(c)) {
            boolean granted = SetupState.granted(c, SetupState.LISTENER);
            lines.add(CheckActivity.reportLine("notifications",
                    granted ? CheckActivity.REPORT_WORKS : CheckActivity.REPORT_NOT_SET_UP, null, null));
        }

        boolean battery = SetupState.granted(c, SetupState.BATTERY);
        lines.add(CheckActivity.reportLine("battery",
                battery ? CheckActivity.REPORT_WORKS : CheckActivity.REPORT_FAILED,
                battery ? null : "permission", null));

        if (!Linux.installed(c)) {
            lines.add(CheckActivity.reportLine("linux", CheckActivity.REPORT_NOT_SET_UP, "missing", null));
        } else {
            long t0 = System.currentTimeMillis();
            String out;
            try {
                out = Linux.exec(c, "true", 20);
            } catch (Exception e) {
                out = String.valueOf(e.getMessage());
            }
            boolean ok = out.trim().endsWith("[exit 0]");
            long secs = (System.currentTimeMillis() - t0) / 1000L;
            lines.add(CheckActivity.reportLine("linux",
                    ok ? CheckActivity.REPORT_WORKS : CheckActivity.REPORT_FAILED,
                    ok ? null : "start", ok ? Long.valueOf(secs) : null));
            boolean current = CheckActivity.helperCurrent(c);
            lines.add(CheckActivity.reportLine("helper",
                    current ? CheckActivity.REPORT_WORKS : CheckActivity.REPORT_FAILED,
                    current ? null : "version", null));
        }

        if (Background.setUp(c)) {
            boolean alive = Background.alive(c);
            String problem = alive ? Background.problem(c) : null;
            String why = alive ? null : Background.keptWhy(c);
            boolean ok = problem == null && why == null;
            String category = ok ? null : !alive ? "start" : why != null ? "kept" : "start";
            lines.add(CheckActivity.reportLine("background",
                    ok ? CheckActivity.REPORT_WORKS : CheckActivity.REPORT_FAILED, category, null));
        }

        boolean server = svc != null && CheckActivity.health(c);
        lines.add(CheckActivity.reportLine("server",
                server ? CheckActivity.REPORT_WORKS : CheckActivity.REPORT_FAILED, null, null));

        String agent = Prefs.backend(c);
        boolean installed = SetupState.installed(c, agent);
        boolean signed = SetupState.signedIn(c, agent);
        lines.add(CheckActivity.reportLine("agent",
                !installed || !signed ? CheckActivity.REPORT_NOT_SET_UP : CheckActivity.REPORT_WORKS,
                !installed ? "missing" : null, null));

        String host = null;
        for (String h : new String[]{"github.com", CheckActivity.agentHost(agent)}) {
            try {
                InetAddress.getByName(h);
            } catch (Exception e) {
                host = h;
                break;
            }
        }
        lines.add(CheckActivity.reportLine("network",
                host == null ? CheckActivity.REPORT_WORKS : CheckActivity.REPORT_FAILED,
                host == null ? null : "reach", null));

        long free = new StatFs(c.getFilesDir().getPath()).getAvailableBytes();
        boolean spaceOk = free >= CheckActivity.SPACE_NEEDED;
        lines.add(CheckActivity.reportLine("space",
                spaceOk ? CheckActivity.REPORT_WORKS : CheckActivity.REPORT_FAILED,
                spaceOk ? null : "space", Long.valueOf(free)));

        return CheckActivity.reportText(header(c), lines);
    }

    private static String header(Context c) {
        return "Maya " + maya() + "\n" + phone() + "\nDefault agent: " + Account.nameOf(Prefs.backend(c))
                + "\nAgents: " + agents(c) + "\n" + settingsSummary(c) + "\n";
    }

    private static String maya() {
        return BuildInfo.VERSION + " (" + BuildInfo.VERSION_CODE + ", "
                + (Flavor.FDROID ? "F-Droid" : "GitHub") + ")";
    }

    private static String phone() {
        return Build.MANUFACTURER + " " + Build.MODEL + ", Android " + Build.VERSION.RELEASE
                + " (API " + Build.VERSION.SDK_INT + ")";
    }

    /** Agents that are installed, with their versions only (never account names or emails). */
    private static String agents(Context c) {
        StringBuilder b = new StringBuilder();
        for (Account a : Account.ALL) {
            if (!SetupState.installed(c, a.agent)) continue;
            if (b.length() > 0) b.append(", ");
            b.append(a.name()).append(a.version.isEmpty() ? "" : " " + a.version)
                    .append(SetupState.signedIn(c, a.agent) ? " (signed in)" : " (signed out)");
        }
        return b.length() == 0 ? "none" : b.toString();
    }

    /** Relevant boolean/enum settings only (never keys, tokens, accounts, or user text). */
    private static String settingsSummary(Context c) {
        return "Settings: "
                + "background=" + (Background.setUp(c) ? "on" : "off")
                + ", phone_commands=" + (Prefs.phoneShell(c) ? "on" : "off")
                + ", browser=" + (Prefs.browser(c) ? "on" : "off")
                + ", voice_engine=" + Prefs.voiceEngine(c)
                + ", update_notices=" + (Prefs.updateNotices(c) ? "on" : "off");
    }
}

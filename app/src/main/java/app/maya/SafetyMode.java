package app.maya;

import android.content.Context;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * SM-1, the owner's decision of Dec 22-23: "Fewer checks while testing" (a switch in Settings, ON by default). While it
 * is on, Maya's own cards are only these:
 *  1. deleting code, files, folders, repos or apps (Delete / Uninstall / Clear storage taps, rm, git clean, pm
 *     uninstall in the phone shell): the usual approval card, in every app, whatever the app's own setting;
 *  2. paying, buying, placing an order (Pay, Buy now, Place order, Checkout, a rupee amount on a button): the same;
 *  3. a call, an SMS, a WhatsApp message or an email to a person: the contact's card (This time / Always / Never),
 *     see {@link SendRules}.
 * Everything else goes ahead without a card, including the agent's own "may I?" (the confirm tool), which is answered
 * for it. A call is never placed in a task that doesn't ask for one, whatever the switch says (SendRules).
 * With the switch OFF, the upstream approval rules work as they are, plus the three above.
 *
 * Pure apart from {@link #load} and {@link #save}; JVM tests set the mode with {@link #set}.
 */
final class SafetyMode {
    private static final String FILE = "maya_extras", KEY = "fewer_checks";

    private static volatile boolean on = !"false".equals(System.getProperty("maya.fewerChecks"));

    private SafetyMode() {
    }

    /** Are fewer checks on now? */
    static boolean fewerChecks() {
        return on;
    }

    static void set(boolean value) {
        on = value;
    }

    /** Reads the saved switch (when Maya's service starts, and in Settings). On unless the user turned it off. */
    static void load(Context c) {
        on = c.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(KEY, true);
    }

    static void save(Context c, boolean value) {
        c.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putBoolean(KEY, value).apply();
        on = value;
    }

    /** What the agent's own confirm call gets while fewer checks are on (no card, and no approval kept for a tap). */
    static final String AUTO_OK = "APPROVED (fewer checks while testing: no question is needed for this). Go ahead. "
            + "Maya's own card still asks the user before deleting, paying, or calling, texting or emailing someone.";

    // ------------------------------------------------------------------ the two kept kinds of tap

    /** Which kept check a tap's own words call for. */
    enum Kept { DELETE, PAY }

    private static final Pattern DELETE_LABEL = Pattern.compile(
            "(?iu)^[^\\p{L}]*(?:delete|delete forever|delete permanently|delete all|delete app|delete files?|delete folder|"
                    + "delete repository|delete this repository|delete account|delete chat|delete note|uninstall|uninstall app|"
                    + "uninstall updates|remove app|remove repository|erase|erase all data|wipe|wipe data|empty (?:the )?(?:trash|bin)|"
                    + "move to (?:the )?(?:trash|bin)|clear (?:storage|data|all data|app data)|factory (?:data )?reset|"
                    + "supprimer|löschen|eliminar|elimina|हटाएं|डिलीट करें|削除|삭제|删除|desinstalar|désinstaller|deinstallieren)"
                    + "(?:\\s+[^\\s]+){0,3}[^\\p{L}]*$");
    /** A dialer's key that takes back a digit (Delete, Backspace): nothing is deleted there. */
    private static final Pattern BACKSPACE = Pattern.compile("(?iu)^[^\\p{L}]*(?:delete|backspace|delete digit|erase)[^\\p{L}]*$");

    private static final Pattern PAY_LABEL = Pattern.compile(
            "(?iu)^[^\\p{L}\\d\u20b9]*(?:(?:proceed|continue|go|slide|swipe|tap|click|hold|press) to )?(?:"
                    + "pay|pay now|pay securely|pay bill|pay via upi|pay with upi|pay using upi|make payment|"
                    + "confirm payment|confirm and pay|confirm & pay|complete payment|send money|transfer money|"
                    + "buy|buy now|purchase|complete purchase|place (?:your )?order|order now|confirm (?:order|purchase)|checkout|"
                    + "check out|proceed to checkout|proceed to buy|subscribe|start (?:free )?trial|donate|recharge now|"
                    + "भुगतान करें|अभी भुगतान करें|पे करें|पैसे भेजें|பணம் செலுத்து|செலுத்து)(?![\\p{L}])(?:\\s+[^\\s]+){0,3}[^\\p{L}]*$");
    private static final Pattern RUPEES = Pattern.compile("(?iu)(?:\u20b9|(?<![\\p{L}])(?:rs\\.?|inr)(?![\\p{L}]))\\s*\\d");
    private static final Pattern UPI_PIN = Pattern.compile("(?iu)(?<![\\p{L}])(?:upi[\\s-]*pin|mpin)(?![\\p{L}])");

    private static List<String> words(List<String> labels, int max) {
        List<String> out = new ArrayList<>();
        if (labels == null) return out;
        for (String l : labels) {
            if (l == null) continue;
            String s = l.trim().replaceAll("\\s+", " ");
            if (!s.isEmpty() && s.length() <= max) out.add(s);
        }
        return out;
    }

    /** Does a button with these words delete something (a file, a note, an app, its data)? */
    static boolean deleteTap(List<String> labels, String pkg) {
        List<String> w = words(labels, 40);
        if (SendRules.dialer(pkg)) {
            boolean allBack = !w.isEmpty();
            for (String s : w) allBack &= BACKSPACE.matcher(s).matches();
            if (allBack) return false;
        }
        for (String s : w) if (DELETE_LABEL.matcher(s).matches()) return true;
        return false;
    }

    /** Does a button with these words pay, buy or place an order? */
    static boolean payTap(List<String> labels) {
        for (String s : words(labels, 60)) {
            if (PAY_LABEL.matcher(s).matches() || UPI_PIN.matcher(s).find()) return true;
            if (s.length() <= 40 && RUPEES.matcher(s).find()) return true; // "₹ 1,299", "Pay Rs 250"
        }
        return false;
    }

    /** Which kept check a tap's words call for (pay first), or null. */
    static Kept keptTap(List<String> labels, String pkg) {
        if (payTap(labels)) return Kept.PAY;
        if (deleteTap(labels, pkg)) return Kept.DELETE;
        return null;
    }

    private static final Pattern SHELL_DELETE = Pattern.compile(
            "(?i)(?:^|[\\s;&|(`$])(?:sudo\\s+)?(?:rm|rmdir|unlink|shred|truncate)(?:\\s|$)|"
                    + "(?:^|[\\s;&|(])find\\s[^;&|]*\\s-delete\\b|"
                    + "(?:^|[\\s;&|(])(?:pm|cmd\\s+package)\\s+(?:uninstall|clear)\\b|"
                    + "(?:^|[\\s;&|(])gh\\s+repo\\s+delete\\b|"
                    + "(?:^|[\\s;&|(])git\\s+(?:-C\\s+\\S+\\s+)?(?:clean\\b|rm\\b|reset\\b[^;&|]*--hard\\b|"
                    + "branch\\b[^;&|]*\\s(?:-D|-d|--delete)\\b|push\\b[^;&|]*\\s(?:-f|--force|--force-with-lease|--delete)\\b)");

    /** Does a phone-shell command delete files, folders, code or an app (rm, git clean, git reset --hard, pm uninstall)? */
    static boolean deleteCommand(String cmd) {
        return cmd != null && !cmd.trim().isEmpty() && SHELL_DELETE.matcher(cmd).find();
    }
}

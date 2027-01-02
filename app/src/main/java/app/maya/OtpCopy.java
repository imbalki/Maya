package app.maya;

import android.app.Notification;
import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PersistableBundle;
import android.service.notification.StatusBarNotification;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * One-time codes from recent notifications (and existing background SMS helper when set up; Maya holds no SMS
 * permission and adds no new listener). Digits never leave this class/Tools into AI answers, logs, steps, saved chats,
 * screen readings or pictures afterwards. Bank and payment codes always stay copy-only.
 */
final class OtpCopy {
    static final String NAME = "copy_code";
    static final long WINDOW_MS = 10 * 60_000L;
    static final long CLEAR_MS = 60_000L;
    /** ClipDescription label: not "Maya", so clipboard_read can refuse this clip. */
    static final String CLIP_LABEL = "Maya code";
    static final String NONE = "No code in the last 10 minutes. Android can hold back some code messages for a time.";
    static final String SETUP = "Maya can't read messages now: turn on background mode (Settings → Background mode), then ask again.";
    static final String HELPER = "Maya can't read messages now: turn on Wireless debugging (Developer options), then ask again.";
    static final String ONLY_OWN = "This only runs when you ask for a code.";
    /** One line for every Maya paste or clipboard read while a code is held: the owner pastes it. */
    static final String LEAVE_IT = "That clipboard holds a one-time code. The owner can paste it.";
    static final String REFUSE_CLIP = LEAVE_IT;
    static final String NOT_COPIED = "Not copied.";
    static final String NOT_FILLED = "Not filled in.";
    static final String ALREADY_FILLED = "That code is already filled in here. Maya did not press Verify or Continue.";
    static final String COPIED = "Copied to the clipboard. It clears in a minute. Do not type the code; the user pastes it.";

    /**
     * Same matcher sms_list uses to hide codes: 4–8 digits (not an amount like $1250 or a year), a split run, a
     * short capital-and-digit code, "G-482913".
     */
    static final Pattern CODE = Pattern.compile(
            "(?<![\\p{L}\\d.,$€£¥₹])(?!(?:19|20)\\d\\d(?!\\d))\\d{4,8}(?![\\p{L}\\d]|[.,]\\d)"
                    + "|(?<![\\p{L}\\d])(?:\\d{3}[ -]\\d{3}|\\d{2} \\d{2} \\d{2})(?![\\p{L}\\d])"
                    + "|(?<![\\p{L}\\d])[A-Z]{1,3}-\\d{4,8}(?![\\p{L}\\d])"
                    + "|(?<![\\p{L}\\d])(?=[A-Z]*\\d)(?=\\d*[A-Z])[A-Z0-9]{6,8}(?![\\p{L}\\d])");

    private static final Pattern AMOUNT = Pattern.compile(
            "(?i)(?:Rs\\.?\\s*|INR\\s*|₹\\s*|USD\\s*|\\$\\s*|€\\s*|£\\s*)\\d{1,3}(?:,\\d{3})*(?:\\.\\d{1,2})?"
                    + "|\\d{1,3}(?:,\\d{3})*(?:\\.\\d{1,2})?\\s*(?:Rs\\.?|INR)");
    private static final Pattern PAY_WORD = Pattern.compile(
            "(?i)\\b(?:paid|payment|debited|credited|spent|charged|purchase|txn|transaction)\\b");
    /** A phone_shell token that starts the input command (keyevent, keycombination, text, tap). */
    private static final Pattern INPUT_CMD = Pattern.compile(
            "(?s)(?:^|[\\n;&|]|&&|\\|\\|)\\s*input\\b|'\\s*input\\b|\"\\s*input\\b|`\\s*input\\b");

    private static volatile boolean settingClip;
    private static volatile boolean clipOurs;
    private static volatile String clipDigest;
    private static ClipboardManager.OnPrimaryClipChangedListener clipWatch;

    /** Active directly-filled codes keyed by "displayId:windowId"; never logged or persisted. */
    private static final Map<String, OtpRules.FilledState> activeFills = new ConcurrentHashMap<>();
    /** Codes seen recently (for 10-minute scam warning even after notification dismissal); never logged or persisted. */
    private static final Map<String, Long> recentSeenCodes = new ConcurrentHashMap<>();
    /** Kept screenshots known to show a code (keyed by chat|filename -> timestamp). */
    private static final Map<String, Long> codePictures = new ConcurrentHashMap<>();
    private static final long CODE_PIC_TTL_MS = 2 * 60 * 60_000L;
    private static final long PENDING_PIC_TTL_MS = 15 * 60_000L;

    private static final class PendingPic {
        final String targetPkg, fileName;
        final long atMs;
        PendingPic(String targetPkg, String fileName, long atMs) {
            this.targetPkg = targetPkg; this.fileName = fileName; this.atMs = atMs;
        }
    }

    private static final Map<String, PendingPic> pendingCodePics = new ConcurrentHashMap<>();

    /** Phone screen driver for direct OTP fill (implemented by Tools; fakeable in JVM tests). */
    interface FillDriver {
        OtpRules.FillTarget readTarget(int codeLen);

        boolean isMoneyApp(String pkg);

        boolean isMessagingApp(String pkg);

        default int displayId() { return 0; }

        /** Re-checks target right before typing, then types directly without pressing Verify/Continue. */
        String fillDirect(OtpRules.FillTarget before, String rawCode, String toType, String sender, String body)
                throws InterruptedException;
    }

    private OtpCopy() {
    }

    static void list(JSONArray t) throws org.json.JSONException {
        t.put(Tools.tool(NAME, "When the user asks for, or asks to fill in, a one-time code, use this; never type a code "
                        + "yourself. It finds the newest code from recent notifications/messages (last 10 minutes). "
                        + "When the user asked to use or fill in the code and a non-bank code field is in front, Maya "
                        + "asks once and fills it straight into the field (split boxes too) without returning the digits; "
                        + "bank and payment codes always stay copy-only. Maya never presses Verify/Continue as part of this.",
                Tools.props().put("from", Tools.strProp("Optional: the service or sender the user named"))
                        .put("fill", Tools.boolProp("Optional: set false to copy only; fill runs only when the user's own words ask to use or fill in a code"))));
    }

    static String run(MayaService svc, JSONObject a) throws Exception {
        return run(svc, a, null);
    }

    static String run(MayaService svc, JSONObject a, FillDriver driver) throws Exception {
        String[] ownOut = new String[1];
        String gate = ownGate(svc, ownOut);
        if (gate != null) return gate;
        long now = System.currentTimeMillis();
        List<String[]> notifRows = notificationRows(svc, now);
        List<String[]> smsRows = null;
        boolean bgSetUp = Background.setUp(svc);
        if (bgSetUp) {
            String[] why = new String[1];
            smsRows = new PhoneTools(svc).inboxSms(now - WINDOW_MS, PhoneTools.READ_MAX, why);
        }
        if (notifRows == null && !bgSetUp) return SETUP;
        if (notifRows == null && smsRows == null) return HELPER;
        List<String[]> rows = mergeRows(smsRows, notifRows, now);
        List<Hit> allHits = hits(rows, now);
        rememberRecentHits(allHits, now);
        Pick p = pick(allHits, a.optString("from"));
        if (p.one == null && (p.which == null || p.which.isEmpty())) return NONE;
        Hit chosen = p.one;
        if (chosen == null) {
            chosen = askWhich(svc, p.which);
            if (chosen == null) return NOT_COPIED;
        }
        boolean wantsFill = OtpRules.asksToFill(ownOut[0]) && a.optBoolean("fill", true);
        if (wantsFill && driver != null) {
            return fillOrCopy(svc, driver, chosen, McpServer.CALLER_RUN.get());
        }
        return copyAfterCard(svc, chosen, null, null);
    }

    // ------------------------------------------------------------------ pick (pure)

    static final class Hit {
        final long date;
        final String service, payment;
        private final String code, body;

        Hit(long date, String service, String payment, String code) { this(date, service, payment, code, null); }
        Hit(long date, String service, String payment, String code, String body) {
            this.date = date; this.service = service; this.payment = payment; this.code = code; this.body = body;
        }

        @Override public String toString() { return service; }
    }

    static final class Pick {
        final Hit one;
        final List<Hit> which;
        private Pick(Hit one, List<Hit> which) { this.one = one; this.which = which; }
        static Pick none() { return new Pick(null, null); }
        static Pick one(Hit h) { return new Pick(h, null); }
        static Pick which(List<Hit> hits) { return new Pick(null, hits); }
    }

    static String hide(String body) {
        if (body == null) return null;
        return CODE.matcher(body).replaceAll("[code hidden]");
    }

    static String firstCode(String body) {
        if (body == null) return null;
        Matcher m = CODE.matcher(body);
        return m.find() ? m.group() : null;
    }

    /** Sender for the card and the which-question: letters from the address, never digits. */
    static String senderLabel(String address) {
        if (address == null || address.trim().isEmpty()) return "a message";
        String letters = address.replaceAll("[0-9]", "").replaceAll("^[\\s\\-_.+/]+|[\\s\\-_.+/]+$", "").trim();
        return letters.length() < 2 ? "a number" : letters;
    }

    static String paymentAmount(String body) {
        if (body == null || !PAY_WORD.matcher(body).find()) return null;
        Matcher m = AMOUNT.matcher(body);
        return m.find() ? m.group().trim() : null;
    }

    static String cardText(Hit h) {
        return cardText(h, null);
    }

    static String cardText(Hit h, String copyOnlyReason) {
        return cardText(h, copyOnlyReason, OtpRules.BANK_COPY_SCAM_WARNING, false);
    }

    static String cardText(Hit h, String copyOnlyReason, String bankCopyWarning, boolean forceBankWarning) {
        String service = h == null ? null : Guard.cleanText(h.service);
        String payment = h == null ? null : Guard.cleanText(h.payment);
        String head = service == null ? "Copy to the clipboard." : service + ": copy to the clipboard.";
        String base = payment == null ? head : head + " Payment of " + payment + ".";
        String why = Guard.cleanText(copyOnlyReason);
        String out = why == null ? base : base + "\n" + why;
        boolean bankOrPay = forceBankWarning
                || (h != null && OtpRules.isBankOrPaymentCopy(h.service, h.body, h.payment, copyOnlyReason))
                || (h == null && OtpRules.isBankOrPaymentCopy(null, null, null, copyOnlyReason));
        String warn = bankOrPay ? Guard.cleanText(bankCopyWarning) : null;
        return warn == null || out.contains(warn) ? out : out + "\n" + warn;
    }

    static String whichQuestion(List<String> labels) {
        StringBuilder b = new StringBuilder("Which code should Maya copy?");
        boolean any = false;
        if (labels != null) {
            for (String label : labels) {
                String clean = Guard.cleanText(label);
                if (clean == null) continue;
                b.append(any ? ", " : " ").append(clean);
                any = true;
            }
            if (any) b.append('?');
        }
        return b.toString();
    }

    /**
     * Combines SMS rows and active notification rows, skipping notification duplicates of the same code already read
     * from SMS within 60 seconds so one SMS does not look like two codes.
     */
    static List<String[]> mergeRows(List<String[]> smsRows, List<String[]> notifRows, long now) {
        List<String[]> out = new ArrayList<>();
        if (smsRows != null) out.addAll(smsRows);
        if (notifRows == null || notifRows.isEmpty()) return out;
        for (String[] nr : notifRows) {
            if (nr == null || nr.length < 5) continue;
            String nCode = firstCode(nr[4]);
            long nDate = num(nr[0]);
            boolean dup = false;
            if (nCode != null && smsRows != null) {
                for (String[] sr : smsRows) {
                    if (sr == null || sr.length < 5) continue;
                    String sCode = firstCode(sr[4]);
                    if (nCode.equals(sCode) && Math.abs(num(sr[0]) - nDate) <= 60_000L) {
                        dup = true;
                        break;
                    }
                }
            }
            if (!dup) out.add(nr);
        }
        return out;
    }

    /**
     * Rows as sms_list reads them: date, read, type, address, body. Newest of the last 10 minutes that hold a code.
     */
    static List<Hit> hits(List<String[]> rows, long now) {
        List<Hit> out = new ArrayList<>();
        long from = now - WINDOW_MS;
        if (rows == null) return out;
        for (String[] r : rows) {
            if (r == null || r.length < 5) continue;
            long date = num(r[0]);
            if (date < from) continue;
            String code = firstCode(r[4]);
            if (code == null) continue;
            out.add(new Hit(date, senderLabel(r[3]), paymentAmount(r[4]), code, r[4]));
        }
        out.sort((a, b) -> Long.compare(b.date, a.date));
        return out;
    }

    static Pick pick(List<Hit> hits, String from) {
        if (hits == null || hits.isEmpty()) return Pick.none();
        List<Hit> pool = hits;
        String want = from == null ? "" : from.trim().toLowerCase(Locale.ROOT).replaceAll("[0-9]", "");
        if (!want.isEmpty()) {
            List<Hit> m = new ArrayList<>();
            for (Hit h : hits) {
                if (h.service.toLowerCase(Locale.ROOT).contains(want)) m.add(h);
            }
            if (m.isEmpty()) return Pick.which(hits);
            pool = m;
        }
        if (pool.size() == 1) return Pick.one(pool.get(0));
        if (!uniqueCode(pool) || !uniqueService(pool)) return Pick.which(pool);
        return Pick.one(pool.get(0));
    }

    static List<String> optionLabels(List<Hit> hits) {
        List<Choice> c = choices(hits);
        List<String> out = new ArrayList<>();
        for (Choice x : c) out.add(x.label);
        return out;
    }

    static boolean leaksDigits(String s, String code) {
        return s != null && code != null && !code.isEmpty() && s.contains(code);
    }

    // ------------------------------------------------------------------ clipboard (identity is a digest, never the digits)

    static void rememberClip(String digits) {
        clipDigest = digest(digits);
        clipOurs = clipDigest != null;
        if (digits != null && !digits.trim().isEmpty()) {
            rememberRecentCode(digits, System.currentTimeMillis());
        }
    }

    static void forgetClip() {
        clipOurs = false;
        clipDigest = null;
    }

    static boolean held() {
        return clipOurs && clipDigest != null;
    }

    static boolean ours(String text) {
        return clipDigest != null && text != null && clipDigest.equals(digest(text));
    }

    static String refuseHeld() {
        return held() ? LEAVE_IT : null;
    }

    static String refuseText(String text) {
        return ours(text) ? LEAVE_IT : null;
    }

    /**
     * A long-press menu or tap whose label is Paste (English: Paste, Paste as plain text, Paste without formatting).
     * Also matches Tools.button's "package|label".
     */
    static boolean pasteMenu(String label) {
        if (label == null) return false;
        String s = label.trim().toLowerCase(Locale.ROOT);
        int bar = s.lastIndexOf('|');
        if (bar >= 0) s = s.substring(bar + 1).trim();
        return s.equals("paste") || s.startsWith("paste ");
    }

    /** phone_shell that starts input or touches the clipboard. Key numbers are not listed. */
    static boolean shellReadsClip(String cmd) {
        if (cmd == null || cmd.isEmpty()) return false;
        String s = cmd.toLowerCase(Locale.ROOT);
        return s.contains("clipboard") || INPUT_CMD.matcher(s.trim()).find();
    }

    /**
     * Clear after 60s only if the live clip can be read and is still this code.
     * Unreadable (null): do NOT clear the clipboard; keep held() so Maya still refuses pasting/reading it.
     * A different clip: forget, do not clear.
     */
    static boolean stillSame(String currentText) {
        if (!held()) return false;
        if (currentText == null) return false;
        if (!ours(currentText)) {
            forgetClip();
            return false;
        }
        return true;
    }

    static String digest(String s) {
        if (s == null) return null;
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder b = new StringBuilder(d.length * 2);
            for (byte x : d) b.append(String.format(Locale.ROOT, "%02x", x));
            return b.toString();
        } catch (Exception e) {
            return Integer.toHexString(s.hashCode());
        }
    }

    // ------------------------------------------------------------------ post-fill redaction & recent codes

    private static String fillKey(int displayId, int windowId) { return displayId + ":" + windowId; }

    private static void pruneFills(long nowMs) {
        activeFills.entrySet().removeIf(e -> !e.getValue().active(nowMs));
    }

    static void rememberFilled(String pkg, int windowId, String site, String rawCode, String typedCode,
                               boolean split, long nowMs) {
        rememberFilled(0, windowId, pkg, site, Collections.<OtpRules.Box>emptyList(), rawCode, typedCode, split, nowMs);
    }

    static void rememberFilled(int displayId, int windowId, String pkg, String site, List<OtpRules.Box> boxes,
                               String rawCode, String typedCode, boolean split, long nowMs) {
        rememberFilled(displayId, windowId, pkg, site, boxes, rawCode, typedCode, split, nowMs, null, null);
    }

    static void rememberFilled(int displayId, int windowId, String pkg, String site, List<OtpRules.Box> boxes,
                               String rawCode, String typedCode, boolean split, long nowMs,
                               String boxesSig, String runKey) {
        pruneFills(nowMs);
        activeFills.put(fillKey(displayId, windowId),
                new OtpRules.FilledState(displayId, windowId, pkg, site, boxes, rawCode, typedCode, split, nowMs, boxesSig, runKey));
        rememberRecentCode(rawCode, nowMs);
        rememberRecentCode(typedCode, nowMs);
    }

    static boolean alreadyFilled(String runKey, int displayId, OtpRules.FillTarget target, String typedCode, long nowMs) {
        if (activeFills.isEmpty() || target == null || !target.hasField()) return false;
        pruneFills(nowMs);
        for (OtpRules.FilledState s : activeFills.values()) {
            if (s.sameFilledTarget(runKey, displayId, target, typedCode, nowMs)) return true;
        }
        return false;
    }

    static void forgetFilled() { activeFills.clear(); }
    static void forgetWindow(int displayId, int windowId) { activeFills.remove(fillKey(displayId, windowId)); }
    static void forgetDisplay(int displayId) { activeFills.entrySet().removeIf(e -> e.getValue().displayId == displayId); }
    static boolean hasFillKey(int displayId, int windowId) { return activeFills.containsKey(fillKey(displayId, windowId)); }

    static void moveDisplay(int fromDisplay, int toDisplay) {
        if (fromDisplay == toDisplay) return;
        for (Map.Entry<String, OtpRules.FilledState> e : new ArrayList<>(activeFills.entrySet())) {
            OtpRules.FilledState s = e.getValue();
            if (s.displayId == fromDisplay && activeFills.remove(e.getKey(), s)) {
                activeFills.put(toDisplay + ":-1:" + e.getKey(), s.withDisplayAndWindow(toDisplay, -1));
            }
        }
    }

    static boolean hasActiveFill() {
        if (activeFills.isEmpty()) return false;
        pruneFills(System.currentTimeMillis());
        return !activeFills.isEmpty();
    }

    static boolean hasActiveFillOnDisplay(int displayId) {
        return hasActiveFillOnDisplay(displayId, System.currentTimeMillis());
    }

    static boolean hasActiveFillOnDisplay(int displayId, long nowMs) {
        if (activeFills.isEmpty()) return false;
        pruneFills(nowMs);
        for (OtpRules.FilledState s : activeFills.values()) if (s.displayId == displayId) return true;
        return false;
    }

    static boolean needsWindowInspection(int displayId, int windowId, String pkg) {
        for (OtpRules.FilledState s : activeFills.values()) {
            if (s.displayId == displayId && (s.windowId == windowId || (pkg != null && pkg.trim().equals(s.pkg)))) return true;
        }
        return false;
    }

    static boolean matchesActiveBoxViewId(int displayId, String pkg, String viewId) {
        if (viewId == null) return false;
        for (OtpRules.FilledState s : activeFills.values()) {
            if (s.displayId == displayId && (pkg == null || pkg.equals(s.pkg)) && s.hasViewId(viewId)) return true;
        }
        return false;
    }

    /** Single unified read gate for all screen/window/toast text reads. */
    static String scrubRead(String text, int displayId, int windowId, String pkg, String site, boolean editableValue) {
        return scrubRead(text, displayId, windowId, pkg, site, editableValue, System.currentTimeMillis());
    }

    static String scrubRead(String text, int displayId, int windowId, String pkg, String site,
                            boolean editableValue, long nowMs) {
        if (text == null || text.isEmpty() || activeFills.isEmpty()) return text;
        pruneFills(nowMs);
        String out = text;
        for (OtpRules.FilledState s : activeFills.values()) {
            if (s.matchesWindow(displayId, windowId, pkg, site)) out = OtpRules.scrubText(out, s, editableValue);
        }
        return out;
    }

    static String redactFilled(String text) {
        if (text == null || text.isEmpty() || activeFills.isEmpty()) return text;
        long now = System.currentTimeMillis();
        pruneFills(now);
        String out = text;
        for (OtpRules.FilledState s : activeFills.values()) out = OtpRules.redact(out, s, now);
        return out;
    }

    /** Single unified picture & window-state gate for a display (fails closed while an active filled window is on it). */
    static boolean blocksDisplayPicture(int displayId, List<OtpRules.WindowSnap> windowsOnDisplay, long nowMs) {
        if (!hasActiveFillOnDisplay(displayId, nowMs)) return false;
        if (windowsOnDisplay == null) return true;
        boolean anyNullPkgUnreadable = false;
        for (OtpRules.WindowSnap w : windowsOnDisplay) {
            if (w != null && !w.readable && w.pkg == null) { anyNullPkgUnreadable = true; break; }
        }
        boolean blocked = anyNullPkgUnreadable;
        for (Map.Entry<String, OtpRules.FilledState> e : new ArrayList<>(activeFills.entrySet())) {
            OtpRules.FilledState s = e.getValue();
            if (s.displayId != displayId) continue;
            List<OtpRules.WindowSnap> appWins = null;
            boolean idReusedByOtherPkg = false;
            for (OtpRules.WindowSnap w : windowsOnDisplay) {
                if (w == null) continue;
                if ((s.pkg != null && s.pkg.equals(w.pkg))
                        || (s.pkg == null && (s.windowId < 0 || w.windowId == s.windowId))) {
                    if (appWins == null) appWins = new ArrayList<>(2);
                    appWins.add(w);
                } else if (s.windowId >= 0 && w.windowId == s.windowId && w.pkg != null) {
                    idReusedByOtherPkg = true;
                }
            }
            if (appWins != null) {
                Integer liveWinId = null;
                for (OtpRules.WindowSnap w : appWins) {
                    if (OtpRules.windowShowsCode(s, w.site, w.readable, w.visibleTexts, w.editableTexts, w.boxes)) {
                        if (liveWinId == null || w.windowId == s.windowId) liveWinId = w.windowId;
                    }
                }
                if (liveWinId != null) {
                    blocked = true;
                    String newKey = fillKey(displayId, liveWinId);
                    if (liveWinId >= 0 && (!newKey.equals(e.getKey()) || liveWinId != s.windowId)
                            && (!activeFills.containsKey(newKey) || newKey.equals(e.getKey()))
                            && activeFills.remove(e.getKey(), s)) {
                        activeFills.put(newKey, s.withDisplayAndWindow(displayId, liveWinId));
                    }
                } else if (!anyNullPkgUnreadable) {
                    activeFills.remove(e.getKey(), s);
                }
            } else if (idReusedByOtherPkg && !anyNullPkgUnreadable) {
                activeFills.remove(e.getKey(), s);
            }
        }
        return blocked;
    }

    static boolean shouldBlockScreenshot(String frontPkg, int windowId, String site, boolean treeReadable,
                                         List<String> visibleTexts, List<String> editableTexts) {
        if (frontPkg == null) return hasActiveFillOnDisplay(0);
        return blocksDisplayPicture(0, Collections.singletonList(new OtpRules.WindowSnap(windowId, frontPkg, site,
                treeReadable, visibleTexts, editableTexts, Collections.<OtpRules.Box>emptyList())), System.currentTimeMillis());
    }

    static void rememberRecentCode(String code, long nowMs) {
        if (code == null || code.trim().isEmpty()) return;
        pruneRecent(nowMs);
        recentSeenCodes.put(code.trim(), nowMs);
    }

    private static void rememberRecentHits(List<Hit> hits, long nowMs) {
        if (hits != null) for (Hit h : hits) if (h != null) rememberRecentCode(h.code, nowMs);
    }

    static void forgetRecentCodes() { recentSeenCodes.clear(); }

    private static void pruneRecent(long nowMs) {
        recentSeenCodes.entrySet().removeIf(e -> nowMs - e.getValue() > WINDOW_MS || nowMs < e.getValue());
    }

    private static void addRowCodes(List<String[]> rows, long minTime, Set<String> out) {
        if (rows == null) return;
        for (String[] r : rows) {
            if (r == null || r.length < 5 || num(r[0]) < minTime) continue;
            String c = firstCode(r[4]);
            if (c != null) out.add(c);
        }
    }

    /** Recent one-time codes from notifications Maya can see, alive SMS helper, and recent OtpCopy memory. */
    static List<String> recentCodes(MayaService svc) {
        long now = System.currentTimeMillis(), from = now - WINDOW_MS;
        pruneRecent(now);
        Set<String> out = new LinkedHashSet<>(recentSeenCodes.keySet());
        if (svc != null) {
            addRowCodes(notificationRows(svc, now), from, out);
            try {
                if (Background.setUp(svc) && Background.alive(svc)) {
                    addRowCodes(new PhoneTools(svc).inboxSms(from, 15, new String[1]), from, out);
                }
            } catch (Exception ignored) {
            }
        }
        return new ArrayList<>(out);
    }

    /** True when outgoing message text contains a recent notification code or OTP/verification wording with digits. */
    static boolean textHasCode(MayaService svc, String text) {
        if (text == null || text.trim().isEmpty()) return false;
        return OtpRules.needsScamWarning(text, recentCodes(svc));
    }

    /** True when draft text contains a filled/held/recent one-time code or a password/PIN and must never be kept. */
    static boolean isSensitiveDraft(MayaService svc, String text) {
        if (text == null || text.trim().isEmpty()) return false;
        if (ours(text) || ours(text.trim())) return true;
        if (!text.equals(redactFilled(text))) return true;
        return OtpRules.isSensitiveDraft(text, recentCodes(svc));
    }

    // ------------------------------------------------------------------ kept screenshots with codes

    static void markCodePicture(String chat, String fileName) {
        if (chat == null || fileName == null || fileName.trim().isEmpty()) return;
        long now = System.currentTimeMillis();
        pruneCodePictures(now);
        codePictures.put(chat + "|" + Tools.keepAskedName(fileName), now);
    }

    static boolean isCodePicture(String chat, String nameOrPath) {
        if (chat == null || nameOrPath == null || nameOrPath.trim().isEmpty()) return false;
        long now = System.currentTimeMillis();
        pruneCodePictures(now);
        String name = Tools.keepAskedName(nameOrPath);
        if (name == null || name.isEmpty()) return false;
        Long at = codePictures.get(chat + "|" + name);
        return at != null && now - at <= CODE_PIC_TTL_MS;
    }

    static void notePendingCodePicture(String chat, String targetPkg, String fileName) {
        if (chat == null || fileName == null || fileName.trim().isEmpty()) return;
        pendingCodePics.put(chat, new PendingPic(targetPkg, Tools.keepAskedName(fileName), System.currentTimeMillis()));
    }

    static boolean hasPendingCodePicture(String chat, String currentPkg, String attachName,
                                         boolean hasAttachment, Boolean attachState) {
        if (chat == null) return false;
        if (attachName != null && isCodePicture(chat, attachName)) return true;
        PendingPic p = pendingCodePics.get(chat);
        if (p == null) return false;
        long now = System.currentTimeMillis();
        if (now - p.atMs > PENDING_PIC_TTL_MS) {
            pendingCodePics.remove(chat, p);
            return false;
        }
        if (attachName != null && attachName.contains(p.fileName)) return true;
        boolean pkgMatches = p.targetPkg == null || (currentPkg != null && p.targetPkg.equals(currentPkg));
        return pkgMatches && (hasAttachment || Boolean.TRUE.equals(attachState) || attachState == null);
    }

    static void clearPendingCodePicture(String chat) {
        if (chat != null) pendingCodePics.remove(chat);
    }

    static void forgetCodePictures() {
        codePictures.clear();
        pendingCodePics.clear();
    }

    private static void pruneCodePictures(long nowMs) {
        for (Map.Entry<String, Long> e : codePictures.entrySet()) {
            if (nowMs - e.getValue() > CODE_PIC_TTL_MS) codePictures.remove(e.getKey(), e.getValue());
        }
    }

    // ------------------------------------------------------------------ notifications Maya can already see

    /**
     * Reads active notifications Maya can already see via NotificationWatcher (no new permission, no new listener).
     * Returns null when Maya has no active notification access.
     */
    static List<String[]> notificationRows(MayaService svc, long now) {
        StatusBarNotification[] all = NotificationWatcher.active();
        Context w = NotificationWatcher.context();
        if (all == null || w == null) return null;
        String myPkg = svc == null ? null : svc.getPackageName();
        long from = now - WINDOW_MS;
        List<String[]> out = new ArrayList<>();
        for (StatusBarNotification s : all) {
            if (s == null) continue;
            Notification no = s.getNotification();
            if (no == null) continue;
            if (myPkg != null && myPkg.equals(s.getPackageName())) continue;
            if ((no.flags & (Notification.FLAG_ONGOING_EVENT | Notification.FLAG_FOREGROUND_SERVICE
                    | Notification.FLAG_GROUP_SUMMARY)) != 0) continue;
            Triggers.Note note = Triggers.Note.of(w, s);
            if (note == null || note.hidden() || note.fromMe) continue;
            if (!note.messages.isEmpty()) {
                for (Triggers.Line l : note.messages) {
                    if (l == null || l.mine || l.text == null || l.text.isEmpty()) continue;
                    long ts = l.at > 0 ? l.at : s.getPostTime();
                    if (ts < from) continue;
                    String sender = (l.who != null && !l.who.isEmpty()) ? l.who : note.who();
                    out.add(new String[]{Long.toString(ts), "1", "1", sender, l.text});
                }
            } else if (s.getPostTime() >= from && note.text != null && !note.text.isEmpty()) {
                out.add(new String[]{Long.toString(s.getPostTime()), "1", "1", note.who(), note.text});
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ the phone

    /**
     * Caller identity for ownGate. ThreadLocal is empty after runOnMain, so this is read on the tool thread.
     */
    static final class Caller {
        final String chat;
        final String run;
        final Sessions.Session ses;

        Caller(String chat, String run, Sessions.Session ses) {
            this.chat = chat;
            this.run = run;
            this.ses = ses;
        }
    }

    /** chat, run and session on this thread. svc may be null in tests. */
    static Caller takeCaller(MayaService svc) {
        return new Caller(McpServer.CALLER_CHAT.get(), McpServer.CALLER_RUN.get(),
                svc == null ? null : ToolSwitch.caller(svc));
    }

    static String ownCheck(Caller who, String[] own) {
        if (who != null && who.ses != null && (who.ses.autoRun || who.ses.scheduledRun)) return ONLY_OWN;
        if (own == null || own.length < 1 || own[0] == null || own[0].trim().isEmpty()) return ONLY_OWN;
        if (!OtpRules.asksForCode(own[0])) return ONLY_OWN;
        return null;
    }

    private static String ownGate(MayaService svc, String[] ownOut) throws InterruptedException {
        final Caller who = takeCaller(svc);
        final String[] why = new String[1];
        Runnable check = () -> {
            String[] own = ChatHub.get(svc).ownWords(who.chat);
            String combined = own == null ? null
                    : DirectRules.MEMORY.words(who.chat, own.length > 1 ? own[1] : null, own[0]);
            if (ownOut != null && ownOut.length > 0) ownOut[0] = combined;
            why[0] = ownCheck(who, new String[]{combined, own != null && own.length > 1 ? own[1] : null});
        };
        if (Looper.myLooper() == Looper.getMainLooper()) {
            check.run();
        } else {
            CountDownLatch got = new CountDownLatch(1);
            svc.runOnMain(() -> {
                try {
                    check.run();
                } finally {
                    got.countDown();
                }
            });
            if (!got.await(2, TimeUnit.SECONDS)) return ONLY_OWN;
        }
        return why[0];
    }

    private static Hit askWhich(MayaService svc, List<Hit> hits) throws InterruptedException {
        List<Choice> choices = choices(hits);
        if (choices.isEmpty()) return null;
        List<String> options = new ArrayList<>();
        for (Choice c : choices) options.add(c.label);
        MayaCards.next(MayaCards.Action.QUESTION);
        String t = svc.askQuestion(whichQuestion(options), options, false, null);
        String said = quoted(t);
        if (said.isEmpty()) return null;
        for (Choice c : choices) {
            if (said.equals(c.label) || said.equalsIgnoreCase(c.hit.service)) return c.hit;
        }
        return null;
    }

    static String fillOrCopy(MayaService svc, FillDriver driver, Hit hit, String runKey) throws Exception {
        String compact = hit.code == null ? "" : hit.code.replaceAll("[ -]", "");
        OtpRules.FillTarget target = driver.readTarget(compact.length());
        boolean money = target != null && target.pkg != null && driver.isMoneyApp(target.pkg);
        boolean messaging = target != null && target.pkg != null && driver.isMessagingApp(target.pkg);
        String reason = OtpRules.copyOnlyReason(target, hit.service, hit.body, money, messaging);
        if (reason != null) return copyWithReason(svc, hit, localizedCopyOnlyReason(svc, reason), reason);
        if (target == null || !target.hasField()) return copyWithReason(svc, hit, OtpRules.REASON_NO_FIELD, OtpRules.REASON_NO_FIELD);
        String toType = OtpRules.codeCharsForBoxes(hit.code, target.boxes.size(), target.split, target.screenText);
        if (toType == null) return copyWithReason(svc, hit, OtpRules.REASON_BOX_MISMATCH, OtpRules.REASON_BOX_MISMATCH);
        if (alreadyFilled(runKey, driver.displayId(), target, toType, System.currentTimeMillis())) return ALREADY_FILLED;
        String card = OtpRules.fillCardText(svc.getString(R.string.card_otp_fill), hit.service, target.destLabel(),
                svc.getString(R.string.card_otp_fill_warning));
        String yes = svc.getString(R.string.card_just_this_time);
        MayaCards.next(MayaCards.Action.UNCLEAR); // an approval, not a question: only a tap uses a code
        String t = svc.askQuestion(card, java.util.Arrays.asList(yes, svc.getString(R.string.card_no)), false, null);
        return quoted(t).equals(yes) ? driver.fillDirect(target, hit.code, toType, hit.service, hit.body) : NOT_FILLED;
    }

    private static String copyWithReason(MayaService svc, Hit hit, String why, String rawReason) throws Exception {
        String res = copyAfterCard(svc, hit, why, rawReason);
        return COPIED.equals(res) ? why + " " + res : res;
    }

    private static String localizedCopyOnlyReason(MayaService svc, String reason) {
        if (OtpRules.REASON_BANK_APP.equals(reason)) return svc.getString(R.string.card_otp_copy_only_bank);
        if (OtpRules.REASON_PAY_PAGE.equals(reason)) return svc.getString(R.string.card_otp_copy_only_page);
        if (OtpRules.REASON_PAY_MSG.equals(reason)) return svc.getString(R.string.card_otp_copy_only_msg);
        if (OtpRules.REASON_MESSAGING_APP.equals(reason)) return svc.getString(R.string.card_otp_copy_only_messaging);
        if (OtpRules.REASON_UNMATCHED.equals(reason)) return svc.getString(R.string.card_otp_copy_only_unmatched);
        if (OtpRules.REASON_UNSURE.equals(reason)) return svc.getString(R.string.card_otp_copy_only_unsure);
        return reason;
    }

    private static String copyAfterCard(MayaService svc, Hit hit, String copyOnlyReason, String rawReason) throws Exception {
        String yes = svc.getString(R.string.card_just_this_time);
        boolean bankOrPay = OtpRules.isBankOrPaymentCopy(hit == null ? null : hit.service,
                hit == null ? null : hit.body, hit == null ? null : hit.payment, rawReason);
        MayaCards.next(MayaCards.Action.UNCLEAR); // an approval, not a question: only a tap uses a code
        String t = svc.askQuestion(cardText(hit, copyOnlyReason, svc.getString(R.string.card_otp_bank_copy_warning), bankOrPay),
                java.util.Arrays.asList(yes, svc.getString(R.string.card_no)), false, null);
        if (!quoted(t).equals(yes)) return NOT_COPIED;
        String err = putClip(svc, hit.code);
        return err == null ? COPIED : "Couldn't copy: " + err;
    }

    private static String putClip(MayaService svc, String digits) throws InterruptedException {
        AtomicReference<String> err = new AtomicReference<>();
        CountDownLatch done = new CountDownLatch(1);
        svc.runOnMain(() -> {
            try {
                ClipboardManager cm = (ClipboardManager) svc.getSystemService(Context.CLIPBOARD_SERVICE);
                ClipData clip = ClipData.newPlainText(CLIP_LABEL, digits);
                if (Build.VERSION.SDK_INT >= 33) {
                    PersistableBundle extras = new PersistableBundle();
                    extras.putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true);
                    clip.getDescription().setExtras(extras);
                }
                settingClip = true;
                cm.setPrimaryClip(clip);
                settingClip = false;
                rememberClip(digits);
                if (clipWatch == null) {
                    clipWatch = () -> {
                        if (!settingClip) forgetClip();
                    };
                    cm.addPrimaryClipChangedListener(clipWatch);
                }
                new Handler(Looper.getMainLooper()).postDelayed(() -> clearIfOurs(svc), CLEAR_MS);
            } catch (Exception e) {
                settingClip = false;
                forgetClip();
                err.set(String.valueOf(e.getMessage()));
            }
            done.countDown();
        });
        done.await(5, TimeUnit.SECONDS);
        return err.get();
    }

    private static void clearIfOurs(MayaService svc) {
        if (!held()) return;
        try {
            ClipboardManager cm = (ClipboardManager) svc.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm == null) return;
            String live = null;
            try {
                if (!cm.hasPrimaryClip()) return;
                ClipData clip = cm.getPrimaryClip();
                if (clip != null && clip.getItemCount() > 0) {
                    CharSequence t = clip.getItemAt(0).coerceToText(svc);
                    if (t != null) live = t.toString();
                }
            } catch (Exception unreadable) {
                live = null;
            }
            if (!stillSame(live)) return;
            settingClip = true;
            if (Build.VERSION.SDK_INT >= 28) cm.clearPrimaryClip();
            else cm.setPrimaryClip(ClipData.newPlainText("", ""));
            settingClip = false;
            forgetClip();
        } catch (Exception ignored) {
            settingClip = false;
        }
    }

    private static final class Choice {
        final String label;
        final Hit hit;

        Choice(String label, Hit hit) {
            this.label = label;
            this.hit = hit;
        }
    }

    private static String hitService(Hit h) {
        String s = h == null ? null : Guard.cleanText(h.service);
        return s == null ? "a message" : s;
    }

    private static List<Choice> choices(List<Hit> hits) {
        Map<String, Integer> n = new LinkedHashMap<>();
        for (Hit h : hits) n.merge(hitService(h), 1, Integer::sum);
        List<Choice> out = new ArrayList<>();
        Map<String, Integer> seen = new LinkedHashMap<>();
        for (Hit h : hits) {
            String svcName = hitService(h);
            int c = n.get(svcName);
            int k = seen.getOrDefault(svcName, 0);
            String label = c <= 1 ? svcName : svcName + (k == 0 ? ", newer" : ", older");
            seen.put(svcName, k + 1);
            boolean dup = false;
            for (Choice x : out) if (x.label.equals(label)) dup = true;
            if (dup) continue;
            out.add(new Choice(label, h));
            if (out.size() == 4) break;
        }
        return out;
    }

    private static boolean uniqueCode(List<Hit> hits) {
        String c = null;
        for (Hit h : hits) {
            if (c == null) c = h.code;
            else if (!c.equals(h.code)) return false;
        }
        return true;
    }

    private static boolean uniqueService(List<Hit> hits) {
        String s = null;
        for (Hit h : hits) {
            if (s == null) s = h.service;
            else if (!s.equals(h.service)) return false;
        }
        return true;
    }

    static String quoted(String t) {
        if (t == null) return "";
        int from = t.indexOf('\u201c'), to = t.lastIndexOf('\u201d');
        return t.startsWith("ANSWER") && from >= 0 && to > from ? t.substring(from + 1, to) : "";
    }

    private static long num(String s) {
        try {
            return s == null ? 0 : Long.parseLong(s.trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}

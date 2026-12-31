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

    /** In-memory state of the last directly filled code for post-fill redaction; never logged or persisted. */
    private static volatile OtpRules.FilledState lastFilled;
    /** Codes seen recently (for 10-minute scam warning even after notification dismissal); never logged or persisted. */
    private static final Map<String, Long> recentSeenCodes = new ConcurrentHashMap<>();
    /** Kept screenshots known to show a code (keyed by chat|filename -> timestamp). */
    private static final Map<String, Long> codePictures = new ConcurrentHashMap<>();
    private static final long CODE_PIC_TTL_MS = 2 * 60 * 60_000L;
    private static final long PENDING_PIC_TTL_MS = 15 * 60_000L;

    private static final class PendingPic {
        final String targetPkg;
        final String fileName;
        final long atMs;

        PendingPic(String targetPkg, String fileName, long atMs) {
            this.targetPkg = targetPkg;
            this.fileName = fileName;
            this.atMs = atMs;
        }
    }

    private static final Map<String, PendingPic> pendingCodePics = new ConcurrentHashMap<>();

    /** Phone screen driver for direct OTP fill (implemented by Tools; fakeable in JVM tests). */
    interface FillDriver {
        OtpRules.FillTarget readTarget(int codeLen);

        boolean isMoneyApp(String pkg);

        boolean isMessagingApp(String pkg);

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
            return fillOrCopy(svc, driver, chosen);
        }
        return copyAfterCard(svc, chosen, null);
    }

    // ------------------------------------------------------------------ pick (pure)

    static final class Hit {
        final long date;
        final String service;
        final String payment;
        private final String code;
        private final String body;

        Hit(long date, String service, String payment, String code) {
            this(date, service, payment, code, null);
        }

        Hit(long date, String service, String payment, String code, String body) {
            this.date = date;
            this.service = service;
            this.payment = payment;
            this.code = code;
            this.body = body;
        }

        String bodyText() {
            return body;
        }

        String codeDigits() {
            return code;
        }

        @Override
        public String toString() {
            return service;
        }
    }

    static final class Pick {
        final Hit one;
        final List<Hit> which;

        private Pick(Hit one, List<Hit> which) {
            this.one = one;
            this.which = which;
        }

        static Pick none() {
            return new Pick(null, null);
        }

        static Pick one(Hit h) {
            return new Pick(h, null);
        }

        static Pick which(List<Hit> hits) {
            return new Pick(null, hits);
        }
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
        String service = h == null ? null : Guard.cleanText(h.service);
        String payment = h == null ? null : Guard.cleanText(h.payment);
        String head = service == null ? "Copy to the clipboard." : service + ": copy to the clipboard.";
        String base = payment == null ? head : head + " Payment of " + payment + ".";
        String why = Guard.cleanText(copyOnlyReason);
        return why == null ? base : base + "\n" + why;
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

    static void rememberFilled(String pkg, String rawCode, String typedCode, boolean split, long nowMs) {
        rememberFilled(pkg, -1, null, rawCode, typedCode, split, nowMs);
    }

    static void rememberFilled(String pkg, int windowId, String site, String rawCode, String typedCode,
                               boolean split, long nowMs) {
        lastFilled = new OtpRules.FilledState(pkg, windowId, site, rawCode, typedCode, split, nowMs);
        rememberRecentCode(rawCode, nowMs);
        rememberRecentCode(typedCode, nowMs);
    }

    static void forgetFilled() {
        lastFilled = null;
    }

    static boolean hasActiveFill() {
        OtpRules.FilledState s = lastFilled;
        if (s == null) return false;
        if (!s.active(System.currentTimeMillis())) {
            lastFilled = null;
            return false;
        }
        return true;
    }

    static String redactFilled(String text) {
        return OtpRules.redact(text, lastFilled, System.currentTimeMillis());
    }

    static String redactFilledForScreen(String text, String pkg, int windowId, String site) {
        return OtpRules.redactForScreen(text, pkg, windowId, site, lastFilled, System.currentTimeMillis());
    }

    static boolean shouldHideNodeText(String nodePkg, int windowId, String site, boolean editable, String nodeText) {
        return OtpRules.shouldHideNodeText(nodePkg, windowId, site, editable, nodeText,
                lastFilled, System.currentTimeMillis());
    }

    static boolean shouldHideNodeText(String nodePkg, boolean editable, String nodeText) {
        return OtpRules.shouldHideNodeText(nodePkg, editable, nodeText, lastFilled, System.currentTimeMillis());
    }

    static boolean shouldBlockScreenshot(String frontPkg, int windowId, String site, boolean treeReadable,
                                         List<String> visibleTexts, List<String> editableTexts) {
        OtpRules.FilledState s = lastFilled;
        if (s == null) return false;
        long now = System.currentTimeMillis();
        if (OtpRules.shouldEndFill(frontPkg, windowId, site, treeReadable, visibleTexts, editableTexts, s, now)) {
            lastFilled = null;
            return false;
        }
        return OtpRules.shouldBlockScreenshot(frontPkg, windowId, site, treeReadable, visibleTexts, editableTexts, s, now);
    }

    static boolean shouldBlockScreenshot(String frontPkg, boolean treeReadable,
                                         List<String> visibleTexts, List<String> editableTexts) {
        return shouldBlockScreenshot(frontPkg, -1, lastFilled == null ? null : lastFilled.site,
                treeReadable, visibleTexts, editableTexts);
    }

    static void checkAndExpireFill(String frontPkg, int windowId, String site, boolean treeReadable,
                                   List<String> visibleTexts, List<String> editableTexts) {
        OtpRules.FilledState s = lastFilled;
        if (s == null) return;
        if (OtpRules.shouldEndFill(frontPkg, windowId, site, treeReadable, visibleTexts, editableTexts,
                s, System.currentTimeMillis())) {
            lastFilled = null;
        }
    }

    static void rememberRecentCode(String code, long nowMs) {
        if (code == null || code.trim().isEmpty()) return;
        pruneRecent(nowMs);
        recentSeenCodes.put(code.trim(), nowMs);
    }

    private static void rememberRecentHits(List<Hit> hits, long nowMs) {
        if (hits == null) return;
        for (Hit h : hits) if (h != null) rememberRecentCode(h.code, nowMs);
    }

    static void forgetRecentCodes() {
        recentSeenCodes.clear();
    }

    private static void pruneRecent(long nowMs) {
        for (Map.Entry<String, Long> e : recentSeenCodes.entrySet()) {
            if (nowMs - e.getValue() > WINDOW_MS || nowMs < e.getValue()) {
                recentSeenCodes.remove(e.getKey(), e.getValue());
            }
        }
    }

    /** Recent one-time codes from notifications Maya can see, alive SMS helper, and recent OtpCopy memory. */
    static List<String> recentCodes(MayaService svc) {
        long now = System.currentTimeMillis();
        pruneRecent(now);
        Set<String> out = new LinkedHashSet<>(recentSeenCodes.keySet());
        if (svc != null) {
            List<String[]> notif = notificationRows(svc, now);
            if (notif != null) {
                for (String[] r : notif) {
                    if (r == null || r.length < 5 || num(r[0]) < now - WINDOW_MS) continue;
                    String c = firstCode(r[4]);
                    if (c != null) out.add(c);
                }
            }
            try {
                if (Background.setUp(svc) && Background.alive(svc)) {
                    List<String[]> sms = new PhoneTools(svc).inboxSms(now - WINDOW_MS, 15, new String[1]);
                    if (sms != null) {
                        for (String[] r : sms) {
                            if (r == null || r.length < 5 || num(r[0]) < now - WINDOW_MS) continue;
                            String c = firstCode(r[4]);
                            if (c != null) out.add(c);
                        }
                    }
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

    /**
     * Fill-in flow when the user's own words asked to use or fill in the code.
     * Bank/payment/unsure or missing/mismatched field stays copy-only with a one-line reason.
     */
    private static String fillOrCopy(MayaService svc, FillDriver driver, Hit hit) throws Exception {
        String compact = hit.code == null ? "" : hit.code.replaceAll("[ -]", "");
        OtpRules.FillTarget target = driver.readTarget(compact.length());
        boolean money = target != null && target.pkg != null && driver.isMoneyApp(target.pkg);
        boolean messaging = target != null && target.pkg != null && driver.isMessagingApp(target.pkg);
        String reason = OtpRules.copyOnlyReason(target, hit.service, hit.body, money, messaging);
        if (reason != null) {
            String localized = localizedCopyOnlyReason(svc, reason);
            String res = copyAfterCard(svc, hit, localized);
            return COPIED.equals(res) ? localized + " " + res : res;
        }
        if (target == null || !target.hasField()) {
            String res = copyAfterCard(svc, hit, OtpRules.REASON_NO_FIELD);
            return COPIED.equals(res) ? OtpRules.REASON_NO_FIELD + " " + res : res;
        }
        String toType = OtpRules.codeCharsForBoxes(hit.code, target.boxes.size(), target.split, target.screenText);
        if (toType == null) {
            String res = copyAfterCard(svc, hit, OtpRules.REASON_BOX_MISMATCH);
            return COPIED.equals(res) ? OtpRules.REASON_BOX_MISMATCH + " " + res : res;
        }
        String card = OtpRules.fillCardText(svc.getString(R.string.card_otp_fill), hit.service, target.destLabel());
        List<String> options = new ArrayList<>();
        options.add(svc.getString(R.string.card_just_this_time));
        options.add(svc.getString(R.string.card_no));
        MayaCards.next(MayaCards.Action.QUESTION);
        String t = svc.askQuestion(card, options, false, null);
        String said = quoted(t);
        if (!said.equals(svc.getString(R.string.card_just_this_time))) return NOT_FILLED;
        return driver.fillDirect(target, hit.code, toType, hit.service, hit.body);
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

    private static String copyAfterCard(MayaService svc, Hit hit, String copyOnlyReason) throws Exception {
        List<String> options = new ArrayList<>();
        options.add(svc.getString(R.string.card_just_this_time));
        options.add(svc.getString(R.string.card_no));
        MayaCards.next(MayaCards.Action.QUESTION);
        String t = svc.askQuestion(cardText(hit, copyOnlyReason), options, false, null);
        String said = quoted(t);
        if (!said.equals(svc.getString(R.string.card_just_this_time))) return NOT_COPIED;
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

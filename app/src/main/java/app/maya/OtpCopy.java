package app.maya;

import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PersistableBundle;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * One tool, copy only: the newest one-time code in the last 10 minutes of SMS, through the background helper (Maya
 * holds no SMS permission). Digits never leave this class except onto a sensitive clipboard. Filling a field, hiding
 * after that, and a send warning are not here.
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

    private OtpCopy() {
    }

    static void list(JSONArray t) throws org.json.JSONException {
        t.put(Tools.tool(NAME, "When the user asks for a one-time code, use this; never type a code yourself. It copies "
                        + "the newest code from their SMS of the last 10 minutes to the clipboard. Maya asks first. The "
                        + "digits never come back in the answer.",
                Tools.props().put("from", Tools.strProp("Optional: the service or sender the user named"))));
    }

    static String run(MayaService svc, JSONObject a) throws Exception {
        String gate = ownGate(svc);
        if (gate != null) return gate;
        if (!Background.setUp(svc)) return SETUP;
        String[] why = new String[1];
        long now = System.currentTimeMillis();
        List<String[]> rows = new PhoneTools(svc).inboxSms(now - WINDOW_MS, PhoneTools.READ_MAX, why);
        if (rows == null) return HELPER;
        Pick p = pick(hits(rows, now), a.optString("from"));
        if (p.one == null && (p.which == null || p.which.isEmpty())) return NONE;
        Hit chosen = p.one;
        if (chosen == null) {
            chosen = askWhich(svc, p.which);
            if (chosen == null) return NOT_COPIED;
        }
        return copyAfterCard(svc, chosen);
    }

    // ------------------------------------------------------------------ pick (pure)

    static final class Hit {
        final long date;
        final String service;
        final String payment;
        private final String code;

        Hit(long date, String service, String payment, String code) {
            this.date = date;
            this.service = service;
            this.payment = payment;
            this.code = code;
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
        String service = h == null ? null : Guard.cleanText(h.service);
        String payment = h == null ? null : Guard.cleanText(h.payment);
        String head = service == null ? "Copy to the clipboard." : service + ": copy to the clipboard.";
        return payment == null ? head : head + " Payment of " + payment + ".";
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
            out.add(new Hit(date, senderLabel(r[3]), paymentAmount(r[4]), code));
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
     * Clear after 60s only if the live clip is still this code. Unreadable (null) while held: trust clipWatch.
     * A different clip: forget, do not clear.
     */
    static boolean stillSame(String currentText) {
        if (!held()) return false;
        if (currentText == null) return true;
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
        return null;
    }

    private static String ownGate(MayaService svc) throws InterruptedException {
        final Caller who = takeCaller(svc);
        final String[] why = new String[1];
        Runnable check = () -> {
            why[0] = ownCheck(who, ChatHub.get(svc).ownWords(who.chat));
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

    private static String copyAfterCard(MayaService svc, Hit hit) throws Exception {
        List<String> options = new ArrayList<>();
        options.add(svc.getString(R.string.card_just_this_time));
        options.add(svc.getString(R.string.card_no));
        MayaCards.next(MayaCards.Action.QUESTION);
        String t = svc.askQuestion(cardText(hit), options, false, null);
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
            String live = null;
            try {
                ClipData clip = cm.getPrimaryClip();
                if (clip != null && clip.getItemCount() > 0) {
                    CharSequence t = clip.getItemAt(0).coerceToText(svc);
                    if (t != null) live = t.toString();
                } else {
                    live = "";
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

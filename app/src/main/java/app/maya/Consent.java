package app.maya;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A press that agrees to a notice: the app (or a page) wants to use the person's data, or wants its terms accepted. The
 * person decides that, on a card that says what the notice says. Pure, for the JVM tests: the button's words and what is
 * written around it go in, the {@link Notice} (or null) comes out. English, Hindi and Tamil.
 */
final class Consent {
    /** PRIVACY: it says no more than "We value your privacy". */
    enum About {DATA, COOKIES, TERMS, PRIVACY, UNREAD}

    /** One text near the button. row: it stands in another row of a list the button is in. */
    static final class Line {
        final String text;
        final boolean row;

        Line(String text, boolean row) {
            this.text = text == null ? "" : text.replaceAll("\\s+", " ").trim();
            this.row = row;
        }
    }

    /** What the notice says, and what pressing would do. */
    static final class Notice {
        final About about;
        /** The sentence that says it, word for word ("" when unread). */
        final String key;
        /** Which papers it speaks of ("terms", "privacy policy"), "" for none. */
        final String papers;
        /** Pressing says yes to them in so many words, or the notice says that it does. */
        final boolean accepts;
        /** All its words that Maya read. */
        final String words;
        /** Every sentence that makes it a notice: the same ones are the same notice. */
        final Set<String> sentences;
        final boolean tick, web;

        Notice(About about, String key, String papers, boolean accepts, String words, Set<String> sentences, boolean tick, boolean web) {
            this.about = about;
            this.key = key;
            this.papers = papers;
            this.accepts = accepts;
            this.words = words;
            this.sentences = sentences;
            this.tick = tick;
            this.web = web;
        }
    }

    private Consent() {
    }

    // ------------------------------------------------------------------ the button

    private static final String WS = "(?<![\\p{L}\\p{M}])", WE = "(?![\\p{L}\\p{M}])";

    /** Saying no, leaving, or only what is needed: free. */
    private static final Pattern REFUSES = Pattern.compile("(?iu)" + WS + "(?:don['\u2019]?t|do not|not|no|never|without|reject|decline|refuse|deny|disagree|"
            + "dismiss|cancel|close|back|skip|later|opt out|necessary|essential|essentials|required|strictly|withdraw|revoke|undo)" + WE
            + "|असहमत|अस्वीकार|रद्द|नहीं|बाद में|बंद कर|छोड़|वापस|ज़रूरी|जरूरी|आवश्यक|मना कर|"
            + "மறு|வேண்டாம்|ரத்து|இல்லை|பிறகு|மூடு|தவிர்|நிராகரி|தேவையான|அவசியமான|உடன்படவில்லை|ஏற்கவில்லை|அனுமதிக்காதே|அனுமதிக்க வேண்டா");
    /** It says yes to something in so many words. */
    private static final Pattern AGREES = Pattern.compile("(?iu)" + WS + "(?:agree|accept|consent|i understand|acknowledge)" + WE
            + "|सहमत|सहमति|स्वीकार|मंज़ूर|मंजूर|ஒப்புக்கொள்|ஒப்புக் கொள்|ஏற்கிறேன்|ஏற்றுக்கொள்|ஏற்றுக் கொள்|ஏற்க|சம்மதி|சம்மதம்|உடன்படுகிறேன்");
    private static final Pattern AGREES_TO = Pattern.compile("(?iu)" + WS + "(?:agree|consent|terms|privacy policy|cookies|conditions)" + WE
            + "|सहमत|सहमति|नियम|शर्त|कुकी|ஒப்புக்கொள்|ஒப்புக் கொள்|சம்மத|விதிமுறை|நிபந்தனை|குக்கீ");
    /** It goes on or switches on (besides {@link ApprovalRules#vagueGo}: OK, Continue, Yes, Next, Done). */
    private static final Pattern GOES_ON = Pattern.compile("(?iu)(?:allow|enable|turn on|switch on|activate|yes)(?: .{1,40})?|yes, .{1,40}|opt in|understood|i['\u2019]?m in|"
            + "try it(?: now| out)?|let['\u2019]?s (?:go|start)|(?:ok|okay|got it),? .{1,20}|"
            + "अनुमति दें|चालू करें|समझ गया|समझ गई|समझ गए|सक्षम करें|அனுமதி|அனுமதிக்கவும்|இயக்கு|இயக்கவும்|ஆன் செய்|புரிந்தது|புரிகிறது");
    /** It opens an account or goes in: it agrees only where the notice says so ("By signing up, you agree..."). */
    private static final Pattern GOES_IN = Pattern.compile("(?iu)(?:sign up|create (?:an |my |your |a new )?account|register|get started|join|join now|sign in|log in|login)(?: (?:with|as|for) .{1,40})?|"
            + "continue (?:with|as) .{1,40}|खाता बनाएं|खाता बनाएँ|साइन अप करें|साइन इन करें|शुरू करें|கணக்கை உருவாக்கு|பதிவு செய்|உள்நுழை|தொடங்கு|தொடங்கவும்");

    private enum Press {NONE, IN, ON, AGREE}

    private static Press press(String label) {
        String t = label == null ? "" : label.replaceAll("\\s+", " ").replaceAll("^[^\\p{L}]+|[^\\p{L}\\p{M}]+$", "");
        if (t.isEmpty() || t.length() > 60 || REFUSES.matcher(t).find()) return Press.NONE;
        if (AGREES.matcher(t).find()) return Press.AGREE;
        if (GOES_ON.matcher(t).matches() || ApprovalRules.vagueGo(t)) return Press.ON;
        return GOES_IN.matcher(t).matches() ? Press.IN : Press.NONE;
    }

    private static Press press(List<String> labels) {
        Press most = Press.NONE;
        for (String l : labels) {
            if (l != null && l.length() <= 60 && REFUSES.matcher(l).find()) return Press.NONE;
            Press p = press(l);
            if (p.compareTo(most) > 0) most = p;
        }
        return most;
    }

    /** Could a button with these words agree to a notice? (asked first: only then is the screen read for one) */
    static boolean mayAgree(List<String> labels) {
        return press(labels) != Press.NONE;
    }

    // ------------------------------------------------------------------ the notice

    private static final String VERB = "access(?:es|ed|ing)?|collect(?:s|ed|ing)?|us(?:e|es|ed|ing)|process(?:es|ed|ing)?|analy[sz](?:e|es|ed|ing)|"
            + "shar(?:e|es|ed|ing)|track(?:s|ed|ing)?|monitor(?:s|ed|ing)?|gather(?:s|ed|ing)?|receiv(?:e|es|ed|ing)|sell(?:s|ing)?|disclos(?:e|es|ed|ing)|"
            + "transfer(?:s|red|ring)?|transmit(?:s|ted|ting)?|send(?:s|ing)?|stor(?:e|es|ed|ing)|record(?:s|ed|ing)?|read(?:s|ing)?|scan(?:s|ned|ning)?|"
            + "sync(?:s|ed|ing)?|upload(?:s|ed|ing)?|know";
    private static final String DATA = "(?:(?:your|my|personal|user|users['\u2019]|usage|diagnostic|device|location|customer|health|biometric|browsing|activity|crash)"
            + "(?: [\\p{L}\\p{N}'\u2019/&-]+,?){0,4}? (?:data|information|info|activity|history|location|contacts|habits|identifiers?|calendar|clipboard|call logs?)"
            + "|usage statistics|diagnostics)";
    private static final String OWN = "(?:your|my) (?:[\\p{L}-]+ ){0,2}?(?:name|e-?mail|profile|phone number|photos?|pictures|messages|files|camera|microphone|screen)";
    private static final Pattern USES = Pattern.compile("(?iu)" + WS + "(" + VERB + ")" + WE + "[^.!?]{0,80}?" + WS + DATA + WE);
    private static final Pattern USES_OWN = Pattern.compile("(?iu)" + WS + "(access(?:es|ing)?|collect(?:s|ing)?|us(?:e|es|ing)|process(?:es|ing)?|shar(?:e|es|ing)|"
            + "disclos(?:e|es|ing)|read(?:s|ing)?|analy[sz](?:e|es|ing))" + WE + "[^.!?]{0,60}?" + WS + OWN + WE);
    private static final Pattern IS_USED = Pattern.compile("(?iu)" + WS + DATA + WE + "[^.!?]{0,40}? (?:is|are|be|being) (?:[\\p{L}]+ ){0,3}?"
            + "(?:accessed|collected|used|processed|analy[sz]ed|shared|tracked|sold|disclosed|transferred|sent|stored|recorded)" + WE);
    /** "We couldn't access...", "we never share...": it says that it does not. */
    private static final Pattern NOT_DONE = Pattern.compile("(?iu)(?:" + WS + "(?:not|never|cannot|without|unable to|failed to|no longer|stop)|n['\u2019]t)(?: \\p{L}+)? $");
    /** "Sign in to access your data", "you can use...": the person does it. */
    private static final Pattern BY_PERSON = Pattern.compile("(?iu)(?:" + WS + "(?:you (?:can|to|may|could|must|should|need to|want to)|(?:lets?|helps?) you|please)|"
            + WS + "(?:sign|log) ?in[^.]{0,30} to)(?: \\p{L}+)? $");
    /** What a phone's internet plan is called. */
    private static final Pattern NET_DATA = Pattern.compile("(?iu)" + WS + "(?:(?:mobile|cellular|roaming) data|data (?:plan|pack|roaming|saver|connection|charges|limit))" + WE);
    private static final Pattern PRIVACY = Pattern.compile("(?iu)" + WS + "(?:value|respect|care about|about) your (?:data and )?privacy" + WE);
    private static final Pattern COOKIES = Pattern.compile("(?iu)" + WS + "cookies?" + WE);
    private static final Pattern COOKIE_TALK = Pattern.compile("(?iu)" + WS + "(?:we|us|our|this (?:site|website|page)|website|partners?|consent|accept|privacy|browser|third[- ]part(?:y|ies)|tracking)" + WE);

    private static final String PAPER = "terms(?: (?:of|and|&) (?:use|service|services|conditions))?|conditions of use|(?:privacy|cookie|data|usage) (?:policy|policies|notice|statement)|"
            + "licen[cs]e(?: agreement)?|user agreement|eula";
    private static final Pattern AGREE_PAPER = Pattern.compile("(?iu)" + WS + "(?:agree|agreeing|accept|accepting|acknowledge|consent|bound by)" + WE + "[^.!?]{0,160}?" + WS
            + "(?:" + PAPER + "|agreement|conditions|policy|policies)" + WE);
    private static final Pattern CONSENT = Pattern.compile("(?iu)" + WS + "(?:(?:you|i|your|my|we need|asks? for) (?:\\p{L}+ ){0,3}?consent|consent to)" + WE);
    /** A paper by its full name: a sentence about it counts without "agree". */
    private static final Pattern PAPER_NAME = Pattern.compile("(?iu)" + WS + "(?:terms (?:of|and|&) (?:use|service|services|conditions)|conditions of use|"
            + "(?:privacy|cookie|data) (?:policy|notice|statement)|licen[cs]e agreement|user agreement|eula)" + WE);
    private static final Pattern APPLIES = Pattern.compile("(?iu)" + WS + "appl(?:y|ies)" + WE);
    private static final Pattern PAPER_ANY = Pattern.compile("(?iu)" + WS + "(?:" + PAPER + ")" + WE);

    // Hindi and Tamil: whose data, and what is done with it, in one sentence
    private static final Pattern HI_DATA = Pattern.compile("(?:आपक|निजी|व्यक्तिगत|उपयोग|इस्तेमाल|यूज़र|यूजर).{0,60}(?:डेटा|डाटा|जानकारी|लोकेशन|गतिविधि|संपर्क|इतिहास)");
    private static final Pattern HI_USE = Pattern.compile("(?:डेटा|डाटा|जानकारी|लोकेशन|गतिविधि|संपर्क|इतिहास).{0,80}(?:इस्तेमाल|उपयोग|एक्सेस|ऐक्सेस|एकत्र|इकट्ठ|शेयर|साझा|संग्रह|कलेक्ट|प्रोसेस|ट्रैक)");
    private static final Pattern HI_PAPER = Pattern.compile("शर्त|गोपनीयता नीति|निजता नीति|प्राइवेसी पॉलिसी|सेवा के नियम|उपयोग के नियम");
    private static final Pattern HI_AGREE = Pattern.compile("सहमत|सहमति|स्वीकार|मंज़ूर|मंजूर|मानते|मानती");
    private static final Pattern TA_DATA = Pattern.compile("(?:உங்கள|தனிப்பட்ட|பயன்பாட்டு).{0,60}(?:தரவு|தரவை|தரவுகள|தகவல|இருப்பிட|செயல்பாட|தொடர்புகள|வரலாற)");
    private static final Pattern TA_USE = Pattern.compile("(?:தரவு|தரவை|தரவுகள|தகவல|இருப்பிட|செயல்பாட|தொடர்புகள|வரலாற).{0,80}(?:பயன்படுத்|அணுக|சேகரி|பகிர|பகிரு|செயலாக்|கண்காணி)");
    private static final Pattern TA_PAPER = Pattern.compile("விதிமுறை|நிபந்தனை|தனியுரிமைக் கொள்கை|தனியுரிமை கொள்கை|தனியுரிமைக்கொள்கை");
    private static final Pattern TA_AGREE = Pattern.compile("ஒப்புக்கொள்|ஒப்புக் கொள்|ஏற்க|ஏற்கி|ஏற்று|சம்மத|உடன்படு");
    private static final Pattern NO_DONE = Pattern.compile("नहीं|नही|இல்லை|முடியவில்லை|மாட்டோம்");
    private static final Pattern COOKIES_IN = Pattern.compile("कुकी|குக்கீ");

    /** The sentences of a text (its lines are apart already). */
    private static List<String> sentences(String text) {
        List<String> out = new ArrayList<>();
        for (String s : text.split("(?<=[.!?\u0964\u2026])\\s+")) if (!s.trim().isEmpty()) out.add(s.trim());
        return out;
    }

    /** The place where the sentence says that the app uses the person's data, or null. */
    private static Matcher uses(String s) {
        for (Pattern p : new Pattern[]{USES, USES_OWN}) {
            Matcher m = p.matcher(s);
            for (int from = 0; from < s.length() && m.find(from); from = m.end(1)) {
                String before = s.substring(0, m.start(1)), verb = m.group(1).toLowerCase(Locale.ROOT);
                if (NOT_DONE.matcher(before).find() || BY_PERSON.matcher(before).find()) continue;
                // ("Access your data anywhere", "Use your e-mail to sign in" tell the person what to do)
                if (before.trim().isEmpty() && (p == USES_OWN || verb.equals("access") || verb.equals("read"))) continue;
                return m;
            }
        }
        return null;
    }

    private static About about(String sentence, boolean mention) {
        String s = NET_DATA.matcher(sentence).replaceAll("internet");
        boolean cookies = COOKIES.matcher(s).find() && COOKIE_TALK.matcher(s).find() || COOKIES_IN.matcher(s).find();
        if (cookies && s.indexOf(' ') > 0) return About.COOKIES;
        if (uses(s) != null || IS_USED.matcher(s).find()) return About.DATA;
        if (!NO_DONE.matcher(s).find() && (HI_DATA.matcher(s).find() && HI_USE.matcher(s).find()
                || TA_DATA.matcher(s).find() && TA_USE.matcher(s).find())) return About.DATA;
        if (acceptsPaper(s)) return About.TERMS;
        // a sentence about them ("We've updated our privacy policy"), not a bare link, nor "Terms and conditions apply"
        if (mention && s.split(" ").length >= 4 && !APPLIES.matcher(s).find()
                && (PAPER_NAME.matcher(s).find() || HI_PAPER.matcher(s).find() || TA_PAPER.matcher(s).find())) return About.TERMS;
        return PRIVACY.matcher(s).find() ? About.PRIVACY : null;
    }

    private static boolean acceptsPaper(String s) {
        return AGREE_PAPER.matcher(s).find() || CONSENT.matcher(s).find()
                || HI_PAPER.matcher(s).find() && HI_AGREE.matcher(s).find() || TA_PAPER.matcher(s).find() && TA_AGREE.matcher(s).find();
    }

    private static final int SMALL = 1500, PAGE = 3000;

    private static int size(List<Line> lines) {
        int n = 0;
        for (Line l : lines) n += l.text.length();
        return n;
    }

    /**
     * The notice this press would agree to, or null. labels: the button's words. tick: it is a box to tick (true: it is
     * empty now; false: it is ticked; null: no such box). near: what is written around it, nearest first, each wider
     * than the one before (links and other buttons left out). web: a page in a browser; popup: the widest is a pop-up
     * on it. In a long page only what stands close to the button counts, or an article about privacy would be a notice.
     */
    static Notice find(List<String> labels, Boolean tick, List<List<Line>> near, boolean web, boolean popup) {
        if (labels == null || near == null || Boolean.FALSE.equals(tick)) return null;
        if (tick != null) return ticked(labels, near, web);
        Press press = press(labels);
        if (press == Press.NONE) return null;
        for (int i = 0; i < near.size(); i++) {
            int size = size(near.get(i));
            boolean close = popup && web || size <= PAGE;
            if (!close && (web && press != Press.AGREE || press == Press.IN)) break;
            Notice n = in(near.get(i), press, size <= SMALL || press == Press.AGREE && close, labels, false, web);
            if (n == null) continue;
            // the rest of the pop-up belongs to it, as long as that is not a whole page
            int all = i;
            while (all + 1 < near.size() && size(near.get(all + 1)) <= SMALL) all++;
            Notice whole = all == i ? n : in(near.get(all), press, true, labels, false, web);
            return whole == null ? n : whole;
        }
        // "Agree" with nothing to read around it: it agrees to something
        if (press == Press.AGREE && (near.isEmpty() || size(near.get(near.size() - 1)) < 20)) {
            for (String l : labels) {
                if (l != null && AGREES_TO.matcher(l).find()) {
                    return new Notice(About.UNREAD, "", "", false, "", Collections.singleton("unread " + l.trim()), false, web);
                }
            }
        }
        return null;
    }

    /** Ticking "I agree to the terms" or "Send usage data": the words on the box, or right beside it. */
    private static Notice ticked(List<String> labels, List<List<Line>> near, boolean web) {
        List<List<Line>> places = new ArrayList<>();
        List<Line> own = new ArrayList<>();
        for (String l : labels) if (l != null && !l.trim().isEmpty()) own.add(new Line(l, false));
        if (size(own) > 0) places.add(own);
        for (List<Line> l : near) if (size(l) > 0 && size(l) <= 600 && (places.isEmpty() || size(own) < 12 && places.size() < 2)) places.add(l);
        for (List<Line> p : places) {
            if (REFUSED_BOX.matcher(p.get(0).text).find()) return null;
            Notice n = in(p, Press.AGREE, false, labels, true, web);
            if (n != null) return n;
        }
        return null;
    }

    private static final Pattern REFUSED_BOX = Pattern.compile("(?iu)^(?:i )?(?:do not|don['\u2019]t|no,|never|opt out|reject|decline)" + WE);

    private static Notice in(List<Line> lines, Press press, boolean mention, List<String> labels, boolean tick, boolean web) {
        About about = null;
        String key = "";
        boolean accepts = false;
        Set<String> found = new LinkedHashSet<>(), papers = new LinkedHashSet<>();
        for (Line l : lines) {
            for (String s : sentences(l.text)) {
                About a = about(s, mention);
                boolean agrees = acceptsPaper(s);
                // (a headline or an item elsewhere in a list says nothing about this button; signing up agrees only to
                // what says so)
                if (a == null || (l.row || press == Press.IN) && !agrees) continue;
                found.add(s.toLowerCase(Locale.ROOT));
                accepts |= agrees;
                papers(s, papers);
                if (about == null || a.compareTo(about) < 0) { // (data before cookies before terms before a mere "We value your privacy")
                    about = a;
                    key = s;
                }
            }
        }
        if (about == null) return null;
        StringBuilder words = new StringBuilder();
        for (Line l : lines) if (!l.row && !l.text.isEmpty()) words.append(words.length() == 0 ? "" : "\n").append(l.text);
        for (String l : labels) if (l != null && AGREES.matcher(l).find()) {
            accepts = true;
            papers(l, papers);
        }
        List<String> p = new ArrayList<>(papers);
        String named = p.isEmpty() ? about == About.TERMS ? "terms" : "" : p.size() == 1 ? p.get(0)
                : String.join(", ", p.subList(0, p.size() - 1)) + " and " + p.get(p.size() - 1);
        return new Notice(about, key, named, accepts, words.toString(), found, tick, web);
    }

    private static void papers(String s, Set<String> out) {
        Matcher m = PAPER_ANY.matcher(s);
        while (m.find()) {
            String p = m.group().toLowerCase(Locale.ROOT);
            out.add(p.startsWith("terms") || p.startsWith("conditions") ? "terms" : p.startsWith("licen") || p.equals("eula") ? "licence agreement" : p);
        }
        if (HI_PAPER.matcher(s).find() || TA_PAPER.matcher(s).find()) out.add("terms");
    }

    // ------------------------------------------------------------------ what stands around a button on the phone

    private static final int MOST_NODES = 1500;

    /** Android's own question for a permission keeps its own way. */
    static boolean androidAsks(String pkg) {
        String p = pkg == null ? "" : pkg.toLowerCase(Locale.ROOT);
        return p.contains("permissioncontroller") || p.contains("packageinstaller");
    }

    /** What is written around the thing pressed, nearest first (see {@link #find}). */
    static List<List<Line>> around(ScreenWalk.N pressed) {
        List<List<Line>> out = new ArrayList<>();
        ScreenWalk.N at = ScreenWalk.press(pressed);
        if (at == null) at = pressed;
        List<Line> lines = new ArrayList<>();
        int[] seen = {0};
        for (int up = 0; at != null && up < 60; up++) {
            ScreenWalk.N in = at.parent();
            if (in == null) break;
            boolean list = isList(in.className()), past = false;
            List<Line> before = new ArrayList<>(), after = new ArrayList<>();
            own(in, before, false);
            for (int i = 0; i < in.childCount(); i++) {
                ScreenWalk.N c = in.child(i);
                if (c == null) continue;
                if (!past && c.sameAs(at)) past = true;
                else gather(c, past ? after : before, list, in.clickable(), seen, 0);
            }
            if (!before.isEmpty() || !after.isEmpty()) {
                before.addAll(lines);
                before.addAll(after);
                lines = before;
                out.add(lines);
            }
            at = in;
        }
        return out;
    }

    private static boolean isList(String cls) {
        return cls != null && (cls.endsWith("RecyclerView") || cls.endsWith("ListView") || cls.endsWith("GridView"));
    }

    private static void gather(ScreenWalk.N n, List<Line> out, boolean row, boolean button, int[] seen, int depth) {
        if (n == null || depth > 60 || ++seen[0] > MOST_NODES || !n.visible() || n.editable()) return;
        button |= n.clickable();
        own(n, out, row, button);
        boolean list = isList(n.className());
        for (int i = 0; i < n.childCount(); i++) gather(n.child(i), out, row || list, button, seen, depth + 1);
    }

    private static void own(ScreenWalk.N n, List<Line> out, boolean row) {
        if (n.visible() && !n.editable()) own(n, out, row, n.clickable());
    }

    /** (a short text on a button or link names that button: "Privacy policy" at the foot of a page is no notice) */
    private static void own(ScreenWalk.N n, List<Line> out, boolean row, boolean button) {
        String t = n.words() == null ? "" : n.words().trim(), d = n.desc() == null ? "" : n.desc().trim();
        for (String s : d.isEmpty() || d.equals(t) ? new String[]{t} : new String[]{t, d}) {
            if (!s.isEmpty() && !(button && s.length() <= 40)) out.add(new Line(s, row));
        }
    }

    // ------------------------------------------------------------------ the card

    /** The strings the card is made of (strings_maya_consent.xml), so that the tests can make one too. */
    interface Words {
        String get(int id, Object... args);
    }

    /**
     * The card. who: the app (or site) the person sees, null for a site whose name isn't known; helper: the app the pop-up is from, when that is another one, or null.
     * Everything it says about the notice is in the notice.
     */
    static String card(Notice n, String button, String who, String helper, Words w) {
        String app = who == null ? w.get(R.string.maya_consent_site) : who;
        int title = n.about == About.DATA ? R.string.maya_consent_data : n.about == About.COOKIES ? R.string.maya_consent_cookies
                : n.about == About.TERMS ? R.string.maya_consent_terms : R.string.maya_consent_unread;
        StringBuilder b = new StringBuilder(w.get(title, app)).append("\n\n");
        if (helper != null) b.append(w.get(R.string.maya_consent_helper, helper)).append(' ');
        if (n.about == About.UNREAD) return b.append(w.get(R.string.maya_consent_cant_read)).toString();
        String says = says(n.key);
        b.append(says != null ? w.get(R.string.maya_consent_says, says) : w.get(R.string.maya_consent_quote, clip(n.key, 240))).append(' ');
        if (n.tick) b.append(w.get(R.string.maya_consent_tick));
        else if (n.papers.isEmpty()) b.append(w.get(R.string.maya_consent_press, button));
        else b.append(w.get(n.accepts ? R.string.maya_consent_press_terms : R.string.maya_consent_press_mentions, button, n.papers));
        return b.append("\n\n").append(w.get(R.string.maya_consent_own_words)).append('\n')
                .append('\u201c').append(clip(n.words, 6000)).append('\u201d').toString();
    }

    private static String clip(String s, int most) {
        return s.length() <= most ? s : s.substring(0, most - 1).trim() + "\u2026";
    }

    /** How much of the notice's own words a card shows at first. */
    static final int SHORT = 220;

    /** The card with the notice's own words cut short, or null when they are short. ownWords: the line above them. */
    static String shorter(String card, String ownWords) {
        int at = card == null ? -1 : card.indexOf("\n\n" + ownWords + "\n");
        int from = at + ownWords.length() + 3;
        if (at < 0 || card.length() - from <= SHORT + 60) return null;
        int cut = card.lastIndexOf(' ', from + SHORT);
        return card.substring(0, cut > from + SHORT / 2 ? cut : from + SHORT) + "\u2026";
    }

    /** What is read aloud: without the notice's own words. */
    static String spoken(String card, String ownWords) {
        int at = card == null ? -1 : card.indexOf("\n\n" + ownWords + "\n");
        return at < 0 ? card : card.substring(0, at);
    }

    private static final Pattern CONDITION = Pattern.compile("(?iu)" + WS + "(?:if|when|whenever|unless|only|after|before|until|not|never|without|except|optional(?:ly)?|you|your)" + WE + "|n['\u2019]t" + WE);
    private static final Pattern MODAL = Pattern.compile("(?iu)(?:^| )(will|may|might|can|would|to|wants to|would like to|needs to|need to|want to)$");

    /**
     * An English sentence about data as part of "It says ...": who, and what is done with it, in the notice's own words
     * ("it may collect your location to ..."). Null when that could change its meaning: then it is quoted.
     */
    static String says(String sentence) {
        if (sentence == null || NET_DATA.matcher(sentence).find()) return null;
        Matcher m = uses(sentence);
        if (m == null) return null;
        String base = base(m.group(1).toLowerCase(Locale.ROOT));
        String rest = sentence.substring(m.end(1)).replaceAll("[\\s.!\u2026]+$", "");
        if (base == null || rest.length() > 180 || rest.contains("?")) return null;
        String who = sentence.substring(0, m.start(1)).trim();
        who = who.replaceAll("(?iu)^by [^,]{1,60}, ", "");
        who = who.replaceAll("(?iu)^(?:you (?:allow|agree to let|let)|allow|let) ", "");
        String how = "will";
        Matcher modal = MODAL.matcher(who);
        if (modal.find()) {
            if (modal.group(1).toLowerCase(Locale.ROOT).matches("may|might|can")) how = "may";
            who = who.substring(0, modal.start()).trim();
        }
        if (who.split(" ").length > 6 || who.matches(".*[,;:()].*") || CONDITION.matcher(who).find()) return null;
        if (who.isEmpty() || who.matches("(?iu)we|us|i|this app|the app|this")) who = "it";
        rest = rest.replaceAll("(?iu)" + WS + "our" + WE, "its").replaceAll("(?iu)" + WS + "(?:us|we)" + WE, "it")
                .replaceAll("(?iu)" + WS + "my" + WE, "your");
        return who + " " + how + " " + base + rest;
    }

    /** "accesses", "using" as "access", "use"; null for a form that says something else ("used", "shared"). */
    private static String base(String verb) {
        for (String b : new String[]{"access", "collect", "use", "process", "analyze", "analyse", "share", "track", "monitor", "gather", "receive", "sell",
                "disclose", "transfer", "transmit", "send", "store", "record", "read", "scan", "sync", "upload", "know"}) {
            if (verb.equals(b) || verb.equals(b + "s") || verb.equals(b + "es")) return b;
        }
        return null;
    }

    // ------------------------------------------------------------------ once in a task

    private static final Map<String, Set<String>> AGREED = new LinkedHashMap<>();

    /** task: the run (or chat) the press belongs to; in: the app or site. */
    static synchronized void agreed(String task, String in, Notice n) {
        while (AGREED.size() >= 40) AGREED.remove(AGREED.keySet().iterator().next());
        AGREED.computeIfAbsent(task + "\n" + in, k -> new HashSet<>()).addAll(n.sentences);
    }

    /** The person already agreed to all of this in this task. */
    static synchronized boolean hasAgreed(String task, String in, Notice n) {
        Set<String> s = AGREED.get(task + "\n" + in);
        return s != null && s.containsAll(n.sentences);
    }

    /** The task the calling agent is in. Outside Maya's chats there is none to tell: then ten minutes. */
    static String task(long nowMs) {
        String run = McpServer.CALLER_RUN.get(), chat = McpServer.CALLER_CHAT.get();
        return run != null ? "r:" + run : chat != null ? "c:" + chat : "t:" + nowMs / 600_000;
    }

    /** What the agent is told when the person does not agree (or doesn't answer). */
    static String refused(String answer) {
        if (answer != null && answer.startsWith("CHANGES")) return "Not tapped: the user wants something else first. " + answer;
        if (answer != null && answer.startsWith("NOT ANSWERED")) return answer;
        return "NOT AGREED: the user did not agree to this notice, so nothing was pressed. Don't press this button again. Look for a way to "
                + "refuse or close it (Cancel, No thanks, Not now, Skip, Close, Back, or only the necessary cookies) and go on with the task. "
                + "If there is none, stop and tell the user so.";
    }
}

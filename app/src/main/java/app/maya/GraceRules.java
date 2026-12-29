package app.maya;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Grace's rules, with nothing of Android in them: who reads, what is cut where, when to give up and let go. */
final class GraceRules {
    static final String GRACE = "grace", PHONE = "phone";
    /** No sound this long after a reply was to be read: stay silent; the phone's voice is for a real error. */
    static final long FIRST_SOUND_MS = 8_000;

    /** One job, one voice: the first utterance locks Grace or the phone until the next run. */
    static final class Job {
        private static String locked;

        static synchronized void clear() {
            locked = null;
        }

        static synchronized String peek() {
            return locked;
        }

        static synchronized String lock(boolean graceOk) {
            if (locked != null) return locked;
            locked = graceOk ? GRACE : PHONE;
            return locked;
        }

        static synchronized void stayPhone() {
            locked = PHONE;
        }

        static synchronized boolean phone() {
            return PHONE.equals(locked);
        }
    }
    /** The model leaves memory after this long without use. */
    static final long IDLE_MS = 5 * 60_000L;
    /** After this many failures in a row, the phone's voice until Maya restarts. */
    static final int STRIKES = 3;
    private static final int MAX_WORDS_UNCUT = 10, MAX_CHARS = 200;

    private GraceRules() {
    }

    /**
     * The voice for replies. Nothing is stored until someone picks a voice (the old "phone" default was only the value
     * read for a missing setting), so a missing one is Grace and a stored "phone" was chosen.
     *
     * @param available whether this build carries Grace
     */
    static String engine(String stored, boolean available) {
        if (stored == null) return available ? GRACE : PHONE;
        return GRACE.equals(stored) && !available ? PHONE : stored;
    }

    /**
     * Whether Grace can read this: English only. Any letter of another alphabet, or a detected language other than
     * English (not trusted on one or two words), sends the whole reply to the phone's voice.
     *
     * @param detected the language code found for the text, or null when unsure
     */
    static boolean english(String text, String detected) {
        for (int i = 0; i < text.length(); ) {
            int c = text.codePointAt(i);
            i += Character.charCount(c);
            if (!Character.isLetter(c)) continue;
            Character.UnicodeScript s = Character.UnicodeScript.of(c);
            if (s != Character.UnicodeScript.LATIN && s != Character.UnicodeScript.COMMON
                    && s != Character.UnicodeScript.GREEK) return false; // (a µ or a π is still English)
        }
        if (detected == null || "en".equals(detected) || "und".equals(detected)) return true;
        return text.trim().split("\\s+").length < 3;
    }

    /** A stretch of the reply as it was written, spoken in one go. */
    static final class Chunk {
        final String text;
        /** Whether it begins a sentence. */
        final boolean first;

        Chunk(String text, boolean first) {
            this.text = text;
            this.first = first;
        }
    }

    private static final Pattern END = Pattern.compile("[.!?…]+[\"'”’)\\]]*(?=\\s)");
    private static final Pattern ABBREVIATION = Pattern.compile(
            "(?:^|\\s|\\()(?:Mr|Mrs|Ms|Dr|Prof|St|Sr|Jr|Smt|Shri|vs|e\\.g|i\\.e|Rs|approx|[A-Z])$");
    private static final Pattern CLAUSE = Pattern.compile("(?:[,;:]|\\s[—–-](?=\\s)|—)(?=\\s)");

    private static boolean sayable(String s) {
        for (int i = 0; i < s.length(); i++) if (Character.isLetterOrDigit(s.charAt(i))) return true;
        return false;
    }

    private static List<String> sentences(String text) {
        List<String> out = new ArrayList<>();
        for (String line : text.split("\\n+")) {
            Matcher m = END.matcher(line);
            int from = 0;
            while (m.find()) {
                if (line.charAt(m.start()) == '.' && ABBREVIATION.matcher(line.substring(from, m.start())).find())
                    continue;
                out.add(line.substring(from, m.end()).trim());
                from = m.end();
            }
            out.add(line.substring(from).trim());
        }
        out.removeIf(s -> !sayable(s));
        return out;
    }

    private static int words(String s) {
        String t = s.trim();
        return t.isEmpty() ? 0 : t.split("\\s+").length;
    }

    /** Where a long first sentence is cut so sound starts sooner: after a comma or clause, else not at all (0). */
    private static int earlyCut(String s) {
        if (words(s) <= MAX_WORDS_UNCUT) return 0;
        Matcher m = CLAUSE.matcher(s);
        while (m.find()) {
            if (words(s.substring(0, m.start())) >= 2 && words(s.substring(m.end())) >= 2) return m.end();
        }
        return 0;
    }

    /** The reply as the stretches to speak one after another: by sentence, a long first one cut at its first clause. */
    static List<Chunk> chunks(String text) {
        List<Chunk> out = new ArrayList<>();
        List<String> sentences = sentences(text);
        for (int i = 0; i < sentences.size(); i++) {
            String s = sentences.get(i);
            boolean first = true;
            int cut = i == 0 ? earlyCut(s) : 0;
            if (cut > 0) {
                out.add(new Chunk(s.substring(0, cut).trim(), true));
                s = s.substring(cut).trim();
                first = false;
            }
            while (s.length() > MAX_CHARS) { // one over-long sentence: cut at spaces
                int k = s.lastIndexOf(' ', MAX_CHARS);
                if (k <= 0) k = MAX_CHARS;
                out.add(new Chunk(s.substring(0, k).trim(), first));
                s = s.substring(k).trim();
                first = false;
            }
            out.add(new Chunk(s, first));
        }
        return out;
    }

    /** The reply from this stretch on, as it was written. */
    static String rest(List<Chunk> chunks, int from) {
        StringBuilder b = new StringBuilder();
        for (int i = Math.max(0, from); i < chunks.size(); i++) {
            if (b.length() > 0) b.append(chunks.get(i).first ? "\n" : " ");
            b.append(chunks.get(i).text);
        }
        return b.toString();
    }

    /** The silence in milliseconds after stretch k. */
    static int gapMs(List<Chunk> chunks, int k) {
        if (k + 1 >= chunks.size()) return 0;
        if (chunks.get(k + 1).first) return 150;
        String t = chunks.get(k).text;
        char last = t.isEmpty() ? ' ' : t.charAt(t.length() - 1);
        return ",;:—–-".indexOf(last) >= 0 ? 100 : 0;
    }

    /** Failures in a row; after {@link #STRIKES} Grace stays off until the process ends. */
    static final class Strikes {
        private int count;
        private volatile boolean off;

        synchronized void failed() {
            if (++count >= STRIKES) off = true;
        }

        synchronized void worked() {
            count = 0;
        }

        boolean off() {
            return off;
        }
    }

    /** The phone's voice has had text queued and been silent this long: its word on it is not coming. */
    static boolean lost(long quietMs) {
        return quietMs >= 10_000;
    }

    static boolean unloadDue(long now, long lastUsed, int readings) {
        return readings == 0 && now - lastUsed >= IDLE_MS;
    }
}

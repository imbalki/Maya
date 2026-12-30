package app.maya;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;
import android.speech.RecognizerIntent;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Hint words for Android's speech recogniser on Android 13+ (RecognizerIntent.EXTRA_BIASING_STRINGS): installed app
 * names, a short fixed list, and capitalised names already in this chat. Built once per listening start from memory,
 * never waiting for the microphone: installed app labels come from a static list filled on a background thread (first
 * use, then at most every 10 minutes), so a cold start uses the fixed words and chat names until that list is ready.
 * No numbers, mail addresses or contact names. The list itself is pure Java (JVM-tested in SpeechHintsTest).
 */
final class SpeechHints {
    private SpeechHints() {
    }

    static final String[] FIXED = {
            "Maya", "OpenCode", "OpenRouter", "Claude", "Gemini", "ChatGPT", "YouTube"
    };
    /** General shop names (Indian and global) and product brands for the recogniser. None of the owner's. */
    static final String[] SHOP = {
            "Amazon", "Flipkart", "Myntra", "Nykaa", "Zepto", "Blinkit", "Swiggy", "Zomato",
            "BigBasket", "Decathlon", "Meesho", "Ajio", "Croma", "Jiomart", "Reliance Digital",
            "Walmart", "eBay", "Target", "Costco", "Tesco",
            "Samsung", "Galaxy", "Apple", "iPhone", "MacBook", "AirPods", "OnePlus",
            "Xiaomi", "Redmi", "Pixel", "Sony", "Nike", "Adidas", "Puma", "boAt",
            "grocery", "supermarket", "pharmacy"
    };
    static final int MAX = 100;
    private static final long APP_NAMES_MS = 10 * 60_000L;
    private static final Object APPS_LOCK = new Object();
    private static final List<String> NO_APPS = java.util.Collections.emptyList();
    private static volatile List<String> appNames = NO_APPS;
    private static volatile long appNamesAt;
    private static volatile boolean refreshing;

    private static final Pattern EMAIL = Pattern.compile("[\\w.+-]+@[\\w.-]+\\.[\\p{L}]{2,}");
    private static final Pattern URL = Pattern.compile("(?i)https?://\\S+");
    private static final Pattern WORD = Pattern.compile("[\\p{L}]{2,32}");
    private static final Set<String> COMMON = new HashSet<>(Arrays.asList(
            "the", "this", "that", "these", "those", "please", "send", "open", "make", "create", "find", "tell",
            "show", "give", "take", "call", "text", "message", "whatsapp", "email", "mail", "write", "read",
            "check", "set", "add", "remove", "delete", "buy", "order", "pay", "book", "play", "search", "ask",
            "answer", "reply", "forward", "share", "download", "upload", "install", "update", "turn", "switch",
            "use", "using", "can", "could", "would", "should", "will", "what", "when", "where", "which", "who",
            "why", "how", "are", "was", "were", "has", "have", "had", "do", "does", "did", "not", "and", "but",
            "for", "from", "with", "about", "after", "before", "today", "tomorrow", "yesterday", "now", "later",
            "next", "last", "first", "second", "third", "new", "old", "good", "bad", "yes", "no", "okay", "ok",
            "hi", "hello", "hey", "thanks", "thank", "you", "your", "my", "we", "they", "he", "she", "it", "is",
            "in", "on", "at", "of", "to", "if", "so", "then", "also", "just", "only", "all", "some", "more", "most",
            "very", "well", "still", "done", "here", "there", "than", "or", "as", "by", "up", "down", "out", "off",
            "over", "under", "again", "one", "two", "three", "let", "lets", "like", "need", "want", "help"));
    /** Words before a name that usually mark a contact (never add the name after them as a hint). */
    private static final Set<String> TARGET = new HashSet<>(Arrays.asList(
            "to", "from", "with", "call", "text", "message", "email", "mail", "whatsapp", "ping", "tell", "ask",
            "contact", "reply", "forward", "send"));
    private static final Set<String> REJECT = new HashSet<>(Arrays.asList(
            "http", "https", "www", "com", "org", "net", "email", "gmail", "phone", "mobile"));

    /** Adds the hint list to a recogniser intent on Android 13+; otherwise returns it untouched. */
    static Intent withHints(Intent intent, Context c) {
        if (intent == null || c == null || Build.VERSION.SDK_INT < 33) return intent;
        try {
            refreshApps(c); // background only: a start uses the list already in memory, never waits for it
            ArrayList<String> hints = new ArrayList<>(build(appNames, chatTexts(c), MAX));
            if (!hints.isEmpty()) intent.putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, hints);
        } catch (RuntimeException ignored) { // (never let hints stop the microphone)
        }
        return intent;
    }

    /** Fills the installed-app list off the main thread: on first use and at most every 10 minutes. */
    private static void refreshApps(Context c) {
        long now = android.os.SystemClock.elapsedRealtime();
        if (refreshing || (appNamesAt != 0 && now - appNamesAt < APP_NAMES_MS)) return;
        synchronized (APPS_LOCK) {
            if (refreshing || (appNamesAt != 0 && now - appNamesAt < APP_NAMES_MS)) return;
            refreshing = true;
            appNamesAt = now;
        }
        final Context app = c.getApplicationContext() == null ? c : c.getApplicationContext();
        Thread t = new Thread(() -> {
            try {
                appNames = installedAppNames(app);
            } catch (Throwable ignored) { // (keep what was there)
            } finally {
                refreshing = false;
            }
        }, "maya-speech-hints");
        t.setDaemon(true);
        t.start();
    }

    /** The list once: fixed names, installed apps, then capitalised names from this chat; at most max. */
    static List<String> build(List<String> appLabels, List<String> chatTexts, int max) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        Set<String> seen = new HashSet<>();
        int cap = Math.max(0, Math.min(max, MAX));
        for (String f : FIXED) add(out, seen, f, cap, 40);
        if (chatTexts != null && out.size() < cap) {
            for (String text : chatTexts) {
                if (out.size() >= cap) break;
                addChat(out, seen, text, cap);
            }
        }
        for (String s : SHOP) add(out, seen, s, cap, 40);
        if (appLabels != null) {
            for (String a : appLabels) {
                if (out.size() >= cap) break;
                add(out, seen, clean(a, 40, false), cap, 40);
            }
        }
        return new ArrayList<>(out);
    }

    private static void addChat(LinkedHashSet<String> out, Set<String> seen, String text, int cap) {
        if (text == null || text.isEmpty()) return;
        String plain = URL.matcher(EMAIL.matcher(text).replaceAll(" ")).replaceAll(" ");
        Matcher m = WORD.matcher(plain);
        String prev = "";
        while (m.find() && out.size() < cap) {
            String w = m.group();
            String low = w.toLowerCase(Locale.ROOT);
            boolean skip = TARGET.contains(prev.toLowerCase(Locale.ROOT));
            prev = w;
            if (skip) continue;
            if (COMMON.contains(low) || REJECT.contains(low)) continue;
            if (!Character.isUpperCase(w.codePointAt(0))) continue;
            add(out, seen, clean(w, 32, false), cap, 32);
        }
    }

    private static void add(LinkedHashSet<String> out, Set<String> seen, String name, int cap, int maxLen) {
        if (out.size() >= cap || name == null || name.isEmpty()) return;
        if (name.length() > maxLen) return;
        String key = name.toLowerCase(Locale.ROOT);
        if (!seen.add(key)) return;
        out.add(name);
    }

    /**
     * A candidate name or none: letters and single spaces only, starts with a capital letter, no digits, no '@', dots
     * or punctuation (so no numbers, mail addresses, paths or links).
     */
    static String clean(String raw, int maxLen, boolean allowLowerStart) {
        if (raw == null) return "";
        String s = raw.trim().replaceAll("\\s+", " ");
        if (s.length() < 2 || s.length() > maxLen) return "";
        boolean first = true;
        int letters = 0, lower = 0;
        for (int i = 0; i < s.length(); ) {
            int cp = s.codePointAt(i);
            i += Character.charCount(cp);
            if (cp == ' ') {
                first = false;
                continue;
            }
            if (!Character.isLetter(cp)) return "";
            if (first) {
                if (!Character.isUpperCase(cp)) return "";
                first = false;
            } else if (Character.isUpperCase(cp)) {
                // internal capitals are fine (WhatsApp, OpenCode)
            }
            if (Character.isLowerCase(cp)) lower++;
            letters++;
        }
        if (letters < 2) return "";
        if (lower == 0) return ""; // all caps: acronyms and numbers-like shouting, not a name hint
        return s;
    }

    /** Installed launcher app names, quickly and in memory (no sorting, no disk). */
    static List<String> installedAppNames(Context c) {
        List<String> names = new ArrayList<>();
        try {
            PackageManager pm = c.getPackageManager();
            List<ResolveInfo> apps = pm.queryIntentActivities(
                    new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0);
            if (apps == null) return names;
            for (ResolveInfo ri : apps) {
                if (names.size() >= 80) break;
                if (ri == null) continue;
                CharSequence l = ri.loadLabel(pm);
                if (l != null) names.add(l.toString());
            }
        } catch (RuntimeException ignored) {
        }
        return names;
    }

    /** Recent words of this chat (in memory only), newest first. */
    static List<String> chatTexts(Context c) {
        List<String> out = new ArrayList<>();
        try {
            Sessions.Session s = CodexLive.session();
            if (s == null) {
                ChatHub hub = ChatHub.get(c);
                s = hub == null ? null : hub.sessions.current;
            }
            if (s == null) return out;
            if (s.title != null && !s.title.isEmpty()) out.add(s.title);
            int chars = 0;
            for (int i = s.messages.size() - 1; i >= 0 && out.size() < 60 && chars < 12000; i--) {
                Sessions.Msg m = s.messages.get(i);
                if (m == null || m.text == null || m.text.isEmpty()) continue;
                if (m.kind != Bubble.Kind.USER && m.kind != Bubble.Kind.MAYA && m.kind != Bubble.Kind.NOTE) continue;
                out.add(m.text);
                chars += m.text.length();
            }
        } catch (RuntimeException ignored) {
        }
        return out;
    }
}

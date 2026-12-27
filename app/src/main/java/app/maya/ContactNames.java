package app.maya;

import android.content.Context;
import android.os.SystemClock;
import android.provider.ContactsContract;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/**
 * The phone's contacts, for the texts and calls Maya makes itself: only names and numbers, off the main thread, within a
 * short limit. Nothing of them is written down, logged or sent to the AI.
 */
final class ContactNames {
    private ContactNames() {
    }

    private static final long ALL_MS = 5000L;
    private static final int ALL_ROWS = 20_000;
    private static final ExecutorService LOOKUP = Executors.newSingleThreadExecutor();
    private static final Object ASKED_LOCK = new Object();
    private static final int ASKED_MAX = 32;
    private static final long ASKED_ANON_MS = 10 * 60 * 1000L;
    private static final LinkedHashMap<String, Long> ASKED = new LinkedHashMap<String, Long>(ASKED_MAX, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Long> e) {
            return size() > ASKED_MAX;
        }
    };
    private static long askedAnonUntil;
    private static long askedNowOverride = -1L;
    /** One phone-book row: display name and its numbers as stored (never logged). */
    static final class Person {
        final String name;
        final List<String> numbers;

        Person(String name, List<String> numbers) {
            this.name = name;
            this.numbers = numbers == null ? Collections.<String>emptyList() : numbers;
        }
    }

    /** People from a contacts read, and whether that read finished. */
    static final class Read {
        final List<Person> people;
        final boolean complete;

        Read(List<Person> people, boolean complete) {
            this.people = people == null ? Collections.<Person>emptyList() : people;
            this.complete = complete;
        }

        static Read of(List<Person> people) {
            return new Read(people, true);
        }

        static Read incomplete(List<Person> people) {
            return new Read(people, false);
        }

        static Read failed() {
            return new Read(Collections.<Person>emptyList(), false);
        }
    }

    /** Title and contact numbers compared in full international form. */
    interface NumberNorm {
        String toE164(String raw, String region);
    }

    /** Already-international numbers only: no country and no '+' cannot resolve. */
    static final NumberNorm PLUS_ONLY = (raw, region) -> plusE164(raw);

    static String plusE164(String raw) {
        if (raw == null) return null;
        String t = raw.trim();
        if (!t.startsWith("+")) return null;
        String d = t.replaceAll("[^0-9]", "");
        if (d.length() < 8 || d.length() > 15) return null;
        return "+" + d;
    }

    /** PhoneNumberUtils.formatNumberToE164 with this region, else a leading '+'. */
    static NumberNorm e164(final String region) {
        return (raw, ignored) -> {
            if (raw == null) return null;
            String t = raw.trim();
            if (t.isEmpty()) return null;
            try {
                String formatted = android.telephony.PhoneNumberUtils.formatNumberToE164(t, region);
                if (formatted != null && !formatted.isEmpty()) return formatted;
            } catch (Throwable ignoredErr) {
            }
            return plusE164(t);
        };
    }

    static long askedNow() {
        return askedNowOverride >= 0 ? askedNowOverride : SystemClock.elapsedRealtime();
    }

    static void setAskedNowForTests(long nowMs) {
        askedNowOverride = nowMs;
    }

    private static String askedKey() {
        String run = McpServer.CALLER_RUN.get();
        if (run != null && !run.isEmpty()) return "r:" + run;
        String chat = McpServer.CALLER_CHAT.get();
        if (chat != null && !chat.isEmpty()) return "c:" + chat;
        return null;
    }

    /** Shared across tool threads: CALLER_RUN, else CALLER_CHAT, else one slot that lasts ten minutes. */
    static boolean askedThisTask() {
        synchronized (ASKED_LOCK) {
            pruneAsked();
            String k = askedKey();
            if (k != null) return ASKED.containsKey(k);
            return askedNow() < askedAnonUntil;
        }
    }

    static void markAskedThisTask() {
        synchronized (ASKED_LOCK) {
            pruneAsked();
            String k = askedKey();
            long now = askedNow();
            if (k != null) ASKED.put(k, now);
            else askedAnonUntil = now + ASKED_ANON_MS;
        }
    }

    private static void pruneAsked() {
        long now = askedNow();
        if (askedAnonUntil != 0 && now >= askedAnonUntil) askedAnonUntil = 0;
    }

    static void clearAskedForTests() {
        synchronized (ASKED_LOCK) {
            ASKED.clear();
            askedAnonUntil = 0;
            askedNowOverride = -1L;
        }
        McpServer.CALLER_RUN.remove();
        McpServer.CALLER_CHAT.remove();
    }

    /** The whole phone book, for a text or a call Maya makes itself. */
    static Read all(Context c) {
        Future<Read> f = LOOKUP.submit(() -> readPhone(c));
        try {
            return f.get(ALL_MS + 500, TimeUnit.MILLISECONDS);
        } catch (Exception e) {
            f.cancel(true);
            return Read.failed();
        }
    }

    private static Read readPhone(Context c) {
        Map<String, Person> byId = new LinkedHashMap<>();
        android.database.Cursor cur = null;
        long start = SystemClock.elapsedRealtime();
        boolean timedOut = false;
        boolean hitLimit = false;
        try {
            cur = c.getContentResolver().query(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    new String[]{
                            ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
                            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                            ContactsContract.CommonDataKinds.Phone.NUMBER,
                            ContactsContract.CommonDataKinds.Phone.NORMALIZED_NUMBER
                    },
                    null, null, null);
            if (cur == null) return Read.failed();
            int rows = 0;
            while (cur.moveToNext()) {
                if (SystemClock.elapsedRealtime() - start > ALL_MS) {
                    timedOut = true;
                    break;
                }
                if (rows >= ALL_ROWS) {
                    hitLimit = true;
                    break;
                }
                rows++;
                String id = cur.getString(0);
                String name = cur.getString(1);
                if (name == null || name.trim().isEmpty()) continue;
                String key = id == null || id.isEmpty() ? name + "#" + rows : id;
                String number = cur.getString(2);
                String norm = cur.getColumnCount() > 3 ? cur.getString(3) : null;
                Person p = byId.get(key);
                if (p == null) {
                    p = new Person(name, new ArrayList<String>());
                    byId.put(key, p);
                }
                if (norm != null && !norm.isEmpty()) p.numbers.add(norm);
                else if (number != null && !number.isEmpty()) p.numbers.add(number);
            }
        } catch (Exception e) {
            return Read.failed();
        } finally {
            if (cur != null) try {
                cur.close();
            } catch (Exception ignored) {
            }
        }
        List<Person> people = new ArrayList<>(byId.values());
        return (timedOut || hitLimit) ? Read.incomplete(people) : Read.of(people);
    }
}

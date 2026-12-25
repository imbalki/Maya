package app.maya;

import android.content.Context;
import android.content.pm.PackageManager;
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
 * Full names for SMS and WhatsApp cards (S2). Contacts stay on the phone: only display name and
 * numbers, off the main thread, a short limit, nothing written, nothing sent to the AI, a log or
 * saved state except the name shown on the card and in a saved Always/Never as today.
 */
final class ContactNames {
    private ContactNames() {
    }

    static final long LOOKUP_MS = 800L;
    private static final int MAX_ROWS = 2000;
    private static final ExecutorService LOOKUP = Executors.newSingleThreadExecutor();
    private static final ThreadLocal<String> ASKED_RUN = new ThreadLocal<>();

    enum Access { GRANTED, DENIED, NOT_ASKED }

    enum Kind { NAMED, SUGGESTION, UNKNOWN }

    /** One phone-book row: display name and its numbers as stored (never logged). */
    static final class Person {
        final String name;
        final List<String> numbers;

        Person(String name, List<String> numbers) {
            this.name = name;
            this.numbers = numbers == null ? Collections.<String>emptyList() : numbers;
        }
    }

    /** The few fields the card needs. Tests inject a list; the phone reads ContactsContract. */
    interface Book {
        List<Person> people();
    }

    static final class Verdict {
        final Kind kind;
        final String display;
        final String matchName;
        final boolean offerAlways;
        final boolean alwaysCounts;
        final boolean askContacts;

        Verdict(Kind kind, String display, String matchName, boolean offerAlways, boolean alwaysCounts,
                boolean askContacts) {
            this.kind = kind;
            this.display = display;
            this.matchName = matchName;
            this.offerAlways = offerAlways;
            this.alwaysCounts = alwaysCounts;
            this.askContacts = askContacts;
        }
    }

    /** Null when the name is not verified. A shortened name is never the person. */
    static String exactName(android.content.Context context, String displayedName) {
        if (displayedName == null || SendRules.vague(displayedName) || SendRules.cutShort(displayedName)) {
            return null;
        }
        if (context == null) return null;
        return displayedName;
    }

    static Access access(Context c) {
        if (c == null) return Access.NOT_ASKED;
        try {
            if (c.checkSelfPermission(android.Manifest.permission.READ_CONTACTS)
                    == PackageManager.PERMISSION_GRANTED) {
                return Access.GRANTED;
            }
        } catch (Exception ignored) {
            return Access.NOT_ASKED;
        }
        return Access.NOT_ASKED;
    }

    static boolean askedThisTask() {
        String run = McpServer.CALLER_RUN.get();
        String asked = ASKED_RUN.get();
        if (run == null || asked == null) return asked != null && run == null;
        return run.equals(asked);
    }

    static void markAskedThisTask() {
        String run = McpServer.CALLER_RUN.get();
        ASKED_RUN.set(run == null ? "" : run);
    }

    static void clearAskedForTests() {
        ASKED_RUN.remove();
    }

    static Book emptyBook() {
        return Collections::emptyList;
    }

    static Book listBook(final List<Person> people) {
        return () -> people == null ? Collections.<Person>emptyList() : people;
    }

    /** Phone book: DISPLAY_NAME and numbers only. The card waits a short limit; empty on timeout or failure. */
    static Book phoneBook(final Context c) {
        return () -> readPhone(c);
    }

    static List<Person> load(Context c, long timeoutMs) {
        if (c == null) return Collections.emptyList();
        return peopleTimed(() -> readPhone(c), timeoutMs);
    }

    private static List<Person> peopleTimed(Book book, long timeoutMs) {
        if (book == null) return Collections.emptyList();
        Future<List<Person>> f = LOOKUP.submit(() -> {
            List<Person> p = book.people();
            return p == null ? Collections.<Person>emptyList() : p;
        });
        try {
            List<Person> got = f.get(Math.max(1L, timeoutMs), TimeUnit.MILLISECONDS);
            return got == null ? Collections.<Person>emptyList() : got;
        } catch (Exception e) {
            f.cancel(true);
            return Collections.emptyList();
        }
    }

    private static List<Person> readPhone(Context c) {
        if (access(c) != Access.GRANTED) return Collections.emptyList();
        Map<String, Person> byId = new LinkedHashMap<>();
        android.database.Cursor cur = null;
        long start = SystemClock.elapsedRealtime();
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
            if (cur == null) return Collections.emptyList();
            int rows = 0;
            while (cur.moveToNext() && rows < MAX_ROWS) {
                if (SystemClock.elapsedRealtime() - start > LOOKUP_MS) break;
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
            return Collections.emptyList();
        } finally {
            if (cur != null) try {
                cur.close();
            } catch (Exception ignored) {
            }
        }
        return new ArrayList<>(byId.values());
    }

    /** Allow contacts on the card opens Android's question only from a physical tap. */
    static boolean tapOpensPermission(CardAnswer.Origin origin) {
        return origin == CardAnswer.Origin.TAP;
    }

    /**
     * Who the card is for. A clear whole name does not read contacts. A number or a cut name does,
     * only when permission is already granted. Partial names are never the person.
     */
    static Verdict decide(String title, Book book, Access access, boolean askedThisTask) {
        return decide(SendRules.TitlePick.shown(title), book, access, askedThisTask);
    }

    static Verdict decide(SendRules.TitlePick pick, Book book, Access access, boolean askedThisTask) {
        if (pick == null || pick.shown == null || pick.shown.trim().isEmpty()) {
            return unknown(null, false);
        }
        String t = pick.shown.trim();
        if (SendRules.groupish(t) || SendRules.groupish(SendRules.visiblePrefix(t))) {
            return unknown(t, false);
        }
        if (pick.completed != null && !pick.completed.trim().isEmpty()
                && !SendRules.groupish(pick.completed)) {
            String done = pick.completed.trim();
            List<Person> people = peopleOrEmpty(book, access);
            if (access == Access.GRANTED && namesakeCount(done, people) == 1) {
                return new Verdict(Kind.NAMED, done, done, true, true, false);
            }
            return new Verdict(Kind.SUGGESTION, done, done, false, false, false);
        }
        if (SendRules.vague(t) && !SendRules.cutShort(t) && SendRules.digits(t) == null) {
            return unknown(t, false);
        }
        boolean cut = SendRules.cutShort(t);
        String digits = SendRules.digits(t);
        boolean needsBook = cut || digits != null;
        if (!needsBook) {
            int namesakes = namesakeCount(t, peopleOrEmpty(book, access));
            boolean unique = namesakes <= 1;
            return new Verdict(Kind.NAMED, t, t, unique, unique, false);
        }
        if (access != Access.GRANTED) {
            return unknown(t, needsAsk(true, access, askedThisTask));
        }
        List<Person> people = peopleTimed(book, LOOKUP_MS);
        if (digits != null) {
            Person one = uniqueNumber(digits, people);
            if (one == null) return unknown(t, false);
            boolean uniqueName = namesakeCount(one.name, people) <= 1;
            return new Verdict(Kind.NAMED, one.name, one.name, uniqueName, uniqueName, false);
        }
        Person one = uniquePrefix(SendRules.visiblePrefix(t), people);
        if (one == null) return unknown(t, false);
        return new Verdict(Kind.SUGGESTION, one.name, one.name, false, false, false);
    }

    private static boolean needsAsk(boolean needsBook, Access access, boolean askedThisTask) {
        if (!needsBook || askedThisTask) return false;
        return access != Access.GRANTED;
    }

    private static List<Person> peopleOrEmpty(Book book, Access access) {
        if (access != Access.GRANTED || book == null) return Collections.emptyList();
        return peopleTimed(book, LOOKUP_MS);
    }

    private static Verdict unknown(String title, boolean ask) {
        return new Verdict(Kind.UNKNOWN, title, title, false, false, ask);
    }

    private static Person uniqueNumber(String digits, List<Person> people) {
        Person found = null;
        int n = 0;
        for (Person p : people) {
            if (p == null || p.numbers == null) continue;
            for (String num : p.numbers) {
                String d = SendRules.digits(num);
                if (d == null) {
                    String raw = num == null ? "" : num.replaceAll("[^0-9]", "");
                    d = raw.length() >= 7 && raw.length() <= 15 ? raw : null;
                }
                if (d != null && SendRules.sameNumber(digits, d)) {
                    n++;
                    found = p;
                    break;
                }
            }
        }
        return n == 1 ? found : null;
    }

    /**
     * Exactly one contact whose compared name starts with the visible part. The visible part is never
     * itself treated as the person when a longer name matches.
     */
    private static Person uniquePrefix(String visible, List<Person> people) {
        String prefix = SendRules.normName(visible);
        if (prefix.isEmpty() || prefix.length() < 2) return null;
        Person found = null;
        int n = 0;
        for (Person p : people) {
            if (p == null || p.name == null) continue;
            String name = SendRules.normName(p.name);
            if (name.isEmpty()) continue;
            if (name.equals(prefix) || name.startsWith(prefix)) {
                n++;
                found = p;
                if (n > 1) return null;
            }
        }
        return n == 1 ? found : null;
    }

    private static int namesakeCount(String name, List<Person> people) {
        String k = SendRules.normName(name);
        if (k.isEmpty()) return 0;
        int n = 0;
        for (Person p : people) {
            if (p != null && k.equals(SendRules.normName(p.name))) n++;
        }
        return n;
    }
}

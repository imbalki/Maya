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
    enum ContactsDialogState { CLOSED, WAITING, TIMED_OUT_OPEN }

    /** Tracks Android's contacts permission question independently of the waiting tool's timeout. */
    static final class ContactsDialogGuard {
        private ContactsDialogState state = ContactsDialogState.CLOSED;

        synchronized ContactsDialogState state() {
            return state;
        }

        synchronized boolean open() {
            return state != ContactsDialogState.CLOSED;
        }

        synchronized void start() {
            state = ContactsDialogState.WAITING;
        }

        synchronized void activityCreated() {
            if (state == ContactsDialogState.CLOSED) state = ContactsDialogState.WAITING;
        }

        synchronized void timeout() {
            if (state == ContactsDialogState.WAITING) state = ContactsDialogState.TIMED_OUT_OPEN;
        }

        synchronized void end() {
            state = ContactsDialogState.CLOSED;
        }
    }

    private static final ContactsDialogGuard CONTACTS_DIALOG = new ContactsDialogGuard();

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

    /** The few fields the card needs. Tests inject a list; the phone reads ContactsContract. */
    interface Book {
        List<Person> people();

        default boolean complete() {
            return true;
        }
    }

    static final class Verdict {
        final Kind kind;
        final String display;
        final String matchName;
        final boolean offerAlways;
        final boolean alwaysCounts;
        final boolean askContacts;
        final boolean fromPhoneBook;

        Verdict(Kind kind, String display, String matchName, boolean offerAlways, boolean alwaysCounts,
                boolean askContacts) {
            this(kind, display, matchName, offerAlways, alwaysCounts, askContacts, false);
        }

        Verdict(Kind kind, String display, String matchName, boolean offerAlways, boolean alwaysCounts,
                boolean askContacts, boolean fromPhoneBook) {
            this.kind = kind;
            this.display = display;
            this.matchName = matchName;
            this.offerAlways = offerAlways;
            this.alwaysCounts = alwaysCounts;
            this.askContacts = askContacts;
            this.fromPhoneBook = fromPhoneBook;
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

    /** SIM country, else network country, as a two-letter region for E164. */
    static String regionOf(Context c) {
        if (c == null) return null;
        try {
            android.telephony.TelephonyManager tm =
                    (android.telephony.TelephonyManager) c.getSystemService(Context.TELEPHONY_SERVICE);
            if (tm == null) return null;
            String sim = tm.getSimCountryIso();
            if (sim != null && sim.trim().length() >= 2) {
                return sim.trim().toUpperCase(java.util.Locale.US);
            }
            String net = tm.getNetworkCountryIso();
            if (net != null && net.trim().length() >= 2) {
                return net.trim().toUpperCase(java.util.Locale.US);
            }
        } catch (Exception ignored) {
        }
        return null;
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
        CONTACTS_DIALOG.end();
        McpServer.CALLER_RUN.remove();
        McpServer.CALLER_CHAT.remove();
    }

    static void contactsDialogOpen(boolean open) {
        if (open) CONTACTS_DIALOG.start();
        else CONTACTS_DIALOG.end();
    }

    static boolean contactsDialogOpen() {
        return CONTACTS_DIALOG.open();
    }

    static ContactsDialogState contactsDialogState() {
        return CONTACTS_DIALOG.state();
    }

    static void contactsDialogStarted() {
        CONTACTS_DIALOG.start();
    }

    static void contactsDialogCreated() {
        CONTACTS_DIALOG.activityCreated();
    }

    static void contactsDialogTimedOut() {
        CONTACTS_DIALOG.timeout();
    }

    static void contactsDialogEnded() {
        CONTACTS_DIALOG.end();
    }

    /**
     * Runs a contacts-permission launch/wait cycle: a launch failure clears the flag, while a
     * timeout or interruption keeps the guard in TIMED_OUT_OPEN until the dialog actually ends.
     */
    static Object runContactsWait(Runnable launch, java.util.concurrent.CompletableFuture<Object> future,
                                  long timeout, TimeUnit unit) throws InterruptedException {
        CONTACTS_DIALOG.start();
        boolean started = false;
        boolean gotResult = false;
        try {
            launch.run();
            started = true;
            Object result = future.get(timeout, unit);
            gotResult = true;
            return result;
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException e) {
            return null;
        } finally {
            if (!started) CONTACTS_DIALOG.end();
            else if (!gotResult) CONTACTS_DIALOG.timeout();
        }
    }

    /**
     * Android's contacts question ended without a result: the activity paused for the dialog and
     * resumed still waiting, so return at once instead of waiting out the timeout.
     */
    static boolean contactsDialogDismissedOnResume(boolean contactsJob, boolean leftForDialog, boolean alreadyDone) {
        return contactsJob && leftForDialog && !alreadyDone;
    }

    static Book emptyBook() {
        return Collections::emptyList;
    }

    static Book listBook(final List<Person> people) {
        return () -> people == null ? Collections.<Person>emptyList() : people;
    }

    static Book incompleteBook(final List<Person> people) {
        return new Book() {
            @Override
            public List<Person> people() {
                return people == null ? Collections.<Person>emptyList() : people;
            }

            @Override
            public boolean complete() {
                return false;
            }
        };
    }

    /** Phone book: DISPLAY_NAME and numbers only. The card waits a short limit. */
    static Book phoneBook(final Context c) {
        return new Book() {
            private Read last = Read.failed();

            @Override
            public List<Person> people() {
                last = readPhone(c, LOOKUP_MS, MAX_ROWS);
                return last.people;
            }

            @Override
            public boolean complete() {
                return last.complete;
            }
        };
    }

    static List<Person> load(Context c, long timeoutMs) {
        if (c == null) return Collections.emptyList();
        return peopleTimed(phoneBook(c), timeoutMs).people;
    }

    /** The whole phone book for a text or call Maya makes itself: a larger one may take longer than a card's look. */
    static Read all(Context c) {
        return peopleTimed(new Book() {
            private Read last = Read.failed();

            @Override
            public List<Person> people() {
                last = readPhone(c, ALL_MS, ALL_ROWS);
                return last.people;
            }

            @Override
            public boolean complete() {
                return last.complete;
            }
        }, ALL_MS + 500);
    }

    private static Read peopleTimed(Book book, long timeoutMs) {
        if (book == null) return Read.failed();
        Future<Read> f = LOOKUP.submit(() -> {
            List<Person> p = book.people();
            List<Person> list = p == null ? Collections.<Person>emptyList() : p;
            return new Read(list, book.complete());
        });
        try {
            Read got = f.get(Math.max(1L, timeoutMs), TimeUnit.MILLISECONDS);
            return got == null ? Read.failed() : got;
        } catch (Exception e) {
            f.cancel(true);
            return Read.failed();
        }
    }

    private static Read readPhone(Context c, long ms, int most) {
        if (access(c) != Access.GRANTED) return Read.failed();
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
                if (SystemClock.elapsedRealtime() - start > ms) {
                    timedOut = true;
                    break;
                }
                if (rows >= most) {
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

    /** Allow contacts on the card opens Android's question only from a physical tap. */
    static boolean tapOpensPermission(CardAnswer.Origin origin) {
        return origin == CardAnswer.Origin.TAP;
    }

    /**
     * Who the card is for. A clear whole name does not read contacts. A number or a cut name does,
     * only when permission is already granted. Partial names are never the person.
     */
    static Verdict decide(String title, Book book, Access access, boolean askedThisTask) {
        return decide(SendRules.TitlePick.shown(title), book, access, askedThisTask, PLUS_ONLY, null);
    }

    static Verdict decide(SendRules.TitlePick pick, Book book, Access access, boolean askedThisTask) {
        return decide(pick, book, access, askedThisTask, PLUS_ONLY, null);
    }

    static Verdict decide(String title, Book book, Access access, boolean askedThisTask,
                          NumberNorm numbers, String region) {
        return decide(SendRules.TitlePick.shown(title), book, access, askedThisTask, numbers, region);
    }

    static Verdict decide(SendRules.TitlePick pick, Book book, Access access, boolean askedThisTask,
                          NumberNorm numbers, String region) {
        if (pick == null || pick.shown == null || pick.shown.trim().isEmpty()) {
            return unknown(null, false);
        }
        String t = pick.shown.trim();
        if (SendRules.groupish(t) || SendRules.groupish(SendRules.visiblePrefix(t))) {
            return unknown(t, false);
        }
        Read read = access == Access.GRANTED && book != null ? peopleTimed(book, LOOKUP_MS) : null;
        boolean complete = read != null && read.complete;
        List<Person> people = read == null ? Collections.<Person>emptyList() : read.people;
        NumberNorm norm = numbers == null ? PLUS_ONLY : numbers;
        if (pick.completed != null && !pick.completed.trim().isEmpty()
                && !SendRules.groupish(pick.completed)) {
            String done = pick.completed.trim();
            return new Verdict(Kind.SUGGESTION, done, done, false, false, false);
        }
        if (SendRules.vague(t) && !SendRules.cutShort(t) && SendRules.digits(t) == null) {
            return unknown(t, false);
        }
        boolean cut = SendRules.cutShort(t);
        String e164 = norm.toE164(t, region);
        String digits = SendRules.digits(t);
        boolean needsBook = cut || digits != null;
        if (!needsBook) {
            if (access != Access.GRANTED) {
                return new Verdict(Kind.NAMED, t, t, true, true, false);
            }
            if (!complete) {
                return new Verdict(Kind.NAMED, t, t, false, false, false);
            }
            boolean unique = namesakeCount(t, people) <= 1;
            return new Verdict(Kind.NAMED, t, t, unique, unique, false);
        }
        if (access != Access.GRANTED) {
            return unknown(t, needsAsk(true, access, askedThisTask));
        }
        if (!complete) {
            return unknown(t, false);
        }
        if (e164 != null) {
            Person one = uniqueNumber(e164, people, norm, region);
            if (one == null) return unknown(t, false);
            boolean uniqueName = namesakeCount(one.name, people) <= 1;
            return new Verdict(Kind.NAMED, one.name, one.name, uniqueName, uniqueName, false, true);
        }
        if (cut) {
            Person one = uniquePrefix(SendRules.visiblePrefix(t), people);
            if (one == null) return unknown(t, false);
            return new Verdict(Kind.SUGGESTION, one.name, one.name, false, false, false, true);
        }
        return unknown(t, false);
    }

    private static boolean needsAsk(boolean needsBook, Access access, boolean askedThisTask) {
        if (!needsBook || askedThisTask) return false;
        return access != Access.GRANTED;
    }

    private static Verdict unknown(String title, boolean ask) {
        return new Verdict(Kind.UNKNOWN, title, title, false, false, ask);
    }

    private static Person uniqueNumber(String titleE164, List<Person> people, NumberNorm norm, String region) {
        if (titleE164 == null || titleE164.isEmpty()) return null;
        Person found = null;
        int n = 0;
        for (Person p : people) {
            if (p == null || p.numbers == null) continue;
            for (String num : p.numbers) {
                String e = norm.toE164(num, region);
                if (e == null) e = plusE164(num);
                if (e != null && titleE164.equals(e)) {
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

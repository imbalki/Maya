package app.maya;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * A new note already filled with a text, by Android's own "share a text" sent straight to a notes app on this phone:
 * the way to write in one whose page doesn't take typing. Only to the apps below, which keep it for the user.
 */
final class NewNote {
    /** The phone's own first. */
    static final List<String> APPS = Collections.unmodifiableList(Arrays.asList("com.samsung.android.app.notes", "com.coloros.note",
            "com.oplus.note", "com.google.android.keep"));

    /** Which app is meant, by its name or package, or just "notes"; null: none here. installed: package to name. */
    static String pick(String asked, Map<String, String> installed) {
        String q = asked == null ? "" : asked.trim().toLowerCase(Locale.ROOT);
        if (q.isEmpty()) return null;
        String known = KnownApps.pkg(q);
        if (known != null) return APPS.contains(known) && installed.containsKey(known) ? known : null;
        for (String p : APPS) {
            String name = installed.get(p);
            if (name != null && (p.equals(q) || name.trim().toLowerCase(Locale.ROOT).equals(q))) return p;
        }
        for (String p : APPS) {
            if (!installed.containsKey(p)) continue;
            if (q.equals("notes") || q.equals("note") || p.endsWith(".keep") && (q.equals("keep") || q.equals("google keep") || q.equals("keep notes"))) return p;
        }
        return null;
    }

    private static final java.util.regex.Pattern NEW = java.util.regex.Pattern.compile("(?i)\\bnew note\\b");

    /**
     * An app may take a shared text in two ways ("Add to new note", "Add to existing note"), and Android then asks which.
     * takers: the ways by their class, with their labels. The one that says "new note", or null: leave it to Android.
     */
    static String newOne(Map<String, String> takers) {
        String found = null;
        for (Map.Entry<String, String> t : takers.entrySet()) {
            if (t.getValue() == null || !NEW.matcher(t.getValue()).find()) continue;
            if (found != null) return null;
            found = t.getKey();
        }
        return found;
    }

    /** May Maya open this way in? It is open to other apps, and asks for no permission Maya lacks. */
    static boolean open(boolean exported, String permission, java.util.function.Predicate<String> granted) {
        return exported && (permission == null || permission.isEmpty() || granted.test(permission));
    }

    /** REQUESTED: Android took the request, which is no proof that the note shows. UNSURE: it was begun, and there is no word yet how it went. */
    enum Start { REQUESTED, REFUSED, TOO_LATE, UNSURE }

    /**
     * Runs start by way of post (on the main thread) and waits at most ms for how it went. What Android refuses ends
     * here, not Maya. After TOO_LATE it doesn't start any more.
     */
    static Start start(java.util.function.Consumer<Runnable> post, Runnable start, long ms) throws InterruptedException {
        return start(post, start, ms, () -> false);
    }

    /** As above. gone (asked on this thread): nobody waits any more, so what hasn't begun doesn't begin; nor after an interrupt. */
    static Start start(java.util.function.Consumer<Runnable> post, Runnable start, long ms, java.util.function.BooleanSupplier gone)
            throws InterruptedException {
        java.util.concurrent.atomic.AtomicBoolean claimed = new java.util.concurrent.atomic.AtomicBoolean();
        java.util.concurrent.atomic.AtomicReference<Start> how = new java.util.concurrent.atomic.AtomicReference<>(Start.UNSURE);
        java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        post.accept(() -> {
            if (!claimed.compareAndSet(false, true)) return;
            try {
                start.run();
                how.set(Start.REQUESTED);
            } catch (RuntimeException e) { // ActivityNotFoundException, SecurityException, a text too long to hand over
                how.set(Start.REFUSED);
            } finally {
                done.countDown();
            }
        });
        long end = System.nanoTime() + ms * 1_000_000L;
        try {
            while (true) {
                long left = Math.max(0, (end - System.nanoTime()) / 1_000_000L);
                if (done.await(Math.min(left, 100), java.util.concurrent.TimeUnit.MILLISECONDS)) return how.get();
                if ((left == 0 || gone.getAsBoolean()) && claimed.compareAndSet(false, true)) return Start.TOO_LATE;
                if (left == 0) return how.get();
            }
        } catch (InterruptedException e) {
            claimed.set(true);
            throw e;
        }
    }

    private NewNote() {
    }
}

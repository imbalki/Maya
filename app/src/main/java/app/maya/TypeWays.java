package app.maya;

import java.util.List;

/**
 * Typing into an editor that doesn't take Android's own "set the text" command (a notes app that draws its pages
 * itself, say): the other ways one after the other, and after each a look at what the field holds. The next way is
 * tried only when it is sure that nothing was typed, so the words never end up there twice.
 */
final class TypeWays {
    /** ONCE: the field holds the words. NONE: nothing was typed. UNREAD: typed, but the field doesn't show its words. */
    enum Seen { ONCE, TWICE, OTHER, UNREAD, NONE, STOPPED }

    interface Field {
        /** What the field holds; null when it can't be told, which is also so for one that reads as empty: an editor that
         * hides its words reads the same as an empty one. */
        String read();

        /** The person pressed Stop or took over, or the field is no longer the one to type in. */
        boolean stopped();

        void pause() throws InterruptedException;
    }

    interface Way {
        /** Types the words, over what is there or (append) after it. held: what the field holds, null: not known.
         * False: nothing was typed. */
        boolean type(String text, String held, boolean append) throws InterruptedException;
    }

    static final class Result {
        final Seen seen;
        /** What the field holds now, or null. */
        final String now;

        Result(Seen seen, String now) {
            this.seen = seen;
            this.now = now;
        }
    }

    private static final int LOOKS = 6;

    static Result type(String text, boolean append, Field field, List<Way> ways) throws InterruptedException {
        String before = field.read();
        // (it was refused, yet it may be there all the same)
        if (!append && before != null && same(before, text)) return new Result(Seen.ONCE, before);
        for (Way way : ways) {
            if (field.stopped()) return new Result(Seen.STOPPED, null);
            String held = field.read();
            if (held == null ? before != null : before == null || !same(held, before)) return new Result(Seen.OTHER, held);
            if (!way.type(text, held, append)) continue;
            Result r = null;
            for (int i = 0; i < LOOKS; i++) {
                field.pause();
                String now = field.read();
                r = new Result(judge(before, text, append, now), now);
                if (r.seen == Seen.ONCE || r.seen == Seen.TWICE) return r;
            }
            // (a slow editor may still add it: only words typed over the old ones can safely be typed again)
            if (r.seen != Seen.NONE || append) return r;
        }
        return new Result(Seen.NONE, before);
    }

    /** before, now: what the field held and holds; null: not known. */
    static Seen judge(String before, String text, boolean append, String now) {
        if (now == null || flat(now).isEmpty()) return before == null ? Seen.UNREAD : Seen.OTHER;
        if (!append || before != null) {
            String wanted = append ? before + text : text;
            if (same(now, wanted)) return Seen.ONCE;
            if (before != null && same(now, before)) return Seen.NONE;
            int more = count(now, text) - (append ? count(before, text) : 0);
            return more > 1 ? Seen.TWICE : Seen.OTHER;
        }
        int n = count(now, text);
        return n == 1 ? Seen.ONCE : n > 1 ? Seen.TWICE : Seen.OTHER;
    }

    static boolean same(String a, String b) {
        return flat(a).equals(flat(b));
    }

    private static String flat(String s) {
        return s == null ? "" : s.replaceAll("\\s+", " ").trim();
    }

    private static int count(String in, String what) {
        String a = flat(in), b = flat(what);
        if (b.isEmpty()) return 0;
        int n = 0;
        for (int i = a.indexOf(b); i >= 0; i = a.indexOf(b, i + b.length())) n++;
        return n;
    }

    private TypeWays() {
    }
}

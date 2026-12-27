package app.maya;

/**
 * Typing through the line a keyboard types through, for an editor that refuses Android's "set the text". Words go in
 * once, only where it is sure what the field holds and where they will land; else nothing is typed.
 */
final class LineTyping {
    /** DONE: the field holds exactly the words asked for. NOTHING: nothing was typed (or it was taken out again).
     * SECRET: it is a box for a password or a code. UNSURE: typed, but what is there now isn't what was asked. */
    enum End { DONE, NOTHING, SECRET, UNSURE }

    /** What an editor holds, and what is selected in it (start = end: the cursor). */
    static final class Held {
        final String text;
        final int from, to;

        Held(String text, int from, int to) {
            this.text = text;
            this.from = Math.min(from, to);
            this.to = Math.max(from, to);
        }

        boolean at(String text, int from, int to) {
            return this.text.equals(text) && this.from == from && this.to == to;
        }
    }

    interface Line {
        /** The whole field and its selection; null when the line can't tell. */
        Held read();

        void select(int from, int to);

        /** Puts the words over the selection, or at the cursor. */
        void put(String words);
    }

    interface Field {
        /** What the field on the screen shows ("" for none): what every check before a send goes by. */
        String shows();

        /** The line leads to this field, which still has the cursor, and nobody pressed Stop. */
        boolean same();

        boolean secret();

        void pause() throws InterruptedException;
    }

    private static final int LOOKS = 8;

    static End type(String words, boolean append, Line line, Field field) throws InterruptedException {
        if (field.secret()) return End.SECRET;
        Held old = held(line, field);
        if (old == null) return End.NOTHING;
        String wanted = append ? old.text + words : words;
        if (old.text.equals(wanted)) return End.DONE;
        int to = old.text.length(), from = append ? to : 0;
        if (!old.at(old.text, from, to)) {
            line.select(from, to);
            field.pause();
        }
        Held ready = held(line, field);
        if (ready == null || !ready.at(old.text, from, to)) return End.NOTHING;
        if (field.secret()) return End.SECRET;
        line.put(words);
        Held now = null;
        for (int i = 0; i < LOOKS; i++) {
            field.pause();
            now = line.read();
            // (an app may open a new line once words came in: the screen alone tells it then)
            if ((now == null || now.text.equals(wanted)) && field.shows().equals(wanted)) return End.DONE;
        }
        // the line has the words but the screen doesn't show them: Maya's checks before a send wouldn't see them either
        if (to == 0 && now != null && now.text.equals(wanted) && field.shows().isEmpty() && field.same()) {
            line.select(0, wanted.length());
            field.pause();
            Held all = line.read();
            if (all != null && all.at(wanted, 0, wanted.length()) && field.same()) {
                line.put("");
                field.pause();
                Held gone = line.read();
                if (gone != null && gone.text.isEmpty()) return End.NOTHING;
            }
        }
        return End.UNSURE;
    }

    /** What the field holds, when the line and the screen agree on every sign of it; else null. */
    private static Held held(Line line, Field field) {
        if (!field.same()) return null;
        Held h = line.read();
        return h != null && h.from >= 0 && h.to <= h.text.length() && h.text.equals(field.shows()) && field.same() ? h : null;
    }

    private LineTyping() {
    }
}

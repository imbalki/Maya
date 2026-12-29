package app.maya;

/**
 * A tapped microphone outside the composer (the bubble's menu): it goes on through the recogniser's own pauses, as
 * the manual mic does, until a tap or {@link MicRules#quietTooLong}. Main thread. Plain Java.
 */
final class KeepHearing implements Voice.Listener {
    interface Port {
        /** Starts one run; an error message, or null when started. */
        String listen(Voice.Listener l);

        /** Ends the run now with what it heard. */
        void finish();

        boolean interrupted();

        long now();

        void later(Runnable r, long ms);
    }

    /** The one listening now: a finish asked anywhere (a tap, Settings' pause) ends it, not just its run. */
    static KeepHearing current;

    private final Port port;
    private final Voice.Listener to;
    private final String nothingHeard;
    private final MicRules.Retries retries = new MicRules.Retries();
    private final EndOfSpeech ears;
    private String heard = "", partial = "";
    private long runAt, heardAt;
    private boolean finishing;

    KeepHearing(Port port, Voice.Listener to, String nothingHeard) {
        this.port = port;
        this.to = to;
        this.nothingHeard = nothingHeard;
        ears = new EndOfSpeech(0, port.now());
    }

    /** Null when listening, else why not. */
    String start() {
        runAt = heardAt = port.now();
        current = this;
        String err = port.listen(this);
        if (err != null) end();
        else port.later(this::tick, 500);
        return err;
    }

    void finishAsked() {
        finishing = true;
    }

    private void tick() {
        if (current != this || finishing) return;
        if (MicRules.quietTooLong(!heard.isEmpty() || !partial.isEmpty(), heardAt, port.now())) {
            finishing = true;
            port.finish();
            return;
        }
        port.later(this::tick, 500);
    }

    private void again() {
        partial = "";
        runAt = port.now();
        String err = port.listen(this);
        if (err != null) {
            end();
            to.onEnd(err);
        }
    }

    private void end() {
        if (current == this) current = null;
    }

    @Override
    public void onPartial(String text) {
        String t = text == null ? "" : text;
        if (!t.equals(partial) && !t.trim().isEmpty()) heardAt = port.now();
        partial = t;
        to.onPartial(MicRules.join(heard, t));
    }

    @Override
    public void onFinal(String text) {
        String all = MicRules.join(heard, text);
        if (!finishing && !port.interrupted()) {
            heard = all;
            retries.reset();
            again();
            return;
        }
        end();
        to.onFinal(all);
    }

    @Override
    public void onEnd(String message) {
        boolean silent = nothingHeard.equals(message);
        if (message != null && !finishing && !port.interrupted() && retries.again(silent, port.now() - runAt)) {
            again();
            return;
        }
        end();
        if (!heard.isEmpty() && silent) to.onFinal(heard); // (the last run heard nothing: what came before stands)
        else to.onEnd(message);
    }

    @Override
    public void onLevel(float level) {
        if (ears.hears(level, port.now())) heardAt = port.now();
        to.onLevel(level);
    }

    @Override
    public void onStatus(String status) {
        to.onStatus(status);
    }
}

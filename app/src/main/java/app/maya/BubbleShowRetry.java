package app.maya;

import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Retries adding Maya's accessibility overlay windows after {@code WindowManager.BadTokenException}
 * (for example at cold start when Android replaces an accessibility connection), backing off across
 * {@link #DELAYS_MS} while the same service instance stays connected. Pure Java for JVM unit tests.
 */
final class BubbleShowRetry {
    static final long[] DELAYS_MS = {1_000L, 2_000L, 4_000L};

    private final long[] delaysMs;
    private final BooleanSupplier stillConnected;
    private final BooleanSupplier attemptShow;
    private final BiConsumer<Runnable, Long> postDelayed;
    private final Consumer<Runnable> removeCallbacks;
    private int nextRetry;
    private boolean done;
    private Runnable pending;

    BubbleShowRetry(long[] delaysMs,
                    BooleanSupplier stillConnected,
                    BooleanSupplier attemptShow,
                    BiConsumer<Runnable, Long> postDelayed,
                    Consumer<Runnable> removeCallbacks) {
        this.delaysMs = delaysMs.clone();
        this.stillConnected = stillConnected;
        this.attemptShow = attemptShow;
        this.postDelayed = postDelayed;
        this.removeCallbacks = removeCallbacks;
    }

    void start() {
        runAttempt();
    }

    void cancel() {
        done = true;
        if (pending != null) {
            removeCallbacks.accept(pending);
            pending = null;
        }
    }

    private void runAttempt() {
        pending = null;
        if (done || !stillConnected.getAsBoolean()) {
            done = true;
            return;
        }
        if (attemptShow.getAsBoolean()) {
            done = true;
            return;
        }
        if (done || !stillConnected.getAsBoolean() || nextRetry >= delaysMs.length) {
            done = true;
            return;
        }
        long delay = delaysMs[nextRetry++];
        pending = this::runAttempt;
        postDelayed.accept(pending, delay);
    }
}

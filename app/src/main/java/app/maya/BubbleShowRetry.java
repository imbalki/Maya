package app.maya;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Retries adding Maya's accessibility overlay windows after {@code WindowManager.BadTokenException}
 * (for example at cold start when Android replaces an accessibility connection), backing off across
 * {@link #DELAYS_MS} and then continuing every {@link #STEADY_DELAY_MS} while the same service instance
 * stays connected. Pure Java for JVM unit tests.
 */
final class BubbleShowRetry {
    static final long[] DELAYS_MS = {1_000L, 2_000L, 4_000L};
    static final long STEADY_DELAY_MS = 10_000L;

    private final long[] delaysMs;
    private final long steadyDelayMs;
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
        this(delaysMs, STEADY_DELAY_MS, stillConnected, attemptShow, postDelayed, removeCallbacks);
    }

    BubbleShowRetry(long[] delaysMs,
                    long steadyDelayMs,
                    BooleanSupplier stillConnected,
                    BooleanSupplier attemptShow,
                    BiConsumer<Runnable, Long> postDelayed,
                    Consumer<Runnable> removeCallbacks) {
        this.delaysMs = delaysMs.clone();
        this.steadyDelayMs = steadyDelayMs;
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
        if (done || !stillConnected.getAsBoolean()) {
            done = true;
            return;
        }
        long delay = nextRetry < delaysMs.length ? delaysMs[nextRetry++] : steadyDelayMs;
        if (delay <= 0L) {
            done = true;
            return;
        }
        pending = this::runAttempt;
        postDelayed.accept(pending, delay);
    }

    /**
     * Holds confirm/question cards asked while the overlay bubble is not yet shown (main thread only).
     * Cards never count as shown or approved while queued: they are delivered once the bubble appears,
     * or removed if cancelled/timed out before then.
     */
    static final class PendingCards<B> {
        private static final class Entry<B> {
            final Object key;
            final BooleanSupplier isOpen;
            final Consumer<B> deliver;

            Entry(Object key, BooleanSupplier isOpen, Consumer<B> deliver) {
                this.key = key;
                this.isOpen = isOpen;
                this.deliver = deliver;
            }
        }

        private final List<Entry<B>> entries = new ArrayList<>();

        void enqueue(Object key, BooleanSupplier isOpen, Consumer<B> deliver) {
            if (!isOpen.getAsBoolean()) return;
            entries.add(new Entry<>(key, isOpen, deliver));
        }

        void cancel(Object key) {
            for (int i = entries.size() - 1; i >= 0; i--) {
                if (entries.get(i).key == key) entries.remove(i);
            }
        }

        void deliverTo(B bubble) {
            if (bubble == null || entries.isEmpty()) return;
            List<Entry<B>> copy = new ArrayList<>(entries);
            entries.clear();
            for (Entry<B> e : copy) {
                if (e.isOpen.getAsBoolean()) e.deliver.accept(bubble);
            }
        }

        void clear() {
            entries.clear();
        }

        int size() {
            return entries.size();
        }
    }
}

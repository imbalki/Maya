package app.maya;

import java.util.ArrayDeque;
import java.util.Objects;
import java.util.function.Predicate;

/**
 * Pure-Java state and swap rules for waiting approval/question cards across multiple chats.
 *
 * <p>Only one card is active at a time in the UI; others wait in a FIFO queue. When the user opens a chat whose card
 * is waiting in the queue (or taps Answer on its row in Activity/Home/Tasks), that card swaps into the active slot
 * and the previously shown card returns to the front of the queue with all of its state intact (id, text, choices,
 * Change/own-answer draft, paused countdown remaining time, and already-announced flag). A swap never answers,
 * approves, cancels, or reads a card aloud twice, and a newly arriving card never steals the active slot from a card
 * the user is already looking at.
 */
final class CardQueue {
    private CardQueue() {
    }

    /** Per-card UI state preserved across swaps back into the queue and later restoration. */
    static final class SavedState {
        boolean changeOpen;
        String changeDraft;
        int changeSelection;
        boolean countdownStarted;
        long countdownLengthMs;
        long countdownRemainingMs;
        boolean announced;

        void saveChange(String draft, int selection) {
            changeOpen = true;
            changeDraft = draft == null ? "" : draft;
            changeSelection = Math.max(0, Math.min(selection < 0 ? changeDraft.length() : selection, changeDraft.length()));
        }

        void clearChange() {
            changeOpen = false;
            changeDraft = null;
            changeSelection = 0;
        }

        void saveCountdown(Bubble.Countdown cd, long nowMs) {
            if (cd != null && cd.active()) {
                countdownStarted = true;
                countdownLengthMs = cd.lengthMs();
                countdownRemainingMs = Math.max(1L, cd.remainingMs(nowMs));
            } else if (countdownStarted) {
                countdownRemainingMs = 0L;
            }
        }

        void markCountdownStopped() {
            countdownStarted = true;
            countdownRemainingMs = 0L;
        }

        boolean hasPausedCountdown() {
            return countdownStarted && countdownLengthMs > 0L && countdownRemainingMs > 0L;
        }
    }

    /** Outcome of asking to bring a matching card forward. */
    static final class Swap<T> {
        enum Kind { NONE, ALREADY_SHOWN, SWAPPED }

        final Kind kind;
        final T previous;
        final T current;

        private Swap(Kind kind, T previous, T current) {
            this.kind = kind;
            this.previous = previous;
            this.current = current;
        }

        static <T> Swap<T> none() {
            return new Swap<>(Kind.NONE, null, null);
        }

        static <T> Swap<T> alreadyShown(T current) {
            return new Swap<>(Kind.ALREADY_SHOWN, current, current);
        }

        static <T> Swap<T> swapped(T previous, T current) {
            return new Swap<>(Kind.SWAPPED, previous, current);
        }
    }

    /**
     * Brings the first queued card matching {@code match} forward, returning the previously shown card to the front of
     * {@code queued}. If {@code shown} already matches, returns {@link Swap.Kind#ALREADY_SHOWN} so callers still select
     * its chat and display it (fixing Answer opening the bubble's last chat instead of the card's chat).
     */
    static <T> Swap<T> swapTo(T shown, ArrayDeque<T> queued, Predicate<T> match, boolean canSwap) {
        if (shown == null || match == null || !canSwap) return Swap.none();
        if (match.test(shown)) return Swap.alreadyShown(shown);
        if (queued == null || queued.isEmpty()) return Swap.none();
        T next = null;
        for (T c : queued) {
            if (c != null && match.test(c)) {
                next = c;
                break;
            }
        }
        if (next == null) return Swap.none();
        queued.remove(next);
        queued.addFirst(shown);
        return Swap.swapped(shown, next);
    }

    /** Marks a card as announced the first time it is shown so a swap never reads the same card aloud twice. */
    static boolean shouldAnnounce(SavedState saved) {
        if (saved == null) return true;
        if (saved.announced) return false;
        saved.announced = true;
        return true;
    }

    /** Matches a card by chat id (nullable for outside-session cards) and exact text. */
    static boolean matchesChatAndText(String targetChat, String targetText, String cardChat, String cardText) {
        return Objects.equals(targetChat, cardChat) && Objects.equals(targetText, cardText);
    }
}

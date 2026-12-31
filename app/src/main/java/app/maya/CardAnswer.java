package app.maya;

import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** A card answer and the route it came from. Pure Java so the safety checks can be tested without Android. */
final class CardAnswer {
    static final long TAP_GUARD_MS = 350L;
    static final String URI_SCHEME = "maya-card";
    static final String URI_AUTHORITY = "card";
    static final String SLOT_APPROVE = "approve";
    static final String SLOT_DENY = "deny";

    private static final String URI_PREFIX = URI_SCHEME + "://" + URI_AUTHORITY + "/";

    private CardAnswer() {
    }

    /** Only TAP is a physical tap on Maya's own card. Everything else is ineligible to save an Always. */
    enum Origin { TAP, SPOKEN, NOTIFICATION, TYPED, REMOTE, AUTOMATIC, UNKNOWN }

    /** What the user answered, and how that answer reached Maya. */
    static final class Answer {
        final boolean approved;
        final String text;
        final Origin origin;

        Answer(boolean approved, String text, Origin origin) {
            this.approved = approved;
            this.text = text;
            this.origin = origin == null ? Origin.UNKNOWN : origin;
        }
    }

    /** A fresh identity for one showing of a card; notification actions must never reuse another card's identity. */
    static String newCardId() {
        return UUID.randomUUID().toString();
    }

    /** Slot label for a question option's notification action. */
    static String optionSlot(int index) {
        return "opt_" + index;
    }

    /**
     * A PendingIntent data URI tying an action to one specific card and button slot. Because Android's
     * Intent.filterEquals ignores extras, putting the card ID in the URI keeps one card's PendingIntent distinct from
     * another's even when they share the same chat and slot index.
     */
    static String actionUri(String cardId, String slot) {
        if (cardId == null || cardId.isEmpty() || slot == null || slot.isEmpty()) return null;
        return URI_PREFIX + enc(cardId) + "/" + enc(slot);
    }

    /** Deterministic request code for a card/slot pair, used alongside {@link #actionUri}. */
    static int actionRequestCode(String cardId, String slot) {
        return (String.valueOf(cardId) + "\u0000" + String.valueOf(slot)).hashCode();
    }

    /** Reads the card ID back out of an action URI built by {@link #actionUri}, or null if invalid. */
    static String cardIdFromUri(String uri) {
        if (uri == null || !uri.startsWith(URI_PREFIX)) return null;
        String rest = uri.substring(URI_PREFIX.length());
        int slash = rest.indexOf('/');
        if (slash <= 0 || slash == rest.length() - 1 || rest.indexOf('/', slash + 1) >= 0) return null;
        if (rest.indexOf('?') >= 0 || rest.indexOf('#') >= 0) return null;
        String id = dec(rest.substring(0, slash));
        return id == null || id.isEmpty() ? null : id;
    }

    /**
     * Resolves a notification action's card ID from its URI identity and optional extra. Fails closed if the URI
     * identity is missing or disagrees with the extra.
     */
    static String resolvedCardId(String uriCardId, String extraCardId) {
        if (uriCardId == null || uriCardId.isEmpty()) return null;
        if (extraCardId != null && !uriCardId.equals(extraCardId)) return null;
        return uriCardId;
    }

    /** A delayed view, notification or watch action answers only the card that is showing now. */
    static boolean currentCard(String shownId, String answeredId) {
        return shownId != null && shownId.equals(answeredId);
    }

    /**
     * A paired browser must send back the exact card ID (and matching text) of the card showing now, so an old browser
     * tab showing a previous card with the same text cannot answer its replacement.
     */
    static boolean matchesWebAnswer(String shownId, String sentId, String shownText, String sentText) {
        return shownId != null && !shownId.isEmpty()
                && shownId.equals(sentId)
                && shownText != null && shownText.equals(sentText);
    }

    /** Ignore the second half of a double tap after a new card replaces the one that was tapped. */
    static boolean tapAllowed(long shownAt, long now) {
        return now >= shownAt && now - shownAt >= TAP_GUARD_MS;
    }

    /** The complete check used by Bubble before it consumes an answer. */
    static boolean accepts(String shownId, String answeredId, Origin origin, long shownAt, long now) {
        return currentCard(shownId, answeredId) && (origin != Origin.TAP || tapAllowed(shownAt, now));
    }

    /** Draft typed into a card's Change or Type my own answer box across a rotation, tied to that card's ID only. */
    static final class Draft {
        final String cardId;
        final String text;
        final int selection;

        Draft(String cardId, String text, int selection) {
            this.cardId = cardId;
            this.text = text == null ? "" : text;
            this.selection = Math.max(0, Math.min(selection < 0 ? this.text.length() : selection, this.text.length()));
        }

        boolean matches(String activeCardId) {
            return cardId != null && !cardId.isEmpty() && cardId.equals(activeCardId);
        }
    }

    /** Single-shot open/answered/closed state for a card so a late tap can never resolve a timed-out card. */
    static final class Gate {
        private final java.util.concurrent.atomic.AtomicBoolean settled = new java.util.concurrent.atomic.AtomicBoolean();

        boolean tryAnswer() { return settled.compareAndSet(false, true); }
        boolean tryClose() { return settled.compareAndSet(false, true); }
        boolean isOpen() { return !settled.get(); }
    }

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s, StandardCharsets.UTF_8.name());
        } catch (Exception e) {
            return "";
        }
    }

    private static String dec(String s) {
        try {
            return URLDecoder.decode(s, StandardCharsets.UTF_8.name());
        } catch (Exception e) {
            return null;
        }
    }
}

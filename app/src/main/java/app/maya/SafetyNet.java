package app.maya;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * The old Buddy checks that still run after Maya's own rules call a step ordinary: the person's
 * always-ask list, Guard.floor (permission / installer / a Settings switch), and built-in risky
 * words. The Smart-mode reviewer and Buddy's longer Hard questions stay out. Tools calls this
 * from tap (element and coordinates), Enter, swipe/scroll (and so do_steps and saved routines).
 * Browser click already used the same ask-list and risky-word test; browser Enter does too.
 * phone_shell always has a command card. Tests run the same methods.
 */
final class SafetyNet {
    private SafetyNet() {
    }

    private static final Pattern DECISION_APP = Pattern.compile("(?i)(permission|installer)");
    private static final Pattern SETTINGS_APP = Pattern.compile("(?i)(settings|security)");

    /** Permission dialogs and installers: every tap is a decision (Allow, Install). */
    static boolean decisionApp(String pkg) {
        return pkg != null && DECISION_APP.matcher(pkg).find();
    }

    /** Settings and security apps: a switch or a row that holds one asks. */
    static boolean settingsApp(String pkg) {
        return pkg != null && SETTINGS_APP.matcher(pkg).find();
    }

    /**
     * Floor from facts the phone walk already has. A permission or installer package always asks.
     * In Settings, a switch or a clickable row that holds one asks; a heading or a plain list row
     * does not.
     */
    static boolean floor(String pkg, boolean checkable, boolean clickableRowHasSwitch, boolean reachedList) {
        if (pkg == null || pkg.trim().isEmpty()) return false;
        if (decisionApp(pkg)) return true;
        if (!settingsApp(pkg)) return false;
        if (reachedList) return false;
        return checkable || clickableRowHasSwitch;
    }

    /**
     * After Maya called the step ordinary (OTHER or NAV): still ask when the person listed the
     * button, the floor hits, or a built-in risky word hits. An already-approved card is not asked
     * twice.
     */
    static boolean stillAsk(boolean alreadyApproved, boolean userAsks, boolean floorTarget, boolean floorHit,
                            boolean builtin, boolean riskyTarget, boolean riskyHit) {
        if (alreadyApproved) return false;
        return userAsks || floorTarget || floorHit || (builtin && (riskyTarget || riskyHit));
    }

    /**
     * A chat's run rule may cover an ordinary send. It must not skip a card for a delete, a public
     * post, a payment, an unseen surface, a command, a permission, an install, a Settings switch,
     * or a button on the person's always-ask list.
     * S8 must bind an approval to the exact action, app, receiver and text.
     */
    static boolean ruleMaySkip(MayaCards.Action action, boolean userAsks, boolean floor) {
        if (userAsks || floor) return false;
        if (action == MayaCards.Action.DELETE || action == MayaCards.Action.PUBLIC_POST
                || action == MayaCards.Action.PAYMENT || action == MayaCards.Action.UNSEEN
                || action == MayaCards.Action.COMMAND) {
            return false;
        }
        return true;
    }

    /**
     * A stored confirm never covers a later tap, send, reply or link. S8 must bind an approval to
     * the exact action, app, receiver and text.
     */
    static boolean spendStoredApproval() {
        return false;
    }

    /** Ordinary web click: ask list or built-in risky words, unless the person allow-listed it. */
    static boolean browserOrdinaryAsk(boolean allowListed, boolean askListed, boolean builtin, boolean risky) {
        if (allowListed) return false;
        return stillAsk(false, askListed, false, false, builtin, risky, false);
    }

    static boolean mayaApp(String pkg) {
        if (pkg == null) return false;
        String p = pkg.trim().toLowerCase(Locale.ROOT);
        return p.equals("app.maya") || p.startsWith("app.maya.");
    }

    /**
     * A message to a person asks. Search boxes and Maya's own app are not messages.
     * SMS, WhatsApp and mail keep the contact card (Always). Every other app's Send,
     * or Enter that sends, beside typed text uses a one-shot card (text and receiver,
     * no Always), whether or not the app is on Buddy's chat list.
     */
    enum ChatAsk { NONE, CONTACT, ONCE }

    static boolean contactChannel(SendRules.Channel ch) {
        return ch == SendRules.Channel.SMS || ch == SendRules.Channel.WHATSAPP || ch == SendRules.Channel.MAIL;
    }

    /** Always is only for the contact card, never for a one-shot chat card. */
    static boolean allowsAlways(ChatAsk ask) {
        return ask == ChatAsk.CONTACT;
    }

    /**
     * @param mayaApp Maya itself (never a message to a person)
     * @param search a search box (Enter searches; Send beside search is not a message)
     * @param contactChannel SMS, WhatsApp or mail
     * @param mail mail specifically: Enter adds a line, it does not send
     * @param sendLike the control is Send (label, Enter, or a send id)
     * @param enter IME Enter
     * @param besideFilled Send sits beside a filled message box
     * @param typedComposer a named or inferred message box holds typed text
     */
    static ChatAsk chatAsk(boolean mayaApp, boolean search, boolean contactChannel, boolean mail,
                           boolean sendLike, boolean enter, boolean besideFilled, boolean typedComposer) {
        if (mayaApp || search) return ChatAsk.NONE;
        boolean sending;
        if (enter) {
            if (mail) return ChatAsk.NONE;
            if (contactChannel) sending = true;
            else sending = typedComposer;
        } else {
            sending = sendLike && (besideFilled || typedComposer);
        }
        if (!sending) return ChatAsk.NONE;
        return contactChannel ? ChatAsk.CONTACT : ChatAsk.ONCE;
    }
}

package app.maya;

/**
 * Contact-card wording and saved Never/Always checks (S2). Phone-book-only names stay on the
 * card and in the saved rule; tool results and the step record say "this contact".
 */
final class ContactCard {
    private ContactCard() {
    }

    static final String THIS_CONTACT = "this contact";

    static final String PERMISSION_TOUCH =
            "BLOCKED by Maya: Maya must not press Android's contacts permission. The person taps Allow on the phone.";

    static final String SCREEN_CHANGED =
            "Not sent: the chat or the draft changed while Maya was asking for contacts, so this send would go "
                    + "somewhere else. Call read_screen and do the step again (Maya asks again if it needs to).";

    static String logName(String name, boolean fromPhoneBook) {
        if (fromPhoneBook) return THIS_CONTACT;
        if (name == null || name.trim().isEmpty()) return THIS_CONTACT;
        return name.trim();
    }

    static String blockedNever(String what, String name, boolean fromPhoneBook) {
        return "BLOCKED by Maya: the user said never to send a " + what + " to " + logName(name, fromPhoneBook)
                + " (Settings keeps that answer). Nothing was sent. Don't try another way; tell the user.";
    }

    static String blockedNotConfirmed(String what, String name, boolean fromPhoneBook) {
        return "BLOCKED by Maya: the user did not confirm this " + what + " to " + logName(name, fromPhoneBook)
                + ". Nothing was sent. Don't retry it; ask the user what they want.";
    }

    static String blockedNotApproved(String what, String name, boolean fromPhoneBook, boolean vague) {
        if (vague) {
            return "BLOCKED by Maya: the user did not approve this " + what
                    + ". Nothing was sent. Don't retry it; ask the user what they want.";
        }
        return "BLOCKED by Maya: the user did not approve this " + what + " to " + logName(name, fromPhoneBook)
                + ". Nothing was sent. Don't retry it; ask the user what they want.";
    }

    /** The person said no (Don't, or skipped) on a mail card. */
    static String mailSaidNo() {
        return "BLOCKED by Maya: the user said no to this email. Maya did not send it. Stop; don't send this email "
                + "again unless the user writes something new.";
    }

    /** Another Send of the same mail after the person already said no in this task. */
    static String mailAlreadyRefused() {
        return "BLOCKED by Maya: the user already said no to this email in this task. Nothing was sent. Stop; don't "
                + "send it again unless the user writes something new.";
    }

    /** To, Subject and Message lines for a mail card; an unreadable recipient is said plainly. */
    static String mailDetails(SendRules.MailDraft mail) {
        if (mail == null) return "";
        String to = mail.recipientUnreadable ? "Maya can't read the recipient." : mail.recipientText();
        String subject = mail.subject.isEmpty() ? "(empty)" : mail.subject;
        String body = mail.body.isEmpty() ? "(empty)" : mail.body;
        return "To: " + to + "\nSubject: " + subject + "\nMessage: " + body;
    }

    /**
     * A saved Never under the title as shown or under the resolved/suggested name refuses.
     * Old keys stay as they are.
     */
    static boolean neverRefuses(SendRules.Store rules, SendRules.Channel ch, String shown, String resolved) {
        if (rules == null || ch == null) return false;
        if (shown != null && !shown.trim().isEmpty() && rules.neverApplies(ch, shown)) return true;
        if (resolved != null && !resolved.trim().isEmpty() && !resolved.equals(shown)
                && rules.neverApplies(ch, resolved)) return true;
        return false;
    }

    static String neverName(SendRules.Store rules, SendRules.Channel ch, String shown, String resolved) {
        if (rules != null && shown != null && rules.neverApplies(ch, shown)) return shown;
        return resolved;
    }

    static boolean neverNameFromBook(SendRules.Store rules, SendRules.Channel ch, String shown, String resolved,
                                     boolean fromPhoneBook) {
        if (rules != null && shown != null && rules.neverApplies(ch, shown)) return false;
        return fromPhoneBook;
    }

    static boolean recipientOrDraftChanged(String whoBefore, String whoAfter, String draftBefore, String draftAfter) {
        return !eq(whoBefore, whoAfter) || !eq(draftBefore, draftAfter);
    }

    static boolean recipientMissingOrChanged(String whoBefore, String whoAfter, String draftBefore, String draftAfter) {
        return whoAfter == null || whoAfter.trim().isEmpty()
                || recipientOrDraftChanged(whoBefore, whoAfter, draftBefore, draftAfter);
    }

    private static boolean eq(String a, String b) {
        String x = a == null ? "" : a.trim();
        String y = b == null ? "" : b.trim();
        return x.equals(y);
    }

    static boolean permissionUi(String pkg) {
        if (pkg == null) return false;
        String p = pkg.trim().toLowerCase(java.util.Locale.ROOT);
        if (p.isEmpty()) return false;
        return SafetyNet.decisionApp(p) || p.contains("permissioncontroller") || p.contains("packageinstaller")
                || p.contains(".permission") || p.endsWith(".permissioncontroller");
    }

    static String refusePermissionTouch(ContactNames.ContactsDialogState state, String pkg) {
        if (state == null || state == ContactNames.ContactsDialogState.CLOSED) return null;
        if (permissionUi(pkg)) return PERMISSION_TOUCH;
        if (state == ContactNames.ContactsDialogState.WAITING && (pkg == null || pkg.trim().isEmpty())) {
            return PERMISSION_TOUCH;
        }
        return null;
    }

    static String refusePermissionTouch(boolean dialogOpen, String pkg) {
        return refusePermissionTouch(
                dialogOpen ? ContactNames.ContactsDialogState.WAITING : ContactNames.ContactsDialogState.CLOSED, pkg);
    }

    static String refusePermissionShell(boolean dialogOpen, String cmd) {
        if (!dialogOpen) return null;
        return shellWouldTap(cmd) ? PERMISSION_TOUCH : null;
    }

    static boolean shellWouldTap(String cmd) {
        if (cmd == null || cmd.trim().isEmpty()) return false;
        String r = SafetyMode.shellRefusal(cmd, "app.maya");
        return r != null && r.contains("cannot touch the screen");
    }
}
